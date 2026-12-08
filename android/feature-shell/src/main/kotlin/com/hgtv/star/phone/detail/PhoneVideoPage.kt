// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.shared.ui.UiText
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.view.LayoutInflater
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.hgtv.star.shared.player.ui.AspectRatioFrameLayout
import com.hgtv.star.shared.player.ui.PlaybackView
import com.hgtv.star.shared.player.ui.FirstFramePlaybackView
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.DanmakuMode
import com.hgtv.star.core.HeatLabel
import com.hgtv.star.core.LabelStyle
import com.hgtv.star.shared.media.DanmakuSurfaceView
import com.hgtv.star.shared.media.videoPictureBounds
import com.hgtv.star.core.Series
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneGlyph
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneTouch
import com.hgtv.star.phone.ui.bottomScrim
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.navigationBarPx
import com.hgtv.star.phone.ui.phoneTabBarHeightPx
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.phone.ui.roundedBackground
import com.hgtv.star.phone.ui.tabBarInset

/**
 * 竖屏播放版面：**推荐（信息流）与正式播放页共用这一块**。
 *
 * 两个入口的版式必须一致（用户要求「行为和样式都保持一致」），差别只有一处，
 * 都由构造参数控制：
 *
 * | 差别 | 信息流 | 正式播放页 |
 * | --- | --- | --- |
 * | 底部导航留白 | 让开底栏与系统安全区的总高度 | 只让开系统导航条 |
 *
 * ## 版面（自下而上）
 *
 * ```
 * 进度条
 * 观看完整短剧 / 选集 全N集｜第N集
 * 第x集 | 简介
 * 标签（第N季 · 题材）
 * 标题
 * ```
 *
 * 为什么是这个顺序：视线从画面落下来，先要知道「这是什么剧」（标题），再是「讲什么」
 * （标签 / 简介），最后才是「要不要继续看」（按钮）与「看到哪了」（进度条）。
 *
 * ## 手势
 *
 * 全部交给 [PhoneTouch]，页面只把语义翻译成回调（[onTap] / [onLongPress] / …）。
 * 手势挂在**本视图**上而不是盖一层透明 View：Android 的事件分发是子 View 先消费，
 * 按钮的点击不会被手势吃掉；反过来，如果盖一层全屏 View，按钮就永远点不到。
 */
