// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.Network
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import com.hgtv.star.core.cast.TvLinkMediaInfo
import com.hgtv.star.core.cast.TvLinkProtocol
import com.hgtv.star.core.cast.TvLinkServer
import com.hgtv.star.shared.cast.CastClient
import com.hgtv.star.shared.cast.CastEndpoint
import com.hgtv.star.shared.cast.castDeviceName
import com.hgtv.star.shared.lan.lanIpv4Address
import com.hgtv.star.tv.device.TvLinkAuthStoreImpl
import com.hgtv.star.tv.device.TvLinkRuntime
import java.net.InetAddress
import java.util.concurrent.Executors

/**
 * 电视端常驻设备互联服务。
 *
 * 电视默认运行这个服务；手机打开设备互联后通过 mDNS 找到电视、选择并配对。
 * 手机的解密媒体服务由手机自己启动，电视只在收到 `POST /v1/media` 后去配对拉流。
 */
class TvCastService : Service() {
    private val executor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hgtv-tv-link-service").apply { isDaemon = true }
    }
    private val mediaExecutor = Executors.newSingleThreadExecutor { runnable ->
        Thread(runnable, "hgtv-tv-link-media").apply { isDaemon = true }
    }
    private val main = Handler(Looper.getMainLooper())
    private val servicePrefs by lazy { getSharedPreferences(PREFS, MODE_PRIVATE) }
    private val authStore by lazy { TvLinkAuthStoreImpl(this) }

    @Volatile private var server: TvLinkServer? = null
    @Volatile private var serverAddress = ""
    @Volatile private var stopping = false
    private var nsd: NsdManager? = null
    private var registrationListener: NsdManager.RegistrationListener? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    @Volatile private var mediaGeneration = 0

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopping = true
            stopSelf()
            return START_NOT_STICKY
        }
        if (intent?.action == ACTION_RESTART) {
            stopping = false
            startForegroundCompat()
            executor.execute { restartServer() }
            registerNetworkCallback()
            return START_STICKY
        }
        startForegroundCompat()
        if (server == null && !stopping) {
            executor.execute { startServer() }
        } else {
            publishNotification()
        }
        registerNetworkCallback()
        return START_STICKY
    }

    private fun startServer() {
        if (stopping) return
        val address = lanIpv4Address()
        if (address.isNullOrBlank()) {
            TvLinkRuntime.onServerStopped("请先连接局域网")
            publishNotification()
            return
        }
        serverAddress = address
        val serviceId = servicePrefs.getString(KEY_SERVICE_ID, "").orEmpty().ifBlank {
            val generated = "tv-${System.currentTimeMillis().toString(36)}-${(0..999_999).random()}"
            servicePrefs.edit().putString(KEY_SERVICE_ID, generated).apply()
            generated
        }
        val name = castDeviceName(this).ifBlank { Build.MODEL.orEmpty().ifBlank { "Android TV" } }
        TvLinkRuntime.onServerStarting(address)
        val next = TvLinkServer(
            bindAddress = address,
            serviceId = serviceId,
            serviceName = name,
            authStore = authStore,
            stateProvider = { TvLinkRuntime.currentRemoteState() },
            onCommand = { command -> TvLinkRuntime.dispatch(command) },
            onPaired = { clientId, clientName, media ->
                TvLinkRuntime.onPaired(clientId, clientName, media)
                applyMedia(media)
                publishNotification()
            },
            onDisconnected = { clientId ->
                TvLinkRuntime.onDisconnected(clientId)
                clearMedia()
                publishNotification()
            },
            onMediaChanged = { media ->
                TvLinkRuntime.onMediaChanged(media)
                applyMedia(media)
                publishNotification()
            },
            onEvent = { event ->
                if (com.hgtv.star.shared.BuildConfig.DEBUG) {
                    android.util.Log.i("HGTV-TV-LINK", event)
                }
            },
        )
        try {
            next.start()
            if (stopping) {
                runCatching { next.close() }
                return
            }
            server = next
            TvLinkRuntime.onServerStarted(address, next.port, next, authStore)
            registerMdns(address, next.port, serviceId, name)
            publishNotification()
        } catch (problem: Throwable) {
            runCatching { next.close() }
            server = null
            TvLinkRuntime.onServerStopped(
                "设备互联服务启动失败：${problem.message.orEmpty().ifBlank { problem.javaClass.simpleName }}",
            )
            publishNotification()
        }
    }

    private fun restartServer() {
        if (stopping) return
        val old = server
        server = null
        unregisterMdns()
        runCatching { old?.close() }
        startServer()
    }

    private fun applyMedia(media: TvLinkMediaInfo?) {
        val current = TvLinkRuntime.state.value
        if (media != null && current.mediaReady && current.media == media) return
        val generation = ++mediaGeneration
        if (media == null || !media.decryptEnabled) {
            clearMedia()
            return
        }
        mediaExecutor.execute {
            val state = TvLinkRuntime.state.value
            val phoneId = state.activePhoneId
            val phoneName = state.activePhoneName.ifBlank { "手机" }
            if (phoneId.isBlank()) return@execute
            val endpoint = CastEndpoint(
                serviceName = "phone-media",
                displayName = phoneName,
                id = phoneId,
                host = media.host,
                port = media.port,
            )
            var lastError = ""
            repeat(TvLinkProtocol.MEDIA_RETRY_COUNT) { attempt ->
                if (generation != mediaGeneration || stopping) return@execute
                val result = runCatching {
                    val client = CastClient(this)
                    val previousMode = client.phoneMode()
                    TvCastRuntime.close(this)
                    val mode = client.probe(endpoint)
                    client.pair(endpoint, clientName = castDeviceName(this))
                    client.setEnabled(true)
                    mode to (previousMode != mode)
                }
                result.onSuccess { (_, modeChanged) ->
                    if (generation != mediaGeneration || stopping) return@execute
                    if (modeChanged) {
                        TvLinkRuntime.notifyPhoneModeChanged()
                    }
                    main.post { TvLinkRuntime.onMediaReady(true) }
                    publishNotification()
                    return@execute
                }.onFailure { problem ->
                    lastError = problem.message.orEmpty().ifBlank { problem.javaClass.simpleName }
                }
                if (attempt < TvLinkProtocol.MEDIA_RETRY_COUNT - 1) {
                    try {
                        Thread.sleep(TvLinkProtocol.MEDIA_RETRY_MS)
                    } catch (_: InterruptedException) {
                        return@execute
                    }
                }
            }
            if (generation == mediaGeneration && !stopping) {
                CastClient(this).setEnabled(false)
                main.post {
                    TvLinkRuntime.onMediaReady(false, "手机解密服务不可用：$lastError")
                }
                publishNotification()
            }
        }
    }

    private fun clearMedia() {
        mediaGeneration++
        mediaExecutor.execute {
            runCatching { TvCastRuntime.close(this) }
            runCatching { CastClient(this).setEnabled(false) }
            main.post { TvLinkRuntime.onMediaReady(false) }
        }
    }

    private fun registerMdns(
        address: String,
        port: Int,
        serviceId: String,
        name: String,
    ) {
        if (stopping) return
        val manager = getSystemService(Context.NSD_SERVICE) as? NsdManager ?: return
        unregisterMdns()
        nsd = manager
        val hostAddress = runCatching { InetAddress.getByName(address) }.getOrNull()
        val safeName = name
            .replace(Regex("[^A-Za-z0-9._ -]"), " ")
            .trim()
            .take(24)
            .ifBlank { "Android TV" }
        val info = NsdServiceInfo().apply {
            serviceName = "HGTV-TV-$safeName"
            serviceType = TvLinkProtocol.SERVICE_TYPE
            this.port = port
            if (Build.VERSION.SDK_INT >= 21) {
                if (Build.VERSION.SDK_INT >= 34 && hostAddress != null) {
                    setHostAddresses(listOf(hostAddress))
                } else if (hostAddress != null) {
                    host = hostAddress
                }
                setAttribute("v", TvLinkProtocol.PROTOCOL_VERSION.toString())
                setAttribute("id", serviceId)
                setAttribute("name", name)
                setAttribute("api", TvLinkProtocol.API_VERSION.toString())
                setAttribute("scheme", "http")
            }
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(serviceInfo: NsdServiceInfo) {
                if (stopping) {
                    runCatching { manager.unregisterService(this) }
                }
            }
            override fun onRegistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) {
                if (com.hgtv.star.shared.BuildConfig.DEBUG) {
                    android.util.Log.w("HGTV-TV-LINK", "mdns_failed code=$errorCode")
                }
            }
            override fun onServiceUnregistered(serviceInfo: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(serviceInfo: NsdServiceInfo, errorCode: Int) = Unit
        }
        registrationListener = listener
        runCatching {
            manager.registerService(info, NsdManager.PROTOCOL_DNS_SD, listener)
        }.onFailure {
            registrationListener = null
        }
    }

    private fun unregisterMdns() {
        val manager = nsd
        val listener = registrationListener
        registrationListener = null
        if (manager != null && listener != null) {
            runCatching { manager.unregisterService(listener) }
        }
    }

    private fun registerNetworkCallback() {
        if (Build.VERSION.SDK_INT < 24 || networkCallback != null) return
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val callback = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                val address = lanIpv4Address() ?: return
                if (address == serverAddress) return
                executor.execute {
                    if (stopping) return@execute
                    // 首次启动时电视可能还没连上网：网络恢复后补一次启动。
                    if (server == null) {
                        startServer()
                        return@execute
                    }
                    restartServer()
                }
            }
        }
        networkCallback = callback
        runCatching { connectivity.registerDefaultNetworkCallback(callback) }
    }

    private fun unregisterNetworkCallback() {
        val callback = networkCallback ?: return
        networkCallback = null
        val connectivity = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        runCatching { connectivity?.unregisterNetworkCallback(callback) }
    }

    private fun startForegroundCompat() {
        val notification = buildNotification()
        startForeground(NOTIFICATION_ID, notification)
    }

    private fun publishNotification() {
        if (stopping) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        runCatching { manager?.notify(NOTIFICATION_ID, buildNotification()) }
    }

    private fun buildNotification(): Notification {
        val content = PendingIntent.getActivity(
            this,
            1,
            Intent(this, TvMainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val state = TvLinkRuntime.state.value
        val text = when {
            state.activePhoneName.isNotBlank() -> "已连接：${state.activePhoneName}"
            state.running -> "等待手机连接 · ${state.address}:${state.port}"
            else -> state.error.ifBlank { "正在启动设备互联服务" }
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_upload)
            .setContentTitle("设备互联")
            .setContentText(text)
            .setContentIntent(content)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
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
                description = "电视作为局域网设备互联服务运行时显示"
                setShowBadge(false)
            },
        )
    }

    override fun onDestroy() {
        stopping = true
        unregisterNetworkCallback()
        unregisterMdns()
        runCatching { server?.close() }
        server = null
        mediaGeneration++
        runCatching { TvCastRuntime.close(this) }
        runCatching { CastClient(this).setEnabled(false) }
        TvLinkRuntime.onServerStopped()
        executor.shutdownNow()
        mediaExecutor.shutdownNow()
        stopForeground(true)
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "hgtv-tv-link"
        private const val NOTIFICATION_ID = 43128
        private const val PREFS = "hgtv-tv-link"
        private const val KEY_SERVICE_ID = "service-id"
        private const val ACTION_STOP = "com.hgtv.star.tv.link.STOP"
        private const val ACTION_RESTART = "com.hgtv.star.tv.link.RESTART"

        fun start(context: Context) {
            val intent = Intent(context, TvCastService::class.java)
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            }
        }

        fun restart(context: Context) {
            val intent = Intent(context, TvCastService::class.java).setAction(ACTION_RESTART)
            runCatching {
                if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
                else context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, TvCastService::class.java).setAction(ACTION_STOP)
            runCatching { context.startService(intent) }
        }
    }
}
