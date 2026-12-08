// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import android.app.Activity
import com.hgtv.star.shared.content.uiContent
import android.view.*
import android.widget.*
import com.hgtv.star.core.*
import com.hgtv.star.tv.TvStyle

// 本文件是从 TvMainActivity.kt 拆出来的「全站常量与静态表（标签下标、栅格列数、面板行号、阈值……）」这一块。
// 这些成员仍然属于 TvMainActivity，只是以扩展成员（TvMainActivity.xxx）的形式放在这里，
// 逻辑与拆之前逐行一致；改这里等于改 Activity 本体。

/** 远端长列表的追加焦点标记；自动续页后用于加载失败与焦点兜底。 */
const val LOAD_MORE="load:more"
/**
 * 顶部四个页面入口的标签下标。
 *
 * 圆形入口的顺序是 **搜索 → 分类 → 榜单 → 设置 → 个人信息**（`nav` 的下标 0..4，
 * 而 [TvMainActivity.navEntry] 用 `nav[tab-1]` 取，所以这五个标签从 1 开始编号）。
 * 首页是 0：品牌「HGTV」是标识不是按钮，不占入口位。
 */
const val TAB_HOME=0
const val TAB_SEARCH=1
const val TAB_CATEGORY=2
const val TAB_RANK=3
const val TAB_SETTINGS=4
/**
 * 「个人信息」页：设置按钮右边的那一个入口。
 *
 * 顺序是 **搜索 → 分类 → 榜单 → 设置 → 个人信息**（`nav` 下标 0..4），
 * 它显示的是账号侧的数据（收藏 / 历史 / 点赞 / 预约），与本机记录是两套东西。
 */
const val TAB_PROFILE=5

/** 「我的 → 历史」的分页大小；首屏和每次继续加载都只取 20 条。 */
const val ACCOUNT_HISTORY_PAGE_SIZE=20
const val ACCOUNT_HISTORY_EMPTY_PAGE_LIMIT=3

/** 当前是否正在看「我的」页的账号历史，而不是本机历史集合页。 */
fun TvMainActivity.accountHistoryPaging()=
    tab==TAB_PROFILE && collection==null && accountTab=="history"

/**
 * 「本机文件导入账号参数」的请求码（[Activity.startActivityForResult]）。
 *
 * 用系统文件选择器（`ACTION_OPEN_DOCUMENT`）而不是自己做浏览界面：
 * 电视上的文件来源五花八门（U 盘 / 下载 / 文件管理应用），交给系统那一套最省事，
 * 也能让用户直接选中 `cookieStore.xml`。
 */
const val REQUEST_ACCOUNT_FILE=0x51

/**
 * 系统语音搜索（[android.speech.RecognizerIntent.ACTION_RECOGNIZE_SPEECH]）的请求码。
 *
 * 与文件选择、存储授权分开：语音结果回来时要**先重建搜索页、再消费结果**，
 * 不能和账号导入那条路径共用分支。
 */
const val REQUEST_VOICE=0x54
const val REQUEST_DEVICE_FORM=0x55

/** 语音识别结果与输入框共用同一条长度上限（见输入框的 `LengthFilter`）。 */
const val VOICE_QUERY_MAX=80

/**
 * 账号数据拉取失败后的自动重试（见 `TvMainActivity.loadAccount` 的失败分支）。
 *
 * 为什么需要：重装后第一次启动时，登录态刚从本机备份恢复回来，首屏那一批请求又都挤在一起，
 * 这一次账号拉取失败并不罕见。原先失败了就只能靠用户自己去点一次「我的」把数据逼出来；
 * 这里自动补两次，首页那两栏（历史 / 收藏）自己就填上了。
 */
const val ACCOUNT_RETRY_MS=com.hgtv.star.core.AppConfig.Ui.ACCOUNT_RETRY_MS
const val ACCOUNT_RETRIES=com.hgtv.star.core.AppConfig.Ui.ACCOUNT_RETRIES


