// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv

import com.hgtv.star.shell.BuildConfig
import com.hgtv.star.shared.ui.UiText
import android.app.Activity
import android.graphics.Typeface
import android.view.*
import android.widget.*
import android.text.TextUtils
import com.hgtv.star.core.*
import com.hgtv.star.tv.ButtonSize
import com.hgtv.star.tv.player.EpisodeGrid
import com.hgtv.star.tv.list.HomeScreen
import com.hgtv.star.tv.list.mountDetailPluginExtensions
import com.hgtv.star.tv.TvButton
import com.hgtv.star.tv.TvDialog
import com.hgtv.star.tv.TvStyle
import com.hgtv.star.tv.player.RelatedPanel
import com.hgtv.star.tv.roundCorners
import com.hgtv.star.tv.list.showCatalog
import com.hgtv.star.tv.tvScrollHost
import com.hgtv.star.shared.debug.DebugFaults
import com.hgtv.star.shared.ui.authorColor
import com.hgtv.star.core.shell.ShellForm
import com.hgtv.star.core.shell.DetailModules
import com.hgtv.star.shell.ShellConfigStore
import com.hgtv.star.shell.R

// 本文件是从 TvMainActivity.kt 拆出来的「详情页：简介、选集、相关推荐」这一块。
// 这些成员仍然属于 TvMainActivity，只是以扩展成员（TvMainActivity.xxx）的形式放在这里，
// 逻辑与拆之前逐行一致；改这里等于改 Activity 本体。

/** 详情页内存缓存最多留几部（见 [TvMainActivity.detailMemo]）。 */
private const val DETAIL_MEMO_LIMIT=12


fun TvMainActivity.prefetchRelated(id: String) {
    detailController.prefetchRelated(id,detail?.series?.title.orEmpty())
}
/**
 * 点「相关剧集」时调用：预取还没开始（或上一次失败了）才补一次请求。
 * 正常路径下这里什么都不做——请求早在详情上屏时就已经发出去了。
 */
fun TvMainActivity.ensureRelated(id: String) {
    detailController.ensureRelated(id,detail?.series?.title.orEmpty())
}
/**
 * 后台预取「作者作品」（详情内容已经上屏之后才调用）。
 *
 * 与 [prefetchRelated] 同一套写法与理由：不阻塞界面、同一作者不重复请求、
 * 单独持有 [authorToken] + [authorJob]（不走 [work]，否则会被本页重排取消掉）。
 *
 * 差别在代价：相关剧集一次请求就够，作者作品要按页搜（见 [ContentRepository.authorWorks]）
 * 再按家族补季，一共要 5~10 秒，**更不能放在详情页的关键路径上**；
 * 因此它分两段交付：搜索完先铺一批卡片，补季完再就地换成完整的那一份。
 *
 * [series] 是「正在看的那一部」：它只用来定缓存键与补季的家族基名
 *（顺序不再由客户端算，见 `ContentRepository.authorWorks`），仍要一起传下去。
 */
fun TvMainActivity.prefetchAuthorWorks(id: String, series: Series) {
    detailController.prefetchAuthorWorks(series)
}
/** 点「作者作品」时调用：预取还没开始（或上一次失败了）才补一次请求。 */
fun TvMainActivity.ensureAuthorWorks(id: String, series: Series) {
    detailController.ensureAuthorWorks(series)
}
/**
 * 「相关剧集」那一栏的卡片行：详情页与播放器的「换一部接着看」浮层**共用同一份铺法**。
 *
 * 用户的诉求就是两处看起来一样，所以这里不再各写一份：标题、季号角标、状态行、
 * 卡片的横滚与焦点串联都由这一处决定。
 *
 * [top] 是卡片行上方的控件（焦点在第一行按上键时落回它）；[current] 是正在看的那一部，
 * 它的卡片角标写「正在看」（不从列表里去掉——详情页要的就是「你就在这一部里」这一眼）。
 */
