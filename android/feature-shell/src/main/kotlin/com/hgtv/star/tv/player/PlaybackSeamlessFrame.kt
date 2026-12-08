// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import com.hgtv.star.player.api.PlaybackPlayer
import com.hgtv.star.shared.player.ui.SeamlessFrameHold

/**
 * 片尾自动连播时，用上一集最后一帧盖住解码器重建的那一下黑场（委托共享 [SeamlessFrameHold]）。
 */
internal fun TvMainActivity.bindSeamlessFrameListener(p: PlaybackPlayer) {
    seamlessFrameHold.bind(p)
}

internal fun TvMainActivity.captureSeamlessFrame(proceed: () -> Unit = {}) {
    seamlessFrameHold.capture(proceed)
}

internal fun TvMainActivity.clearSeamlessFrame() {
    seamlessFrameHold.clear()
}

internal fun TvMainActivity.cancelSeamlessAdvance() {
    SeamlessFrameHold.cancelPendingAdvance(player)
}
