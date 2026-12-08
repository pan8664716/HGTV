// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import com.hgtv.star.phone.page.PhoneCategoryPage
import com.hgtv.star.phone.page.PhoneRecommendPage
import com.hgtv.star.phone.ui.PhonePagerMotion
import com.hgtv.star.phone.ui.PhoneTabBar
import com.hgtv.star.core.MainSwipeMode

/**
 * P2-03：主 tab 横滑切换编排，从 [PhoneMainActivity] 拆出的扩展函数。
 * 字段已在宿主上改为 internal，这里通过扩展函数访问。
 */

internal fun PhoneMainActivity.canStartMainTabSwipe(direction: Int): Boolean {
        val pos = mainTabs.indexOf(current)
        return pos >= 0 && pos + direction in mainTabs.indices
    }

internal fun PhoneMainActivity.startMainTabSwipe(direction: Int) {
        finishMainTabSwipe()
        if (!canStartMainTabSwipe(direction)) return
        val from = current
        val to = mainTabs[mainTabs.indexOf(from) + direction]
        val outgoing = (content.getChildAt(0) as? View) ?: pages.getOrNull(from) ?: return
        val incoming = pages[to] ?: createPage(to).also { pages[to] = it }
        val width = content.width.coerceAtLeast(1)
        if (reduceMainTabAnimation()) {
            resetPagePosition(outgoing)
            show(to)
            return
        }
        resetPagePosition(outgoing)
        resetPagePosition(incoming)
        (incoming.parent as? ViewGroup)?.removeView(incoming)
        incoming.translationX = direction * width.toFloat()
        content.addView(incoming, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        content.bringChildToFront(incoming)
        applyPageBottomInsets()
        if (outgoing is PhoneRecommendPage) outgoing.onHidden()
        when (incoming) {
            is PhoneRecommendPage -> incoming.onShown()
            is PhoneCategoryPage -> incoming.onShown()
        }

        mainSwipeTo = to
        mainSwipeOutgoing = outgoing
        mainSwipeIncoming = incoming
        val generation = ++mainSwipeGeneration
        var focusSent = false
        val duration = PhonePagerMotion.duration(
            distancePx = width.toFloat(),
            viewportPx = width,
        )
        outgoing.animate()
            .translationX(-direction * width.toFloat())
            .setDuration(duration)
            .setInterpolator(PhonePagerMotion.interpolator)
            .start()
        incoming.animate()
            .translationX(0f)
            .setDuration(duration)
            .setInterpolator(PhonePagerMotion.interpolator)
            .setUpdateListener {
                if (generation != mainSwipeGeneration || focusSent) return@setUpdateListener
                val progress =
                    (1f - kotlin.math.abs(incoming.translationX) / width.toFloat())
                        .coerceIn(0f, 1f)
                if (progress >= PhonePagerMotion.FOCUS_SWITCH_PROGRESS) {
                    focusSent = true
                    tabBar.setSelected(mainTabs.indexOf(to))
                    applyStatusBarFor(to)
                }
            }
            .withEndAction {
                if (generation == mainSwipeGeneration) finishMainTabSwipe()
            }
            .start()
    }

internal fun PhoneMainActivity.finishMainTabSwipe() {
        val to = mainSwipeTo
        if (to < 0) return
        val incoming = mainSwipeIncoming
        val outgoing = mainSwipeOutgoing
        mainSwipeGeneration++
        outgoing?.animate()?.setUpdateListener(null)
        outgoing?.animate()?.cancel()
        incoming?.animate()?.setUpdateListener(null)
        incoming?.animate()?.cancel()
        outgoing?.translationX = 0f
        if (outgoing?.parent === content) content.removeView(outgoing)
        incoming?.translationX = 0f
        if (incoming != null) pages[to] = incoming
        current = to
        mainSwipeTo = -1
        mainSwipeOutgoing = null
        mainSwipeIncoming = null
        tabBar.setSelected(mainTabs.indexOf(to))
        applyStatusBarFor(to)
        applyPageBottomInsets()
        syncKeepScreenOn()
        if (debugRootInitialized) syncDebugOverlay()
    }

internal fun PhoneMainActivity.reduceMainTabAnimation(): Boolean = runCatching {
        PhoneServices.library(this).takeIf { it.isLoaded }?.reduceAnim == true
    }.getOrDefault(false)

    /** 启动书库可能还没读完；未加载时保留创建时的模式，读完后再同步。 */
internal fun PhoneMainActivity.currentSwipeMode(): MainSwipeMode = runCatching {
        PhoneServices.library(this)
            .takeIf { it.isLoaded }?.mainSwipeMode
            ?: builtSwipeMode
    }.getOrDefault(builtSwipeMode)

internal fun PhoneMainActivity.resetPagePosition(page: View) {
        page.animate().setUpdateListener(null)
        page.animate().cancel()
        page.translationX = 0f
    }
