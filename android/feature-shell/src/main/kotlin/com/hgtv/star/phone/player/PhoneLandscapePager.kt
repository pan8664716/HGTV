// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import android.content.Context
import android.graphics.Color
import android.view.MotionEvent
import android.view.View
import android.view.ViewConfiguration
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.recyclerview.widget.RecyclerView
import androidx.viewpager2.widget.ViewPager2
import com.hgtv.star.player.api.Player
import com.hgtv.star.shared.player.ui.AspectRatioFrameLayout
import com.hgtv.star.core.Detail
import com.hgtv.star.core.VideoFrameMode
import com.hgtv.star.core.toFit
import com.hgtv.star.phone.ui.PhoneTouch
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.isSystemBarGestureOrigin
import com.hgtv.star.phone.ui.resizeMode
import com.hgtv.star.shared.media.DanmakuSurfaceView

internal class LandscapePlayerPage(
    private val host: PhonePlayerActivity,
) : FrameLayout(host) {
    val video = createPhoneVideoPlayer(host).apply {
        useController = false
        resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        setShutterBackgroundColor(Color.BLACK)
        setKeepContentOnPlayerReset(true)
        setAspectRatioListener { _, _, _ ->
            if (host.playerLandscapeVideo === this) host.syncLandscapeLetterboxImpl()
        }
    }
    val danmaku = DanmakuSurfaceView(
        host,
        zOrderOnTop = true,
        paintLetterbox = false,
    ).apply {
        mode = com.hgtv.star.core.DanmakuMode.DEFAULT
        minTextSizeDp = 4f
        topGapDp = 0f
        sizeFollowsLongEdge = true
        setClock(0, false)
        onRenderStateChangedListener = {
            if (host.playerLandDanmaku === this) host.syncLandscapeLetterboxImpl()
        }
    }
    private val touch = View(host)
    internal val handoffLayer: FrameLayout = FrameLayout(host).apply {
        visibility = View.GONE
        isClickable = false
        isFocusable = false
        setBackgroundColor(Color.TRANSPARENT)
    }

    init {
        setBackgroundColor(Color.TRANSPARENT)
        addView(video, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(handoffLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(danmaku, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        touch.setOnTouchListener(
            PhoneTouch(
                host = touch,
                isLandscape = { true },
                onTap = { host.setChromeVisible(!host.playerChromeVisible) },
                onDoubleTap = { host.togglePlay() },
                onLongPress = { zone ->
                    if (!host.playerControlsLocked) {
                        when (zone) {
                            PhoneTouch.Zone.CENTER -> {
                                host.endTempSpeed()
                                host.openSettings()
                            }
                            else -> host.beginTempSpeed()
                        }
                    }
                },
                onLongPressEnd = { host.endTempSpeed() },
                onDragStart = {
                    if (!host.playerControlsLocked) {
                        host.playerDragging = true
                        host.player?.setScrubbing(true)
                        host.playerSeekFrom = host.player?.currentPosition ?: 0L
                    }
                },
                onDrag = { fraction ->
                    if (!host.playerControlsLocked) host.dragTo(fraction)
                },
                onDragEnd = {
                    if (!host.playerControlsLocked) {
                        host.playerDragging = false
                        host.player?.setScrubbing(false)
                        val duration = host.player?.duration ?: 0L
                        if (duration > 0) host.player?.seekTo(host.playerSeekTarget)
                        host.clearSeekHint()
                    }
                },
                verticalEnabled = false,
                doubleTapEnabled = true,
            )
        )
        addView(touch, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        video.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ ->
            if (host.playerLandscapeVideo === video &&
                host.playerLandDanmakuInitialized
            ) {
                host.syncLandscapeLetterboxImpl()
            }
        }
    }

    fun bind(detail: Detail, index: Int) {
        video.resizeMode =
            (host.library?.frameMode ?: VideoFrameMode.FIT).toFit().resizeMode()
    }

    fun setVideoSurfaceVisible(visible: Boolean) {
        video.visibility = if (visible) View.VISIBLE else View.GONE
        setBackgroundColor(if (visible) Color.BLACK else Color.TRANSPARENT)
    }
}

internal class LandscapePlayerPageHolder(
    val page: LandscapePlayerPage,
) : RecyclerView.ViewHolder(page)

internal class LandscapePlayerPagerAdapter(
    private val host: PhonePlayerActivity,
    private val initialPage: LandscapePlayerPage,
) : RecyclerView.Adapter<LandscapePlayerPageHolder>() {
    private var initialPageAvailable = true

    override fun getItemCount(): Int =
        host.detail?.episodes?.size?.coerceAtLeast(1) ?: 1

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): LandscapePlayerPageHolder {
        val page = if (initialPageAvailable) {
            initialPageAvailable = false
            initialPage
        } else {
            LandscapePlayerPage(host)
        }
        page.layoutParams = RecyclerView.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        )
        return LandscapePlayerPageHolder(page)
    }

    override fun onBindViewHolder(holder: LandscapePlayerPageHolder, position: Int) {
        host.bindLandscapePagerPage(holder.page, position)
    }

    override fun onViewRecycled(holder: LandscapePlayerPageHolder) {
        host.detachLandscapePagerPage(holder.page)
    }
}

internal class VerticalLandscapePager(context: Context) : FrameLayout(context) {
    private val slop = ViewConfiguration.get(context).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var axis = 0
    private var systemBarGesture = false

    var userScroll = false
    var gesturesEnabled = true
        set(value) {
            field = value
            if (!value) userScroll = false
            pager.isUserInputEnabled = value
        }
    private val pager = ViewPager2(context).apply {
        orientation = ViewPager2.ORIENTATION_VERTICAL
        offscreenPageLimit = 1
        overScrollMode = View.OVER_SCROLL_NEVER
    }

    val currentItem: Int
        get() = pager.currentItem

    private val pageRecycler: RecyclerView
        get() = pager.getChildAt(0) as RecyclerView

    var adapter: RecyclerView.Adapter<*>?
        get() = pager.adapter
        set(value) {
            pager.adapter = value
        }

    init {
        setBackgroundColor(Color.TRANSPARENT)
        addView(
            pager,
            LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT),
        )
        pageRecycler.isNestedScrollingEnabled = false
        pageRecycler.itemAnimator = null
    }

    fun registerOnPageChangeCallback(callback: ViewPager2.OnPageChangeCallback) {
        pager.registerOnPageChangeCallback(callback)
    }

    fun setActive(active: Boolean) {
        pager.offscreenPageLimit = if (active) 1 else ViewPager2.OFFSCREEN_PAGE_LIMIT_DEFAULT
    }

    fun setCurrentItem(position: Int, smoothScroll: Boolean = false) {
        pager.setCurrentItem(position, smoothScroll)
    }

    fun pageAt(position: Int): LandscapePlayerPage? =
        (pageRecycler.findViewHolderForAdapterPosition(position)
            as? LandscapePlayerPageHolder)?.page

    fun pages(): List<LandscapePlayerPage> = buildList {
        for (childIndex in 0 until pageRecycler.childCount) {
            (pageRecycler.getChildAt(childIndex) as? LandscapePlayerPage)?.let(::add)
        }
    }

    override fun dispatchTouchEvent(e: MotionEvent): Boolean {
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x
                downY = e.y
                axis = 0
                userScroll = false
                systemBarGesture = isSystemBarGestureOrigin(e.rawY)
                pager.isUserInputEnabled = gesturesEnabled && !systemBarGesture
            }
            MotionEvent.ACTION_MOVE -> {
                if (axis == 0) {
                    val dx = Math.abs(e.x - downX)
                    val dy = Math.abs(e.y - downY)
                    if (dx > slop || dy > slop) {
                        axis = if (dy > dx) 1 else 2
                        if (axis == 1) {
                            userScroll = gesturesEnabled && !systemBarGesture
                        } else {
                            pager.isUserInputEnabled = false
                            parent?.requestDisallowInterceptTouchEvent(false)
                        }
                    }
                }
                if (axis == 2) pager.isUserInputEnabled = false
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                axis = 0
                systemBarGesture = false
                pager.isUserInputEnabled = gesturesEnabled
            }
        }
        return super.dispatchTouchEvent(e)
    }
}

