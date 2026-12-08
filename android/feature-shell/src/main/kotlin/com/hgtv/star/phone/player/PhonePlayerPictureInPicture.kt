// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.app.PictureInPictureParams
import android.app.PendingIntent
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Rational
import com.hgtv.star.player.api.Player
import com.hgtv.star.shell.R
import java.lang.ref.WeakReference

private const val PIP_ACTION_TOGGLE = "com.hgtv.star.phone.pip.TOGGLE"
private const val PIP_ACTION_REWIND = "com.hgtv.star.phone.pip.REWIND"
private const val PIP_ACTION_FORWARD = "com.hgtv.star.phone.pip.FORWARD"

/**
 * 静态广播接收器只负责把 PiP 动作转给当前播放页，避免 PendingIntent 拉起 Activity
 * 导致小窗被意外展开。
 */
class PhonePlayerPipActionReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context?, intent: Intent?) {
        PhonePlayerPipActionRouter.dispatch(intent?.action)
    }
}

internal object PhonePlayerPipActionRouter {
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var host: WeakReference<PhonePlayerActivity>? = null

    fun attach(activity: PhonePlayerActivity) {
        host = WeakReference(activity)
    }

    fun detach(activity: PhonePlayerActivity) {
        if (host?.get() === activity) host = null
    }

    fun dispatch(action: String?) {
        if (action.isNullOrBlank()) return
        main.post {
            host?.get()?.handlePictureInPictureAction(action)
        }
    }
}

/**
 * 正式播放页的原生画中画入口。
 *
 * Android 8.0 起使用系统 Picture-in-Picture；小窗方向严格取用户离开前的播放页形态，
 * 横屏使用 16:9，竖屏使用 9:16。画中画期间不暂停 PlaybackPlayer，也不切到后台听剧。
 */
internal fun PhonePlayerActivity.isInPictureInPictureNow(): Boolean =
    Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && isInPictureInPictureMode

internal fun PhonePlayerActivity.canEnterBackgroundPictureInPicture(): Boolean {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
    if (pictureInPictureTransition || isInPictureInPictureNow()) return false
    if (library?.backgroundPip != true) return false
    if (isFinishing || isDestroyed || sleepStopped || errorCard != null) return false
    val exo = player ?: return false
    return exo.playWhenReady &&
        exo.playerError == null &&
        exo.playbackState != Player.STATE_ENDED
}

internal fun PhonePlayerActivity.enterBackgroundPictureInPicture(): Boolean {
    if (!canEnterBackgroundPictureInPicture()) return false
    // 必须在调用系统 API 前置位：部分 ROM 会同步回调 onPause，再返回进入结果。
    pictureInPictureTransition = true
    val entered = PipApi26.enter(this)
    if (!entered) pictureInPictureTransition = false
    return entered
}

internal fun PhonePlayerActivity.syncPictureInPictureParams() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
    PipApi26.sync(this)
}

internal fun PhonePlayerActivity.handlePictureInPictureAction(action: String) {
    when (action) {
        PIP_ACTION_TOGGLE -> {
            togglePlay(ignoreLock = true)
            hideCenter()
        }
        PIP_ACTION_REWIND -> seekBy(-pictureInPictureSeekStepMs())
        PIP_ACTION_FORWARD -> seekBy(pictureInPictureSeekStepMs())
    }
    syncMediaSession()
    syncPictureInPictureParams()
}

private fun PhonePlayerActivity.pictureInPictureSeekStepMs(): Long =
    ((library?.seekStep ?: 10).coerceIn(2, 20) * 1_000L)

@android.annotation.TargetApi(Build.VERSION_CODES.O)
private object PipApi26 {
    fun enter(activity: PhonePlayerActivity): Boolean = runCatching {
        activity.enterPictureInPictureMode(activity.buildParams())
    }.getOrDefault(false)

    fun sync(activity: PhonePlayerActivity) {
        runCatching { activity.setPictureInPictureParams(activity.buildParams()) }
    }