/**
 * 「我的」页的四个栏目：收藏 / 历史 / 点赞 / 预约。
 *
 * 与首页那三栏（历史记录 / 我的收藏 / 稍后观看）**不是同一份数据**：这里是账号侧的，
 * 走 App 接口（见 `ContentRepository.accountData`），本机记录不受影响。
 */
private val accountTabLabels = mapOf(
    "history" to "历史",
    "favorites" to "收藏",
    "likes" to "点赞",
    "reserves" to "预约",
)
val ACCOUNT_TABS: List<Pair<String, String>> = runCatching {
    uiContent.accountTabs().mapNotNull { tab ->
        val key = when (tab.kind) {
            com.hgtv.star.content.api.AccountTabDescriptor.HISTORY -> "history"
            com.hgtv.star.content.api.AccountTabDescriptor.FAVORITES -> "favorites"
            com.hgtv.star.content.api.AccountTabDescriptor.LIKES -> "likes"
            com.hgtv.star.content.api.AccountTabDescriptor.RESERVES -> "reserves"
            else -> null
        }
        key?.let { it to tab.title.ifBlank { accountTabLabels[it].orEmpty() } }
    }
}.getOrDefault(emptyList()).ifEmpty {
    com.hgtv.star.core.AppConfig.Navigation.ACCOUNT_TAB_KEYS.mapNotNull { key ->
        accountTabLabels[key]?.let { key to it }
    }
}

/**
 * 页头随滚动收起时，「列表算回到最上边」的阈值（dp）。
 *
 * 小于等于它就是展开：留一点余量是因为 ScrollView 在内容刚好一屏、或刚布局完时
 * 会有几像素的偏移，严格按 0 判断会让页头在顶部来回抖。
 */
const val HEADER_SHOW_THRESHOLD=12

/**
 * 账号数据缓存的新鲜期。
 *
 * 这段时间内进「我的」页 / 收藏 / 历史**不再联网**，直接用上次那一份（见 [TvMainActivity.loadAccount]）。
 * 账号侧那五条数据（资料 / 收藏 / 历史 / 点赞 / 预约）确实不是每秒在变，但**也不能放到五分钟**：
 * 用户的常见动作是「在手机上看了几集，回来打开电视接着看」，五分钟的新鲜期会让电视上的历史
 * 一直停在进应用那一刻的那一份——他自己再去点「刷新」才动，读作「电视端不同步」。
 *
 * 一分钟是这两件事的折中：回一次前台 / 进一次「我的」最多补一次（五个请求），
 * 而「刚在别处看过」的那几十秒之内基本都能拿到。想立刻要最新的仍然可以按页头那枚「刷新」。
 */
const val ACCOUNT_FRESH_MS=com.hgtv.star.core.AppConfig.Ui.ACCOUNT_FRESH_MS

/**
 * 预取下一页的触发点：**已加载的内容只剩下这么多条**就开始取下一页。
 *
 * 一页固定 100 条，追加后通常还剩约 150 条，不会立刻再次触发；
 * 用户继续消费到只剩 50 条时才取下一页，留出足够一个请求往返的提前量。
 * 判据按条数，不再随每行 4~8 张的列数设置变化。
 */
const val PREFETCH_TRIGGER_ITEMS=CATALOG_PREFETCH_REMAINING

/**
 * 一次预取最多**连取几页**。
 *
 * 给「按住下键不放」那种走法留的余量：一页刚落地就又被走穿时，允许再补一页。
 * 追加后剩余条数回到 50 以上时会重置连取计数，不会把整份目录一次拉下来。
 */