fun TvMainActivity.buildRelatedRow(
    top: View,
    works: RelatedWorks,
    current: Series,
    loadInto: (Series)->Unit,
    title: String?=null,
    requestFocus: Boolean=false
): HomeScreen {
    val related=HomeScreen(this,top,pageInset(),::loadCover,
        { item,_ -> loadInto(item) },{ item,anchor,shelf -> quickActions(item,anchor,shelf) },{},
        columns=library.homeColumns)
    // 有同系列季时拆成两行：上面一行「同系列各季」，下面一行「其他同类作品」。
    // 没有季（或调用方给了自定义标题）就保持原来的单行「猜你喜欢」。
    val seasonIds=works.seasons.map { it.id }.toSet()
    val seasonEntries=works.items.filter { it.id in seasonIds }
        .map { item -> HomeScreen.Entry(item,if(item.upcoming) item.notice else "") }
    val otherEntries=works.items.filter { it.id !in seasonIds }
        .map { item -> HomeScreen.Entry(item,if(item.upcoming) item.notice else "") }
    val shelves=if(title==null && works.seasons.size>1 && otherEntries.isNotEmpty()) {
        listOf(
            HomeScreen.Shelf("related-seasons","同系列各季",seasonEntries),
            HomeScreen.Shelf("related-others","其他同类作品",otherEntries),
        )
    } else {
        val heading=title ?: if(works.seasons.size>1) "同系列 ${works.seasons.size} 季 · 猜你喜欢" else "猜你喜欢"
        listOf(HomeScreen.Shelf("related",heading,
            works.items.map { item -> HomeScreen.Entry(item,if(item.upcoming) item.notice else "") }))
    }
    related.renderCompact(shelves,"",requestFocus)
    return related
}
/**
 * 「作者作品」的表头：**圆形头像 + 作者名**（下面再一行作品数）。
 *
 * 平台没有作者头像（详情只给一个 `author` 字符串，没有 `author_id` / `avatar`），
 * 因此头像用**名字首字的圆形色块**：同一作者每次进页面都是同一个颜色（按名字取色），
 * 换一部作品也不会变——用户读起来仍然是「一个人」，而不是一块随机占位。
 *
 * 圆是 `GradientDrawable(OVAL)` 画的实体圆，不依赖 API 21 的 outline 裁剪，
 * `minSdk 19` 上同样是正圆（与「我的」页那张头像的兼容处理同源，见 `clipToCircleCompat`）。
 */
internal fun TvMainActivity.authorHead(name: String,hint: String,loading: Boolean=false): LinearLayout {
    val head=row().apply { setPadding(pageInset(), dp(AppConfig.Ui.Tv.GAP_GROUP), pageInset(), dp(AppConfig.Ui.Tv.GAP_TIGHT)) }
    val size=dp(AppConfig.Ui.Tv.DETAIL_AUTHOR_AVATAR)
    val avatar=text(name.take(1), AppConfig.Ui.Tv.TEXT_TITLE, android.graphics.Color.WHITE).apply {
        typeface=Typeface.DEFAULT_BOLD
        gravity=Gravity.CENTER
        isFocusable=false
        importantForAccessibility=View.IMPORTANT_FOR_ACCESSIBILITY_NO
        background=android.graphics.drawable.GradientDrawable().apply {
            shape=android.graphics.drawable.GradientDrawable.OVAL
            setColor(authorColor(name))
        }
    }
    head.addView(avatar,lp(size,size))
    val texts=column()
    // 名字与「等待中的三点」同一行：三点跟在作者名后面，而不是在头像下面另起一行——
    // 另起一行会让这一块时高时矮（点出来多一块、数据到了又收回去）。
    val nameRow=row()
    // 名字吃掉剩下的宽度（长名字用省略号收尾）：给 wrap_content 的话，名字一长就把
    // 后面那三点顶出这一行。
    nameRow.addView(text(name,20f,TvStyle.textStrong).apply {
        setTypeface(null,Typeface.BOLD)
        maxLines=1
        ellipsize=TextUtils.TruncateAt.END
    },lp(0,-2).apply { weight=1f })
    if(loading) {
        nameRow.addView(
            com.hgtv.star.shared.ui.LoadingDotsView(this),
            lp(-2,-2).apply { leftMargin=dp(TvStyle.GAP_INLINE) },
        )
    }
    texts.addView(nameRow,lp(-1,-2))
    texts.addView(text(hint, AppConfig.Ui.Tv.TEXT_CAPTION, TvStyle.muted).apply { setPadding(0, dp(AppConfig.Ui.Tv.PAD_XS), 0, 0) })
    gapInto(head,texts,lp(0,-2).apply { weight=1f },TvStyle.GAP_INLINE+4)
    return head
}
