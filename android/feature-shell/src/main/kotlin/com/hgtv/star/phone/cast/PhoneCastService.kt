// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.cast

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.net.ConnectivityManager
import android.net.Network
import android.net.wifi.WifiManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import com.hgtv.star.core.cast.CastAuthStore
import com.hgtv.star.core.cast.CastProtocol
import com.hgtv.star.core.cast.CastRemoteActions
import com.hgtv.star.core.cast.CastRemoteState
import com.hgtv.star.core.cast.CastResolvedStream
import com.hgtv.star.core.cast.CastSessionRequest
import com.hgtv.star.core.cast.CastStreamResolver
import com.hgtv.star.core.cast.PhoneCastServer
import com.hgtv.star.phone.PhoneBackgroundPlaybackRuntime
import com.hgtv.star.phone.PhoneNotificationPermission
import com.hgtv.star.phone.PhoneServices
import com.hgtv.star.shell.R
import com.hgtv.star.phone.device.PhoneDeviceLinkActivity
import com.hgtv.star.phone.device.PhoneDeviceLinkRuntime
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.shared.content.uiContent
import com.hgtv.star.shared.data.DeviceRegistration
import com.hgtv.star.shared.data.PlaybackTransport
import com.hgtv.star.shared.lan.lanIpv4Address
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * 手机解密投屏的进程级状态。
 *
 * 服务在后台运行，设置页只通过这个状态渲染“运行中 / 地址 / 会话数 / 停止服务”，
 * 不在 Activity 里持有 socket 或官方播放对象。
 */
