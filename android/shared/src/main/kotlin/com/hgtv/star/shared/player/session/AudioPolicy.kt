// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import android.media.audiofx.LoudnessEnhancer

/**
 * P1-01 拆分第二步：音频输出增强策略。
 *
 * 手机端（非 TV）对内核上报的 AudioSessionId 挂 [LoudnessEnhancer] 补响度；
 * 同一个 session 只挂一次，内核换实例后旧 enhancer 立刻释放。
 * TV 端不挂（音频走系统混音，Gain 会双倍）。
 */
internal class AudioPolicy {
    private var loudnessEnhancer: LoudnessEnhancer? = null
    private var attachedAudioSessionId = 0

    val isAttachedTo: Int get() = if (loudnessEnhancer != null) attachedAudioSessionId else 0

    /** 对指定 audioSession 挂响度增强；已挂在同一 session 上时是空操作。 */
    fun attach(audioSessionId: Int) {
        if (audioSessionId <= 0) return
        if (attachedAudioSessionId == audioSessionId && loudnessEnhancer != null) return
        release()
        runCatching {
            val enhancer = LoudnessEnhancer(audioSessionId)
            enhancer.setTargetGain(LOUDNESS_GAIN_MB)
            enhancer.enabled = true
            attachedAudioSessionId = audioSessionId
            loudnessEnhancer = enhancer
        }
    }

    /** 释放 enhancer；内核切换 / 停止 / 释放时调用。 */
    fun release() {
        attachedAudioSessionId = 0
        val current = loudnessEnhancer ?: return
        loudnessEnhancer = null
        runCatching { current.release() }
    }

    private companion object {
        /** 手机端补响度的目标增益（millibels）。 */
        const val LOUDNESS_GAIN_MB = 150
    }
}