class PhoneVideoPage(
    context: Context,
    /** 首页是信息流，底部有 60dp 的导航栏；播放页没有。 */
    private val withTabBar: Boolean = true,
    /** 是否显示「全屏」入口（信息流和正式播放页的竖屏版面共用）。 */
    internal val fullscreenEntry: Boolean = false,
    /**
     * 上下滑是否接管为「上一集 / 下一集」。
     *
     * 只有**正式播放页**开：信息流里竖滑是翻下一条视频（由外面的列表处理），
     * 这里接管会把翻流的手势吃掉。
     */
    private val verticalSwipe: Boolean = false,
    /** 正式播放器：单击显隐信息，双击播放 / 暂停。信息流仍保持单击播放 / 暂停。 */
    private val doubleTapPlayback: Boolean = false,
    /** 正式播放器：在选集操作行末尾显示圆形锁定按钮。 */
    private val showLockButton: Boolean = false,
    /**
     * 横滑是否接管为「拖进度」。
     *
     * **推荐页关掉**（用户要求）：信息流里左右滑不是调进度，而是换体裁（外层横向 pager）。
     * 更要紧的是，横滑一旦被这一层接住就会 `requestDisallowInterceptTouchEvent(true)`，
     * 手指上滑时开头那一点横向抖动足以让它抢走手势——用户读到的是「上滑没翻到下一条，
     * 进度条反而跳了」。
     *
     * 正式播放页仍然开：那里没有外层 pager，横滑调进度是常规操作。
     */
    private val dragSeek: Boolean = true,
    /**
     * 竖屏时是否**不挂自己的视频层**，直接把画面交给下层推荐页的 Surface。
     *
     * 正式播放页从推荐页进来时打开（见 `PhonePlayerActivity.feedUnderlay`）：
     * 窗口是半透明的、本页底板也是透明的，下层推荐页那一块 SurfaceView 一直在出帧，
     * 播放器根本不用换 Surface——用户看到的是同一路画面，控制层换了而已。
     *
     * 从这个入口以外进来（详情页、长按菜单、搜索结果）时没有下层可借，本页必须
     * 自己出画面，否则就是一整块透明。
     */
    private val underlay: Boolean = false,
    /**
     * 正式播放页翻集时页面底板透明。
     *
     * ViewPager2 让当前页最后绘制时，当前页的 UI（标题、进度、按钮）才不会被相邻页
     * 盖住；但黑色底板会同时挡住相邻页的视频 Surface。正式页打开这一项，只让底板
     * 透明，播放器自己的画面层仍然不透明。
     */
    internal val transparentForPaging: Boolean = false,
    /** 信息流翻页按整页切换，换绑定时清掉旧帧，避免复用 PageHolder 时闪出上一部。 */
    private val clearFrameOnRebind: Boolean = false,
    /**
     * 视频层是否用 `TextureView` 而不是 `SurfaceView`。
     *
     * **默认开**。`SurfaceView` 是独立图层（`composition type=DEVICE`，由 HWC
     * 直接合成），而标题 / 进度条 / 按钮走 GPU 合成的 window buffer；两条更新
     * 路径独立，滚动容器（`ViewPager2`）里翻页时视频层会落后若干帧——用户读到
     * 的就是「文字滑过去了、视频没跟着走」，以及「翻页时露出不属于这一页的画面」。
     * `TextureView` 是普通 View，与文字同 buffer 合成，物理上不会错位。
     *
     * 代价是每帧多一次 GPU 合成。手机上这是唯一能保证翻页不错位的路径。
     */
    private val textureVideo: Boolean = true,
    /**
     * 是否**不挂**弹幕层（排查视频渲染问题时用）。
     */
    private val noDanmaku: Boolean = false,
    /**
     * 是否显示**播放控制条**（上一集 / 快退 / 播放暂停 / 快进 / 下一集）。
     *
     * 只有正式播放页开：一屏一集、有明确的「上一集 / 下一集」。
     * 信息流里每屏是不同作品，翻页就是换片，没有集的概念。
     *
     * 打开后同时做两件事（用户要求）：
     * * 去掉底部「第x集 ｜ 简介」那一行；
     * * 把「第x集」并到第一行标题后面。
     */
    private val episodeTransport: Boolean = false,
    // 默认完整画面；真正的档位由宿主按用户的「画面模式」随后覆盖，
    // 不再按片源方向强制铺满。
    resizeMode: Int = AspectRatioFrameLayout.RESIZE_MODE_FIT,
) : FrameLayout(context) {

    /**
     * 弹幕层：使用 [DanmakuSurfaceView]（与电视端共用同一套排版与聚合算法）。
     *
     * 压画面之上、底部信息栏之下：弹幕不压标题、不压进度条。画布单位按 density 走
     * （`unitScale` 留 0）；手机设置里的 100% 对应弹幕层原先的最小档，
     * 具体映射见 [PhoneDanmakuSize]。
     */
    val danmakuView: DanmakuSurfaceView = DanmakuSurfaceView(
        context,
        zOrderOnTop = true,
        paintLetterbox = false,
    ).apply {
        mode = DanmakuMode.DEFAULT
        // 手机端弹幕字号以原先的最小档为 100%，还要允许再调到 50%。
        com.hgtv.star.shared.media.DanmakuMountSpec(
            minTextSizeDp = 4f,
            topGapDp = 16f,
        ).applyTo(this)
        setClock(0, false)
    }

    val playerView: PlaybackView = (
        if (textureVideo) {
            createPhoneVideoPlayer(context)
        } else {
            FirstFramePlaybackView(context)
        }
        ).apply {
        useController = false
        this.resizeMode = resizeMode
        // 借下层 Surface 时本层不出画面：快门也必须是透明的，否则它自己就是一块黑。
        setShutterBackgroundColor(if (underlay) Color.TRANSPARENT else Color.BLACK)
        // 换媒体源时**保留上一帧**：片尾进正片 / 换清晰度重开这一集时，
        // 画面不会先黑一下再出新帧（用户读到的「闪黑屏」有一半来自这里）。
        setKeepContentOnPlayerReset(!clearFrameOnRebind)
        if (underlay) visibility = GONE
        setBackgroundColor(if (underlay) Color.TRANSPARENT else Color.BLACK)
        // 视频层是 TextureView（见构造参数 `textureVideo`）：没有独立 Surface 层级
        // 可调，也不再需要显式 OPAQUE——它与文字同 buffer 合成。
    }

    // ------------------------------------------------------------------ 底部信息

    private val title = TextView(context).apply {
        setTextColor(Color.WHITE)
        phoneSize(AppConfig.Ui.Phone.TEXT_TITLE_DP)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
        setPadding(context.dp(INFO_EDGE_DP), 0, context.dp(INFO_EDGE_DP), 0)
        // 标题是进简介页的入口：只给它一条细下划线，不套按钮底板。
        paintFlags = paintFlags or android.graphics.Paint.UNDERLINE_TEXT_FLAG
    }

    private val titleRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        // 没接标题点击时，落到「点屏幕」上：否则这一块会把点击吃掉，什么都不发生。
        setOnClickListener {
            if (playbackLocked) {
                onTap?.invoke()
            } else {
                if (onTitle != null) onTitle?.invoke() else onTap?.invoke()
            }
        }
    }

    /**
     * 控制条模式下并到标题后面的「第N集」。
     *
     * 原先它在第三行（「第x集 ｜ 简介」），那一行在正式播放页被整行去掉，
     * 集号就挪到这里。信息流不显示它。
     */
    private val episodeTag = TextView(context).apply {
        setTextColor(0xCCFFFFFF.toInt())
        phoneSize(AppConfig.Ui.Phone.TEXT_CAPTION_DP)
        maxLines = 1
        setPadding(context.dp(PhoneDimen.GAP_SM), 0, context.dp(INFO_EDGE_DP), 0)
    }

    private val tagRow = LinearLayout(context).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(context.dp(INFO_EDGE_DP), 0, 0, 0)
    }

    private val episodeIndex = TextView(context).apply {
        setTextColor(Color.WHITE)
        phoneSize(AppConfig.Ui.Phone.TEXT_BODY_SM_DP)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
    }

    private val episodeDesc = TextView(context).apply {
        setTextColor(0xCCFFFFFF.toInt())
        phoneSize(AppConfig.Ui.Phone.TEXT_BODY_SM_DP)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private val watchLabel = TextView(context).apply {
        setTextColor(Color.WHITE)
        // 14 → 12：通栏高度收到 26dp 之后，14 号字在条里几乎没有上下留白，看着像「字顶到了边」。
        phoneSize(AppConfig.Ui.Phone.TEXT_CAPTION_DP)
        setTypeface(typeface, android.graphics.Typeface.BOLD)
        maxLines = 1
        ellipsize = android.text.TextUtils.TruncateAt.END
    }

    private val watchGlyph = PhoneGlyph(context, PhoneGlyph.Kind.PLAY).apply {
        tint = Color.WHITE
        filled = true
    }

    private companion object {
        /**
         * 通栏操作条高度（dp）。
         *
         * 32 → **26**（用户要求「太高了」）：它是「选集 / 观看完整短剧」的出口，
         * 一条窄栏就够，不需要占掉画面下方一整条。
         */
        const val ACTION_BAR_DP = com.hgtv.star.core.AppConfig.Ui.Phone.VIDEO_ACTION_BAR_DP
        /** 标题与底部操作图标的同一条左边线：只留一点点，避免信息区贴死屏幕。 */
        const val INFO_EDGE_DP = com.hgtv.star.core.AppConfig.Ui.Phone.GAP_SM_DP
        /** 播放三角自身在 12dp 画布里左侧留了约 4dp，容器再收 4dp 才能和文字真正对齐。 */
        const val ACTION_GLYPH_EDGE_DP =
            com.hgtv.star.core.AppConfig.Ui.Phone.PAD_2_DP
    }

    private val fullscreenGlyph = PhoneGlyph(context, PhoneGlyph.Kind.FULLSCREEN).apply {
        tint = Color.WHITE
    }

    private lateinit var seekBar: SeekBar
    /** 底部通栏操作条（选集 / 观看完整短剧）。 */
    internal lateinit var actionBar: LinearLayout
    internal val actionBarInitialized get() = ::actionBar.isInitialized
    /** 浮在画面下边缘黑边里的「全屏」按钮（横屏片源才有）。 */
    internal lateinit var fullscreenBox: LinearLayout
    internal val fullscreenBoxInitialized get() = ::fullscreenBox.isInitialized
    internal var wantsFullscreen = false
    private var videoWidth = 0
    private var videoHeight = 0
    internal lateinit var infoColumn: LinearLayout
    internal lateinit var bottomShade: View

    /**
     * 换集时承接 `SeamlessFrameHold` 抓帧的过渡层。
     *
     * 它在视频层之上、弹幕和底部信息之下：抓到的首帧能盖住黑快门，
     * 又不会挡控制条。正式播放页不再显示封面，这一层默认透明、不可点击。
     */
    internal val handoffLayer: FrameLayout = FrameLayout(context).apply {
        visibility = View.GONE
        isClickable = false
        isFocusable = false
        setBackgroundColor(Color.TRANSPARENT)
    }

    internal val centerGlyph = PhoneGlyph(context, PhoneGlyph.Kind.PAUSE).apply {
        tint = Color.WHITE
        filled = true
    }
    internal lateinit var centerBox: FrameLayout

    /**
     * 控制条里的播放 / 暂停图标。
     *
     * 与中心那颗分开：中心那颗是「点一下闪一下」的提示，这一颗是常驻状态显示，
     * 由宿主在 `syncPlayGlyph` 里跟着 `playWhenReady` 更新。
     */
    private val transportPlay = PhoneGlyph(context, PhoneGlyph.Kind.PAUSE).apply {
        tint = Color.WHITE
        filled = true
    }

    /** 控制条的播放 / 暂停图标跟随真实播放意图。 */
    internal fun setTransportPlaying(playing: Boolean) {
        transportPlay.kind = if (playing) PhoneGlyph.Kind.PAUSE else PhoneGlyph.Kind.PLAY
    }

    private var series: Series? = null

    /** 上一次 `bind` 的集号：用来判断「换集」，换集要清掉上一集的暂停图标。 */
    private var boundEpisodeLabel: String = ""
    private var playbackLocked = false
    private lateinit var watchRow: LinearLayout
    private lateinit var lockBox: FrameLayout
    private lateinit var lockGlyph: PhoneGlyph
    internal var chromeVisible = true
    private var userDragging = false
    internal var centerHideAt = 0L

    // ------------------------------------------------------------------ 回调

    /** 单击：信息流 = 播放 / 暂停；正式播放器 = 显隐信息。 */
    var onTap: (() -> Unit)? = null

    /** 双击：正式播放器播放 / 暂停。 */
    var onDoubleTap: (() -> Unit)? = null

    /** 长按：竖屏按左 / 中 / 右分区，横屏任意区域。 */
    var onLongPress: ((PhoneTouch.Zone) -> Unit)? = null

    /** 长按抬手。 */
    var onLongPressEnd: (() -> Unit)? = null

    /** 手势横滑：开始 / 位移（占屏宽比例，可正可负）/ 松手。 */
    var onDragStart: (() -> Unit)? = null
    var onDragDelta: ((Float) -> Unit)? = null
    var onDragEnd: (() -> Unit)? = null

    /**
     * 上下滑换集：开始 / 位移（占屏高比例，负 = 向上）/ 松手。
     *
     * 松手的参数是 [PhoneTouch.DIRECTION_NEXT]（下一集）、[PhoneTouch.DIRECTION_PREV]（上一集）
     * 或 [PhoneTouch.DIRECTION_NONE]（位移不够，当作没发生）。
     */
    var onVerticalStart: (() -> Unit)? = null
    var onVerticalDelta: ((Float) -> Unit)? = null
    var onVerticalEnd: ((direction: Int, velocityY: Float) -> Unit)? = null

    /** 进度条开始拖 / 拖动中 / 松手。fraction 是 0..1。 */
    var onSeekStart: (() -> Unit)? = null
    var onSeek: ((Float) -> Unit)? = null
    var onSeekEnd: ((Float) -> Unit)? = null

    /** 「观看完整短剧」/「选集 全N集」按钮。 */
    var onWatch: (() -> Unit)? = null

    /** 锁定 / 解锁播放控制。 */
    var onLock: (() -> Unit)? = null

    /** 点标题（进详情）。 */
    var onTitle: (() -> Unit)? = null

    /** 点全屏（只有信息流有）。 */
    var onFullscreen: (() -> Unit)? = null

    /** 控制条：上一集 / 下一集（只有正式播放页接）。 */
    var onPrevEpisode: (() -> Unit)? = null
    var onNextEpisode: (() -> Unit)? = null

    /** 控制条：快退 / 快进（按固定步长，见宿主实现）。 */
    var onRewind: (() -> Unit)? = null
    var onForward: (() -> Unit)? = null

    /**
     * 控制条：播放 / 暂停。
     *
     * **不能复用 [onTap]**：正式播放页的单击语义是「显隐信息」，双击才是播放 / 暂停
     * （见 `PhonePlayerPageFactory.wirePage`）。控制条上这颗按钮如果走 `onTap`，
     * 点下去只是把信息栏收起来，看起来就是「按钮不好使」。
     */
    var onPlayPause: (() -> Unit)? = null

    // ------------------------------------------------------------------ 构建

    init {
        // 借下层 Surface 时整页透明：只画控制层，画面由推荐页那一层透上来。
        setBackgroundColor(
            if (underlay || transparentForPaging) Color.TRANSPARENT else Color.BLACK,
        )
        playerView.setAspectRatioListener { _, _, _ -> syncDanmakuLetterbox() }
        danmakuView.onRenderStateChangedListener = { syncDanmakuLetterbox() }
        addView(playerView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        addView(handoffLayer, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        if (com.hgtv.star.shared.BuildConfig.DEBUG) {
            android.util.Log.i(
                "HGTV-PHONE",
                "video layer texture=$textureVideo noDanmaku=$noDanmaku " +
                    "surface=${playerView.videoSurfaceView?.javaClass?.simpleName}",
            )
        }
        // 弹幕 Surface 在视频 TextureView 之上，但只提交透明底和弹幕像素；
        // 黑边与底部遮罩仍由窗口内的普通 View 负责，避免盖住控制层。
        if (!noDanmaku) {
            addView(danmakuView, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }

        // 限高到屏高的一半：整屏铺开时哪怕渐变再陡，画面中间也会被压暗一层。
        // 真实高度在 onSizeChanged 里按本页高度算（信息流每一页的高度不一样）。
        // 最底部必须完全不透明：弹幕 Surface 不画底部黑边时，由这里兜住，
        // 防止视频或下层页面从控制层背后透出来。
        bottomShade = View(context).apply { background = bottomScrim(255) }
        addView(bottomShade, LayoutParams(LayoutParams.MATCH_PARENT, 0).apply {
            gravity = Gravity.BOTTOM
        })
        // 正式播放页的纵滑换集要整页稳定接管：PlaybackView / 弹幕层都是全屏子 View，
        // 手势如果只挂在根页面上，触摸会先被子 View 吃掉，状态机经常收不到 DOWN。
        // 这一层压在画面与弹幕之上、信息栏与按钮之下：视频区域始终能收到手势，
        // 底部按钮和进度条仍然优先响应。
        val touch = PhoneTouch(
            host = this,
            // 竖屏版面永远是竖屏：横滑与双击在这里都不成立。
            isLandscape = { false },
            onTap = { onTap?.invoke() },
            onDoubleTap = { onDoubleTap?.invoke() },
            onLongPress = { zone -> onLongPress?.invoke(zone) },
            onLongPressEnd = { onLongPressEnd?.invoke() },
            dragEnabled = dragSeek,
            onDragStart = { onDragStart?.invoke() },
            onDrag = { delta -> onDragDelta?.invoke(delta) },
            onDragEnd = { onDragEnd?.invoke() },
            verticalEnabled = verticalSwipe,
            onVerticalStart = { onVerticalStart?.invoke() },
            onVertical = { delta -> onVerticalDelta?.invoke(delta) },
            onVerticalEnd = { direction, velocity -> onVerticalEnd?.invoke(direction, velocity) },
            doubleTapEnabled = doubleTapPlayback,
        )
        if (verticalSwipe) {
            addView(View(context).apply {
                setOnTouchListener(touch)
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        } else {
            // 信息流的竖向翻页交给外层列表；这里保持原来的根页面手势。
            setOnTouchListener(touch)
        }

        buildInfo()
        buildCenter()
    }

    /**
     * 播放控制条：上一集 / 快退 / 播放暂停 / 快进 / 下一集。
     *
     * 五颗按钮**等分整行宽度**（`weight=1`），图标 12dp、行高 26dp：
     * 早先是左对齐 + 固定 34dp 热区，既占高度、右侧还空出一大片。
     * 播放 / 暂停用共享的 [transportPlay]，宿主通过 [setTransportPlaying] 更新状态。
     */
    private fun buildTransport(): LinearLayout {
        val row = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        fun addButton(kind: PhoneGlyph.Kind, action: () -> Unit) {
            val glyph = PhoneGlyph(context, kind).apply { tint = Color.WHITE }
            val box = FrameLayout(context).apply {
                addView(
                    glyph,
                    FrameLayout.LayoutParams(
                        context.dp(AppConfig.Ui.Phone.Player.WATCH_DOT_DP),
                        context.dp(AppConfig.Ui.Phone.Player.WATCH_DOT_DP),
                        Gravity.CENTER,
                    ),
                )
                setOnClickListener { if (!playbackLocked) action() }
            }
            row.addView(box, LinearLayout.LayoutParams(
                0, LayoutParams.MATCH_PARENT, 1f
            ))
        }
        addButton(PhoneGlyph.Kind.PREV_EPISODE) { onPrevEpisode?.invoke() }
        addButton(PhoneGlyph.Kind.REWIND) { onRewind?.invoke() }
        val playBox = FrameLayout(context).apply {
            addView(
                transportPlay,
                FrameLayout.LayoutParams(
                    context.dp(AppConfig.Ui.Phone.Player.WATCH_LOCK_DP),
                    context.dp(AppConfig.Ui.Phone.Player.WATCH_LOCK_DP),
                    Gravity.CENTER,
                ),
            )
            setOnClickListener { if (!playbackLocked) onPlayPause?.invoke() }
        }
        row.addView(playBox, LinearLayout.LayoutParams(
            0, LayoutParams.MATCH_PARENT, 1f
        ))
        addButton(PhoneGlyph.Kind.FORWARD) { onForward?.invoke() }
        addButton(PhoneGlyph.Kind.NEXT_EPISODE) { onNextEpisode?.invoke() }
        return row
    }

    private fun buildInfo() {
        val column = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            // 竖屏底部信息通栏：推荐页与正式播放页都不留左右边距。
            setPadding(0, 0, 0, 0)
        }

        // 标题行由 bind() 按当前卡片重铺：系统标签在前，标题在后。
        column.addView(titleRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        // 标签
        column.addView(tagRow, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = context.dp(PhoneDimen.GAP_SM) })

        // 第x集 | 简介
        val episodeRow = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(context.dp(INFO_EDGE_DP), 0, 0, 0)
        }
        episodeRow.addView(episodeIndex)
        episodeRow.addView(TextView(context).apply {
            text = "｜"
            setTextColor(0x80FFFFFF.toInt())
            phoneSize(AppConfig.Ui.Phone.TEXT_BODY_SM_DP)
        })
        episodeRow.addView(episodeDesc, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        // 正式播放页把「第x集」并到标题行、这一行整行去掉（用户要求）；
        // 信息流仍然保留「第x集 ｜ 简介」，那里没有集的概念要挪。
        if (!episodeTransport) {
            column.addView(episodeRow, LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = context.dp(PhoneDimen.GAP_SM) })
        }

        // 观看完整短剧 / 选集：不再单独铺半透明底板，作为信息区最后一行直接排版。
        actionBar = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            background = null
        }
        val watch = LinearLayout(context).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            // 播放三角在图标画布内有左侧留白：容器用 2dp，三角的可见左缘才落在标题的 6dp 边线上。
            setPadding(context.dp(ACTION_GLYPH_EDGE_DP), 0, context.dp(AppConfig.Ui.Phone.PAD_14_DP), 0)
            setOnClickListener { if (!playbackLocked) onWatch?.invoke() }
        }
        watchRow = watch
        watchGlyph.tint = PhoneStyle.accent
        watch.addView(
            watchGlyph,
            LinearLayout.LayoutParams(
                context.dp(AppConfig.Ui.Phone.Player.WATCH_ICON_DP),
                context.dp(AppConfig.Ui.Phone.Player.WATCH_ICON_DP),
            ),
        )
        watch.addView(watchLabel, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ).apply { leftMargin = context.dp(PhoneDimen.GAP_SM) })
        actionBar.addView(watch, LinearLayout.LayoutParams(
            0, LayoutParams.MATCH_PARENT, 1f
        ))
        if (showLockButton) {
            val (box, glyph) = PhonePlayerViewSupport.lockButton(
                context,
                AppConfig.Ui.Phone.Player.ACTION_ICON_DP.toFloat(),
            ) {
                onLock?.invoke()
            }
            lockBox = box
            lockGlyph = glyph
            actionBar.addView(lockBox, LinearLayout.LayoutParams(
                context.dp(AppConfig.Ui.Phone.Player.ACTION_ICON_DP),
                context.dp(AppConfig.Ui.Phone.Player.ACTION_ICON_DP),
            ).apply {
                rightMargin = context.dp(PhoneDimen.GAP_SM)
            })
        }

        // 进度条
        seekBar = SeekBar(context).apply {
            max = 1000
            // 进度条必须**自己吃掉横向拖动**：信息流与推荐页外面套着横向翻页的 RecyclerView
            // （PagerSnapHelper），不拦住的话手指一拖就被父容器当成翻页，进度条看着「推不动」。
            setOnTouchListener { v, e ->
                when (e.actionMasked) {
                    android.view.MotionEvent.ACTION_DOWN ->
                        v.parent?.requestDisallowInterceptTouchEvent(true)
                    android.view.MotionEvent.ACTION_UP,
                    android.view.MotionEvent.ACTION_CANCEL ->
                        v.parent?.requestDisallowInterceptTouchEvent(false)
                }
                false
            }
            if (Build.VERSION.SDK_INT >= 21) runCatching {
                progressTintList = android.content.res.ColorStateList.valueOf(PhoneStyle.accent)
                secondaryProgressTintList = android.content.res.ColorStateList.valueOf(
                    0x66FFFFFF
                )
                thumbTintList = android.content.res.ColorStateList.valueOf(PhoneStyle.accent)
                progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0x4DFFFFFF)
            }
            setPadding(0, 0, 0, 0)
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar, value: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    onSeek?.invoke(value / 1000f)
                }

                override fun onStartTrackingTouch(sb: SeekBar) {
                    userDragging = true
                    onSeekStart?.invoke()
                }

                override fun onStopTrackingTouch(sb: SeekBar) {
                    userDragging = false
                    onSeekEnd?.invoke(sb.progress / 1000f)
                }
            })
        }
        column.addView(seekBar, LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, context.dp(AppConfig.Ui.Phone.Player.PROGRESS_ROW_HEIGHT_DP)
        ).apply { topMargin = context.dp(AppConfig.Ui.Phone.PAD_2_DP) })
        // 播放控制条：紧跟在进度条下面（用户要求）。只有正式播放页有。
        // 行高 18dp：图标 10~12dp，它只是辅助操作条，不该和「观看完整短剧」一样高。
        if (episodeTransport) {
            column.addView(buildTransport(), LinearLayout.LayoutParams(
                LayoutParams.MATCH_PARENT, context.dp(AppConfig.Ui.Phone.Player.PROGRESS_ROW_HEIGHT_DP)
            ))
        }
        column.addView(actionBar, LinearLayout.LayoutParams(
            LayoutParams.MATCH_PARENT, context.dp(ACTION_BAR_DP)
        ))

        infoColumn = column
        // 操作行已经是信息块的一部分，只让开底部导航或系统安全区。
        addView(column, LayoutParams(
            LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT
        ).apply {
            gravity = Gravity.BOTTOM
            bottomMargin = bottomInset()
        })

        // 全屏按钮：**浮在画面下边缘那条黑边里**，不是塞进底部按钮行。
        // 横屏片源按 FIT 显示时画面只占中间一条、上下都是黑的，按钮跟着画面走才不会
        // 「离视频很远」。位置由 [updateVideoFrame] 按实测画面高度算。
        if (fullscreenEntry) {
            fullscreenBox = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                // 再收一档：图标 11 → 10dp、字 10 → 9 号、内边距 6/2 → 5/1、圆角 10 → 8。
                // 它是浮在画面下边缘的辅助入口，越小越好，别抢画面。
                setPadding(
                    context.dp(AppConfig.Ui.Phone.PAD_5_DP),
                    context.dp(AppConfig.Ui.Phone.PAD_1_DP),
                    context.dp(AppConfig.Ui.Phone.PAD_5_DP),
                    context.dp(AppConfig.Ui.Phone.PAD_1_DP),
                )
                background = roundedBackground(
                    0x33FFFFFF,
                    context.dp(AppConfig.Ui.Phone.RADIUS_SM_DP).toFloat(),
                )
                addView(
                    fullscreenGlyph,
                    LinearLayout.LayoutParams(
                        context.dp(AppConfig.Ui.Phone.Player.WATCH_DOT_DP),
                        context.dp(AppConfig.Ui.Phone.Player.WATCH_DOT_DP),
                    ),
                )
                addView(TextView(context).apply {
                    text = UiText.get(com.hgtv.star.shared.R.string.ui_0031)
                    setTextColor(Color.WHITE)
                    phoneSize(AppConfig.Ui.Phone.TEXT_TINY_DP)
                    setPadding(context.dp(AppConfig.Ui.Phone.PAD_3_DP), 0, 0, 0)
                })
                setOnClickListener { if (!playbackLocked) onFullscreen?.invoke() }
                visibility = GONE
            }
            addView(fullscreenBox, LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
                topMargin = context.dp(AppConfig.Ui.Phone.Player.FULLSCREEN_PILL_TOP_DP)
            })
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // 底部遮罩只盖下面一半：再高就会把画面中间也压暗（用户读到的「有一层遮罩」）。
        val params = bottomShade.layoutParams
        val target = (h * .5f).toInt()
        if (params.height != target) {
            params.height = target
            bottomShade.layoutParams = params
        }
        // 尺寸变了：缩放是按屏宽高算的，必须按新尺寸重排一次。
        applyVideoScale()
        applyBottomSystemInset(context.navigationBarPx())
        syncDanmakuLetterbox()
        // 转屏 / 换版面之后画面尺寸变了，按钮要重新贴到画面下边缘。
        if (videoWidth > 0 && videoHeight > 0) placeFullscreenButton()
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        super.onLayout(changed, left, top, right, bottom)
        syncDanmakuLetterbox()
    }

    /**
     * 视频真实尺寸到手之后，把全屏按钮摆到**画面下边缘之下 10dp**。
     *
     * 只在横屏片源上出现：竖屏片源在竖屏里已经铺满整屏，没有「黑边全屏」这回事。
     */
    fun updateVideoFrame(width: Int, height: Int) {
        if (width <= 0 || height <= 0) return
        videoWidth = width
        videoHeight = height
        syncDanmakuLetterbox()
        placeFullscreenButton()
    }

    internal fun syncDanmakuLetterbox() {
        val picture = videoPictureBounds(
            hostWidth = width,
            hostHeight = height,
            videoWidth = videoWidth,
            videoHeight = videoHeight,
            fitMode = playerView.resizeMode == AspectRatioFrameLayout.RESIZE_MODE_FIT,
            videoScale = videoScale,
            videoBoundsProvider = { playerView.visibleVideoBoundsIn(danmakuView) },
        )
        danmakuView.letterboxRect = picture
    }

    private fun placeFullscreenButton() {
        if (!fullscreenEntry || !::fullscreenBox.isInitialized) return
        if (videoWidth <= 0 || videoHeight <= 0) return
        if (this.width <= 0 || this.height <= 0) return
        // 用**实际画面比例**判断，而不是卡片上的 `vertical` 标记：
        // 接口的卡片与详情偶尔对同一部剧给出不同的 `vertical`（实测有），
        // 按标记判断会出现「推荐页有全屏按钮、进了播放页却没有」。
        // 横版视频在竖屏里有黑边，需要全屏；竖版视频在**横屏版面**里也有左右黑边，
        // 同样需要入口（推荐页横屏时点它进正式播放页）。
        val wideVideo = videoWidth > videoHeight
        val landscapePage = isLandscapePage()
        // 横屏只给竖版片源补入口，竖屏只给横版片源补入口。
        wantsFullscreen = if (landscapePage) !wideVideo else wideVideo
        fullscreenBox.visibility = if (wantsFullscreen && chromeVisible) VISIBLE else GONE
        val ratio = videoWidth.toFloat() / videoHeight
        // FIT 后实际画面高度：横版视频受屏宽限制，竖版视频在横屏版面里受屏高限制。
        val viewRatio = width.toFloat() / height
        val pictureHeight = if (ratio >= viewRatio) width / ratio else height.toFloat()
        val pictureBottom = (this.height + pictureHeight) / 2f
        val lp = fullscreenBox.layoutParams as LayoutParams
        lp.gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL

        val gap = context.dp(AppConfig.Ui.Phone.PAD_14_DP)
        // 按钮实际高度还没量出来时按一行小字估：字体档位调大后它也会跟着变高。
        val buttonHeight = fullscreenBox.measuredHeight.takeIf { it > 0 } ?: context.dp(AppConfig.Ui.Phone.PAD_14_DP)
        // 下方信息块（标题 / 标签 / 简介 / 进度条）的最上沿。字号调大时它会往上顶，
        // 顶到按钮所在的这条黑边上就会把按钮盖住。
        val infoTop = if (::infoColumn.isInitialized && infoColumn.measuredHeight > 0) {
            (height - bottomInset() - infoColumn.measuredHeight).toFloat()
        } else height.toFloat()

        val below = pictureBottom + gap
        // 竖版画面在横屏里会占满整屏高度，`pictureBottom` 已经落到信息层后面。
        // 此时只翻到画面内还不够，必须继续限制在信息块上沿，否则按钮仍会被底栏盖住。
        //
        // 上沿余量单独用一个更小的值：早先两边共用 `gap`，按钮被 `maxTop` 顶得
        // 比画面下边缘还高，看起来像「浮在画面中间」。
        val maxTop = infoTop - buttonHeight - context.dp(PhoneDimen.GAP_SM)
        val want = below.coerceAtMost(maxTop).toInt().coerceAtLeast(0)
        if (lp.topMargin != want) {
            lp.topMargin = want
            fullscreenBox.layoutParams = lp
        }
        // 首次布局时信息块可能还没量出高度（`measuredHeight` 为 0），上面会按「不会被遮挡」算。
        // 等这一帧排完再对一次；量到高度之后就不会再进来（不会无限 post）。
        if (::infoColumn.isInitialized && infoColumn.measuredHeight <= 0) {
            fullscreenBox.post { if (isAttachedToWindow) placeFullscreenButton() }
        }
    }

    private fun buildCenter() {
        centerBox = FrameLayout(context).apply {
            // 只留图标本身（用户要求：不要外面那圈全圆底板）。20 → 18dp。
            addView(centerGlyph, FrameLayout.LayoutParams(
                context.dp(AppConfig.Ui.Phone.Player.CENTER_PLAY_ICON_DP),
                context.dp(AppConfig.Ui.Phone.Player.CENTER_PLAY_ICON_DP),
                Gravity.CENTER,
            ))
            visibility = GONE
        }
        addView(centerBox, LayoutParams(
            context.dp(AppConfig.Ui.Phone.Player.CENTER_PLAY_BOX_DP),
            context.dp(AppConfig.Ui.Phone.Player.CENTER_PLAY_BOX_DP),
        ).apply {
            gravity = Gravity.CENTER
        })
    }

    /**
     * 底部让开多少：信息流让开 tab 栏与系统安全区的总高度，正式播放页 **一点都不让**。
     *
     * 播放页是全屏沉浸（`enterImmersive` 把状态栏与导航条一起藏了），
     * 再按 `navigation_bar_height` 留白就会在条子下面空出一条 48dp 的黑带——
     * 用户读到的就是「信息悬在半空、底下空一格」。让开量归零之后条子贴住屏幕底边。
     */
    private fun bottomInset(): Int =
        if (withTabBar) context.tabBarInset() else 0

    /**
     * WindowInsets 往往晚于第一屏页面创建到达。
     *
     * 创建时写进 LayoutParams 的 bottomMargin 不会跟着 [requestLayout] 自己变化，
     * 必须在 inset 回调里显式重写；否则偶发停在 0，操作条会落到应用导航栏下面。
     */
    internal fun applyBottomSystemInset(bottomInsetPx: Int) {
        if (!::infoColumn.isInitialized) return
        val landscape = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val target = if (withTabBar) {
            context.phoneTabBarHeightPx() +
                if (landscape) 0 else bottomInsetPx.coerceAtLeast(0)
        } else {
            0
        }
        val lp = infoColumn.layoutParams as? LayoutParams ?: return
        if (lp.bottomMargin == target) return
        lp.bottomMargin = target
        infoColumn.layoutParams = lp
        placeFullscreenButton()
    }

    private fun isLandscapePage(): Boolean =
        if (width > 0 && height > 0) {
            width > height
        } else {
            resources.configuration.orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE
        }

    // ------------------------------------------------------------------ 绑定

    fun bind(series: Series, episodeLabel: String, watchText: String? = null) {
        // 同一部剧重新 bind（从播放页退回来、换集）时**不要**清掉已知画面尺寸：
        // 清了之后「全屏」按钮会先消失、等下一次 `onVideoSizeChanged` 才回来，
        // 用户看到的是按钮闪一下。换剧才重置。
        val sameSeries = this.series?.id == series.id
        // 换集也算「换了内容」：暂停图标是「这一集暂停了」的提示，
        // 换到下一集还留着，用户读作「新一集是暂停的」。
        val episodeChanged = episodeLabel != boundEpisodeLabel
        boundEpisodeLabel = episodeLabel
        this.series = series
        // bind 只给一个安全的初值：完整画面。真正的档位由宿主按**实际视频尺寸**随后覆盖；
        // 卡片上的 `vertical` 偶有标错，不能在这里先按它把横屏片放大。
        playerView.resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
        syncDanmakuLetterbox()
        // 尺寸回调前先用卡片方向给一个与当前版面一致的初值；尺寸到手后仍以实际画面为准。
        wantsFullscreen = if (isLandscapePage()) series.vertical else !series.vertical
        if (!sameSeries) {
            videoWidth = 0
            videoHeight = 0
        }
        // 换剧**或换集**都清掉上一屏留下的暂停图标：ViewHolder 会被复用，
        // `centerBox` 的状态跟着同一个 View 走。不清的话，用户在上一集按过暂停，
        // 滑到下一集（同一页 ViewHolder）会先看到一枚播放键，读起来就是
        // 「切过来是暂停的」。
        if (!sameSeries || episodeChanged) hideCenterIcon()
        if (fullscreenEntry && ::fullscreenBox.isInitialized) {
            if (sameSeries && videoWidth > 0 && videoHeight > 0) {
                placeFullscreenButton()
            } else {
                fullscreenBox.visibility = GONE
            }
        }

        title.text = series.title
        titleRow.removeAllViews()
        val label=series.label.trim()
        // 系统标签放在标题前，和 TV 推荐浮层保持同一条信息顺序。
        if(label.isNotEmpty()) {
            titleRow.addView(infoChip(label,series.labelBg), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply {
                leftMargin = context.dp(INFO_EDGE_DP)
                rightMargin = context.dp(PhoneDimen.GAP_SM)
            })
        }
        titleRow.addView(title, LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        ))
        // 正式播放页：集号并到标题后面（第三行整行已去掉）。
        if (episodeTransport && episodeLabel.isNotBlank()) {
            episodeTag.text = episodeLabel
            titleRow.addView(episodeTag, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }

        tagRow.removeAllViews()
        val tags = ArrayList<String>(5)
        if (series.seasonIndex > 0) tags += "第${series.seasonIndex}季"
        series.tags.split(',', '·', '、', '|').map { it.trim() }
            .filter { it.isNotEmpty() && !it.contains("集") }
            .take(4).forEach { tags += it }
        tags.forEach { tag ->
            tagRow.addView(infoChip(tag,""), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = context.dp(AppConfig.Ui.Phone.PAD_5_DP) })
        }
        val heat=HeatLabel.badge(null,series.heat)
        if(heat.isNotEmpty()) {
            tagRow.addView(infoChip(heat,""), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = context.dp(AppConfig.Ui.Phone.PAD_5_DP) })
        }
        val ranking=series.recommendRanking.trim()
        if(ranking.isNotEmpty()) {
            tagRow.addView(infoChip(ranking,series.recommendRankingBg), LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { rightMargin = context.dp(AppConfig.Ui.Phone.PAD_5_DP) })
        }
        tagRow.visibility = if (tags.isEmpty() && heat.isEmpty() && ranking.isEmpty()) GONE else VISIBLE

        episodeIndex.text = episodeLabel.ifBlank { UiText.get(com.hgtv.star.shared.R.string.ui_0203) }
        episodeDesc.text = series.description.replace('\n', ' ').trim()
        episodeDesc.visibility = if (episodeDesc.text.isBlank()) GONE else VISIBLE

        watchLabel.text = watchText ?: if (series.episodeCount > 0) {
            "观看完整短剧 · 全${series.episodeCount}集"
        } else {
            "观看完整短剧"
        }
    }

    internal fun setPlaybackLocked(locked: Boolean) {
        playbackLocked = locked
        if (::watchRow.isInitialized) {
            watchRow.isEnabled = !locked
            watchRow.alpha = if (locked) .45f else 1f
        }
        if (::seekBar.isInitialized) {
            seekBar.isEnabled = !locked
            seekBar.alpha = if (locked) .55f else 1f
        }
        if (::lockBox.isInitialized) {
            PhonePlayerViewSupport.styleLockButton(lockBox, lockGlyph, locked)
        }
    }

    /** 推荐信息里的系统标签 / 排行榜标签。 */
    private fun infoChip(value: String, bg: String): TextView {
        val chip=TextView(context).apply {
            text=value
            setTextColor(Color.WHITE)
            phoneSize(AppConfig.Ui.Phone.TEXT_CAPTION_DP)
            maxLines=1
            ellipsize=android.text.TextUtils.TruncateAt.END
            gravity=Gravity.CENTER
            setPadding(
                context.dp(PhoneDimen.GAP_SM),
                context.dp(AppConfig.Ui.Phone.PAD_2_DP),
                context.dp(PhoneDimen.GAP_SM),
                context.dp(AppConfig.Ui.Phone.PAD_2_DP),
            )
            includeFontPadding=false
        }
        val colors=LabelStyle.colors(value,bg).take(2)
        val chipRadius = context.dp(AppConfig.Ui.Phone.RADIUS_XS_DP).toFloat()
        chip.background=when(colors.size) {
            0 -> roundedBackground(0x33FFFFFF, chipRadius)
            1 -> GradientDrawable().apply {
                setColor(colors[0])
                cornerRadius = chipRadius
            }
            else -> GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                colors.toIntArray(),
            ).apply {
                cornerRadius = chipRadius
            }
        }
        return chip
    }

    fun currentSeries(): Series? = series

    /** 当前画面缩放比例（1f = 铺满）。布局尺寸变化时按它重新算一次。 */
    private var videoScale = 1f

    /**
     * 画面缩放（设置 → 播放偏好，1–100%）。
     *
     * **改的是 `PlaybackView` 的布局宽高，不是 `scaleX/scaleY`**。
     *
     * 为什么不能用 View 缩放：`PlaybackView` 里面是 `SurfaceView`，它单独占一块
     * Surface 图层。`scaleX/scaleY` 只改变 View 的绘制矩阵，Surface 图层不跟着变：
     * 缩小之后原来那一块大画面仍留在屏幕上，缩小的新画面只是叠在上面——用户读到的
     * 就是「原来的画面残留，把缩放后的画面挡住了」。
     *
     * 改布局宽高时 Surface 会按新尺寸重新分配缓冲区，旧内容没有地方可留；
     * 缩小后四周露出的是本页底板（整屏黑），与电视端的缩放效果一致。
     */
    fun setVideoScale(ratio: Float) {
        videoScale = ratio.coerceIn(.1f, 1f)
        applyVideoScale()
    }

    private fun applyVideoScale() {
        // 先把 View 变换清零：早期版本用 scaleX/scaleY 做过缩放，残留的矩阵会让
        // 新布局再被缩一次（小上加小，四周留白反而更大）。
        playerView.scaleX = 1f
        playerView.scaleY = 1f
        val lp = playerView.layoutParams as? LayoutParams ?: return
        if (videoScale >= .999f) {
            lp.width = LayoutParams.MATCH_PARENT
            lp.height = LayoutParams.MATCH_PARENT
        } else {
            val w = width.takeIf { it > 0 } ?: context.resources.displayMetrics.widthPixels
            val h = height.takeIf { it > 0 } ?: context.resources.displayMetrics.heightPixels
            lp.width = (w * videoScale).toInt().coerceAtLeast(1)
            lp.height = (h * videoScale).toInt().coerceAtLeast(1)
        }
        lp.gravity = Gravity.CENTER
        playerView.layoutParams = lp
        playerView.requestLayout()
        syncDanmakuLetterbox()
    }

    /** 播放进度（0..1）。用户正在拖进度条时不覆盖他的手。 */
    fun setProgress(fraction: Float) {
        if (userDragging) return
        val value = (fraction.coerceIn(0f, 1f) * 1000).toInt()
        if (seekBar.progress != value) seekBar.progress = value
    }

    /** 缓存进度（0..1）：与播放进度分开更新，拖动时仍显示后台已经缓存到哪。 */
    fun setBufferedProgress(fraction: Float) {
        val value=(fraction.coerceIn(0f,1f)*1000).toInt()
        if(seekBar.secondaryProgress!=value) seekBar.secondaryProgress=value
    }

}