const val PREFETCH_PAGES=CATALOG_PREFETCH_PAGES
/** 追加页失败后，用户继续下拉时允许自动重试的冷却时间。 */
const val LOAD_MORE_RETRY_COOLDOWN_MS=CATALOG_RETRY_COOLDOWN_MS
/**
 * 预取窗口的半径（行数）：在**物化窗口**的上下各这么多行之内提前取封面。
 *
 * 一屏约 17 行（1080p 六列、卡片 304 宽），取 12 行 ≈ 0.7 屏——加上可见的那一屏，
 * 前后各留出不到一屏的缓冲。这个量与「焦点走多快」无关，因此按住下键时
 * 下面那一屏的图已经在路上（见 [TvMainActivity.prefetchAroundWindow]）。
 *
 * 一页现在是 100 条（`ContentRepository.LOGICAL_PAGE_SIZE`，各条路统一），
 * 约 17 行；12 行的半径意味着「一页刚看完约 2/3 的时候，下一页的图已经在路上」——
 * 与 [PREFETCH_TRIGGER_ITEMS] 那条判据是同一个意图（提前量要够一个请求往返）。
 *
 * 不取更大：排在队尾的来不及在用户看到之前完成，取多了只是把真正要用的那几张挤到后面。
 */
const val PREFETCH_ROWS=com.hgtv.star.core.AppConfig.Ui.PREFETCH_ROWS

/** 需要登录态的功能在未导入凭据时的统一提示。 */
const val SIGN_IN_TOAST="需要先在「我的」页导入账号参数（sessionid）"

/** 「我的」页导航栏里那个圆形头像的直径（与工具条同一行，不能比圆形入口大）。 */
const val PROFILE_AVATAR=com.hgtv.star.core.AppConfig.Ui.PROFILE_AVATAR_DP

/** 卡片一行的默认张数（6）：首页剧架与所有卡片栅格共用的基线宽度。 */
const val GRID_COLUMNS_DEFAULT=com.hgtv.star.core.AppConfig.Ui.GRID_COLUMNS_DEFAULT

/**
 * 当前设置下一行放几张卡片：4 / 5 / 6 / 7 / 8。
 *
 * **全局生效**：首页剧架、榜单 / 分类 / 搜索 / 收藏 / 历史 / 我的 这些页面共用同一份设置，
 * 因此 `GRID_COLUMNS_DEFAULT` 只作为「6 列的基准宽度」，不能再当常数用。
 */
val TvMainActivity.gridColumns: Int
    get() = when {
        tab==TAB_SEARCH && collection==null && hongguoKeyboardMode() -> 3
        library.isLoaded -> library.homeColumns.coerceIn(4, 8)
        else -> GRID_COLUMNS_DEFAULT
    }

/**
 * 芯片行（分类页的二级分类、搜索页的提示词）的固定高度（dp）。
 *
 * 紧凑档按钮底板 40dp + 两条柔光带 12dp = 52dp，上下各留 8dp 给焦点放大后的描边。
 * 这两行**必须固定高度**：换一级分类时小类的数量会变（8 / 24 / 8），
 * 提示词更是随输入实时增减；高度跟着内容走的话下面的卡片行会跟着上下跳。
 */
const val CHIP_ROW_HEIGHT=68
/** 榜单横滑视口与右侧圆形入口之间至少保留一个完整圆钮的宽度。 */
const val RANK_NAV_ACTION_GAP=TvStyle.BUTTON_NORMAL+2*TvStyle.SOFT_BAND

/**
 * 分类页筛选行的高度（dp）。芯片用 [com.hgtv.star.tv.ButtonSize.CATEGORY_FILTER]
 * （30dp 底板 + 上下各 6dp 柔光带 = 42dp），行内不再额外留纵向间距。
 */
const val FILTER_ROW_HEIGHT=42

/**
 * 搜索框的提示文案与它的字号。
 *
 * 正文是 20sp 粗体，提示跟着那么大会被截断成半句（「输入剧名或关键词（遥控器选字 / 外接…」）；
 * 提示单独降到 [SEARCH_HINT_TEXT]，整句「怎么打字」的说明就都放得下了。
 */
const val SEARCH_HINT="输入剧名或关键词 · 可按「语音」说话或遥控器选字"
const val SEARCH_HINT_TEXT=12f