class PhoneCastService : Service() {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hgtv-cast-service").apply { isDaemon = true }
    }
    private val authStore by lazy { PhoneCastAuthStore(this) }
    private val servicePrefs by lazy { getSharedPreferences("hgtv-cast-phone", MODE_PRIVATE) }
    @Volatile private var server: PhoneCastServer? = null
    @Volatile private var serverAddress = ""
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null
    private var castMediaSession: MediaSessionCompat? = null
    @Volatile private var foregroundNotificationActive = false
    private var stopObservingBackground: (() -> Unit)? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    @Volatile private var stopping = false
    @Volatile private var idleStopping = false
    @Volatile private var userStopped = false

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        PhoneCastRuntime.remoteListener = { mainHandler.post { updateNotification() } }
        stopObservingBackground = PhoneBackgroundPlaybackRuntime.observeRunning {
            mainHandler.post { updateNotification() }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val remoteAction = when (intent?.action) {
            ACTION_REMOTE_PREVIOUS -> CastRemoteActions.PREVIOUS
            ACTION_REMOTE_REWIND -> CastRemoteActions.REWIND
            ACTION_REMOTE_PLAY_PAUSE -> CastRemoteActions.PLAY_PAUSE
            ACTION_REMOTE_FORWARD -> CastRemoteActions.FORWARD
            ACTION_REMOTE_NEXT -> CastRemoteActions.NEXT
            else -> null
        }
        if (remoteAction != null) {
            PhoneCastRuntime.sendRemoteCommand(remoteAction)
            return START_STICKY
        }
        if (intent?.action == ACTION_STOP) {
            userStopped = true
            stopping = true
            cancelRestart()
            // 这个前台服务同时承担设备互联保活；用户点「停止服务」时应一并断开，
            // 否则手机 UI 仍显示已连接，电视也要等 5 分钟超时才释放活动手机位。
            PhoneDeviceLinkRuntime.disconnectFromService(this)
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RESTART && PhoneCastRuntime.userStopped) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RELOAD) {
            if (PhoneCastRuntime.userStopped) {
                stopSelf()
                return START_NOT_STICKY
            }
            userStopped = false
            stopping = false
            idleStopping = false
            startForegroundCompat()
            if (wakeLock == null) acquireLocks()
            executor.execute { reloadServer() }
            registerNetworkCallback()
            return START_STICKY
        }
        if (intent?.action == ACTION_START) {
            userStopped = false
            stopping = false
            idleStopping = false
        }
        if (!PhoneNotificationPermission.isGranted(this)) {
            // 先用前台通知满足 startForegroundService 的系统时限，再立即停止；
            // 设置页会显示错误，不会留下一个静默运行的解密服务。
            startForegroundCompat()
            PhoneCastRuntime.publish("", null, "请允许通知后再启动手机解密服务")
            stopSelf()
            return START_NOT_STICKY
        }
        if (!stopping && server != null) {
            publishState()
            return START_STICKY
        }
        startForegroundCompat()
        acquireLocks()
        executor.execute { startServer() }
        registerNetworkCallback()
        return START_STICKY
    }

    private fun startServer() {
        if (stopping) return
        val address = lanIpv4Address()
        if (address.isNullOrBlank()) {
            PhoneCastRuntime.publish("", null, "请先连接同一局域网 Wi-Fi")
            stopSelf()
            return
        }
        val library = PhoneServices.library(this)
        if (!library.isLoaded) {
            PhoneCastRuntime.publish(address, null, "本机数据尚未就绪，请稍后重试")
            stopSelf()
            return
        }
        val resolver = CastStreamResolver { request ->
            DeviceRegistration.ensureBound(library)
            val info = uiContent.stream(
                sourceId = uiContent.activeSourceId(),
                mediaId = request.videoId,
                episodeId = request.videoId,
                maxQuality = request.maxQuality,
                direct = true,
                extras = mapOf(
                    "contentType" to request.contentType.toString(),
                    "videoPlatform" to request.videoPlatform.toString(),
                ),
            )
            CastResolvedStream(info)
        }
        val serviceId = servicePrefs.getString(KEY_SERVICE_ID, "").orEmpty().ifBlank {
            val generated = "phone-${System.currentTimeMillis().toString(36)}-${(0..999999).random()}"
            servicePrefs.edit().putString(KEY_SERVICE_ID, generated).apply()
            generated
        }
        val name = Build.MODEL.orEmpty().trim().ifBlank { "Android" }
        val decryptEnabled = PhoneCastRuntime.phoneDecryptEnabled(this)
        val h264Enabled = decryptEnabled && PhoneCastRuntime.h264TranscodeEnabled(this)
        val next = PhoneCastServer(
            bindAddress = address,
            http = PlaybackTransport.client,
            resolver = resolver,
            authStore = authStore,
            serviceId = serviceId,
            serviceName = name,
            decryptEnabled = decryptEnabled,
            // 当前集与下一集各一条会话，TV 才能在片尾直接切 media item。
            maxSessions = CastProtocol.HARD_MAX_SESSIONS,
            transcoder = if (h264Enabled) {
                HlsCastTranscoder { event ->
                    if (com.hgtv.star.shared.BuildConfig.DEBUG) {
                        android.util.Log.i("HGTV-CAST", event)
                    }
                }
            } else {
                null
            },
            rawTranscoder = null,
            transcodeDir = cacheDir,
            onEvent = { event ->
                if (com.hgtv.star.shared.BuildConfig.DEBUG) {
                    android.util.Log.i("HGTV-CAST", event)
                }
                if (event.startsWith("session_") || event.startsWith("client_") || event.startsWith("paired")) {
                    publishState()
                }
            },
            onIdle = {
                // 已连接电视时保持解密媒体服务在线；只有链路断开后才允许空闲回收。
                if (!PhoneCastRuntime.state.value.active) {
                    idleStopping = true
                    stopSelf()
                }
            },
        )
        try {
            next.start()
            server = next
            serverAddress = address
            // 不再注册 `_hgtv-cast._tcp.`：设备互联发现由电视的 `_hgtv-tv._tcp.` 负责，
            // 手机这里只保留局域网媒体服务，地址通过电视链路下发给电视。
            PhoneCastRuntime.publish(address, next)
            updateNotification()
        } catch (problem: Throwable) {
            runCatching { next.close() }
            PhoneCastRuntime.publish(address, null, "手机解密服务启动失败：${problem.javaClass.simpleName}")
            stopSelf()
        }
    }

    private fun reloadServer() {
        if (stopping) return
        val old = server
        server = null
        serverAddress = ""
        runCatching { old?.close() }
        startServer()
    }

    private fun publishState() {
        val active = server ?: return
        PhoneCastRuntime.publish(activeAddress(), active)
        updateNotification()
    }

    private fun activeAddress(): String =
        PhoneCastRuntime.state.value.mediaAddress.ifBlank { lanIpv4Address().orEmpty() }

    private fun registerNetworkCallback() {
        if (Build.VERSION.SDK_INT < 24) return
        if (networkCallback != null) return
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val address = lanIpv4Address() ?: return
                executor.execute {
                    val active = server ?: return@execute
                    if (address == serverAddress) return@execute
                    if (active.activeSessionCount == 0) {
                        // 网络恢复后旧监听地址可能已经不存在；没有活动会话时整体重建，
                        // 保证 mDNS、SRV 端口和新会话 URL 指向同一张网卡。
                        active.close()
                        server = null
                        serverAddress = ""
                        startServer()
                    } else {
                        // 已建立会话允许继续；新地址注册失败时 TV 仍可用手动地址兜底。
                        // 媒体服务只换监听地址，不重新注册 mDNS。
                    }
                }
            }
            override fun onLost(network: Network) = Unit
        }
        networkCallback = callback
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
    }

    private fun unregisterNetworkCallback() {
        val callback = networkCallback ?: return
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        runCatching { connectivity?.unregisterNetworkCallback(callback) }
        networkCallback = null
    }

    private fun acquireLocks() {
        val power = getSystemService(Context.POWER_SERVICE) as? PowerManager
        wakeLock = power?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "$packageName:cast")?.apply {
            setReferenceCounted(false)
            acquire()
        }
        val wifi = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        wifiLock = wifi?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "$packageName:cast")?.apply {
            setReferenceCounted(false)
            acquire()
        }
    }

    private fun releaseLocks() {
        runCatching { wakeLock?.release() }
        runCatching { wifiLock?.release() }
        wakeLock = null
        wifiLock = null
    }

    private fun startForegroundCompat() {
        val notification = buildNotification("准备中")
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                NOTIFICATION_ID,
                notification,
                android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE,
            )
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
        foregroundNotificationActive = true
        if (PhoneBackgroundPlaybackRuntime.isRunning()) hideForegroundNotification()
    }

    private fun hideForegroundNotification() {
        runCatching { castMediaSession?.release() }
        castMediaSession = null
        if (foregroundNotificationActive) {
            if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
            else @Suppress("DEPRECATION") stopForeground(true)
            foregroundNotificationActive = false
        }
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        manager?.cancel(NOTIFICATION_ID)
    }

    private fun updateNotification() {
        if (stopping) return
        if (PhoneBackgroundPlaybackRuntime.isRunning()) {
            hideForegroundNotification()
            return
        }
        if (!foregroundNotificationActive) startForegroundCompat()
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        val active = server
        val remote = PhoneCastRuntime.remoteState.value
        if (remote != null && remote.active) {
            manager?.notify(NOTIFICATION_ID, buildRemoteNotification(remote))
            return
        }
        val playing = active?.activeSessionLabel.orEmpty()
        val link = PhoneCastRuntime.state.value
        val linked = link.active && link.connectedClientName.isNotBlank()
        val clientName = link.connectedClientName.ifBlank {
            active?.activeSessionClientName
            .orEmpty()
            .ifBlank { active?.connectedClientLabel.orEmpty() }
        }
        val address = if (link.port > 0) {
            "${link.address}:${link.port}"
        } else if ((active?.port ?: 0) > 0) {
            "${link.mediaAddress}:${active?.port}"
        } else ""
        val connected = linked || (active?.connectedClientCount ?: 0) > 0
        val subtitle = when {
            playing.isNotBlank() -> listOf(address, clientName, playing)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
            connected -> listOf(address, clientName)
                .filter { it.isNotBlank() }
                .joinToString(" · ")
                .ifBlank { "电视已连接" }
            else -> "等待电视连接"
        }
        val title = when {
            playing.isNotBlank() -> "电视正在播放"
            connected -> "电视已连接"
            else -> "未连接设备"
        }
        manager?.notify(NOTIFICATION_ID, buildNotification(subtitle, title))
    }

    @Suppress("DEPRECATION")
    private fun ensureCastMediaSession(content: PendingIntent): MediaSessionCompat? {
        castMediaSession?.let {
            it.setSessionActivity(content)
            return it
        }
        return runCatching {
            MediaSessionCompat(this, "HGTV-Cast-Remote").apply {
                setFlags(
                    MediaSessionCompat.FLAG_HANDLES_MEDIA_BUTTONS or
                        MediaSessionCompat.FLAG_HANDLES_TRANSPORT_CONTROLS,
                )
                setSessionActivity(content)
                isActive = true
            }
        }.getOrNull()?.also { castMediaSession = it }
    }

    private fun buildRemoteNotification(remote: CastRemoteState): Notification {
        val content = PendingIntent.getActivity(
            this,
            20,
            Intent(this, PhoneDeviceLinkActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val episode = if (remote.episodeIndex >= 0) {
            "第${remote.episodeIndex + 1}集"
        } else {
            ""
        }
        val title = listOf(remote.seriesTitle, episode).filter { it.isNotBlank() }
            .joinToString(" · ")
            .ifBlank { "电视投屏" }
        val status = listOf(
            episode,
            "手机解密：${if (remote.decryptEnabled) "开" else "关"}",
            "手机解码：${if (remote.decodeEnabled) "开" else "关"}",
        ).filter { it.isNotBlank() }.joinToString(" · ")
        val cover = notificationCover()
        val session = ensureCastMediaSession(content)
        session?.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE, title)
                .putString(MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE, status)
                .putLong(
                    MediaMetadataCompat.METADATA_KEY_DURATION,
                    remote.durationMs.coerceAtLeast(0L),
                )
                .putBitmap(MediaMetadataCompat.METADATA_KEY_ART, cover)
                .putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, cover)
                .build(),
        )
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_FAST_FORWARD or
            PlaybackStateCompat.ACTION_REWIND or
            PlaybackStateCompat.ACTION_SEEK_TO
        session?.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(
                    if (remote.playing) PlaybackStateCompat.STATE_PLAYING
                    else PlaybackStateCompat.STATE_PAUSED,
                    remote.positionMs,
                    if (remote.playing) remote.speed.coerceAtLeast(0.1f) else 0f,
                )
                .setBufferedPosition(remote.positionMs)
                .build(),
        )
        val playPause = if (remote.playing) {
            remoteAction(
                R.drawable.ic_notification_pause,
                "暂停",
                ACTION_REMOTE_PLAY_PAUSE,
                22,
            )
        } else {
            remoteAction(
                R.drawable.ic_notification_play,
                "播放",
                ACTION_REMOTE_PLAY_PAUSE,
                22,
            )
        }
        val progress = if (remote.durationMs > 0L) {
            (remote.positionMs * 1_000L / remote.durationMs).coerceIn(0L, 1_000L).toInt()
        } else {
            0
        }
        val time = "${formatRemoteTime(remote.positionMs)} / ${formatRemoteTime(remote.durationMs)}"
        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setLargeIcon(cover)
            .setContentTitle(title)
            .setContentText(status)
            .setSubText(time)
            .setContentIntent(content)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setOngoing(true)
            .setShowWhen(false)
            .setProgress(
                1_000,
                progress,
                remote.durationMs <= 0L,
            )
            .addAction(
                remoteAction(
                    R.drawable.ic_notification_previous,
                    "上一集",
                    ACTION_REMOTE_PREVIOUS,
                    21,
                ),
            )
            .addAction(
                remoteAction(
                    R.drawable.ic_notification_rewind,
                    "快退",
                    ACTION_REMOTE_REWIND,
                    23,
                ),
            )
            .addAction(playPause)
            .addAction(
                remoteAction(
                    R.drawable.ic_notification_forward,
                    "快进",
                    ACTION_REMOTE_FORWARD,
                    24,
                ),
            )
            .addAction(
                remoteAction(
                    R.drawable.ic_notification_next,
                    "下一集",
                    ACTION_REMOTE_NEXT,
                    25,
                ),
            )
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(session?.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2, 3, 4),
            )
        return builder.build()
    }

    private fun remoteAction(
        icon: Int,
        title: String,
        action: String,
        requestCode: Int,
    ): NotificationCompat.Action {
        val pending = PendingIntent.getService(
            this,
            requestCode,
            Intent(this, PhoneCastService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Action.Builder(icon, title, pending).build()
    }

    private fun formatRemoteTime(value: Long): String {
        val seconds = (value.coerceAtLeast(0L) / 1_000L)
        return "%d:%02d".format(seconds / 60, seconds % 60)
    }

    private fun buildNotification(
        subtitle: String,
        title: String = "设备互联",
    ): Notification {
        val stop = PendingIntent.getService(
            this,
            1,
            Intent(this, PhoneCastService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val content = PendingIntent.getActivity(
            this,
            2,
            Intent(this, PhoneDeviceLinkActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setLargeIcon(notificationCover())
            .setContentTitle(title)
            .setContentText(subtitle.ifBlank { "服务未开启" })
            .setContentIntent(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "停止服务", stop)
            .build()
    }

    private fun notificationCover(): Bitmap {
        val size = dp(58).coerceAtLeast(48)
        val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.shader = LinearGradient(
            0f,
            0f,
            size.toFloat(),
            size.toFloat(),
            intArrayOf(0xFF6674E8.toInt(), 0xFF8E65CE.toInt()),
            null,
            Shader.TileMode.CLAMP,
        )
        val radius = size * .24f
        canvas.drawRoundRect(
            RectF(0f, 0f, size.toFloat(), size.toFloat()),
            radius,
            radius,
            paint,
        )
        paint.shader = null
        paint.color = Color.WHITE
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        paint.textSize = size * .27f
        val baseline = size / 2f - (paint.ascent() + paint.descent()) / 2f
        canvas.drawText("TV", size / 2f, baseline, paint)
        return bitmap
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID,
                "设备互联服务",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "设备互联与手机解密媒体服务运行时显示"
                setShowBadge(false)
            },
        )
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!PhoneCastRuntime.userStopped && !userStopped && !idleStopping && server != null) {
            scheduleRestart()
        }
        super.onTaskRemoved(rootIntent)
    }

    private fun scheduleRestart() {
        val pending = restartPendingIntent()
        val alarm = getSystemService(Context.ALARM_SERVICE) as? AlarmManager ?: return
        runCatching {
            alarm.setAndAllowWhileIdle(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                android.os.SystemClock.elapsedRealtime() + 1_500L,
                pending,
            )
        }
    }

    private fun cancelRestart() {
        val pending = restartPendingIntent()
        (getSystemService(Context.ALARM_SERVICE) as? AlarmManager)?.cancel(pending)
    }

    private fun restartPendingIntent(): PendingIntent {
        val intent = Intent(this, PhoneCastService::class.java).setAction(ACTION_RESTART)
        return if (Build.VERSION.SDK_INT >= 26) {
            PendingIntent.getForegroundService(
                this,
                4,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        } else {
            PendingIntent.getService(
                this,
                4,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        }
    }

    override fun onDestroy() {
        val shouldRestart = !PhoneCastRuntime.userStopped && !userStopped && !idleStopping && server != null
        stopping = true
        PhoneCastRuntime.remoteListener = null
        unregisterNetworkCallback()
        runCatching { server?.close() }
        server = null
        stopObservingBackground?.invoke()
        stopObservingBackground = null
        runCatching { castMediaSession?.release() }
        castMediaSession = null
        foregroundNotificationActive = false
        releaseLocks()
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
        PhoneCastRuntime.publish("", null)
        executor.shutdownNow()
        if (shouldRestart) scheduleRestart() else cancelRestart()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        const val ACTION_START = "com.hgtv.star.phone.cast.START"
        const val ACTION_STOP = "com.hgtv.star.phone.cast.STOP"
        const val ACTION_RELOAD = "com.hgtv.star.phone.cast.RELOAD"
        private const val ACTION_REMOTE_PREVIOUS = "com.hgtv.star.phone.cast.REMOTE_PREVIOUS"
        private const val ACTION_REMOTE_REWIND = "com.hgtv.star.phone.cast.REMOTE_REWIND"
        private const val ACTION_REMOTE_PLAY_PAUSE = "com.hgtv.star.phone.cast.REMOTE_PLAY_PAUSE"
        private const val ACTION_REMOTE_FORWARD = "com.hgtv.star.phone.cast.REMOTE_FORWARD"
        private const val ACTION_REMOTE_NEXT = "com.hgtv.star.phone.cast.REMOTE_NEXT"
        private const val ACTION_RESTART = "com.hgtv.star.phone.cast.RESTART"
        private const val CHANNEL_ID = "hgtv-cast-service"
        private const val NOTIFICATION_ID = 4017
        private const val KEY_SERVICE_ID = "service-id"
    }
}

internal class PhoneCastAuthStore(context: Context) : CastAuthStore {
    private val prefs = context.getSharedPreferences("hgtv-cast-auth", Context.MODE_PRIVATE)

    @Synchronized
    override fun savePairedClient(clientId: String, clientName: String, tokenHash: String) {
        val list = JSONArray(prefs.getString(KEY_CLIENTS, "[]") ?: "[]")
        val next = JSONArray()
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index) ?: continue
            if (item.optString("clientId") != clientId &&
                item.optString("tokenHash") != tokenHash
            ) next.put(item)
        }
        next.put(
            JSONObject()
                .put("clientId", clientId)
                .put("clientName", clientName)
                .put("tokenHash", tokenHash)
                .put("pairedAt", System.currentTimeMillis()),
        )
        prefs.edit().putString(KEY_CLIENTS, next.toString()).apply()
    }

    @Synchronized
    override fun hasTokenHash(tokenHash: String): Boolean {
        val list = JSONArray(prefs.getString(KEY_CLIENTS, "[]") ?: "[]")
        for (index in 0 until list.length()) {
            if (list.optJSONObject(index)?.optString("tokenHash") == tokenHash) return true
        }
        return false
    }

    @Synchronized
    override fun clientForTokenHash(tokenHash: String): Pair<String, String>? {
        val list = JSONArray(prefs.getString(KEY_CLIENTS, "[]") ?: "[]")
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index) ?: continue
            if (item.optString("tokenHash") != tokenHash) continue
            val clientId = item.optString("clientId")
            if (clientId.isBlank()) return null
            return clientId to item.optString("clientName").ifBlank { "电视" }
        }
        return null
    }

    @Synchronized
    override fun revokeTokenHash(tokenHash: String) {
        val list = JSONArray(prefs.getString(KEY_CLIENTS, "[]") ?: "[]")
        val next = JSONArray()
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index) ?: continue
            if (item.optString("tokenHash") != tokenHash) next.put(item)
        }
        prefs.edit().putString(KEY_CLIENTS, next.toString()).apply()
    }

    fun clients(): List<PhoneCastRuntime.PairedClient> {
        val list = JSONArray(prefs.getString(KEY_CLIENTS, "[]") ?: "[]")
        val result = ArrayList<PhoneCastRuntime.PairedClient>()
        for (index in 0 until list.length()) {
            val item = list.optJSONObject(index) ?: continue
            val clientId = item.optString("clientId")
            val clientName = item.optString("clientName")
            val tokenHash = item.optString("tokenHash")
            if (clientId.isNotBlank() && tokenHash.isNotBlank()) {
                result += PhoneCastRuntime.PairedClient(
                    clientId,
                    clientName.ifBlank { "电视" },
                    tokenHash,
                )
            }
        }
        return result
    }

    companion object {
        private const val KEY_CLIENTS = "clients"
    }
}
