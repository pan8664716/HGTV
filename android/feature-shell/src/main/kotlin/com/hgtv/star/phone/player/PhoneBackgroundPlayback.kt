// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.shell.R
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import com.hgtv.star.player.api.C
import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.player.api.Player
import com.hgtv.star.core.PlaybackInfoLine
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.shared.debug.Diagnostics
import java.lang.ref.WeakReference
import java.util.concurrent.CopyOnWriteArraySet

/**
 * 手机正式播放页的「后台听剧」。
 *
 * 播放器仍由进程级 [PhoneServices] 持有；这里只负责两件事：
 * * 切到后台时关闭视频轨，让 PlaybackPlayer 只保留音频解码；
 * * 用 `mediaPlayback` 前台服务保住进程，避免 Home / 锁屏后被系统回收。
 *
 * 回到前台由 Activity 重新打开视频轨，播放位置与 playWhenReady 均不改写。
 */
internal object PhoneBackgroundPlaybackRuntime {
    internal const val CHANNEL_ID = "hgtv-background-playback"
    internal const val NOTIFICATION_ID = 43128
    private const val EXTRA_TITLE = "background_title"
    private const val EXTRA_SERIES_ID = "background_series_id"
    private const val EXTRA_EPISODE = "background_episode"
    private const val EXTRA_POSITION = "background_position"
    internal const val ACTION_START = "com.hgtv.star.phone.background.START"
    internal const val ACTION_UPDATE = "com.hgtv.star.phone.background.UPDATE"
    internal const val ACTION_PREVIOUS_EPISODE = "com.hgtv.star.phone.background.PREVIOUS_EPISODE"
    internal const val ACTION_PLAY_PAUSE = "com.hgtv.star.phone.background.PLAY_PAUSE"
    internal const val ACTION_REWIND = "com.hgtv.star.phone.background.REWIND"
    internal const val ACTION_FORWARD = "com.hgtv.star.phone.background.FORWARD"
    internal const val ACTION_NEXT_EPISODE = "com.hgtv.star.phone.background.NEXT_EPISODE"
    internal const val ACTION_STOP = "com.hgtv.star.phone.background.STOP"

    @Volatile
    private var running = false
    @Volatile
    private var lastNotificationText = ""
    private var hostRef: WeakReference<PhonePlayerActivity>? = null
    private val runningObservers = CopyOnWriteArraySet<() -> Unit>()

    fun start(
        context: Context,
        title: String,
        seriesId: String,
        episode: Int,
        position: Long,
    ): Boolean {
        val app = context.applicationContext
        if (!PhoneNotificationPermission.isGranted(app)) return false
        lastNotificationText = notificationText(title, episode)
        val started = startServiceCompat(
            app,
            Intent(app, PhoneBackgroundPlaybackService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_SERIES_ID, seriesId)
                putExtra(EXTRA_EPISODE, episode)
                putExtra(EXTRA_POSITION, position)
            },
        )
        setRunning(started)
        return started
    }

    fun update(context: Context, title: String, seriesId: String, episode: Int, position: Long) {
        if (!running) return
        val text = notificationText(title, episode)
        if (text == lastNotificationText) return
        val updated = startServiceCompat(
            context.applicationContext,
            Intent(context.applicationContext, PhoneBackgroundPlaybackService::class.java).apply {
                action = ACTION_UPDATE
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_SERIES_ID, seriesId)
                putExtra(EXTRA_EPISODE, episode)
                putExtra(EXTRA_POSITION, position)
            },
        )
        if (updated) lastNotificationText = text
    }

    fun stop(context: Context) {
        setRunning(false)
        lastNotificationText = ""
        hostRef = null
        runCatching {
            context.applicationContext.stopService(
                Intent(context.applicationContext, PhoneBackgroundPlaybackService::class.java)
            )
        }
    }

    internal fun markRunning() {
        setRunning(true)
    }

    internal fun markStopped() {
        setRunning(false)
        lastNotificationText = ""
        hostRef = null
    }

    internal fun isRunning(): Boolean = running

    internal fun observeRunning(observer: () -> Unit): () -> Unit {
        runningObservers.add(observer)
        return { runningObservers.remove(observer) }
    }

    private fun setRunning(value: Boolean) {
        if (running == value) return
        running = value
        runningObservers.forEach { it() }
    }

    internal fun bindHost(activity: PhonePlayerActivity) {
        hostRef = WeakReference(activity)
    }

    internal fun unbindHost(activity: PhonePlayerActivity) {
        if (hostRef?.get() === activity) hostRef = null
    }

    internal fun requestAdjacentEpisode(direction: Int): Boolean {
        val activity = hostRef?.get() ?: return false
        if (activity.isFinishing || activity.isDestroyed) return false
        activity.runOnUiThread {
            if (!activity.isFinishing && !activity.isDestroyed) {
                activity.playBackgroundAdjacentEpisode(direction)
            }
        }
        return true
    }

    internal fun isStopAction(action: String?): Boolean = action == ACTION_STOP

    internal fun isStartAction(action: String?): Boolean = action == ACTION_START

    internal fun isUpdateAction(action: String?): Boolean = action == ACTION_UPDATE

    internal fun title(intent: Intent): String = intent.getStringExtra(EXTRA_TITLE).orEmpty()

    internal fun seriesId(intent: Intent): String = intent.getStringExtra(EXTRA_SERIES_ID).orEmpty()

    internal fun episode(intent: Intent): Int = intent.getIntExtra(EXTRA_EPISODE, 0)

    internal fun position(intent: Intent): Long = intent.getLongExtra(EXTRA_POSITION, 0L)

    private fun notificationText(title: String, episode: Int): String =
        listOf(title.ifBlank { "正在播放" }, "第 ${episode + 1} 集").joinToString(" · ")

    private fun startServiceCompat(context: Context, intent: Intent): Boolean =
        runCatching {
            if (Build.VERSION.SDK_INT >= 26) context.startForegroundService(intent)
            else context.startService(intent)
        }.onFailure {
            Diagnostics.warn(
                "HGTV-BACKGROUND",
                "start service failed: ${it.javaClass.simpleName}: ${it.message}",
                it,
            )
        }.isSuccess
}