/**
 * 搜索页导航栏里输入框与两个按钮的档位。
 *
 * 导航栏那一行还挤着四个圆形入口，输入框与按钮按常规档（48dp 底板 / 16sp）摆会太占地方：
 * 输入框收到 [SEARCH_INPUT_HEIGHT]、按钮用紧凑档（40dp / 15sp），
 * 整行因此矮一档、也短一档，给标题与圆形入口让出宽度。
 * 输入框正文跟着按钮字号走（[SEARCH_INPUT_TEXT]），一行里的字读起来才是一个体系。
 */
const val SEARCH_INPUT_HEIGHT=TvStyle.BUTTON_COMPACT
const val SEARCH_INPUT_TEXT=17f

/**
 * 搜索页导航栏里输入框的宽度上下限（dp）。
 *
 * 这一行除了输入框与「搜索 / 手机输入」两枚按钮，还要摆七个圆形入口（含「推荐」），
 * 而各屏的可用宽度差别很大（1080p / 280dpi 上整行约 1083dp，4K 电视能到两千多）。
 * 因此输入框的宽度**按实测分配**：先让兄弟控件各自量出真实宽度，剩下的才是输入框的，
 * 并夹在这两个数之间——窄屏优先保住右边那排圆形入口（它们一寸都不能少），
 * 宽屏也不至于让输入框长成一条横幅。实现在 `MainActivitySearch.fitSearchRow`。
 */
const val SEARCH_INPUT_WIDTH=300
const val SEARCH_INPUT_MIN_WIDTH=150

/**
 * 「搜索 / 手机输入」两枚按钮之间的间距（dp）。
 *
 * 比 [TvStyle.GAP_TIGHT]（8dp）再紧一格：这两枚与输入框是一个动作组，
 * 彼此靠近才读得出「同一组」，省下来的几 dp 全给输入框。
 */
const val SEARCH_BUTTON_GAP=6

/** 搜索提示词一次取几条（接口上限 20，不传按 10）。 */
const val SUGGEST_COUNT=10

/** 输入停顿多久才去取提示词：每敲一个字都发请求会把接口打满，也会让这一行一直闪。 */
const val SUGGEST_DEBOUNCE=220L

/**
 * 首帧（还没量到视口高度时）至少物化几行。
 *
 * 只是「先铺几行再说」的起点：第一帧布局完成后 [TvMainActivity.syncGridWindow] 会按真实
 * 视口高度重算窗口，多出来的行进回收池。
 */
const val GRID_WINDOW_MIN_ROWS=4

/**
 * 窗口最多物化几行（硬上限）。
 *
 * 视口算出来的窗口本来就只有一屏多两行；这个上限是给「必须包含某一行」那条兜底规则用的：
 * 万一要落到的行离视口很远（恢复的焦点、跳转），**不能**把中间那几百行一次性物化出来，
 * 而是先把列表滚过去、再按新的视口算窗口（见 `TvMainActivity.focusGridIndex`）。
 */
const val GRID_WINDOW_MAX_ROWS=12

/** 远端长列表最多向下追加到第几页（与 [ContentRepository.home] 的 `require(page in 1..100)` 对齐）。 */
const val MAX_CATALOG_PAGE=CATALOG_MAX_PAGE

/**
 * 设置页「主题外观」一行放几个主题芯片。
 * 20 套配色排成 5 行（每行 4 个），比「一行一个主题」省下四分之三的高度，
 * 芯片宽度按屏宽等分，中文名在 720p 画布上也放得下。
 */
const val THEME_GRID_COLUMNS=4

/**
 * 设置页「按键设置」那一栏一行放几格。
 *
 * 六个键（上 / 下 / 左 / 右 / 菜单 / 确定）排成两列三行：每一格都要写出「键名 · 当前动作」，
 * 一行放四格（跟着主题网格走）只会把文案挤成省略号，而两列正好让「上 / 下」「左 / 右」
 * 「菜单 / 确定」各自成行——用户找某一个键时按它旁边的那个键去数就行。
 */
const val KEY_GRID_COLUMNS=2