    private fun PhonePlayerActivity.buildParams(): PictureInPictureParams {
        val exo = player
        val duration = exo?.duration?.coerceAtLeast(0L) ?: 0L
        val position = exo?.currentPosition?.coerceAtLeast(0L) ?: 0L
        val playing = exo?.playWhenReady == true
        val playPause = remoteAction(
            icon = if (playing) R.drawable.ic_notification_pause else R.drawable.ic_notification_play,
            title = if (playing) "暂停" else "播放",
            action = PIP_ACTION_TOGGLE,
            requestCode = 41,
            enabled = exo != null && exo.playbackState != Player.STATE_ENDED,
        )
        val rewind = remoteAction(
            icon = R.drawable.ic_notification_rewind,
            title = "快退",
            action = PIP_ACTION_REWIND,
            requestCode = 42,
            enabled = duration > 0L && position > 0L,
        )
        val forward = remoteAction(
            icon = R.drawable.ic_notification_forward,
            title = "快进",
            action = PIP_ACTION_FORWARD,
            requestCode = 43,
            enabled = duration > 0L && position < duration,
        )
        return PictureInPictureParams.Builder()
            .setAspectRatio(pictureInPictureAspectRatio())
            .setActions(listOf(rewind, playPause, forward))
            .build()
    }

    private fun PhonePlayerActivity.remoteAction(
        icon: Int,
        title: String,
        action: String,
        requestCode: Int,
        enabled: Boolean,
    ): RemoteAction {
        val intent = Intent(this, PhonePlayerPipActionReceiver::class.java).setAction(action)
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) PendingIntent.FLAG_IMMUTABLE else 0
        val pending = PendingIntent.getBroadcast(this, requestCode, intent, flags)
        val remote = RemoteAction(
            Icon.createWithResource(this, icon),
            title,
            title,
            pending,
        )
        remote.setEnabled(enabled)
        return remote
    }

    private fun PhonePlayerActivity.pictureInPictureAspectRatio(): Rational {
        val landscape = playerLandscapeMode ||
            resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE
        return if (landscape) Rational(16, 9) else Rational(9, 16)
    }
}

internal fun PhonePlayerActivity.handlePictureInPicturePause() {
    PhoneSession.playerForeground = false
    playerForeground = false
    unwatchNetwork()
    syncKeepScreenOn()
    relatedChromeEpoch++
    root.removeCallbacks(relatedChromeHideRunnable)
    root.removeCallbacks(playerDanmakuTick)
    disarmPictureWatchdog()
    pauseAdjacentPlayers()
    player?.let { runCatching { saveProgress(it.currentPosition, it.duration) } }
    playerSheet.dismiss()
    dismissLandscapeSettingsImpl()
    setChromeVisible(false)
    setPictureInPictureDanmakuVisible(false)
}

internal fun PhonePlayerActivity.handlePictureInPictureModeChanged(
    isInPictureInPictureMode: Boolean,
) {
    if (isInPictureInPictureMode) {
        pictureInPictureModeActive = true
        pictureInPictureExitPending = false
        playerSheet.dismiss()
        dismissLandscapeSettingsImpl()
        setChromeVisible(false)
        setPictureInPictureDanmakuVisible(false)
    } else {
        pictureInPictureModeActive = false
        pictureInPictureExitPending = true
        setChromeVisible(true)
        setPictureInPictureDanmakuVisible(true)
        syncPictureInPictureParams()
    }
}

/**
 * 用户点击 PiP 的关闭按钮：Activity 会走 onStop / onDestroy，但不会恢复前台。
 *
 * 开启后台听剧时保留进程级播放器并切到音频轨；未开启或交接失败时立即暂停，
 * 避免小窗消失后只剩声音继续播放。
 */
internal fun PhonePlayerActivity.handlePictureInPictureClosed() {
    PhoneSession.resumeOnAdopt = false
    val exo = player
    val wantsBackgroundListening = library?.backgroundAudio == true
    val hasNotificationPermission = PhoneNotificationPermission.isGranted(this)
    val canKeepAudio = exo != null &&
        wantsBackgroundListening &&
        hasNotificationPermission &&
        errorCard == null &&
        exo.playWhenReady &&
        exo.playbackState != Player.STATE_ENDED
    if (canKeepAudio && enterBackgroundListening(exo)) return
    if (exo != null && wantsBackgroundListening && !hasNotificationPermission) {
        toast(PhoneNotificationPermission.Feature.BACKGROUND_PLAYBACK.message)
    }
    PhoneBackgroundPlaybackRuntime.stop(this)
    backgroundListeningActive = false
    runtimeState.mediaSession?.deactivate()
    exo?.pause()
}
