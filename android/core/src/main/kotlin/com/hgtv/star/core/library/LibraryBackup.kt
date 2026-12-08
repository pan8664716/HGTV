// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import org.json.JSONArray
import org.json.JSONObject
import java.net.URI

/**
 * 首页十一栏的 key：本机记录三栏（历史记录 / 我的收藏 / 稍后观看）+
 * 八个榜单（推荐 / 热播 / 预约 / 新剧 / 热搜 / 追更 / 必看 / 收藏）。
 *
 * 与顶部导航那几枚入口不是一组：这些管的是**首页铺不铺那一栏**，
 * 设置页各有一枚「是否显示」的开关（见 `Library.hiddenHome`）。
 * 放在 core 里是因为落盘解码（[LibraryDisk]）与备份恢复都要用它做白名单。
 *
 * 白名单**直接取** [HomeLayout.columns]：首页有哪些栏、谁能被关掉，只有一个来源。
 * 手写一份 set 的话，以后加一栏就会落进「界面上有关闭开关、磁盘却把它当坏值丢掉」的坑。
 */
val HOME_KEYS=HomeLayout.columns.map { it.key }.toSet()
/**
 * 列表页「回到顶部」浮层的四档显隐（落盘就是这四个字符串）。
 *
 * 放在 core：备份解码、磁盘解码与设置页都要认同一组合法值，坏值一律回到
 * [BACK_TO_TOP_DEFAULT]，不让设置页出现一个选不中任何一项的状态。
 */
const val BACK_TO_TOP_ALWAYS="always"
const val BACK_TO_TOP_ROWS5="rows5"
const val BACK_TO_TOP_ROWS8="rows8"
const val BACK_TO_TOP_NEVER="never"
/** 出厂档：始终显示（与「浮层常驻」的行为一致）。 */
const val BACK_TO_TOP_DEFAULT=BACK_TO_TOP_ALWAYS
val BACK_TO_TOP_MODES=setOf(BACK_TO_TOP_ALWAYS,BACK_TO_TOP_ROWS5,BACK_TO_TOP_ROWS8,BACK_TO_TOP_NEVER)
/**
 * 播放设置 / 选集面板「无操作几秒自动消失」的取值范围：2..15 秒。
 *
 * 下限 2 秒：再短就成了「还没看清就没了」；上限 15 秒：再长等于不消失，那正是加这一项之前的状态。
 * 默认 [PLAYER_PANEL_TIMEOUT_DEFAULT]（6 秒）取一个「读完一行、按一下方向键」都不至于被打断的值。
 */
val PLAYER_PANEL_TIMEOUT_RANGE=AppConfig.Library.PLAYER_PANEL_TIMEOUT_MIN_SECONDS..AppConfig.Library.PLAYER_PANEL_TIMEOUT_MAX_SECONDS

/** 播放设置 / 选集面板自动消失的出厂秒数（见 [PLAYER_PANEL_TIMEOUT_RANGE]）。 */
const val PLAYER_PANEL_TIMEOUT_DEFAULT=AppConfig.Library.PLAYER_PANEL_TIMEOUT_DEFAULT_SECONDS
data class BackupProgress(val series: Series,val episodeId: String,val episodeIndex: Int,val position: Long,val duration: Long,val completed: Boolean,val updatedAt: Long) {
    fun json()=JSONObject().put("series",LibraryBackup.seriesJson(series)).put("episodeId",episodeId).put("episodeIndex",episodeIndex).put("position",position).put("duration",duration).put("completed",completed).put("updatedAt",updatedAt)

    companion object {
        /**
         * 「这一集算看完了」的判据：离片尾不到 [COMPLETE_TAIL_MS]。
         *
         * 与电视端、手机端播放页 / 信息流共用的同一个数：早先三处各写一个魔数，
         * 有一处写成 2 秒之后，同一次观看在两端就会被记成「看完」与「没看完」。
         */
        const val COMPLETE_TAIL_MS = AppConfig.Playback.COMPLETE_TAIL_MS

        /**
         * 由播放现场生成一条观看进度。
         *
         * 位置夹到 `[0, duration]`：`currentPosition` 偶尔会略微超过时长（片尾多算一帧），
         * 落盘之后历史里就会出现「02:31 / 02:30」这种读数。
         */
        fun of(
            series: Series,
            episodeId: String,
            episodeIndex: Int,
            position: Long,
            duration: Long,
            updatedAt: Long = System.currentTimeMillis(),
        ): BackupProgress {
            val safeDuration = duration.coerceAtLeast(0)
            val safePosition = position.coerceIn(0, if (safeDuration > 0) safeDuration else position.coerceAtLeast(0))
            return BackupProgress(
                series = series,
                episodeId = episodeId,
                episodeIndex = episodeIndex,
                position = safePosition,
                duration = safeDuration,
                completed = safeDuration > 0 && safePosition >= safeDuration - COMPLETE_TAIL_MS,
                updatedAt = updatedAt,
            )
        }

        /** 一集已经播完：位置与时长都按整集记（片尾那一刻 `duration` 可能已经换成下一集了）。 */
        fun completed(
            series: Series,
            episodeId: String,
            episodeIndex: Int,
            duration: Long,
            updatedAt: Long = System.currentTimeMillis(),
        ) = BackupProgress(
            series = series,
            episodeId = episodeId,
            episodeIndex = episodeIndex,
            position = duration.coerceAtLeast(0),
            duration = duration.coerceAtLeast(0),
            completed = true,
            updatedAt = updatedAt,
        )
    }
}