/**
 * 顶部导航栏里可以单独隐藏的圆形入口（五枚，设置页每行四枚排开）。
 *
 * 「设置」不在这里：它是唯一能回到设置页的入口（关掉就再也打不开），**始终显示**。
 * key 同时用于落盘（见 `Library.hiddenNav`）与设置页那一行的 `tag`。
 * 设置页「功能显示」每行放 [NAV_GRID_COLUMNS] 枚（与主题网格同列宽）。
 */
val NAV_ENTRIES=listOf(
    // 「推荐」排第一：它和搜索按钮挨着，位置最靠左；关掉之后导航栏不再有这枚入口，
    // 打开应用也不再自动进推荐（联动见 `Library.setNavHidden` 与 `Library.launchRecommend`）。
    "recommend" to "推荐",
    "search" to "搜索",
    "category" to "分类",
    "rank" to "榜单",
    "profile" to "我的"
)
val NAV_KEYS=com.hgtv.star.shared.data.NAV_KEYS
/**
 * 首页十一栏（本机记录三栏 + 榜单八栏）：设置页里各有一枚「是否显示」的开关。
 *
 * 与导航栏那几枚（[NAV_ENTRIES]）不是一组：那些管的是**页面入口**，这些管的是
 * **首页上的栏目**。关掉之后首页不再铺那一栏（也就没有行末「查看全部」的入口），
 * 但记录本身一份不删——重新打开开关，内容原样回来；热播栏关掉也不影响榜单页。
 *
 * key 与名字都**取自** [com.hgtv.star.core.HomeLayout.columns]（顺序、文案只有一个来源），
 * 落盘见 `Library.hiddenHome`，设置页那一格的 `tag` 是 [SETTINGS_TAG_HOME_PREFIX] + key。
 */
val HOME_ENTRIES=com.hgtv.star.core.HomeLayout.columns.map { it.key to it.title }
// 白名单只有一个来源（core 的 [com.hgtv.star.core.HOME_KEYS]）：落盘解码与设置页开关
// 用的是同一份 key，改名时不会出现「界面认这一套、磁盘认另一套」。
val HOME_KEYS=com.hgtv.star.core.HOME_KEYS
/** 设置页「功能显示」一行放几枚开关（与 [THEME_GRID_COLUMNS] 同列宽，五枚即两行）。 */
const val NAV_GRID_COLUMNS=4
/**
 * 设置页的四个大项（顶部导航栏里的四枚芯片，顺序即显示顺序）。
 *
 * | 大项 | 内容 |
 * | --- | --- |
 * | 播放交互 | 播放偏好 / 播放显示 / 弹幕设置 / 按键设置 |
 * | 外观导航 | 布局启动 / 导航显隐 / 主题外观 |
 * | 内容推荐 | 推荐范围 / 内容来源 |
 * | 系统高级 | 数据维护 / 设备形态 / 高级性能 |
 *
 * 四块内容在进设置页时一次性建好，切换只改可见性（见 `TvMainActivity.switchSettingsTab`），
 * 因此这里只放显示名，不放任何取值。
 */
val SETTINGS_TABS=com.hgtv.star.core.AppConfig.Navigation.SETTINGS_PAGE_LABELS

/** 设置页某一大项的内容块（`tag = settings-page-<下标>`）：切大项按它取块、按它找回焦点。 */
const val SETTINGS_TAG_PAGE_PREFIX="settings-page-"

/**
 * 设置页那四枚大项芯片**留在导航栏那一行**所需的最小屏宽（dp）。
 *
 * 四枚芯片按内容宽收（每枚约 90dp）+ 页面标题 + 右边那排圆形入口（推荐 + 五个入口 ≈ 410dp），
 * 加起来要 1000dp 左右；1080p 电视（960dp 画布）塞不下，会把这排入口顶出屏幕，
 * 因此那一档退回导航栏下面单独一行。4K 画布（1920dp）与 1440p 都能留在同一行里。
 */
const val SETTINGS_CHIP_INLINE_MIN_WIDTH=1060