/**
 * 横屏翻集时让**页面外**的控制层跟着当前集页上下移动。
 *
 * 横屏的 `VerticalLandscapePager` 同样是 `ORIENTATION_VERTICAL`（上下翻集），
 * 所以位移走 `translationY`，和竖屏 `playerPortraitTop` 完全一致。
 *
 * 顶部播放信息（剧名·集数 / 网速·时间）、设置入口、底部播放与进度层、
 * 竖版片源的全屏入口都挂在 `playerLandscapeContainer` 上，不在 `ViewPager2`
 * 的页面里，翻集时不会自己动。不处理的话画面在滑、这些 UI 钉在原地，
 * 读起来就是「翻页只翻了画面，标题和进度条停在当前集」。
 *
 * 位移量直接用滚动像素：不依赖 `pageAt(position)`，ViewHolder 在快速滑动中
 * 取不到时不会退回 0、控制层也不会瞬间跳回原位。
 */
internal fun PhonePlayerActivity.followLandscapePagerChrome(position: Int, offsetPixels: Int = 0) {
    if (!playerLandscapePagerInitialized) return
    val dy = -offsetPixels.toFloat()
    if (playerLandInfoRowInitialized) playerLandInfoRow.translationY = dy
    if (playerLandTopInitialized) playerLandTop.translationY = dy
    if (playerLandBottomInitialized) playerLandBottom.translationY = dy
    if (playerLandFullscreenInitialized) playerLandFullscreen.translationY = dy
    followPlayerSideControls(dy)
    if (playerLandscapeMode && playerLandscapeVideoInitialized) {
        playerLandscapeVideo.translationY = if (playerLandscapePager.userScroll) {
            playerLandscapePager.pageAt(index)?.top?.toFloat()
                ?: if (position == index) dy else 0f
        } else {
            0f
        }
    }
    if (com.hgtv.star.shared.BuildConfig.DEBUG && offsetPixels != lastLandChromeOffset) {
        lastLandChromeOffset = offsetPixels
        android.util.Log.i(
            "HGTV-PHONE",
            "land chrome follow pos=$position dy=$dy " +
                "info=${playerLandInfoRowInitialized} bottom=${playerLandBottomInitialized}",
        )
    }
}

