// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.content.res.Configuration

internal fun PhonePlayerActivity.handlePlayerConfigurationChanged(newConfig: Configuration) {
    val pipMode = pictureInPictureTransition || isInPictureInPictureNow()
    val nowLandscape = if (pipMode &&
        newConfig.orientation == Configuration.ORIENTATION_UNDEFINED
    ) {
        playerLandscapeMode
    } else {
        newConfig.orientation == Configuration.ORIENTATION_LANDSCAPE
    }
    if (nowLandscape != playerLandscapeMode) {
        playerLandscapeModeSlot = nowLandscape
        applyMode()
    }
    if (nowLandscape) {
        playerPortraitFullscreenFromLandscape = false
        if (playerFinishAfterLandscapeRestore) {
            playerFinishAfterLandscapeRestore = false
            root.post { if (!isFinishing && !isDestroyed) finish() }
            return
        }
    }
    root.requestLayout()
    if (pipMode) setChromeVisible(false)
    syncPictureInPictureParams()
}