/** 设置页顶部大项芯片的 `tag`（`settings-tab-<下标>`）。 */
const val SETTINGS_TAG_TAB_PREFIX="settings-tab-"

/** 「推荐」那一枚入口的 key：它与「打开应用是否进入推荐」联动。 */
const val NAV_KEY_RECOMMEND=com.hgtv.star.shared.data.NAV_KEY_RECOMMEND
/** 设置页某一行重建后的落点前缀：`settings-nav-<key>`。 */
const val SETTINGS_TAG_NAV_PREFIX="settings-nav-"
/** 设置页「调试模式」那一行的 tag：整页重建后焦点按它落回去。 */
const val SETTINGS_TAG_DEBUG="settings-debug"
/** 设置页「打开应用进入推荐」那一行的 tag。 */
const val SETTINGS_TAG_LAUNCH_RECOMMEND="settings-launch-recommend"
/** 设置页「减少动画优化性能」那一行的 tag（只在非低配设备上出现）。 */
const val SETTINGS_TAG_REDUCE_ANIM="settings-reduce-anim"
/** 设置页「返回顶部」那一格的 tag（列表页浮层显隐四档）。 */
const val SETTINGS_TAG_BACK_TO_TOP="settings-back-to-top"
/** 设置页「本机记录显示」那一格的 tag 前缀：`settings-home-<key>`。 */
const val SETTINGS_TAG_HOME_PREFIX="settings-home-"

/** 设置页「播放显示」四格的 tag 前缀：`settings-play-<key>`。 */
const val SETTINGS_TAG_PLAY_PREFIX="settings-play-"

/** 设置页「推荐范围」三格的 tag 前缀：`settings-genre-<genre>`。 */
const val SETTINGS_TAG_GENRE_PREFIX="settings-genre-"

/**
 * 播放画面左上角那一条里的四项（设置页「播放显示」一行四格）。
 *
 * `key` 与 [com.hgtv.star.shared.data.Library] 上的四个偏好一一对应；
 * 顺序就是画面上的排列顺序：**剧名 → 剧集 → 网速 → 时间**。
 */
private val playInfoLabels = mapOf(
    "title" to "剧名",
    "episode" to "剧集",
    "speed" to "网速",
    "clock" to "时间",
)
val PLAY_INFO_ENTRIES=com.hgtv.star.core.AppConfig.Navigation.PLAY_INFO_KEYS.mapNotNull { key ->
    playInfoLabels[key]?.let { key to it }
}

/**
 * 播放设置面板的行号。
 *
 * 面板里好几处「改完就地重画这一行、再把焦点按回同一格」的调用都按行号寻址，
 * 中间插一行就会全部错位（改了清晰度结果选中态落在倍速上）。写死数字的代价已经出现过一次，
 * 因此行号收敛成常量，以后插行只改这里。
 *
 * 注意「弹幕速度 / 弹幕大小 / 弹幕透明度」三行在**隐藏弹幕**时不存在（整行不添加），
 * 所以「定时」的行号不是固定的：用 [sleepRow] 现算，不要再写死 7。
 */
/**
 * 面板**第一行**：并排的五件动作（相关剧集 / 作者作品 / 加入收藏 / 查看简介 / 调试模式）。
 *
 * 它恒定在第一行：面板高度固定、超出的行靠滚动，挂在末尾时用户要一路按下键滚到底
 * 才看得见这一排，等于没做。它不随弹幕外观那三行增减，因此是唯一可以写死的行号。
 */
const val MENU_ROW_ACTIONS=0
const val MENU_ROW_QUALITY=1
const val MENU_ROW_SPEED=2
const val MENU_ROW_FRAME=3
const val MENU_ROW_DECODER=4
const val MENU_ROW_DANMAKU=5
const val MENU_ROW_DANMAKU_SPEED=6
const val MENU_ROW_SCALE=7
const val MENU_ROW_ALPHA=8
/** 「画面缩放」那一行：紧跟「弹幕透明度」，只缩画面，弹幕层保持整屏坐标。 */
const val MENU_ROW_VIDEO_SCALE=9