class PhoneBackgroundPlaybackService : Service() {
    private val mainHandler = Handler(Looper.getMainLooper())
    private var mediaSession: MediaSessionCompat? = null
    private var mediaMetadataKey = ""
    private var title = ""
    private var seriesId = ""
    private var episode = 0
    private var positionMs = 0L
    private var durationMs = 0L
    private var switchingEpisode = false
    private var switchGeneration = 0
    private var cover: Bitmap? = null
    private val progressTick = object : Runnable {
        override fun run() {
            if (!refreshPlayback()) return
            mainHandler.postDelayed(this, 1_000L)
        }
    }

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        if (PhoneBackgroundPlaybackRuntime.isStopAction(action)) {
            stopPlayback()
            return START_NOT_STICKY
        }
        if (action == PhoneBackgroundPlaybackRuntime.ACTION_PLAY_PAUSE) {
            startForegroundCompat(buildNotification())
            togglePlayback()
            startProgressRefresh()
            return START_NOT_STICKY
        }
        if (action == PhoneBackgroundPlaybackRuntime.ACTION_PREVIOUS_EPISODE ||
            action == PhoneBackgroundPlaybackRuntime.ACTION_NEXT_EPISODE
        ) {
            startForegroundCompat(buildNotification())
            switchEpisode(
                if (action == PhoneBackgroundPlaybackRuntime.ACTION_PREVIOUS_EPISODE) -1 else 1,
            )
            startProgressRefresh()
            return START_NOT_STICKY
        }
        if (action == PhoneBackgroundPlaybackRuntime.ACTION_REWIND ||
            action == PhoneBackgroundPlaybackRuntime.ACTION_FORWARD
        ) {
            startForegroundCompat(buildNotification())
            seekBy(
                if (action == PhoneBackgroundPlaybackRuntime.ACTION_REWIND) -SEEK_STEP_MS
                else SEEK_STEP_MS
            )
            startProgressRefresh()
            return START_NOT_STICKY
        }
        if (
            intent != null &&
            (PhoneBackgroundPlaybackRuntime.isStartAction(action) ||
                PhoneBackgroundPlaybackRuntime.isUpdateAction(action))
        ) {
            title = PhoneBackgroundPlaybackRuntime.title(intent)
            seriesId = PhoneBackgroundPlaybackRuntime.seriesId(intent)
            episode = PhoneBackgroundPlaybackRuntime.episode(intent)
            positionMs = PhoneBackgroundPlaybackRuntime.position(intent)
            PhoneBackgroundPlaybackRuntime.markRunning()
            refreshPlaybackState()
            startForegroundCompat(buildNotification())
            startProgressRefresh()
            return START_NOT_STICKY
        }
        PhoneBackgroundPlaybackRuntime.markStopped()
        stopSelf()
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        mainHandler.removeCallbacksAndMessages(null)
        PhoneBackgroundPlaybackRuntime.markStopped()
        runCatching { mediaSession?.isActive = false }
        runCatching { mediaSession?.release() }
        mediaSession = null
        cover = null
        if (Build.VERSION.SDK_INT >= 24) stopForeground(STOP_FOREGROUND_REMOVE)
        else @Suppress("DEPRECATION") stopForeground(true)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun startForegroundCompat(notification: Notification) {
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(
                PhoneBackgroundPlaybackRuntime.NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
            )
        } else {
            startForeground(PhoneBackgroundPlaybackRuntime.NOTIFICATION_ID, notification)
        }
    }

    private fun startProgressRefresh() {
        mainHandler.removeCallbacks(progressTick)
        mainHandler.postDelayed(progressTick, 1_000L)
    }

    private fun refreshPlaybackState(): Boolean {
        val player = PhoneServices.playbackRuntime.peekPlayer() ?: return false
        if (player.playbackState == Player.STATE_ENDED || player.playerError != null) return false
        positionMs = player.currentPosition.coerceAtLeast(0L)
        durationMs = player.duration.coerceAtLeast(0L)
        PhoneSession.markPosition(positionMs)
        return true
    }

    private fun refreshPlayback(): Boolean {
        if (!refreshPlaybackState()) {
            if (switchingEpisode) return true
            PhoneSession.resumeOnAdopt = false
            PhoneBackgroundPlaybackRuntime.markStopped()
            stopSelf()
            return false
        }
        switchingEpisode = false
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        manager?.notify(
            PhoneBackgroundPlaybackRuntime.NOTIFICATION_ID,
            buildNotification(),
        )
        return true
    }

    private fun togglePlayback() {
        val player = PhoneServices.playbackRuntime.peekPlayer()
        if (player == null) {
            stopPlayback()
            return
        }
        setPlayback(!player.playWhenReady)
    }

    private fun setPlayback(play: Boolean) {
        val player = PhoneServices.playbackRuntime.peekPlayer() ?: return
        if (play) player.play() else player.pause()
        PhoneSession.resumeOnAdopt = play
        refreshPlayback()
    }

    private fun seekBy(deltaMs: Long) {
        val player = PhoneServices.playbackRuntime.peekPlayer() ?: return
        val duration = player.duration.coerceAtLeast(0L)
        val target = (player.currentPosition + deltaMs).coerceAtLeast(0L).let {
            if (duration > 0L) it.coerceAtMost(duration) else it
        }
        player.seekTo(target)
        refreshPlayback()
    }

    private fun switchEpisode(direction: Int) {
        val detail = PhoneSession.detail ?: return
        val target = episode + direction
        if (target !in detail.episodes.indices) return
        val player = PhoneServices.playbackRuntime.peekPlayer()
        val switchedInQueue = when {
            direction > 0 && player?.hasNextMediaItem() == true ->
                runCatching {
                    player.seekToNextMediaItem()
                    true
                }.getOrDefault(false)
            direction < 0 && player?.hasPreviousMediaItem() == true ->
                runCatching {
                    player.seekToPreviousMediaItem()
                    true
                }.getOrDefault(false)
            else -> false
        }
        if (!switchedInQueue &&
            !PhoneBackgroundPlaybackRuntime.requestAdjacentEpisode(direction)
        ) {
            return
        }
        episode = target
        positionMs = 0L
        durationMs = 0L
        switchingEpisode = true
        switchGeneration++
        val generation = switchGeneration
        mainHandler.postDelayed({
            if (generation != switchGeneration) return@postDelayed
            switchingEpisode = false
            refreshPlayback()
        }, EPISODE_SWITCH_TIMEOUT_MS)
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
        manager?.notify(
            PhoneBackgroundPlaybackRuntime.NOTIFICATION_ID,
            buildNotification(),
        )
    }

    private fun stopPlayback() {
        PhoneServices.playbackRuntime.peekPlayer()?.pause()
        PhoneSession.resumeOnAdopt = false
        PhoneBackgroundPlaybackRuntime.markStopped()
        stopSelf()
    }

    private fun buildNotification(): Notification {
        val player = PhoneServices.playbackRuntime.peekPlayer()
        val playing = player?.playWhenReady == true &&
            player.playbackState != Player.STATE_ENDED &&
            player.playerError == null
        val currentPosition = player?.currentPosition?.coerceAtLeast(0L) ?: positionMs
        val duration = player?.duration?.coerceAtLeast(0L) ?: durationMs
        positionMs = currentPosition
        durationMs = duration
        val openPlayer = PendingIntent.getActivity(
            this,
            1,
            Intent(this, PhonePlayerActivity::class.java).apply {
                putExtra(PhonePlayerActivity.EXTRA_SERIES_ID, seriesId)
                putExtra(PhonePlayerActivity.EXTRA_EPISODE, episode)
                putExtra(PhonePlayerActivity.EXTRA_POSITION_MS, currentPosition)
                addFlags(
                    Intent.FLAG_ACTIVITY_NEW_TASK or
                        Intent.FLAG_ACTIVITY_CLEAR_TOP or
                        Intent.FLAG_ACTIVITY_SINGLE_TOP
                )
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val session = ensureMediaSession()
        session?.let {
            updateMediaSession(
                session = it,
                player = player,
                playing = playing,
                position = currentPosition,
                duration = duration,
            )
            it.setSessionActivity(openPlayer)
        }
        val count = PhoneSession.detail?.episodes?.size ?: 0
        val episodeText = PlaybackInfoLine.episode(episode, count)
        val builder = NotificationCompat.Builder(this, PhoneBackgroundPlaybackRuntime.CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification_play)
            .setLargeIcon(notificationCover())
            .setContentTitle(title.ifBlank { "后台听剧" })
            .setContentText("$episodeText · 后台听剧")
            .setSubText("${PlaybackInfoLine.time(currentPosition)} / ${PlaybackInfoLine.time(duration)}")
            .setContentIntent(openPlayer)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setShowWhen(false)
            .setProgress(
                1_000,
                if (duration > 0L) {
                    (currentPosition * 1_000L / duration).coerceIn(0L, 1_000L).toInt()
                } else {
                    0
                },
                duration <= 0L,
            )
            .addAction(
                notificationAction(
                    R.drawable.ic_notification_previous,
                    "上一集",
                    PhoneBackgroundPlaybackRuntime.ACTION_PREVIOUS_EPISODE,
                    6,
                )
            )
            .addAction(
                notificationAction(
                    R.drawable.ic_notification_rewind,
                    "快退 15 秒",
                    PhoneBackgroundPlaybackRuntime.ACTION_REWIND,
                    2,
                )
            )
            .addAction(
                notificationAction(
                    if (playing) R.drawable.ic_notification_pause
                    else R.drawable.ic_notification_play,
                    if (playing) "暂停" else "播放",
                    PhoneBackgroundPlaybackRuntime.ACTION_PLAY_PAUSE,
                    3,
                )
            )
            .addAction(
                notificationAction(
                    R.drawable.ic_notification_forward,
                    "快进 15 秒",
                    PhoneBackgroundPlaybackRuntime.ACTION_FORWARD,
                    4,
                )
            )
            .addAction(
                notificationAction(
                    R.drawable.ic_notification_next,
                    "下一集",
                    PhoneBackgroundPlaybackRuntime.ACTION_NEXT_EPISODE,
                    7,
                )
            )
            .setStyle(
                androidx.media.app.NotificationCompat.MediaStyle()
                    .setMediaSession(session?.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2, 3, 4),
            )
        return builder.build()
    }

    private fun notificationAction(
        icon: Int,
        label: String,
        action: String,
        requestCode: Int,
    ): NotificationCompat.Action {
        val pending = PendingIntent.getService(
            this,
            requestCode,
            Intent(this, PhoneBackgroundPlaybackService::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Action.Builder(icon, label, pending).build()
    }

    private fun ensureMediaSession(): MediaSessionCompat? {
        mediaSession?.let { return it }
        return runCatching {
            MediaSessionCompat(this, "HGTV-Background").apply {
                setCallback(
                    object : MediaSessionCompat.Callback() {
                        override fun onPlay() = setPlayback(true)
                        override fun onPause() = setPlayback(false)
                        override fun onSeekTo(pos: Long) {
                            PhoneServices.playbackRuntime.peekPlayer()?.seekTo(pos.coerceAtLeast(0L))
                            refreshPlayback()
                        }
                        override fun onFastForward() = seekBy(SEEK_STEP_MS)
                        override fun onRewind() = seekBy(-SEEK_STEP_MS)
                        override fun onSkipToPrevious() = switchEpisode(-1)
                        override fun onSkipToNext() = switchEpisode(1)
                        override fun onStop() = stopPlayback()
                    },
                    mainHandler,
                )
                isActive = true
            }
        }.onFailure {
            Diagnostics.warn(
                "HGTV-BACKGROUND",
                "media session failed: ${it.javaClass.simpleName}: ${it.message}",
                it,
            )
        }.getOrNull()?.also { mediaSession = it }
    }

    private fun updateMediaSession(
        session: MediaSessionCompat,
        player: PlaybackPlayer?,
        playing: Boolean,
        position: Long,
        duration: Long,
    ) {
        val key = "$title/$episode/$duration"
        if (mediaMetadataKey != key) {
            mediaMetadataKey = key
            val count = PhoneSession.detail?.episodes?.size ?: 0
            runCatching {
                session.setMetadata(
                    MediaMetadataCompat.Builder()
                        .putString(MediaMetadataCompat.METADATA_KEY_TITLE, title.ifBlank { "后台听剧" })
                        .putString(
                            MediaMetadataCompat.METADATA_KEY_DISPLAY_TITLE,
                            title.ifBlank { "后台听剧" },
                        )
                        .putString(
                            MediaMetadataCompat.METADATA_KEY_DISPLAY_SUBTITLE,
                            PlaybackInfoLine.episode(episode, count),
                        )
                        .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, duration)
                        .build(),
                )
            }
        }
        val state = when {
            player?.playbackState == Player.STATE_BUFFERING -> PlaybackStateCompat.STATE_BUFFERING
            playing -> PlaybackStateCompat.STATE_PLAYING
            else -> PlaybackStateCompat.STATE_PAUSED
        }
        val speed = player?.playbackParameters?.speed?.coerceAtLeast(0.1f) ?: 1f
        val phase = when {
            player?.playerError != null -> com.hgtv.star.core.playback.PlaybackPhase.FAILED
            player == null -> com.hgtv.star.core.playback.PlaybackPhase.IDLE
            player.playbackState == Player.STATE_BUFFERING -> com.hgtv.star.core.playback.PlaybackPhase.BUFFERING
            player.playbackState == Player.STATE_ENDED -> com.hgtv.star.core.playback.PlaybackPhase.ENDED
            player.playbackState == Player.STATE_READY -> com.hgtv.star.core.playback.PlaybackPhase.READY
            else -> com.hgtv.star.core.playback.PlaybackPhase.PREPARING
        }
        val episodeCount = PhoneSession.detail?.episodes?.size ?: 0
        val controls = com.hgtv.star.core.playback.PlaybackControls.of(
            phase,
            hasPrev = episode > 0,
            hasNext = episodeCount > 0 && episode < episodeCount - 1,
            hasDuration = duration > 0,
        )
        var actions = 0L
        if (controls.canPlayPause) {
            actions = actions or PlaybackStateCompat.ACTION_PLAY or
                PlaybackStateCompat.ACTION_PAUSE or PlaybackStateCompat.ACTION_PLAY_PAUSE
        }
        if (controls.canSeek) {
            actions = actions or PlaybackStateCompat.ACTION_FAST_FORWARD or
                PlaybackStateCompat.ACTION_REWIND or PlaybackStateCompat.ACTION_SEEK_TO
        }
        if (controls.canPrev) actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS
        if (controls.canNext) actions = actions or PlaybackStateCompat.ACTION_SKIP_TO_NEXT
        runCatching {
            session.setPlaybackState(
                PlaybackStateCompat.Builder()
                    .setActions(actions)
                    .setState(
                        state,
                        position,
                        if (state == PlaybackStateCompat.STATE_PLAYING) speed else 0f,
                    )
                    .setBufferedPosition(player?.bufferedPosition?.coerceAtLeast(0L) ?: position)
                    .build(),
            )
            session.isActive = true
        }.onFailure {
            Diagnostics.warn(
                "HGTV-BACKGROUND",
                "media session sync failed: ${it.javaClass.simpleName}: ${it.message}",
                it,
            )
        }
    }

    private fun notificationCover(): Bitmap {
        cover?.let { return it }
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
        paint.textSize = size * .34f
        val baseline = size / 2f - (paint.ascent() + paint.descent()) / 2f
        canvas.drawText("听", size / 2f, baseline, paint)
        cover = bitmap
        return bitmap
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT < 26) return
        val manager = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                PhoneBackgroundPlaybackRuntime.CHANNEL_ID,
                "后台听剧",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "正式播放页切到后台后继续播放音频"
                setShowBadge(false)
                setSound(null, null)
            },
        )
    }

    private companion object {
        const val SEEK_STEP_MS = 15_000L
        const val EPISODE_SWITCH_TIMEOUT_MS = 10_000L
    }
}