private var lastLandChromeOffset = Int.MIN_VALUE

internal fun PhonePlayerActivity.installLandscapePlayerPagerCallbacks() {
    playerLandscapePager.registerOnPageChangeCallback(
        object : ViewPager2.OnPageChangeCallback() {
            override fun onPageScrolled(
                position: Int,
                positionOffset: Float,
                positionOffsetPixels: Int,
            ) {
                // 页面外的控制层要**先**跟上：自动连播、选集这类程序性翻集
                // 不经过 `userScroll`，放在下面那行 return 之后就不会动。
                followLandscapePagerChrome(position, positionOffsetPixels)
                if (!playerLandscapeMode || !playerLandscapePager.userScroll) return
                val target = if (positionOffset > 0.5f) position + 1 else position
                val size = detail?.episodes?.size ?: return
                if (target in 0 until size) previewLandscapePagerTarget(target)
            }

            override fun onPageSelected(position: Int) {
                followLandscapePagerChrome(position)
                if (!playerLandscapePager.userScroll) {
                    syncLandscapePlayerPagerPage(position, attachCurrent = position == index)
                }
            }

            override fun onPageScrollStateChanged(state: Int) {
                if (state == ViewPager2.SCROLL_STATE_IDLE) {
                    // 落定后页面本身归位，控制层也跟着回到 0，避免半像素残留。
                    followLandscapePagerChrome(playerLandscapePager.currentItem)
                }
                if (!playerLandscapeMode) return
                if (state == ViewPager2.SCROLL_STATE_DRAGGING) {
                    if (!playerLandscapePager.userScroll) return
                    stopAdjacentSwipePreview()
                    swipePlaybackPreviewIndex = -1
                    pauseCurrentForSwipeImpl()
                    return
                }
                if (state != ViewPager2.SCROLL_STATE_IDLE) return
                val target = playerLandscapePager.currentItem
                val userScroll = playerLandscapePager.userScroll
                playerLandscapePager.userScroll = false
                if (!userScroll) {
                    syncLandscapePlayerPagerPage(target, attachCurrent = target == index)
                    return
                }
                if (target != index && detail?.episodes?.getOrNull(target) != null) {
                    syncLandscapePlayerPagerPage(target, attachCurrent = false)
                    playSwipeTarget(target)
                } else {
                    syncLandscapePlayerPagerPage(index, attachCurrent = true)
                    stopAdjacentSwipePreview()
                    swipePlaybackPreviewIndex = -1
                    resumeCurrentAfterSwipeImpl()
                }
            }
        },
    )
}

private fun PhonePlayerActivity.previewLandscapePagerTarget(target: Int) {
    if (target == index) {
        stopAdjacentSwipePreview()
        swipePlaybackPreviewIndex = -1
        return
    }
    if (swipePlaybackPreviewIndex == target) return
    stopAdjacentSwipePreview()
    swipePlaybackPreviewIndex = target
    pauseCurrentForSwipeImpl()
    attachAdjacentToLandscapePagerPage(target)
    startAdjacentSwipePreview(target)
}

internal fun PhonePlayerActivity.prepareLandscapePlayerPager(
    detail: Detail,
    start: Int,
    onReady: () -> Unit,
) {
    if (!playerLandscapePagerInitialized) {
        onReady()
        return
    }
    val position = start.coerceIn(detail.episodes.indices)
    playerLandscapePager.visibility = View.INVISIBLE
    playerLandscapePagerAdapter.notifyDataSetChanged()
    playerLandscapePager.setCurrentItem(position, false)
    awaitLandscapePlayerPagerPage(position, 3) {
        playerLandscapePager.visibility = View.VISIBLE
        onReady()
    }
}

