// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.ui

import android.content.Context
import android.util.AttributeSet

/** 兼容旧 FixedFirstFramePlayerView 的命名；逻辑已经在 PlaybackView 内。 */
class FirstFramePlaybackView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0,
) : PlaybackView(context, attrs, defStyleAttr)