internal fun PhonePlayerActivity.canEnterBackgroundListening(
    exo: PlaybackPlayer?,
    handoff: Boolean,
): Boolean =
    exo != null &&
        !handoff &&
        !isFinishing &&
        !isDestroyed &&
        errorCard == null &&
        library?.backgroundAudio == true &&
        PhoneNotificationPermission.isGranted(this) &&
        exo.playWhenReady &&
        exo.playbackState != Player.STATE_ENDED

internal fun PhonePlayerActivity.enterBackgroundListening(exo: PlaybackPlayer): Boolean {
    val d = detail ?: return false
    val started = PhoneBackgroundPlaybackRuntime.start(
        this,
        title = d.series.title,
        seriesId = d.series.id,
        episode = index,
        position = exo.currentPosition.coerceAtLeast(0L),
    )
    if (!started) return false
    PhoneBackgroundPlaybackRuntime.bindHost(this)
    backgroundListeningActive = true
    applyBackgroundAudioTrackSelection(exo)
    syncMediaSession()
    return true
}

internal fun PhonePlayerActivity.leaveBackgroundListening() {
    PhoneBackgroundPlaybackRuntime.unbindHost(this)
    PhoneBackgroundPlaybackRuntime.stop(this)
    backgroundListeningActive = false
    player?.let(::applyBackgroundAudioTrackSelection)
}