/**
 * 手机外观页的左右滑动模式。
 *
 * [MainSwipeMode.ALL] 沿用旧行为：页面内横向翻页和交到底部导航都允许；
 * [MainSwipeMode.PAGE] 只允许当前导航页里的横向翻页；
 * [MainSwipeMode.NAV] 只允许横向切换底部导航（搜索永远只是按钮，不参与滑动）；
 * [MainSwipeMode.NONE] 关闭全部横向滑动。
 */
enum class MainSwipeMode(val storedValue: String, val label: String) {
    ALL("all", "全部滑动"),
    PAGE("page", "仅页面滑动"),
    NAV("nav", "仅导航栏滑动"),
    NONE("none", "不滑动"),
    ;

    /** 当前导航页内部的横向翻页（推荐体裁 / 分类 / 榜单 / 我的栏目）。 */
    val pageSwipeEnabled: Boolean get() = this == ALL || this == PAGE

    /** 页面边缘继续划时，能不能交到底部导航换页。 */
    val navSwipeEnabled: Boolean get() = this == ALL || this == NAV

    companion object {
        fun fromStored(value: String?): MainSwipeMode =
            entries.firstOrNull { it.storedValue == value } ?: ALL
    }
}
data class BackupSettings(val quality: Int=1080,val speed: Float=1f,val autoNext: Boolean=true,val type: ContentType=ContentType.COMIC,val frame: VideoFrameMode=VideoFrameMode.FIT,val danmaku: DanmakuMode=DanmakuMode.DEFAULT,val danmakuScale: Float=1f,val danmakuAlpha: Float=1f,val danmakuSpeed: DanmakuSpeed=DanmakuSpeed.NORMAL,
    /**
     * 播放界面的按键绑定（[KeyMap.encode] 的产物，只含改过的键；空串 = 全默认）。
     *
     * 与其余设置一样随备份走：换了电视之后手感不用重新调一遍。旧备份没有这个字段，
     * 读回来就是空串，也就是出厂绑定。
     */
    val keys: String="",
    /**
     * 视频解码方式（硬件 / 软件）。
     *
     * 同样是后加字段：旧备份没有它，读回来按「硬件解码」处理，与之前的默认行为一致。
     */
    val decoder: VideoDecoderMode=VideoDecoderMode.HARDWARE,
    /**
     * 相同弹幕是否聚合。
     *
     * 默认开启（与之前的行为一致）；关闭后同一句弹幕不再合并、也不再有数量标记，
     * 全部按原样逐条滚动。旧备份没有这个字段时按开启处理。
     */
    val danmakuMerge: Boolean=true,
    /**
     * 搜索数据源（App / 官网）。
     *
     * 后加字段：旧备份没有它，读回来按 App 处理（与之前的唯一行为一致）。
     */
    val searchSource: SearchSource=SearchSource.APP,
    /**
     * 每一行放几张卡片：4..8（默认 6，与旧版一致），全局生效。
     *
     * 后加字段：旧备份没有它，读回来按 5 处理。
     */
    val homeColumns: Int=5,
    /**
     * 顶部导航栏里**被隐藏**的圆形入口，逗号分隔（recommend / search / category / rank /
     * profile）。
     *
     * 每一项单独开关：默认全空 = 全部显示（与旧版一致）。空串也是旧备份的读回值。
     */
    val hiddenNav: String="",
    /**
     * 调试模式：打开后各页面右上角常驻一块现场面板（播放信息 / 接口与登录的近况）。
     *
     * 默认关闭。它是**排障开关**，不是给普通用户的设置，因此不进备份文件——
     * 换一台电视恢复记录时不该把「屏幕上多一块字」一起带过去。
     */
    val debugMode: Boolean=false,
    /**
     * 打开应用是否直接进入推荐页（默认开启，与需求 1 一致）。
     *
     * 与导航栏「推荐」入口联动：入口被隐藏时这一项强制为关（见 `Library.launchRecommend`），
     * 避免出现「导航栏里没有推荐、启动却还是进推荐」的自相矛盾状态。
     */
    val launchRecommend: Boolean=true,
    /**
     * 首页十一栏（本机三栏 + 榜单八栏）里**被隐藏**的那些，逗号分隔（key 见 [HOME_KEYS]）。
     *
     * 旧备份没有这个字段时使用 [HomeLayout.defaultHiddenKeys]；显式空串仍表示全部显示。
     * 关掉只影响首页铺不铺那一栏，记录本身一份不删；热播栏关掉后首页不再铺那一条剧架，
     * 榜单页与推荐页照旧（那是另一个入口）。
     */
    val hiddenHome: String="",
    /**
     * 用户主动要求「减少动画、优先流畅」。
     *
     * 低配机不看这一项（那边一律按低配档跑，见 `compat/Platform.kt` 的 `lowEndTv`）；
     * 它只给**非低配**用户一个手动降级的开关——关掉焦点缩放、柔光位图、暗角与跑马灯，
     * 效果与低配机完全一致。
     *
     * 后加字段，旧备份没有它时按关闭处理（与之前的行为一致）。
     */
    val reduceAnim: Boolean=false,
    /**
     * 播放画面左上角的四项常显信息（剧集标题 / 当前集数 / 时间 / 网速）。
     *
     * 四项各自独立开关，由设置页「播放显示」里的四枚按钮控制。
     *
     * **默认四项全关**：干净的画面上什么字都不挂。用户点一下画面、或唤出任何一块
     * 播放菜单时，四项**临时全部显示**（见 `syncPlaybackInfo`），收起之后回到这里的选择——
     * 因此「默认不选」并不会让这四项变得不可见，只是不再常驻。
     * 旧备份没有这几个字段时按默认值（全关）读回。
     */
    val playerTitle: Boolean=false,
    val playerEpisode: Boolean=false,
    val playerClock: Boolean=false,
    val playerSpeed: Boolean=false,
    /**
     * 画面缩放百分比（1..100，默认 100 = 铺满屏幕）。
     *
     * 只缩播放画面本身，弹幕层仍然是整屏坐标，因此缩小画面时弹幕照旧铺满屏幕。
     */
    val videoScale: Float=100f,
    /**
     * 竖屏短剧全屏：竖屏片源按屏幕尺寸等比铺满（裁掉上下），横屏片源仍按「画面模式」。
     *
     * 后加字段，旧备份没有它时按关闭处理（与之前的行为一致）。
     */
    val autoFullscreen: Boolean=false,
    /**
     * 选集一页放多少集（10 / 20 / 30 / 40 / 50，默认 20）。
     *
     * 简介页与播放界面的选集面板共用这一份：一页的集数决定分页行有哪几段
     *（`1-20 / 21-40 …`），也决定网格铺几行（10 列 × N 行）。屏幕小、想少翻页就调小，
     * 想一屏看全就调大。
     *
     * 后加字段：旧备份没有它，读回来按 20 处理（与之前的行为一致）。
     */
    val episodePageSize: Int=20,
    /**
     * 选集页面边缘翻页（默认开启）。
     *
     * 开启：选集网格的左右两端 / 最后一行按方向键就是**翻页**（跳到相邻那一页）。
     * 关闭：边缘不再翻页，右端按右键选**下一集**、左端按左键选**上一集**（跨页时自动跟过去），
     * 换页改由分页行（`1-20 / 21-40 …`）自己选。
     *
     * 后加字段：旧备份没有它，读回来按开启处理（与之前的行为一致）。
     */
    val episodeEdgeTurn: Boolean=true,
    /**
     * 列表页「回到顶部」浮层的显隐方式（见 [BACK_TO_TOP_MODES]）。
     *
     * 后加字段：旧备份 / 旧磁盘没有它，读回来按「始终显示」处理——正是加这一项之前的行为。
     */
    val backToTop: String=BACK_TO_TOP_DEFAULT,
    /**
     * 相同弹幕达到多少条才聚合成一条（[DANMAKU_MERGE_MIN_RANGE]，默认 2）。
     *
     * 只影响「聚合」这一件事：达到这个条数的同一句弹幕才合并成一条、带 `×N` 标记、
     * 才有资格上屏幕中央；不到这个条数的照常逐条滚动，不带数量标记。
     * 默认 2 = 加这一项之前的行为（同一句出现两次就合并）。
     *
     * 后加字段：旧备份 / 旧磁盘没有它，读回来按 2 处理。
     */
    val danmakuMergeMin: Int=2,
    /**
     * 播放设置 / 选集面板「无操作几秒自动消失」（[PLAYER_PANEL_TIMEOUT_RANGE]，默认 6 秒）。
     *
     * 计时从**最后一次操作**算起：面板开着的时候按方向键、按确定、动手指都算操作，重新开始数。
     * 到点之后与按返回键完全一样——播放设置收起、选集面板收起并把焦点还回去。
     *
     * 后加字段：旧备份 / 旧磁盘没有它，读回来按 6 秒处理。
     */
    val playerPanelTimeout: Int=PLAYER_PANEL_TIMEOUT_DEFAULT,
    /**
     * 快进 / 快退单次跳过的秒数（2..20，默认 10）。
     *
     * 设置页「播放偏好 · 快进快退」那条滑块写的就是它，播放界面按左右键时的步长也从这里取
     *（见 `TvMainActivity.seek`；连按加速按 3 倍比例走）。
     *
     * 后加字段：旧备份 / 旧磁盘没有它，读回来按 10 秒处理——正是加这一项之前的行为。
     */
    val seekStep: Int=10,
    /**
     * 手机 / 平板的海报列表基准列数（1–3，默认 2）。
     *
     * 与电视的 [homeColumns]（4..8）分开存：那一个是「一屏 6 张海报」的电视排版，
     * 手机上默认 2 列；横屏实际显示时映射为 4–6 列。
     * 两端数值区间不同，共用一个键会让「电视设 8 列、手机读成 8」直接崩掉布局。
     *
     * 后加字段：旧备份 / 旧磁盘没有它，读回来按 2 列处理。
     */
    val gridColumns: Int=2,
    /**
     * 推荐页是否允许**左右滑动**切换体裁（漫剧 / 真人 / AI 剧，默认开启）。
     *
     * 关闭后只能点顶部那三个体裁 tab 换流：整条流里的横向手势全部交还给视频层，
     * 手指划一下不会再整页翻走。竖屏短剧一屏一集，误触横向滑动很常见，这一项就是给它关的。
     *
     * 后加字段：旧备份 / 旧磁盘没有它，读回来按开启处理（与之前的行为一致）。
     */
    val recommendSwipe: Boolean=true,
    /**
     * 手机外观页的左右滑动模式（[MainSwipeMode]）。
     *
     * 后加字段：旧备份没有它时按旧布尔迁移——开启为全部滑动，关闭为仅页面滑动。
     */
    val mainSwipeMode: MainSwipeMode=MainSwipeMode.ALL,
    /**
     * 聚合弹幕的计数放大、渐热颜色和 `+1` 冲击效果。
     *
     * 默认开启；关闭后聚合本身、7 秒停留和槽位替换都不变，只把 `×N` 恢复为固定白色字号。
     */
    val danmakuEffects: Boolean=true,
    /** 电视搜索键盘：后加字段，旧备份默认 HG 键盘。 */
    val searchKeyboard: SearchKeyboard=SearchKeyboard.HONGGUO,
    /**
     * 弹幕首行避开播放页顶部的剧名 / 剧集 / 网速 / 时间。
     *
     * 后加字段，旧备份默认关闭；开启后首行文字锚到顶部信息底边下方 2dp。
     */
    val danmakuAvoidPlaybackInfo: Boolean=false,
    /**
     * 历史卡片是否优先进入简介（默认关闭，保持原来的直接续播行为）。
     *
     * 只由 TV 设置页「布局启动」控制；开启后先进入详情页，由用户再点播放。
     * 旧备份 / 旧磁盘没有这个字段时按关闭处理。
     */
    val historyPreferDetail: Boolean=false,
    /**
     * 手机打开应用后进入的底部页面（recommend / category / rank / mine）。
     *
     * 与电视的 [launchRecommend] 分开保存；旧备份没有这个字段时，按旧开关迁移为首页或分类。
     */
    val phoneLaunchTab: String=AppConfig.Navigation.PHONE_LAUNCH_TAB_DEFAULT,
    /**
     * 正式播放页的「后台听剧」。
     *
     * 开启后切到后台只保留音频轨，并由手机端前台服务维持播放；回到前台恢复视频轨。
     * 后加字段：旧备份 / 旧磁盘没有它，按关闭处理，保持原来的退后台即暂停行为。
     */
    val backgroundAudio: Boolean=false,
    /**
     * 手机正式播放页的「后台小窗播放」。
     *
     * 开启后播放中退到后台会优先进入 Android 原生画中画；横屏离开用横屏小窗，
     * 竖屏离开用竖屏小窗。旧备份 / 旧磁盘没有它时按关闭处理。
     */
    val backgroundPip: Boolean=false,
    /**
     * 电视播放内核：ExoPlayer（默认）/ 系统播放器。
     *
     * 后加字段：旧备份 / 旧磁盘没有它时按 ExoPlayer 处理，与加这一项之前完全一致。
     */
    val playerKernel: PlayerKernel=PlayerKernel.EXO,
) {
    fun json()=JSONObject().put("quality",quality).put("speed",speed.toDouble()).put("autoNext",autoNext).put("type",type.storedValue).put("frame",frame.name).put("danmaku",danmaku.storedValue)
        .put("danmakuScale",danmakuScale.toDouble()).put("danmakuAlpha",danmakuAlpha.toDouble()).put("danmakuSpeed",danmakuSpeed.storedValue)
        .put("keys",keys)
        .put("decoder",decoder.name)
        .put("danmakuMerge",danmakuMerge)
        .put("danmakuMergeMin",danmakuMergeMin)
        .put("danmakuEffects",danmakuEffects)
        .put("playerPanelTimeout",playerPanelTimeout)
        .put("seekStep",seekStep)
        .put("searchSource",searchSource.storedValue)
        .put("playerKernel",playerKernel.storedValue)
        .put("homeColumns",homeColumns)
        .put("playerTitle",playerTitle)
        .put("playerEpisode",playerEpisode)
        .put("playerClock",playerClock)
        .put("playerSpeed",playerSpeed)
        .put("videoScale",videoScale.toDouble())
        .put("autoFullscreen",autoFullscreen)
        .put("episodePageSize",episodePageSize)
        .put("episodeEdgeTurn",episodeEdgeTurn)
        .put("backToTop",backToTop)
        .put("hiddenNav",hiddenNav)
        .put("launchRecommend",launchRecommend)
        .put("gridColumns",gridColumns)
        .put("recommendSwipe",recommendSwipe)
        .put("mainSwipeMode",mainSwipeMode.storedValue)
        .put("hiddenHome",hiddenHome)
        .put("reduceAnim",reduceAnim)
        .put("searchKeyboard",searchKeyboard.storedValue)
        .put("danmakuAvoidPlaybackInfo",danmakuAvoidPlaybackInfo)
        .put("historyPreferDetail",historyPreferDetail)
        .put("phoneLaunchTab",phoneLaunchTab)
        .put("backgroundAudio",backgroundAudio)
        .put("backgroundPip",backgroundPip)
}
data class BackupData(
    val favorites: List<Series>,
    val history: List<BackupProgress>,
    val watched: Set<String>,
    val searches: List<RecentSearch>,
    val settings: BackupSettings,
    val later: List<Series> = emptyList(),
    val hidden: Set<String> = emptySet(),
    /**
     * 本机删掉过的观看记录（剧集 ID）。不进备份文件，也不跨设备迁移：
     * 它只是「这台设备上用户已经删了，别再给我合并回来」的一份墓碑。
     */
    val historyDeleted: Set<String> = emptySet()
)