/**
 * 「画面缩放」那一行的下标。
 *
 * 它紧跟在「弹幕透明度」之后；隐藏弹幕时那三行不添加，它就直接跟在「弹幕」后面。
 */
fun videoScaleRow(showsStyle: Boolean)=if(showsStyle) MENU_ROW_VIDEO_SCALE else MENU_ROW_DANMAKU+1

/**
 * 「定时」那一行的下标：紧跟在「画面缩放」之后。
 *
 * 判定与设置页同一条规则（[DanmakuMode.showsStyle]），只是这里要显式传进来——
 * 它是 Activity 的字段。
 */
fun sleepRow(showsStyle: Boolean)=videoScaleRow(showsStyle)+1

/** 「播放内核」那一行：追加在「定时」之后，不影响前面写死的行号。 */
fun kernelRow(showsStyle: Boolean)=sleepRow(showsStyle)+1

/**
 * 那一行动作里「收藏」按钮的位置（从 0 起）。
 *
 * 它是动作行里**唯一会改自己文案**的一枚（加入收藏 ⟷ 已收藏），
 * 因此同步选中态时要按这个下标单独刷一次，见 `syncPlaybackMenu`。
 */
const val MENU_ACTION_FAVORITE=2
/** 动作行最后一项：播放界面的调试模式开关。 */
const val MENU_ACTION_DEBUG=4

/**
 * 列表滚动位置最多记住多少页。
 * key 里带着搜索词与页码，用户每搜一个新词就是一个新 key，不设上限就是一条只涨不跌的内存曲线。
 */
const val SCROLL_MEMORY=24

/**
 * 首页「再按一次退出」的确认窗口。
 *
 * 第一次按返回只弹一条提示并记下时刻，窗口内再按一次才真的退出；超时之后再按就重新算第一次
 * （提示也再弹一遍）。取 2 秒是为了和 [TvTools.toast] 的显示时长（1.9 秒）对齐：
 * 提示还在屏幕上时按第二次一定算数，用户不必去猜「几秒内有效」。
 */
const val EXIT_CONFIRM_WINDOW_MS=2000L

/** 首页按第一次返回时的提示（走 [TvTools.toast]，不吃焦点、不吃按键）。 */
const val EXIT_TOAST="再按一次返回键退出"

/**
 * 播放进度的落盘间隔。
 *
 * 改造前是 5 秒。那个数字的代价被严重低估了：`saveProgress()` 会把**最多 200 条**
 * 观看记录（每条内嵌完整 `Series`）序列化成一整串 JSON，再让 `SharedPreferences`
 * 重写整份 XML 并 `commit()`（同步 fsync）。按满额估算，播放一小时约 288MB 文件写入
 * + 720 次 fsync——而真正要保存的只是「这一部剧播到第几秒」。
 *
 * 15 秒是「用户能感知的续播精度」的下限：切走再回来最多丢 15 秒，而写放大降到三分之一。
 * 换集 / 暂停 / 退出 / 退到后台都会额外强制落盘（见 `saveProgress` 的调用点），
 * 因此正常使用几乎不会真的丢进度。
 */
const val PROGRESS_SAVE_INTERVAL_MS=15_000L

// —— 进程死亡后的恢复（`onSaveInstanceState` / `onCreate`）——
//
// 只存「回到哪里」所需的几个值。**不存整页状态**：`Bundle` 走 Binder，
// 上限 1MB，塞一个剧集列表进去就会 `TransactionTooLargeException`。
// 剧集对象本身不用存——它已经在 `Library` 的历史里，按 seriesId 反查即可。
const val STATE_SCREEN="hgtv.state.screen"
const val STATE_TAB="hgtv.state.tab"
const val STATE_COLLECTION="hgtv.state.collection"
const val STATE_SERIES="hgtv.state.series"
const val STATE_EPISODE="hgtv.state.episode"
const val STATE_POSITION="hgtv.state.position"