internal fun PhonePlayerActivity.syncBackgroundPlaybackState() {
    if (!backgroundListeningActive) return
    val exo = player
    val finished = exo == null ||
        exo.playbackState == Player.STATE_ENDED ||
        exo.playerError != null ||
        errorCard != null
    if (!finished) return
    PhoneBackgroundPlaybackRuntime.unbindHost(this)
    PhoneSession.resumeOnAdopt = false
    PhoneBackgroundPlaybackRuntime.stop(this)
    backgroundListeningActive = false
    exo?.let(::applyBackgroundAudioTrackSelection)
    runtimeState.mediaSession?.deactivate()
}

internal fun PhonePlayerActivity.playBackgroundAdjacentEpisode(direction: Int) {
    val d = detail ?: return
    val target = index + direction
    if (target !in d.episodes.indices) return
    play(target, clearDanmakuOnSwitch = true)
}

internal fun PhonePlayerActivity.applyBackgroundAudioTrackSelection(exo: PlaybackPlayer) {
    runCatching {
        exo.setVideoTrackEnabled(!backgroundListeningActive)
    }.onFailure {
        Diagnostics.warn(
            "HGTV-BACKGROUND",
            "track selection failed: ${it.javaClass.simpleName}: ${it.message}",
            it,
        )
    }
}

internal fun PhonePlayerActivity.detachForBackgroundListeningImpl() {
    PhoneBackgroundPlaybackRuntime.unbindHost(this)
    releaseAllAdjacentPlayers()
    progressTicker?.cancel()
    progressTicker = null
    cancelAutoRetry()
    playerListener?.let { player?.removeListener(it) }
    playerListener = null
    player?.let { exo ->
        PhoneSession.markPosition(exo.currentPosition)
        runCatching { saveProgress(exo.currentPosition, exo.duration) }
    }
    if (hostPortraitVideoInitialized) PhoneServices.playbackRuntime.detach(hostPortraitVideo)
    else if (playerPageInitialized) PhoneServices.playbackRuntime.detach(playerPage.playerView)
    if (playerLandscapeVideoInitialized) PhoneServices.playbackRuntime.detach(playerLandscapeVideo)
    // 进程级播放器与 PhoneSession 中的媒体源必须留着；前台服务会继续保活。
    player = null
    remote = null
}