private fun PhonePlayerActivity.awaitLandscapePlayerPagerPage(
    position: Int,
    attempts: Int,
    onReady: () -> Unit,
) {
    playerLandscapePager.post {
        if (isFinishing || isDestroyed) return@post
        if (syncLandscapePlayerPagerPage(position, attachCurrent = position == index) ||
            attempts <= 0
        ) {
            onReady()
        } else {
            awaitLandscapePlayerPagerPage(position, attempts - 1, onReady)
        }
    }
}

internal fun PhonePlayerActivity.selectLandscapePagerEpisode(position: Int) {
    if (!playerLandscapePagerInitialized) return
    if (playerLandscapePager.currentItem != position) {
        playerLandscapePager.setCurrentItem(position, false)
    }
    syncLandscapePlayerPagerPage(position, attachCurrent = position == index)
}

internal fun PhonePlayerActivity.syncLandscapePlayerPagerPage(
    position: Int,
    attachCurrent: Boolean,
): Boolean {
    if (!playerLandscapePagerInitialized) return false
    val page = playerLandscapePager.pageAt(position) ?: return false
    playerLandDanmakuSlot = page.danmaku
    if (attachCurrent && position == index && playerLandscapeMode) {
        attachCurrentPlayerToLandscapePagerPage()
    }
    return true
}

internal fun PhonePlayerActivity.bindLandscapePagerPage(
    page: LandscapePlayerPage,
    position: Int,
) {
    val d = detail
    if (d == null || position !in d.episodes.indices) return
    page.bind(d, position)
    applyDanmakuSettingsToView(page.danmaku)
    if (playerLandInfoRowBottom > 0) {
        page.danmaku.topInsetPx = playerLandInfoRowBottom + dp(2)
    }
    if (position == index && playerLandscapeMode) {
        attachCurrentPlayerToLandscapePagerPage()
    } else {
        val slot = playerAdjacentState.slots[position]
        if (slot != null) {
            attachAdjacentToLandscapePagerPage(position)
        } else {
            detachLandscapePagerPage(page)
            page.setVideoSurfaceVisible(true)
            ensureAdjacentEpisode(position)
        }
    }
}

/**
 * 等横屏当前集页真正建出来后，再把当前播放器挂到它自己的 Surface。
 *
 * 转屏时 `ViewPager2` 要先可见、再测量、再创建 ViewHolder；早一帧读取会拿不到当前页。
 * 这里只按集号取页，不再回退到 `playerLandscapeVideo`：后者可能还指向 pager 缓存里的
 * 旧页，挂错后就是“声音在走、当前页全黑”，切一次集又碰巧恢复。
 */
internal fun PhonePlayerActivity.scheduleCurrentLandscapeAttach(attempts: Int = 24) {
    if (!playerLandscapeMode || !playerLandscapePagerInitialized) return
    scheduleCurrentPlayerSurfaceRebind(attempts = attempts)
}

internal fun PhonePlayerActivity.attachCurrentPlayerToLandscapePagerPage(
    force: Boolean = false,
): Boolean {
    if (!playerLandscapeMode || !playerLandscapePagerInitialized) return false
    val exo = player ?: return false
    val current = playerLandscapePager.pageAt(index) ?: return false
    playerLandscapePager.pages().forEach { page ->
        if (page !== current && page.video.player === exo) {
            detachLandscapePagerPage(page)
        }
    }
    playerLandDanmakuSlot = current.danmaku
    if (!playerLandscapeVideoInitialized) {
        // 守卫必须放在藏页面视频**之前**：host 视图没就绪时藏掉页面自己的
        // 输出又不绑任何东西，循环每 400ms 重复一次就是持续黑屏
        // （真机「滑动后画面冻结、声音照走」的视图层成因之一）。
        return false
    }
    current.setVideoSurfaceVisible(false)
    playerLandscapeVideo.visibility = View.VISIBLE
    playerLandscapeVideo.translationY = 0f
    if (force) playerLandscapeVideo.forceBindVideoSurface(exo)
    else if (playerLandscapeVideo.player !== exo) playerLandscapeVideo.player = exo
    return true
}

internal fun PhonePlayerActivity.detachLandscapePagerOutputsExcept(
    keep: LandscapePlayerPage?,
) {
    if (!playerLandscapePagerInitialized) return
    playerLandscapePager.pages().forEach { page ->
        if (page !== keep && page.video.player != null) detachLandscapePagerPage(page)
    }
}

internal fun PhonePlayerActivity.detachLandscapePagerPage(page: LandscapePlayerPage) {
    if (page.video === playerLandscapeVideo && playerLandscapeMode) return
    // 同竖屏：不清帧。关掉 `keepContentOnPlayerReset` 再置空会让快门立刻合上，
    // 换集时这一页通常还在屏幕上，用户看到一次闪黑。
    page.video.player = null
}
