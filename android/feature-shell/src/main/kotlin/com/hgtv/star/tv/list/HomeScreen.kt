// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.list
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.Series
import com.hgtv.star.shell.ShellConfigStore
import com.hgtv.star.core.shell.CardContainers
import com.hgtv.star.shared.compat.onScrollYChanged
import com.hgtv.star.tv.GRID_COLUMNS_DEFAULT
import com.hgtv.star.tv.PosterCard
import com.hgtv.star.tv.SectionHeading
import com.hgtv.star.tv.TV_CARD_BAND_DP
import com.hgtv.star.shared.ui.SoftStyle
import com.hgtv.star.tv.TvStyle
import com.hgtv.star.tv.focusBleed
import com.hgtv.star.tv.tvColumn
import com.hgtv.star.tv.tvDp
import com.hgtv.star.tv.tvScrollHost
import com.hgtv.star.tv.tvText
import com.hgtv.star.shared.compat.attachedToWindow
import com.hgtv.star.shared.compat.laidOut
import com.hgtv.star.shared.ui.SoftDrawable

class HomeScreen(
    context: Context,
    private var top: View,
    private val inset: Int,
    private val loadCover: (ImageView, String) -> Unit,
    private val open: (Series, Boolean) -> Unit,
    private val actions: (Series, View, String) -> Unit,
    private val remember: (String) -> Unit,
    private val columns: Int = 5
) : LinearLayout(context) {
    private val cardSpec = ShellConfigStore.get(context).cardSpec()

    data class Entry(
        val series: Series,
        val label: String,
        val resume: Boolean = false,
        val progress: Int? = null,
        val time: String = "",
        val badge: String = "",
        val heat: String = ""
    )

    data class Shelf(
        val key: String,
        val title: String,
        val entries: List<Entry>,
        val more: (() -> Unit)? = null
    )

    data class Position(
        val focus: String,
        val shelf: String?,
        val column: Int,
        val row: Int,
        val vertical: Int,
        val horizontal: Map<String, Int>
    )

    /**
     * 一张卡片。`key` 是**可变**的：数据刷新时可以就地把它重绑到另一部剧
     * （见 [rebindShelves]），此时视图、焦点和位置都不动，只换内容。
     */
    private class Card(var key: String, val view: View, var entry: Entry?) {
        var image: ImageView? = null
        var poster: PosterCard? = null
        var pending = false
        var repaint: (Boolean) -> Unit = {}
    }

    private class Row(
        val key: String,
        val block: LinearLayout,
        val horizontal: HorizontalScrollView,
        val cards: MutableList<Card>,
        val line: LinearLayout,
        val slotWidth: Int
    )

    private data class PendingCards(
        val shelf: Shelf,
        val row: Row,
        val start: Int,
        val ticket: Int,
    )

    private fun dp(value: Number) = context.tvDp(value)

    private fun releaseCards() {
        cards.values.forEach { card -> card.poster?.releaseCover() }
    }

    private val scroll = ScrollView(context).apply {
        isVerticalScrollBarEnabled = false
        clipChildren = false
        clipToPadding = false
        focusBleed()
        onScrollYChanged { y -> if (!restoring) onScroll?.invoke(y) }
    }
    private val scrollHost = context.tvScrollHost(scroll)
    private val contents = LinearLayout(context).apply {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
    }
    private val rows = mutableListOf<Row>()

    private val cards = linkedMapOf<String, Card>()
    private var shelves = emptyList<Shelf>()
    private var lastFocus = ""
    private var lastRow: String? = null
    private var restoring = false
    private var revision = 0
    private val pendingRows = ArrayDeque<Shelf>()
    private val pendingCards = ArrayDeque<PendingCards>()
    private var pendingCardsScheduled = false
    private var pendingPosition: Position? = null
    private var restoredScrollY = -1
    private var compact = false

    var onScroll: ((Int) -> Unit)? = null

    var onHeadUp: (() -> Boolean)? = null

    var onSettled: ((Int) -> Unit)? = null

    fun renderCompact(shelves: List<Shelf>, focus: String, requestFocus: Boolean) {
        compact = true
        this.shelves = shelves
        revision++
        val ticket = revision
        restoring = false
        releaseCards()
        contents.removeAllViews()
        rows.clear()
        cards.clear()
        pendingCards.clear()
        pendingCardsScheduled=false
        lastRow = null
        shelves.filter { it.entries.isNotEmpty() }.forEach { shelf ->
            val block = LinearLayout(context).apply {
                orientation = VERTICAL
                clipChildren = false
                clipToPadding = false
            }
            block.addView(SectionHeading(context, shelf.title), LinearLayout.LayoutParams(-1, -2))
            val horizontal = HorizontalScrollView(context).apply {
                isHorizontalScrollBarEnabled = false
                clipChildren = false
                clipToPadding = false
                setPadding(dp(AppConfig.Ui.Tv.PAD_XXS), 0, dp(AppConfig.Ui.Tv.PAD_XXS), 0)
            }
            val line = LinearLayout(context).apply {
                orientation = HORIZONTAL
                gravity = Gravity.TOP
                clipChildren = false
                clipToPadding = false
            }
            horizontal.addView(line)
            block.addView(horizontal, LinearLayout.LayoutParams(-1, -2))
            val slotWidth = slotWidth()
            val rowCards = mutableListOf<Card>()
            shelf.entries.forEach { addCard(shelf, line, rowCards, it, null, ticket, slotWidth) }
            contents.addView(block, LinearLayout.LayoutParams(-1, -2))
            rows += Row(shelf.key, block, horizontal, rowCards, line, slotWidth)
        }
        rows.forEachIndexed { i, row ->
            row.cards.forEachIndexed { j, card ->
                card.view.nextFocusLeftId = row.cards[(j - 1).coerceAtLeast(0)].view.id
                card.view.nextFocusRightId = row.cards[(j + 1).coerceAtMost(row.cards.lastIndex)].view.id
                card.view.nextFocusUpId =
                    if (i == 0) top.id else rows[i - 1].cards[j.coerceAtMost(rows[i - 1].cards.lastIndex)].view.id
                card.view.nextFocusDownId =
                    if (i == rows.lastIndex) card.view.id
                    else rows[i + 1].cards[j.coerceAtMost(rows[i + 1].cards.lastIndex)].view.id
            }
        }
        val target = target(focus, null)
        if (requestFocus) target.requestFocus()
        post layout@{
            if (revision != ticket) return@layout
            loadNearbySelection()
        }
    }

    init {
        orientation = VERTICAL
        clipChildren = false
        clipToPadding = false
        scroll.addView(contents)
        addView(scrollHost, LinearLayout.LayoutParams(-1, 0, 1f))
    }

    fun capturePosition(): Position {
        val key = findFocus()?.tag?.toString()?.takeIf { it in cards } ?: lastFocus
        val row = rows.indexOfFirst { item -> item.cards.any { it.key == key } }
        val column = rows.getOrNull(row)?.cards?.indexOfFirst { it.key == key } ?: 0
        return Position(
            key,
            rows.getOrNull(row)?.key,
            column.coerceAtLeast(0),
            row.coerceAtLeast(0),
            scroll.scrollY,
            rows.associate { it.key to it.horizontal.scrollX }
        )
    }

    fun refreshEntries(next: List<Shelf>): List<String> {
        val wanted = next.flatMap { shelf -> shelf.entries.map { shelf.key to it } }
        val missing = mutableListOf<String>()
        for ((shelfKey, entry) in wanted) {
            if (updateEntry(shelfKey, entry)) continue
            val at = pendingRows.indexOfFirst { it.key == shelfKey }
            if (at >= 0) {
                val shelf = pendingRows[at]
                pendingRows[at] = shelf.copy(entries = shelf.entries.map { if (it.series.id == entry.series.id) entry else it })
                continue
            }
            var pendingUpdated = false
            for (index in pendingCards.indices) {
                val pending = pendingCards[index]
                if (pending.shelf.key != shelfKey) continue
                val entryAt = pending.shelf.entries.indexOfFirst { it.series.id == entry.series.id }
                if (entryAt < pending.start) continue
                val shelf = pending.shelf.copy(
                    entries = pending.shelf.entries.map {
                        if (it.series.id == entry.series.id) entry else it
                    },
                )
                pendingCards[index] = pending.copy(shelf = shelf)
                pendingUpdated = true
            }
            if (pendingUpdated) continue
            missing += "$shelfKey:${entry.series.id}"
        }
        return missing
    }

    fun cardKeys(): Set<String> = buildSet {
        addAll(cards.keys)
        pendingRows.forEach { shelf ->
            shelf.entries.forEach { add("${shelf.key}:${it.series.id}") }
            if (shelf.more != null) add("${shelf.key}:more")
        }
        // 首屏为了尽快落焦点会先只建 1~6 张，其余卡片在 pendingCards 里逐帧补齐。
        // 网络回包可能正好落在这个窗口里；若这里漏掉待建卡片，结构比较会误判成
        // “网络数据变了”，触发整页 updateShelves()，表现就是冷启动列表闪第二次。
        pendingCards.forEach { pending ->
            pending.shelf.entries.drop(pending.start).forEach {
                add("${pending.shelf.key}:${it.series.id}")
            }
            if (pending.shelf.more != null) add("${pending.shelf.key}:more")
        }
    }

    fun scrollY(): Int = scroll.scrollY

    fun focusedRowIndex(): Int = rows.indexOfFirst { row -> row.cards.any { it.view.hasFocus() } }

    fun updateShelves(next: List<Shelf>, requestFocus: Boolean = hasFocus()) {
        val position = capturePosition()
        render(next, position.focus, requestFocus, position)
    }

    /**
     * 数据刷新时**就地重绑**当前剧架，不拆视图、不重建卡片。
     *
     * 首页冷启动是「先铺本机快照，网络回包再换一批」：两次数据的**栏目和卡片数完全一样**
     * （八个榜单各 10 张），差的只是每张卡绑的是哪一部剧。旧实现按「剧 ID 集合」判结构，
     * 只要有任意一部换了就整页 `removeAllViews()` 重铺——用户看到的就是
     * 「卡片全消失，再一张张长回来」，封面还要重新解码。
     *
     * 这里按位置重绑：视图、焦点、滚动位置、封面位图都留着，
     * 只有内容真的变了的那几张卡会换文案与封面（封面地址没变的卡连解码都省了，
     * 见 `PosterCardView.setCover` 的同地址短路）。还没建完的卡片（逐帧补齐窗口）
     * 直接换掉待建数据，位置不变。
     *
     * 返回 false 表示结构对不上（栏目增删、卡片数变少），调用方退回 [updateShelves]。
     */
    fun rebindShelves(next: List<Shelf>): Boolean {
        if (next.isEmpty() || rows.size > next.size) return false
        // 还没建的那几栏必须真的在待建队列里；队列被清过（视图已脱离窗口）就交给整页重建。
        if (rows.size < next.size && pendingRows.isEmpty()) return false
        // 已经建出来的那几栏必须和新数据一一对应（栏目顺序固定，见 `HomeLayout.columns`）。
        // 栏目名被「界面定制」改过时也退回整页重建：就地重绑只换卡片，不会刷新标题。
        for (index in rows.indices) {
            if (rows[index].key != next[index].key) return false
            if (shelves.getOrNull(index)?.title != next[index].title) return false
        }
        // 目标卡片数不能少于已经建出来的：多出来的只能是行末底板，那种情形交给整页重建。
        for (index in rows.indices) {
            val shelf = next[index]
            val want = shelf.entries.size + if (shelf.more != null) 1 else 0
            if (rows[index].cards.size > want) return false
        }
        // 1) 已经建好的卡片按位置重绑。
        for (index in rows.indices) {
            val row = rows[index]
            val shelf = next[index]
            val posters = minOf(row.cards.size, shelf.entries.size)
            for (column in 0 until posters) rebindCard(row.cards[column], shelf, shelf.entries[column])
        }
        // 2) 还没建完的卡片换成新数据：位置与数量都不变，只是绑的剧换了。
        //    冷启动时网络回包经常正好落在「逐帧补齐」这个窗口里，少了这一步就只能退回整页重建。
        if (pendingCards.isNotEmpty()) {
            val replaced = pendingCards.map { pending ->
                next.firstOrNull { it.key == pending.shelf.key }?.let { pending.copy(shelf = it) } ?: pending
            }
            pendingCards.clear()
            pendingCards.addAll(replaced)
        }
        if (pendingRows.isNotEmpty()) {
            pendingRows.clear()
            pendingRows.addAll(next.drop(rows.size))
        }
        shelves = next
        wireFocus()
        loadNearbySelection()
        return true
    }

    private fun rebindCard(card: Card, shelf: Shelf, entry: Entry) {
        val oldKey = card.key
        val newKey = "${shelf.key}:${entry.series.id}"
        card.entry = entry
        card.key = newKey
        card.view.tag = newKey
        card.poster?.bind(
            entry.series,
            entry.label,
            badgeFor(entry),
            entry.progress,
            false,
            seasonBadge = true,
            heatServerText = entry.heat,
            preferStatus = shelf.key == "history",
            hideTags = shelf.key == "history",
        )
        if (oldKey != newKey) {
            cards.remove(oldKey)
            cards[newKey] = card
            if (lastFocus == oldKey) lastFocus = newKey
        }
    }

    fun updateEntry(shelfKey: String, entry: Entry): Boolean {
        val card = cards["$shelfKey:${entry.series.id}"] ?: return false
        card.entry = entry
        card.poster?.let { poster ->
            poster.title.text = entry.series.title
            poster.setStatus(entry.label)
            poster.setProgress(entry.progress)
            poster.setCover(entry.series.cover)
            poster.setTags(if(shelfKey=="history") "" else entry.series.tags)
            poster.setEpisodeBadge(entry.series.episodeCount)
        }
        card.view.contentDescription = listOf(
            shelves.firstOrNull { it.key == shelfKey }?.title.orEmpty(),
            entry.series.title,
            entry.label
        ).filter { it.isNotBlank() }.joinToString("，")
        shelves = shelves.map { shelf ->
            if (shelf.key == shelfKey)
                shelf.copy(entries = shelf.entries.map { if (it.series.id == entry.series.id) entry else it })
            else shelf
        }
        loadNearbySelection()
        return true
    }

    fun reloadArtwork() {
        loadNearbySelection()
    }

    private var suspendedAny = false

    fun suspendCoversOutside(rect: android.graphics.Rect): Int {
        var count = 0
        cards.values.forEach { card ->
            val image = card.image ?: return@forEach
            val poster = card.poster ?: return@forEach
            if (image.getGlobalVisibleRect(rect)) return@forEach
            if (poster.suspendCover()) count++
        }
        if (count > 0) suspendedAny = true
        return count
    }

    fun resumeCoversInside(rect: android.graphics.Rect): Int {
        var count = 0
        cards.values.forEach { card ->
            val poster = card.poster ?: return@forEach
            if (!poster.coverSuspended) return@forEach
            val image = card.image ?: return@forEach
            if (image.getGlobalVisibleRect(rect) && poster.resumeCover()) count++
        }
        return count
    }

    fun suspendedCoverCount(): Int = cards.values.count { it.poster?.coverSuspended == true }

    private fun resumeVisibleCovers() {
        if (!suspendedAny) return
        val rect = android.graphics.Rect()
        resumeCoversInside(rect)
        if (suspendedCoverCount() == 0) suspendedAny = false
    }

    fun render(
        shelves: List<Shelf>,
        focus: String,
        requestFocus: Boolean,
        position: Position? = null
    ) {
        val previous = position ?: if (rows.isNotEmpty()) capturePosition() else null
        pendingPosition = previous
        compact = false
        this.shelves = shelves
        revision++
        val ticket = revision
        restoring = true
        pendingRows.clear()
        pendingCards.clear()
        pendingCardsScheduled=false
        releaseCards()
        contents.removeAllViews()
        rows.clear()
        cards.clear()
        lastRow = null

        val visible = shelves.filter { it.entries.isNotEmpty() || it.more != null }
        val preferred = previous?.focus?.takeIf { it.isNotBlank() }
            ?: focus.ifBlank { previous?.focus.orEmpty() }
        val focusRow = visible.indexOfFirst { shelf ->
            shelf.entries.any { it.series.id == preferred || "${shelf.key}:${it.series.id}" == preferred }
        }
        val firstBatch = maxOf(HOME_FIRST_BATCH, focusRow + 1).coerceAtMost(visible.size)
        visible.take(firstBatch).forEach { shelf -> buildShelf(shelf, ticket) }

        if (cards.isEmpty() && visible.isEmpty())
            contents.addView(
                context.tvText("还没有本机记录，热门剧加载后可选择观看。", 16f, TvStyle.textDim)
                    .apply { setPadding(0, dp(AppConfig.Ui.Tv.PAD_20), 0, dp(AppConfig.Ui.Tv.PAD_20)) },
                LinearLayout.LayoutParams(-1, -2)
            )
        wireFocus()
        top.nextFocusDownId = firstId()

        val target = target(preferred, previous)
        if (requestFocus) target.requestFocus()
        pendingRows.addAll(visible.drop(firstBatch))
        if (pendingRows.isNotEmpty()) post { buildNextBatch(ticket) }
        schedulePendingCards(ticket)
        post layout@{
            if (revision != ticket) return@layout
            fitArtwork()
            post restore@{
                if (revision != ticket) return@restore
                if (previous != null) restoreOffsets(previous)
                restoring = false
                if (requestFocus && previous == null)
                    rows.firstOrNull { row -> row.cards.any { it.view === target } }?.let { revealSelection(it) }
                if (requestFocus && rows.none { row -> row.cards.any { it.view.hasFocus() } }) target.requestFocus()
                rows.firstOrNull { row -> row.cards.any { it.view.hasFocus() } }?.let { revealSelection(it) }
                scroll.post {
                    if (revision != ticket) return@post
                    rows.firstOrNull { row -> row.cards.any { it.view.hasFocus() } }?.let { revealSelection(it) }
                }
                loadNearbySelection()
                onSettled?.invoke(scroll.scrollY)
                scroll.post { if (revision == ticket) onSettled?.invoke(scroll.scrollY) }
            }
        }
    }

    private fun buildShelf(shelf: Shelf, ticket: Int) {
        val block = LinearLayout(context).apply {
            orientation = VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        block.addView(
            SectionHeading(context, shelf.title),
            LinearLayout.LayoutParams(-1, -2)
        )
        val horizontal = HorizontalScrollView(context).apply {
            isHorizontalScrollBarEnabled = false
            clipChildren = false
            clipToPadding = false
            setPadding(dp(AppConfig.Ui.Tv.PAD_XS), dp(AppConfig.Ui.Tv.PAD_XXS), dp(AppConfig.Ui.Tv.PAD_XS), dp(AppConfig.Ui.Tv.PAD_XXS))
        }
        val line = LinearLayout(context).apply {
            orientation = HORIZONTAL
            gravity = Gravity.TOP
            clipChildren = false
            clipToPadding = false
        }
        horizontal.addView(line)
        block.addView(horizontal, LinearLayout.LayoutParams(-1, -2))
        val slotWidth = slotWidth()
        val rowCards = mutableListOf<Card>()
        // 第一栏先只建 1 张，先让页面和焦点落下来；其余卡片按帧补齐。
        // 后面的栏位已经不在首屏阻塞路径上，可以一次建满当前可见列数。
        val initialLimit=if(rows.isEmpty()) HOME_FIRST_CARDS else columns.coerceIn(4,8)
        val initialCards=minOf(shelf.entries.size,initialLimit)
        shelf.entries.take(initialCards).forEach { addCard(shelf, line, rowCards, it, null, ticket, slotWidth) }
        if(initialCards>=shelf.entries.size) {
            shelf.more?.let { action -> addCard(shelf, line, rowCards, null, action, ticket, slotWidth) }
        }
        contents.addView(
            block,
            LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(AppConfig.Ui.Tv.PAD_XS) }
        )
        val row = Row(shelf.key, block, horizontal, rowCards, line, slotWidth)
        rows += row
        if(initialCards<shelf.entries.size) {
            pendingCards.add(PendingCards(shelf,row,initialCards,ticket))
        }
        pendingPosition?.horizontal?.get(shelf.key)?.let { x -> restoreRowOffset(row, x, ticket) }
    }

    private fun appendNextCard(ticket: Int) {
        if(revision!=ticket) return
        val pending=pendingCards.removeFirstOrNull() ?: return
        if(pending.start<pending.shelf.entries.size) {
            val entry=pending.shelf.entries[pending.start]
            addCard(
                pending.shelf,
                pending.row.line,
                pending.row.cards,
                entry,
                null,
                ticket,
                pending.row.slotWidth,
            )
            val next=pending.start+1
            if(next<pending.shelf.entries.size || pending.shelf.more!=null) {
                pendingCards.addFirst(pending.copy(start=next))
            }
        } else {
            pending.shelf.more?.let { action ->
                addCard(
                    pending.shelf,
                    pending.row.line,
                    pending.row.cards,
                    null,
                    action,
                    ticket,
                    pending.row.slotWidth,
                )
            }
        }
        wireFocus()
        if(pendingCards.isNotEmpty()) {
            schedulePendingCards(ticket)
        } else {
            fitArtwork()
            loadNearbySelection()
        }
    }

    private fun buildNextBatch(ticket: Int) {
        if (revision != ticket || pendingRows.isEmpty()) return
        if (!attachedToWindow) { pendingRows.clear(); return }
        val budget = if (TvStyle.animate) HOME_BATCH_BUDGET_MS else HOME_BATCH_BUDGET_LOW_RAM_MS
        val deadline = android.os.SystemClock.uptimeMillis() + budget
        while (pendingRows.isNotEmpty()) {
            buildShelf(pendingRows.removeFirst(), ticket)
            if (android.os.SystemClock.uptimeMillis() >= deadline) break
        }
        wireFocus()
        schedulePendingCards(ticket)
        if (pendingRows.isNotEmpty()) {
            loadNearbySelection()
            post { buildNextBatch(ticket) }
        } else {
            fitArtwork()
            loadNearbySelection()
            val settled = pendingPosition
            settled?.let { position ->
                if (scroll.scrollY == restoredScrollY && scroll.scrollY != position.vertical)
                    scroll.scrollTo(0, position.vertical)
                rows.forEach { row -> restoreRowOffset(row, position.horizontal[row.key] ?: 0, ticket) }
                rows.firstOrNull { row -> row.cards.any { it.view.hasFocus() } }?.let { revealSelection(it) }
            }
            pendingPosition = null
            onSettled?.invoke(scroll.scrollY)
        }
    }

    private fun schedulePendingCards(ticket: Int) {
        if(pendingCardsScheduled || pendingCards.isEmpty()) return
        pendingCardsScheduled=true
        post {
            pendingCardsScheduled=false
            appendNextCard(ticket)
        }
    }

    private fun wireFocus() {
        rows.forEachIndexed { i, row ->
            row.cards.forEachIndexed { j, card ->
                card.view.nextFocusLeftId = row.cards[(j - 1).coerceAtLeast(0)].view.id
                card.view.nextFocusRightId = row.cards[(j + 1).coerceAtMost(row.cards.lastIndex)].view.id
                card.view.nextFocusUpId =
                    if (i == 0) top.id
                    else rows[i - 1].cards[j.coerceAtMost(rows[i - 1].cards.lastIndex)].view.id
                card.view.nextFocusDownId =
                    if (i == rows.lastIndex) card.view.id
                    else rows[i + 1].cards[j.coerceAtMost(rows[i + 1].cards.lastIndex)].view.id
            }
        }
        top.nextFocusDownId = firstId()
    }

    fun firstId() = rows.firstOrNull()?.cards?.firstOrNull()?.view?.id ?: top.id

    fun firstCard() = rows.firstOrNull()?.cards?.firstOrNull()?.view

    /** 页面重建后把上键出口换到新的顶部导航。 */
    fun rebindTop(next: View) {
        top=next
        top.nextFocusDownId=firstId()
        rows.firstOrNull()?.cards?.forEach { card ->
            card.view.nextFocusUpId=top.id
        }
    }

    /** 增量卡片和剧架都补齐后，才可以跨页面复用。 */
    fun isFullyBuilt(): Boolean = pendingRows.isEmpty() && pendingCards.isEmpty()

    private fun contentWidth() =
        (resources.displayMetrics.widthPixels - 2 * inset - 2 * dp(AppConfig.Ui.Tv.PAD_XS))
            .coerceAtLeast(dp(AppConfig.Ui.Tv.HOME_MIN_CONTENT_WIDTH))

    private fun shelfGap(): Int =
        // 卡片之间保留 8dp 间距，让新拟态柔和投影彼此错开不粘连。
        dp(CardContainers.shelf(columns.coerceIn(4, 8), AppConfig.Ui.Tv.GAP_TIGHT, cardSpec.spacing).gapDp)

    private fun slotWidth(): Int {
        val gap = shelfGap()
        val count = columns.coerceIn(4, 8)
        return ((contentWidth() - gap * (count - 1)) / count).coerceAtLeast(dp(AppConfig.Ui.Tv.HOME_MIN_CARD_WIDTH))
    }

    private fun textScale(width: Int = slotWidth()): Float {
        val gap = shelfGap()
        val base = ((contentWidth() - gap * (GRID_COLUMNS_DEFAULT - 1)) /
            GRID_COLUMNS_DEFAULT).coerceAtLeast(dp(AppConfig.Ui.Tv.DETAIL_POSTER_MIN))
        return (width.toFloat() / base).coerceIn(0.85f, 1.45f)
    }

    private fun slotHeight(width: Int): Int {
        val inner = (width - dp(2 * TV_CARD_BAND_DP + AppConfig.Ui.Tv.GAP_TIGHT)).coerceAtLeast(dp(AppConfig.Ui.Tv.DETAIL_POSTER_MIN))
        return (inner / cardSpec.posterAspect).toInt()
    }

    private fun badgeFor(entry: Entry): String {
        if (entry.series.upcoming && entry.badge.isBlank()) return "预告"
        val badge = entry.badge.trim()
        if (badge.isBlank()) return ""
        return if (badge.length <= 9) badge else badge.take(8) + "…"
    }

    private fun addCard(
        shelf: Shelf,
        line: LinearLayout,
        rowCards: MutableList<Card>,
        entry: Entry?,
        moreAction: (() -> Unit)?,
        ticket: Int,
        slotWidth: Int
    ) {
        val key = if (entry != null) "${shelf.key}:${entry.series.id}" else "${shelf.key}:more"
        val height = slotHeight(slotWidth)
        val card =
            if (entry == null) moreCard(key, height)
            else posterCard(
                key,
                height,
                entry,
                preferStatus = shelf.key == "history",
                hideTags = shelf.key == "history",
            )
        val view = card.view
        // 所有回调都读 `card.key` 而不是这里捕获的 `key`：数据刷新时 [rebindShelves]
        // 会把同一张卡片重绑到另一部剧，捕获的旧键会让「记住焦点」「长按菜单」落到上一部。
        view.tag = card.key
        view.setOnFocusChangeListener { _, focused ->
            card.poster?.setFocused(focused)
            card.repaint(focused)
            if (focused) {
                lastFocus = card.key
                remember(card.key)
                if (!restoring) {
                    loadNearbySelection()
                    if (lastRow != shelf.key)
                        scroll.post {
                            if (!(revision == ticket && view.hasFocus())) return@post
                            reveal(blockOf(shelf.key), smooth = TvStyle.animate)
                        }
                }
                lastRow = shelf.key
            }
        }
        view.setOnClickListener {
            lastFocus = card.key
            remember(card.key)
            card.entry?.let { open(it.series, it.resume) } ?: moreAction?.invoke()
        }
        view.setOnKeyListener { _, code, event ->
            if (code != KeyEvent.KEYCODE_DPAD_UP || event.action != KeyEvent.ACTION_DOWN) false
            else {
                val first = rows.firstOrNull() ?: return@setOnKeyListener false
                if (first.key != shelf.key) false
                else {
                    lastFocus = card.key
                    remember(card.key)
                    onHeadUp?.invoke() ?: false
                }
            }
        }
        if (entry != null) {
            view.setOnLongClickListener {
                lastFocus = card.key
                remember(card.key)
                card.entry?.let { actions(it.series, view, shelf.key) }
                true
            }
            view.setOnKeyListener { target, code, event ->
                when {
                    code == KeyEvent.KEYCODE_MENU -> {
                        if (event.action == KeyEvent.ACTION_UP) {
                            lastFocus = card.key
                            remember(card.key)
                            card.entry?.let { actions(it.series, target, shelf.key) }
                        }
                        true
                    }
                    code == KeyEvent.KEYCODE_DPAD_RIGHT && event.action == KeyEvent.ACTION_DOWN &&
                        event.repeatCount == 0 && rowCards.lastOrNull { it.entry != null } === card ->
                        shelves.firstOrNull { it.key == shelf.key }?.more?.let { go ->
                            lastFocus = card.key
                            remember(card.key)
                            go()
                            true
                        } ?: false
                    else -> false
                }
            }
        }
        line.addView(view, LinearLayout.LayoutParams(slotWidth, -2).apply {
            rightMargin = shelfGap()
        })
        rowCards += card
        cards[key] = card
    }

    private fun blockOf(shelfKey: String): View =
        rows.firstOrNull { it.key == shelfKey }?.block ?: contents

    private fun moreCard(key: String, height: Int): Card {
        val band = context.tvDp(TV_CARD_BAND_DP)
        val plate = FrameLayout(context).apply {
            isFocusable = true
            isFocusableInTouchMode = true
            id = View.generateViewId()
            clipChildren = false
            clipToPadding = false
            setPadding(band, band, band, band)
        }
        val plateBg = TvStyle.soft(
            context, TvStyle.surface, cardSpec.cornerRadiusDp, TV_CARD_BAND_DP, SoftStyle.RAISED,
            depth = 1.2f, heavy = true
        )
        plate.background = plateBg
        val stack = context.tvColumn().apply { gravity = Gravity.CENTER }
        val scale = textScale()
        stack.addView(context.tvText("›", 44f * scale, TvStyle.textDim, bold = true))
        stack.addView(
            context.tvText("查看全部", 14f * scale, TvStyle.textDim),
            LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(AppConfig.Ui.Tv.PAD_XXS) }
        )
        plate.addView(stack, FrameLayout.LayoutParams(-1, height, Gravity.CENTER))
        paintMore(plate, plateBg, false)
        return Card(key, plate, null).apply {
            repaint = { focused -> paintMore(plate, plateBg, focused) }
        }
    }

    private fun paintMore(plate: FrameLayout, background: com.hgtv.star.shared.ui.SoftDrawable, focused: Boolean) {
        background.restyle(
            fill = if (focused) TvStyle.surfaceHigh else TvStyle.surface,
            ring = if (focused) TvStyle.cardFocusRing else Color.TRANSPARENT,
            ringWidth = if (focused) context.tvDp(TvStyle.RING).toFloat() else 0f,
            glow = if (focused) TvStyle.litGlow else Color.TRANSPARENT,
            depth = if (focused) 1.35f else 1f
        )
        TvStyle.focus(plate, focused)
    }

    private fun posterCard(
        key: String,
        height: Int,
        entry: Entry,
        preferStatus: Boolean = false,
        hideTags: Boolean = false,
    ): Card {
        val poster = PosterCard(context, height, loadCover, textScale())
        poster.bind(entry.series, entry.label, badgeFor(entry), entry.progress, false,
            seasonBadge = true, heatServerText = entry.heat, preferStatus = preferStatus, hideTags = hideTags)
        return Card(key, poster, entry).apply {
            this.poster = poster
            image = poster.image
        }
    }

    private fun target(key: String, position: Position?): View {
        cards[key]?.let { return it.view }
        if (key.isNotBlank()) {
            position?.let { p ->
                rows.firstOrNull { it.key == p.shelf }
                    ?.cards?.firstOrNull { it.entry?.series?.id == key }
                    ?.let { return it.view }
            }
            cards.values.firstOrNull { it.entry?.series?.id == key }?.let { return it.view }
        }
        if (position != null) {
            val row = rows.firstOrNull { it.key == position.shelf }
                ?: rows.getOrNull(position.row.coerceAtMost(rows.lastIndex))
            row?.cards?.getOrNull(position.column.coerceAtMost(row.cards.lastIndex))?.let { return it.view }
        }
        return cards.values.firstOrNull()?.view ?: top
    }

    private fun restoreOffsets(position: Position, attempt: Int = 0) {
        rows.forEach { row -> restoreRowOffset(row, position.horizontal[row.key] ?: 0, revision) }
        scroll.scrollTo(0, position.vertical)
        restoredScrollY = scroll.scrollY
        val clamped = position.vertical > 0 && scroll.scrollY == 0 && contents.height <= 0
        val horizontalPending = rows.any { row ->
            val want = position.horizontal[row.key] ?: 0
            want > 0 && row.horizontal.width > 0 && row.horizontal.scrollX != want
        }
        if ((clamped || horizontalPending) && attempt < 3) {
            val ticket = revision
            scroll.post { if (revision == ticket) restoreOffsets(position, attempt + 1) }
        }
        rows.firstOrNull { row -> row.cards.any { it.view.hasFocus() } }?.let { revealSelection(it) }
    }

    private fun restoreRowOffset(row: Row, want: Int, ticket: Int) {
        if (want <= 0) return
        val apply = {
            if (revision == ticket && row.horizontal.width > 0) {
                row.horizontal.scrollTo(want, 0)
                if (row.horizontal.scrollX != want) row.horizontal.post {
                    if (revision == ticket && row.horizontal.width > 0) row.horizontal.scrollTo(want, 0)
                }
            }
        }
        if (row.horizontal.laidOut && row.horizontal.width > 0) apply()
        else row.horizontal.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(
                v: View, left: Int, top: Int, right: Int, bottom: Int,
                oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int
            ) {
                if (right - left <= 0) return
                v.removeOnLayoutChangeListener(this)
                apply()
            }
        })
    }

    private fun revealSelection(row: Row, attempt: Int = 0) {
        val card = row.cards.firstOrNull { it.view.hasFocus() }?.view
        val horizontal = row.horizontal
        if (card != null && horizontal.width <= 0) {
            if (attempt < 2) {
                val ticket = revision
                horizontal.post { if (revision == ticket) revealSelection(row, attempt + 1) }
            }
        } else if (card != null) {
            val left = horizontal.scrollX
            val right = left + horizontal.width - horizontal.paddingRight
            val target = when {
                card.left < left -> card.left
                card.right > right -> card.right - horizontal.width + horizontal.paddingRight
                else -> left
            }
            if (target != left) horizontal.scrollTo(target.coerceAtLeast(0), 0)
        }
        reveal(row.block, false)
    }

    private fun reveal(block: View, smooth: Boolean = true) {
        val target = if (smooth) block.top else when {
            block.top < scroll.scrollY -> block.top
            block.bottom > scroll.scrollY + scroll.height ->
                if (block.height >= scroll.height) block.top else block.bottom - scroll.height
            else -> scroll.scrollY
        }.coerceAtLeast(0)
        if (target != scroll.scrollY) {
            if (smooth) scroll.smoothScrollTo(0, target) else scroll.scrollTo(0, target)
        }
    }

    private fun loadNearbySelection() {
        if (restoring) return
        resumeVisibleCovers()
        val row = rows.indexOfFirst { it.cards.any { card -> card.key == lastFocus } }.coerceAtLeast(0)
        val column = rows.getOrNull(row)?.cards?.indexOfFirst { it.key == lastFocus }?.coerceAtLeast(0) ?: 0
        rows.getOrNull(row)?.cards?.let { items ->
            for (index in (column - 1).coerceAtLeast(0)..(column + 6).coerceAtMost(items.lastIndex))
                requestCover(items[index])
        }
        rows.getOrNull(row + 1)?.cards?.forEach(::requestCover)
        rows.getOrNull(row + 2)?.cards?.take(6)?.forEach(::requestCover)
    }

    private fun requestCover(card: Card) {
        val image = card.image ?: return
        if (card.poster?.coverSuspended == true) return
        if (card.pending || card.entry?.series?.cover.isNullOrBlank()) return
        val ticket = revision
        fun start() {
            card.pending = false
            if (ticket != revision || !image.attachedToWindow || image.width <= 0 || image.height <= 0) return
            loadCover(image, card.entry!!.series.cover)
        }
        if (image.laidOut && !image.isLayoutRequested) start()
        else {
            card.pending = true
            image.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
                override fun onLayoutChange(
                    v: View, left: Int, top: Int, right: Int, bottom: Int,
                    oldLeft: Int, oldTop: Int, oldRight: Int, oldBottom: Int
                ) {
                    image.removeOnLayoutChangeListener(this)
                    start()
                }
            })
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        post { reloadArtwork() }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        if (w != oldw) post {
            fitArtwork()
            loadNearbySelection()
        }
    }

    private fun fitArtwork(retry: Boolean = true) {
        if (compact || height <= 0) return
        if (retry && rows.any { it.block.getChildAt(0).measuredHeight <= 0 }) {
            post { fitArtwork(false) }
            return
        }
        rows.forEach { row ->
            row.cards.forEach { card ->
                card.poster?.resizePoster(slotHeight(row.slotWidth))
            }
        }
    }
}

/**
 * 首屏同步构建的剧架数。
 *
 * 低配电视上一个剧架包含十张海报卡，三栏一起建会让返回首页的主线程停顿两秒以上。
 * 先同步建第一栏让页面立即可见，其余栏由 [HomeScreen.buildNextBatch] 按帧预算补齐。
 */
private const val HOME_FIRST_BATCH = com.hgtv.star.core.AppConfig.Ui.HOME_FIRST_BATCH
private const val HOME_FIRST_CARDS = com.hgtv.star.core.AppConfig.Ui.HOME_FIRST_CARDS

private const val HOME_BATCH_BUDGET_MS = com.hgtv.star.core.AppConfig.Ui.HOME_BATCH_BUDGET_MS
private const val HOME_BATCH_BUDGET_LOW_RAM_MS = com.hgtv.star.core.AppConfig.Ui.HOME_BATCH_BUDGET_LOW_RAM_MS