object LibraryBackup {
    const val MAX_BYTES=AppConfig.Library.BACKUP_MAX_BYTES
    // 红果是数字 id；插件源允许字母 / 点 / 下划线 / 连字符，库内键还带 `platform:` 前缀。
    private val idPattern=Regex("[A-Za-z0-9._:-]{1,128}")
    private fun id(value: String)=value.also { require(idPattern.matches(it)) { "剧集标识无效" } }
    private fun cleanCover(value: String): String=runCatching {
        val uri=URI(value); val host=uri.host.orEmpty().lowercase()
        value.takeIf { it.length<=2048 && uri.scheme=="https" && uri.userInfo==null && host.isNotEmpty() && !host.contains(':') && !host.matches(Regex("[0-9.]+")) && host!="localhost" && !host.endsWith(".local") && !host.endsWith(".lan") && value.none(Char::isISOControl) }.orEmpty()
    }.getOrDefault("")
    private fun cleanText(value: String,max: Int)=value.map { if(it.isISOControl()) ' ' else it }.joinToString("").take(max)
    fun seriesJson(series: Series)=series.copy(title=cleanText(series.title,200),cover=cleanCover(series.cover),description="",badge=cleanText(series.badge,100),tags=cleanText(series.tags,200),author=cleanText(series.author,100),episodeCount=series.episodeCount).toJson()
    fun encode(data: BackupData): String {
        val result=JSONObject().put("format","hgtv.library").put("version",1).put("createdAt",System.currentTimeMillis())
            .put("later",JSONArray(data.later.map(::seriesJson))).put("hidden",JSONArray(data.hidden.toList()))
            .put("favorites",JSONArray(data.favorites.map(::seriesJson))).put("history",JSONArray(data.history.map { it.json() }))
            .put("watched",JSONArray(
                data.watched
                    .intersect((data.favorites.map { it.id } + data.history.map { it.series.id }).toSet())
                    .take(AppConfig.Library.WATCHED_LIMIT),
            ))
            .put("searches",JSONArray(SearchHistory.encode(data.searches.map { it.copy(query=cleanText(it.query,80)) }))).put("settings",data.settings.json()).toString()
        require(result.toByteArray(Charsets.UTF_8).size<=MAX_BYTES) { "备份超过 2 MB 限制" }
        return result
    }
    private fun JSONObject.number(key: String,max: Long): Long {
        val value=get(key); require(value is Number) { "数值字段无效" }
        val decimal=value.toDouble(); val integer=value.toLong()
        require(decimal.isFinite() && decimal==integer.toDouble() && integer in 0..max) { "数值范围无效" }; return integer
    }
    private fun JSONObject.string(key: String,max: Int): String {
        val value=get(key); require(value is String && value.length<=max && value.none(Char::isISOControl)) { "文字字段无效" }; return value
    }
    private fun JSONObject.rows(key: String,max: Int): List<JSONObject> {
        val array=getJSONArray(key); require(array.length()<=max) { "记录数量超过上限" }
        return (0 until array.length()).map { array.getJSONObject(it) }
    }
    private fun series(o: JSONObject): Series = Series(id(o.string("id",30)),o.string("title",200).also { require(it.isNotBlank()) },cleanCover(o.string("cover",2048)),"",o.string("badge",100),o.string("tags",200),o.string("author",200),o.optInt("episodeCount"),
        upcoming=o.optBoolean("upcoming",false),notice=o.optString("notice","").take(100))
    fun decode(value: String): BackupData {
        require(value.toByteArray(Charsets.UTF_8).size<=MAX_BYTES) { "备份超过 2 MB 限制" }
        var depth=0; var quoted=false; var escaped=false
        value.forEach { c ->
            if(escaped) escaped=false
            else if(quoted && c=='\\') escaped=true
            else if(c=='"') quoted=!quoted
            else if(!quoted) { if(c=='{' || c=='[') { depth++; require(depth<=12) { "备份结构过深" } }; if(c=='}' || c==']') depth-- }
        }
        val o=JSONObject(value)
        require(o.getString("format")=="hgtv.library" && o.number("version",1)==1L) { "不支持的备份格式或版本" }
        val later=if(o.has("later")) o.rows("later",100).map(::series) else emptyList()
        require(later.distinctBy { it.id }.size==later.size) { "稍后观看包含重复剧集" }
        val hidden=if(o.has("hidden")) o.getJSONArray("hidden") else JSONArray()
        require(hidden.length()<=500)
        val hiddenIds=(0 until hidden.length()).map { id(hidden.getString(it)) }.toSet()
        val favorites=o.rows("favorites",500).map(::series)
        val history=o.rows("history",200).map { row ->
            val duration=row.number("duration",604_800_000)
            BackupProgress(series(row.getJSONObject("series")),id(row.string("episodeId",30)),row.number("episodeIndex",100_000).toInt(),row.number("position",604_800_000).let { if(duration>0) minOf(it,duration) else it },duration,row.get("completed").also { require(it is Boolean) } as Boolean,row.number("updatedAt",4_102_444_800_000))
        }
        require(favorites.distinctBy { it.id }.size==favorites.size && history.distinctBy { it.series.id }.size==history.size) { "备份包含重复剧集" }
        val watched=o.getJSONArray("watched"); require(watched.length()<=500)
        val watchedIds=(0 until watched.length()).map { id(watched.getString(it)) }.toSet()
        // 搜索历史只有关键词；旧备份里多出来的 `type` 字段直接忽略（不再按类型分开记）。
        val searches=o.rows("searches",20).map { row -> RecentSearch(row.string("query",80).also { require(it.isNotBlank()) }) }
        val settings=o.getJSONObject("settings")
        val rawQuality=settings.number("quality",1080).toInt()
        require(rawQuality in PlaybackQuality.options || rawQuality==576)
        val quality=PlaybackQuality.normalize(rawQuality)
        // 校验认**全部合法值**（含手机端的 3×）：手机上备份出来的一份记录，
        // 拿到电视上恢复也必须能读回去，不能因为「电视的列表里没有 3×」就整份拒收。
        val speed=settings.get("speed"); require(speed is Number && PlaybackSpeed.isValid(speed.toFloat()))
        val autoNext=settings.get("autoNext"); require(autoNext is Boolean)
        val type=ContentType.entries.firstOrNull { it.storedValue==settings.getString("type") } ?: error("内容类型无效")
        val frame=VideoFrameMode.entries.firstOrNull { it.name==settings.getString("frame") } ?: error("画面模式无效")
        // 弹幕显示方式是后加的字段：旧备份没有它，按当前默认的「上方显示」处理。
        val danmaku=if(settings.has("danmaku")) DanmakuMode.fromStored(settings.optString("danmaku")) else DanmakuMode.DEFAULT
        // 弹幕字号 / 透明度同样是后加字段：旧备份没有它们，按 100% 处理。
        // 新备份里出现越界值时也不报错，直接夹进合法区间（归一由 DanmakuStyle 负责）。
        val danmakuScale=if(settings.has("danmakuScale")) DanmakuStyle.scale(settings.get("danmakuScale").let { require(it is Number) { "弹幕大小无效" }; it.toFloat() }) else 1f
        val danmakuAlpha=if(settings.has("danmakuAlpha")) DanmakuStyle.alpha(settings.get("danmakuAlpha").let { require(it is Number) { "弹幕透明度无效" }; it.toFloat() }) else 1f
        // 弹幕速度也是后加字段：旧备份没有它，按「标准」处理（未知值同样回落到标准档）。
        val danmakuSpeed=DanmakuSpeed.fromStored(settings.optString("danmakuSpeed").takeIf { settings.has("danmakuSpeed") })
        // 按键绑定同样是后加字段：旧备份没有它，按出厂绑定处理。值本身再走一次
        // [KeyMap.decode] 逐条校验（坏段只丢自己那一条），因此这里只需要挡住长度与控制字符，
        // 不让一份手改过的备份把任意长文本塞进本机设置。
        val keys=if(settings.has("keys")) settings.optString("keys").takeIf { it.length<=400 && it.none(Char::isISOControl) } ?: "" else ""
        // 解码方式也是后加字段：旧备份没有它，按「硬件解码」处理（与集成前的默认行为一致）。
        val decoder=VideoDecoderMode.fromStored(settings.optString("decoder").takeIf { settings.has("decoder") })
        // 相同弹幕聚合也是后加字段：旧备份没有它，按开启处理。
        val danmakuMerge=settings.optBoolean("danmakuMerge",true)
        // 聚合条数阈值：后加字段，旧备份没有它时按 2 处理（与之前的行为一致）；坏值夹进合法区间。
        val danmakuMergeMin=settings.optInt("danmakuMergeMin",2).coerceIn(DANMAKU_MERGE_MIN_RANGE)
        // 弹幕特效：旧备份没有它时按开启处理，保持现有观感。
        val danmakuEffects=settings.optBoolean("danmakuEffects",true)
        // 面板自动消失秒数：后加字段，旧备份没有它时按 6 秒处理；坏值夹进 2..15。
        val playerPanelTimeout=settings.optInt("playerPanelTimeout",PLAYER_PANEL_TIMEOUT_DEFAULT)
            .coerceIn(PLAYER_PANEL_TIMEOUT_RANGE)
        // 快进 / 快退单次跳秒：后加字段，旧备份没有它时按 10 秒处理；坏值夹进 2..20。
        val seekStep=settings.optInt("seekStep",10).coerceIn(2,20)
        // 搜索源同样是后加字段：旧备份没有它，按 App 处理。
        val searchSource=SearchSource.fromStored(settings.optString("searchSource").takeIf { settings.has("searchSource") })
        // 首页每行卡片数也是后加字段：设置页允许 4..8，旧备份与坏值都按 5 处理。
        val homeColumns=if(settings.has("homeColumns")) settings.number("homeColumns",8).toInt().coerceIn(4,8) else 5
        // 播放显示四项与画面缩放：后加字段，旧备份没有它们时按默认值处理
        // （四项全关、画面 100%）。旧备份没有这几个键 = 新装的默认状态。
        val playerTitle=settings.optBoolean("playerTitle",false)
        val playerEpisode=settings.optBoolean("playerEpisode",false)
        val playerClock=settings.optBoolean("playerClock",false)
        val playerSpeed=settings.optBoolean("playerSpeed",false)
        val videoScale=if(settings.has("videoScale")) settings.get("videoScale").let {
            require(it is Number) { "画面缩放无效" }; it.toFloat()
        }.coerceIn(1f,100f) else 100f
        // 竖屏短剧全屏：后加字段，旧备份没有它时按关闭处理。
        val autoFullscreen=settings.optBoolean("autoFullscreen",false)
        // 选集一页集数：后加字段，旧备份没有它时按 20 处理；认两端档位的并集。
        val episodePageSize=(settings.optInt("episodePageSize",20).takeIf { settings.has("episodePageSize") } ?: 20)
            .let { EpisodePageSize.normalize(it) }
        // 选集页面边缘翻页：后加字段，旧备份没有它时按开启处理（与之前的行为一致）。
        val episodeEdgeTurn=settings.optBoolean("episodeEdgeTurn",true)
        // 「返回顶部」浮层的显隐方式：后加字段，旧备份没有它、或值不在四档里，
        // 都按「始终显示」处理（正是加这一项之前的行为）。
        val backToTop=settings.optString("backToTop",BACK_TO_TOP_DEFAULT).takeIf { it in BACK_TO_TOP_MODES } ?: BACK_TO_TOP_DEFAULT
        // 手机列表每行基准列数：后加字段，旧备份没有它时按 2 处理；合法范围 1..3。
        val gridColumns=if(settings.has("gridColumns")) settings.number("gridColumns",3).toInt().coerceIn(1,3) else 2
        // 页面左右滑动切换：后加字段，旧备份没有它时按开启处理（与之前的行为一致）。
        val recommendSwipe=settings.optBoolean("recommendSwipe",true)
        // 手机外观页滑动模式：后加字段；旧备份没有它时按旧布尔迁移。
        val mainSwipeMode=MainSwipeMode.fromStored(
            settings.optString("mainSwipeMode").takeIf { settings.has("mainSwipeMode") }
                ?: if (recommendSwipe) MainSwipeMode.ALL.storedValue else MainSwipeMode.NONE.storedValue,
        )
        // 导航栏圆形入口：逐个开关，值是被隐藏的那些 key；旧备份没有这个字段 = 全部显示。
        val hiddenNav=settings.optString("hiddenNav","").takeIf { it.length<=80 && it.none(Char::isISOControl) }.orEmpty()
        // 启动进入推荐：后加字段，旧备份没有它时按开启处理（与需求 1 的默认行为一致）。
        val launchRecommend=settings.optBoolean("launchRecommend",true)
        val phoneLaunchTab=settings.optString("phoneLaunchTab")
            .takeIf { settings.has("phoneLaunchTab") && it in AppConfig.Navigation.PHONE_TAB_KEYS }
            ?: if(launchRecommend) AppConfig.Navigation.PHONE_LAUNCH_TAB_DEFAULT else "category"
        // 首页栏目显隐：旧备份没有它时使用首页模型默认隐藏集合；显式空串仍表示全部显示。
        // 十一栏的 key 全写满仍远低于上限，给到 120 以留出以后再加几栏的余量，
        // 又不至于让一份手改过的备份把任意长文本塞进设置（写进去的仍是白名单过滤后的集合）。
        val hiddenHome=if(settings.has("hiddenHome")) {
            settings.optString("hiddenHome","").takeIf { it.length<=120 && it.none(Char::isISOControl) }.orEmpty()
        } else {
            HomeLayout.defaultHiddenKeys.joinToString(",")
        }
        // 「减少动画」：后加字段，旧备份没有它时按关闭处理（与之前的行为一致）。
        val reduceAnim=settings.optBoolean("reduceAnim",false)
        val searchKeyboard=SearchKeyboard.fromStored(settings.optString("searchKeyboard").takeIf { settings.has("searchKeyboard") })
        val danmakuAvoidPlaybackInfo=settings.optBoolean("danmakuAvoidPlaybackInfo",false)
        val backgroundAudio=settings.optBoolean("backgroundAudio",false)
        val backgroundPip=settings.optBoolean("backgroundPip",false)
        val playerKernel=PlayerKernel.fromStored(
            settings.optString("playerKernel").takeIf { settings.has("playerKernel") }
        )
        val historyPreferDetail=if(settings.has("historyPreferDetail")) {
            settings.optBoolean("historyPreferDetail",false)
        } else {
            // 兼容上一版刚引入的「直接续播」字段：旧值 true = 新字段 false。
            !settings.optBoolean("historyCardDirectPlay",true)
        }
            return BackupData(favorites,history,watchedIds,searches,BackupSettings(quality,speed.toFloat(),autoNext,type,frame,danmaku,danmakuScale,danmakuAlpha,danmakuSpeed,keys,decoder,danmakuMerge,searchSource,homeColumns,hiddenNav,debugMode=false,launchRecommend=launchRecommend,hiddenHome=hiddenHome,reduceAnim=reduceAnim,playerTitle=playerTitle,playerEpisode=playerEpisode,playerClock=playerClock,playerSpeed=playerSpeed,videoScale=videoScale,autoFullscreen=autoFullscreen,episodePageSize=episodePageSize,episodeEdgeTurn=episodeEdgeTurn,backToTop=backToTop,danmakuMergeMin=danmakuMergeMin,playerPanelTimeout=playerPanelTimeout,seekStep=seekStep,gridColumns=gridColumns,recommendSwipe=recommendSwipe,mainSwipeMode=mainSwipeMode,danmakuEffects=danmakuEffects,searchKeyboard=searchKeyboard,danmakuAvoidPlaybackInfo=danmakuAvoidPlaybackInfo,historyPreferDetail=historyPreferDetail,phoneLaunchTab=phoneLaunchTab,backgroundAudio=backgroundAudio,backgroundPip=backgroundPip,playerKernel=playerKernel),later,hiddenIds)
    }
    /**
     * 同一部剧保留进度更高的一条：先看集数，再看是否看完，再看同集位置，
     * 最后用更新时间处理完全相同的进度。收藏与其余记录按并集合并。
     */
    private fun betterProgress(local: BackupProgress,incoming: BackupProgress): BackupProgress {
        if(incoming.episodeIndex!=local.episodeIndex) {
            return if(incoming.episodeIndex>local.episodeIndex) incoming else local
        }
        if(incoming.completed!=local.completed) return if(incoming.completed) incoming else local
        if(incoming.position!=local.position) return if(incoming.position>local.position) incoming else local
        return if(incoming.updatedAt>local.updatedAt) incoming else local
    }
    /** Existing favorites stay first; imported progress wins when it is further along. */
    fun merge(local: BackupData,incoming: BackupData,restoreSettings: Boolean): BackupData {
        val favorites=(local.favorites+incoming.favorites)
            .distinctBy { it.id }
            .take(AppConfig.Library.FAVORITES_LIMIT)
        val records=local.history.associateBy { it.series.id }.toMutableMap()
        val watched=local.watched.toMutableSet()
        incoming.history.forEach { candidate ->
            val id=candidate.series.id; val prior=records[id]
            if(prior==null || betterProgress(prior,candidate)===candidate) {
                records[id]=candidate
                if(candidate.completed || id in incoming.watched) watched.add(id) else watched.remove(id)
            }
        }
        incoming.watched.filter { id -> id !in records && local.favorites.none { it.id==id } }.forEach { watched.add(it) }
        val history=records.values
            .sortedByDescending { it.updatedAt }
            .take(AppConfig.Library.HISTORY_LIMIT)
        val retained=(favorites.map { it.id }+history.map { it.series.id }).toSet()
        // 墓碑跟着本机那份走，但**恢复备份是明确的「把我的记录拿回来」**：
        // 备份里出现的那几条要把墓碑摘掉，否则恢复完界面上仍然看不到它们。
        val deleted=local.historyDeleted - incoming.history.map { it.series.id }.toSet()
        return BackupData(
            favorites,
            history,
            watched.intersect(retained).take(AppConfig.Library.WATCHED_LIMIT).toSet(),
            (local.searches + incoming.searches)
                .distinct()
                .take(AppConfig.Library.SEARCH_HISTORY_LIMIT),
            if(restoreSettings) incoming.settings else local.settings,
            (local.later + incoming.later)
                .distinctBy { it.id }
                .take(AppConfig.Library.LATER_LIMIT),
            (local.hidden + incoming.hidden)
                .take(AppConfig.Library.HIDDEN_LIMIT)
                .toSet(),
            deleted,
        )
    }
}
