// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone

import com.hgtv.star.shared.ui.UiText
import com.hgtv.star.shared.content.uiContent
import android.os.Bundle
import android.text.Editable
import android.text.InputType
import android.text.TextWatcher
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.CatalogPage
import com.hgtv.star.core.SearchSource
import com.hgtv.star.core.SearchSuggestion
import com.hgtv.star.phone.ui.PhoneChipRow
import com.hgtv.star.phone.ui.PhoneControls
import com.hgtv.star.phone.ui.PhoneDimen
import com.hgtv.star.phone.ui.PhoneGlyph
import com.hgtv.star.phone.ui.PhoneCardMenu
import com.hgtv.star.phone.ui.PhonePosterFeed
import com.hgtv.star.phone.ui.PhoneSoft.applySoft
import com.hgtv.star.phone.ui.PhoneSoft.applyWell
import com.hgtv.star.phone.ui.PhoneSoft.attachSoftPress
import com.hgtv.star.phone.ui.PhoneStyle
import com.hgtv.star.phone.ui.PhoneType
import com.hgtv.star.phone.ui.applyPhoneNavigationBar
import com.hgtv.star.phone.ui.bindPhoneInsets
import com.hgtv.star.phone.ui.dp
import com.hgtv.star.phone.ui.phoneBottomInsetPx
import com.hgtv.star.phone.ui.phoneEdgeToEdge
import com.hgtv.star.phone.ui.phoneNavigationBarUsesLightIcons
import com.hgtv.star.phone.ui.phoneSize
import com.hgtv.star.shared.feature.search.SearchController
import com.hgtv.star.shared.content.ContentService
import com.hgtv.star.shared.ui.SoftStyle
import com.hgtv.star.shared.nav.Route
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 搜索页：输入框 + 提示区 + 两列结果。
 *
 * ## 提示区（与 TV 端同一套语义）
 *
 * | 输入框 | 提示区内容 |
 * | --- | --- |
 * | 空 | 本机搜索记录在前，热门搜索在后 |
 * | 有字 | 服务端联想词（边打字边发，去抖 220ms） |
 * | 已经在看结果 | 整块收起，把屏幕让给结果 |
 *
 * 与 TV 的差别只有版式：电视是输入框下面**一行**横向芯片，手机是**换行铺开**的芯片
 * （一行放不下要横着蹭，用户看不到还有多少），联想词是竖排列表（手指从上往下扫比横着划准）。
 *
 * 点任意一枚 = 用这个词搜索，不直接跳详情：那一区叫「搜索建议」，用户点它想搜这个词，
 * 不是想跳过结果页（与 TV 的 `runSearch` 同一条规则）。
 *
 * ## 数据都走已有的那一份
 *
 * 搜索记录读写 `Library.searches()/rememberSearch()/clearSearches()`，
 * 联想词与热搜词走 `ContentRepository.suggestions()/hotSearches()`，
 * 搜索源跟设置页的 `searchSource`。这些都与 TV 端**同一份落盘值、同一个接口**，没有第二套实现。
 */
class PhoneSearchActivity : PhoneActivity() {

    private lateinit var root: FrameLayout
    private lateinit var input: EditText
    private lateinit var feed: PhonePosterFeed
    private lateinit var hintPanel: ScrollView
    private lateinit var hintColumn: LinearLayout
    private lateinit var historyHeader: LinearLayout
    private lateinit var historyChips: PhoneChipRow
    private lateinit var hotHeader: TextView
    private lateinit var hotChips: PhoneChipRow
    private lateinit var suggestHeader: TextView
    private lateinit var suggestList: LinearLayout

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val searchController by lazy {
        SearchController(
            library = PhoneServices.library(this),
            scope = scope,
            sourceProvider = { uiContent.activeSourceId() },
        )
    }
    private var page = 1
    private var keyword = ""
    /** 已经搜过至少一次：这时提示区收起，结果占满屏幕。 */
    private var showingResults = false
    /** 程序化改输入框内容（点芯片、回填关键词）时不要触发联想请求。 */
    private var suppressWatch = false
    private val source: SearchSource
        get() = runCatching {
            PhoneServices.library(this).takeIf { it.isLoaded }?.searchSource
        }.getOrNull() ?: SearchSource.APP

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        PhoneStyle.ensure(this)
        // 状态栏透明：否则它会用自己的底色盖在页面顶部，与石墨底拼成两条颜色。
        phoneEdgeToEdge()
        applyPhoneNavigationBar(phoneNavigationBarUsesLightIcons())
        buildUi()
        restoreState(savedInstanceState)
        scope.launch {
            searchController.state.collect { state ->
                if (showingResults) return@collect
                val typed = input.text?.toString()?.trim().orEmpty()
                if (typed.isEmpty()) refreshHints() else renderSuggestions(state.suggestions)
            }
        }
        refreshHints()
    }

    /**
     * 转屏 / 改分辨率后把搜索现场接回来。
     *
     * 结果列表走同进程快照（[PhonePosterFeed.Snapshot]），原样铺回、不重新请求；
     * 进程被杀后快照没了，就按 Bundle 里的关键词重搜一次。没提交的输入、
     * 提示区滚动位置也一起恢复。
     */
    private fun restoreState(savedInstanceState: Bundle?) {
        if (savedInstanceState == null) {
            // 冷启动：清掉上一次实例留下的快照，避免误恢复。
            pendingValid = false
            pendingFeed = null
            return
        }
        val usePending = pendingValid
        val savedKeyword = if (usePending) pendingKeyword
            else savedInstanceState.getString(STATE_KEYWORD).orEmpty()
        val savedInput = if (usePending) pendingInput
            else savedInstanceState.getString(STATE_INPUT).orEmpty()
        val savedShowing = if (usePending) pendingShowingResults
            else savedInstanceState.getBoolean(STATE_SHOWING_RESULTS, false)
        val savedFeed = if (usePending) pendingFeed else null
        val savedHintScroll = if (usePending) pendingHintScroll
            else savedInstanceState.getInt(STATE_HINT_SCROLL, 0)
        pendingValid = false
        pendingFeed = null

        if (savedShowing && savedKeyword.isNotBlank()) {
            keyword = savedKeyword
            showingResults = true
            suppressWatch = true
            input.setText(savedInput.ifBlank { savedKeyword })
            input.setSelection(input.text.length)
            suppressWatch = false
            input.clearFocus()
            runCatching {
                (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                    ?.hideSoftInputFromWindow(input.windowToken, 0)
            }
            hintPanel.visibility = View.GONE
            feed.visibility = View.VISIBLE
            if (savedFeed?.loaded == true) {
                feed.restore(savedFeed) { p, _ -> loadSearchPage(p) }
            } else {
                // 进程被杀后只剩关键词：按原词重搜，至少把同一批结果找回来。
                feed.load { p, _ -> loadSearchPage(p) }
            }
            return
        }

        if (savedInput.isNotEmpty()) {
            suppressWatch = true
            input.setText(savedInput)
            input.setSelection(input.text.length)
            suppressWatch = false
            scheduleSuggestions(savedInput)
        }
        if (savedHintScroll > 0) {
            hintPanel.post { hintPanel.scrollTo(0, savedHintScroll) }
        }
    }

    // ---------------------------------------------------------------- 界面

    private fun buildUi() {
        root = FrameLayout(this).apply { setBackgroundColor(PhoneStyle.background) }

        val status = statusBarHeight()
        val compact = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val insetH = dp(PhoneDimen.pageInset(compact))
        // 横屏顶栏尽量矮：上下只留 1 个设计单位的缝。
        val barTopInset = if (compact) 1f else PhoneDimen.GAP_XS
        val barBottomInset = if (compact) 1f else PhoneDimen.GAP_SM
        // 横屏搜索框 / 按钮与热门标签同高；竖屏压到标准行高的 2/3。
        val controlHeightPx = if (compact) hintChipHeightPx() else
            dp(PhoneDimen.rowHeight(false) * 2f / 3f)
        val barContentBottom = status + dp(barTopInset) + controlHeightPx + dp(barBottomInset)
        val bar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(
                insetH,
                status + dp(barTopInset),
                insetH,
                dp(barBottomInset),
            )
        }

        val clearButton = TextView(this).apply {
            text = "✕"
            setTextColor(PhoneStyle.textDim)
            phoneSize(PhoneType.caption(compact))
            gravity = Gravity.CENTER
            visibility = View.GONE
            contentDescription = UiText.get(com.hgtv.star.shared.R.string.ui_0168)
            setPadding(dp(PhoneDimen.GAP_SM), 0, dp(PhoneDimen.GAP_SM), 0)
            setOnClickListener { input.setText("") }
        }

        input = object : EditText(this@PhoneSearchActivity) {
            override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
                // 键盘弹出时返回键会先交给输入法（只收键盘、不到 Activity）。
                // 在 pre-IME 阶段截住，让搜索页无论键盘是否显示都一次返回直接退出。
                if (keyCode == KeyEvent.KEYCODE_BACK) {
                    if (event.action == KeyEvent.ACTION_UP) this@PhoneSearchActivity.finish()
                    return true
                }
                return super.onKeyPreIme(keyCode, event)
            }
        }.apply {
            hint = UiText.get(com.hgtv.star.shared.R.string.ui_0111)
            setHintTextColor(PhoneStyle.textFaint)
            setTextColor(PhoneStyle.text)
            phoneSize(PhoneType.body(compact))
            gravity = Gravity.CENTER_VERTICAL
            setSingleLine()
            background = null
            inputType = InputType.TYPE_CLASS_TEXT
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            setPadding(0, 0, dp(PhoneDimen.GAP_XS), 0)
            setOnEditorActionListener { _, actionId, _ ->
                if (actionId == EditorInfo.IME_ACTION_SEARCH) { search(); true } else false
            }
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun afterTextChanged(s: Editable?) {
                    clearButton.visibility = if (s.isNullOrEmpty()) View.GONE else View.VISIBLE
                    if (suppressWatch) return
                    // 用户改了词：先回到提示区，结果不再占着屏幕（否则「搜过」之后
                    // 再敲字会被旧结果挡住，看不到联想词）。
                    showingResults = false
                    scheduleSuggestions(s?.toString().orEmpty())
                }
            })
        }
        // 新拟态凹陷槽：与登录页单行输入框统一使用 rowHeight + RADIUS_PILL + SOFT_BAND + 搜索前置图标
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            applyWell(PhoneStyle.well, PhoneStyle.RADIUS_PILL, PhoneStyle.SOFT_BAND)
            val iconSize = dp(if (compact) 12 else 14)
            addView(
                PhoneGlyph(this@PhoneSearchActivity, PhoneGlyph.Kind.SEARCH).apply {
                    tint = PhoneStyle.textDim
                },
                LinearLayout.LayoutParams(iconSize, iconSize).apply {
                    leftMargin = dp(PhoneDimen.GAP_SM)
                    rightMargin = dp(PhoneDimen.GAP_SM)
                },
            )
            addView(
                input,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f),
            )
            addView(
                clearButton,
                LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT,
                    ViewGroup.LayoutParams.MATCH_PARENT,
                ),
            )
        }
        bar.addView(box, LinearLayout.LayoutParams(0, controlHeightPx, 1f))

        val searchButton = PhoneControls.pillButton(
            this,
            UiText.get(com.hgtv.star.shared.R.string.ui_0112),
            compact,
            primary = false,
        ) { search() }
        bar.addView(
            searchButton,
            LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT,
                controlHeightPx,
            ).apply { leftMargin = dp(PhoneDimen.GAP_SM) },
        )
        root.addView(bar, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.TOP
        ))

        buildHints()
        root.addView(hintPanel, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ).apply { topMargin = barContentBottom })

        feed = PhonePosterFeed(this).apply {
            // 搜索结果也是海报栅格：列数跟着设置里的「列表每行」，与分类 / 榜单一致。
            applyColumnsFromSettings()
            bottomInset = phoneBottomInsetPx() + dp(AppConfig.Ui.Phone.GAP_MD_DP)
            visibility = View.GONE
            // 点结果先进详情页（与 TV 一致）。
            onOpen = { series ->
                phoneNav().open(Route.Detail(series.id, series.title, series.platformId))
            }
            // 长按：搜索结果同样是「一部剧」，菜单与分类页一致（继续观看 / 收藏 / 稍后看 / 详情）。
            // 收藏 / 稍后看只重绑可见项，不重跑搜索。
            onLongPress = { series ->
                PhoneCardMenu.show(this, series, onItemChanged = { refreshItems() })
            }
        }
        root.addView(feed, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ).apply { topMargin = barContentBottom })
        bar.addOnLayoutChangeListener { _, _, _, _, bottom, _, _, _, _ ->
            if (bottom <= 0) return@addOnLayoutChangeListener
            listOf(hintPanel, feed).forEach { panel ->
                val lp = panel.layoutParams as? FrameLayout.LayoutParams ?: return@forEach
                if (lp.topMargin != bottom) {
                    lp.topMargin = bottom
                    panel.layoutParams = lp
                }
            }
        }

        setContentView(root)
        root.bindPhoneInsets { bottom -> applyBottomInset(bottom) }
        input.requestFocus()
    }

    private fun applyBottomInset(bottomInsetPx: Int) {
        val compact = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val insetH = dp(PhoneDimen.pageInset(compact))
        feed.bottomInset = bottomInsetPx + dp(PhoneDimen.GAP_MD)
        hintColumn.setPadding(insetH, dp(PhoneDimen.GAP_SM), insetH, bottomInsetPx + dp(PhoneDimen.GAP_LG))
    }

    private fun buildHints() {
        val compact = resources.configuration.orientation ==
            android.content.res.Configuration.ORIENTATION_LANDSCAPE
        val insetH = dp(PhoneDimen.pageInset(compact))
        hintColumn = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
            setPadding(insetH, dp(PhoneDimen.GAP_SM), insetH, phoneBottomInsetPx() + dp(PhoneDimen.GAP_LG))
        }

        // —— 最近搜索 ——
        historyHeader = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        historyHeader.addView(TextView(this).apply {
            text = UiText.get(com.hgtv.star.shared.R.string.ui_0133)
            setTextColor(PhoneStyle.textDim)
            phoneSize(PhoneType.caption(compact))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        historyHeader.addView(TextView(this).apply {
            text = UiText.get(com.hgtv.star.shared.R.string.ui_0168)
            setTextColor(PhoneStyle.textFaint)
            phoneSize(PhoneType.caption(compact))
            setPadding(dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_SM), dp(AppConfig.Ui.Phone.PAD_2_DP), dp(PhoneDimen.GAP_SM))
            setOnClickListener {
                searchController.clearHistory()
                refreshHints()
            }
        })
        hintColumn.addView(historyHeader, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(PhoneDimen.GAP_SM); bottomMargin = dp(PhoneDimen.GAP_MD) })

        historyChips = PhoneChipRow(this)
        hintColumn.addView(historyChips, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        // —— 热门搜索（本机还没有记录时铺这一块）——
        hotHeader = TextView(this).apply {
            text = UiText.get(com.hgtv.star.shared.R.string.ui_0169)
            setTextColor(PhoneStyle.textDim)
            phoneSize(PhoneType.caption(compact))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        hintColumn.addView(hotHeader, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(PhoneDimen.GAP_LG); bottomMargin = dp(PhoneDimen.GAP_MD) })

        hotChips = PhoneChipRow(this)
        hintColumn.addView(hotChips, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        // —— 联想词 ——
        suggestHeader = TextView(this).apply {
            text = UiText.get(com.hgtv.star.shared.R.string.ui_0173)
            setTextColor(PhoneStyle.textDim)
            phoneSize(PhoneType.caption(compact))
            setTypeface(typeface, android.graphics.Typeface.BOLD)
        }
        hintColumn.addView(suggestHeader, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6); bottomMargin = dp(6) })

        suggestList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            clipChildren = false
            clipToPadding = false
        }
        hintColumn.addView(suggestList, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ))

        hintPanel = ScrollView(this).apply {
            isFillViewport = false
            overScrollMode = View.OVER_SCROLL_NEVER
            addView(hintColumn, ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }
    }

    // ---------------------------------------------------------------- 提示区

    /**
     * 按「输入框是否为空」重铺提示区。
     *
     * 空 → 本机搜索记录（没有记录时铺热门搜索）；
     * 有字 → 留给联想词（由 [scheduleSuggestions] 填），历史与热搜一起收起来。
     */
    private fun refreshHints() {
        if (showingResults) return
        hintPanel.visibility = View.VISIBLE
        feed.visibility = View.GONE

        val typed = input.text?.toString()?.trim().orEmpty()
        val state = searchController.state.value
        val history = state.history

        val showHistory = typed.isEmpty() && history.isNotEmpty()
        historyHeader.visibility = if (showHistory) View.VISIBLE else View.GONE
        historyChips.visibility = if (showHistory) View.VISIBLE else View.GONE
        if (showHistory) {
            historyChips.setChips(history) { word -> runSearch(word) }
        }

        // 空输入时历史与热门一起出现：历史在前，系统推荐在后。
        val showHot = typed.isEmpty()
        val hot = state.hot
        hotHeader.visibility = if (showHot && (hot.isNotEmpty() || state.hotLoading)) View.VISIBLE else View.GONE
        hotChips.visibility = if (showHot && hot.isNotEmpty()) View.VISIBLE else View.GONE
        if (showHot && hot.isNotEmpty()) {
            hotChips.setChips(hot) { word -> runSearch(word) }
        }
        if (showHot) loadHotSearches()

        val showSuggest = typed.isNotEmpty()
        suggestHeader.visibility = if (showSuggest) View.VISIBLE else View.GONE
        suggestList.visibility = if (showSuggest) View.VISIBLE else View.GONE
    }

    /** 取一次热门搜索（走 [com.hgtv.star.core.ContentRepository.hotSearches]，与 TV 的探针同一个接口）。 */
    private fun loadHotSearches() {
        searchController.loadHot()
    }

    /**
     * 边打字边取联想词（去抖 220ms，与 TV 的 `SUGGEST_DEBOUNCE` 同值）。
     *
     * 清空输入立刻换回历史 / 热搜，不发请求。回包先比对「此刻输入框里的词」，
     * 晚回来的旧结果直接丢掉——否则用户已经删到一半，列表还在跳上一批词。
     */
    private fun scheduleSuggestions(text: String) {
        val clean = text.trim()
        if (clean.isEmpty()) {
            suggestList.removeAllViews()
            refreshHints()
            return
        }
        if (!showingResults) {
            hintPanel.visibility = View.VISIBLE
            feed.visibility = View.GONE
            historyHeader.visibility = View.GONE
            historyChips.visibility = View.GONE
            hotHeader.visibility = View.GONE
            hotChips.visibility = View.GONE
            suggestHeader.visibility = View.VISIBLE
            suggestList.visibility = View.VISIBLE
        }
        searchController.scheduleSuggestions(clean)
    }

    private fun renderSuggestions(rows: List<SearchSuggestion>) {
        suggestList.removeAllViews()
        rows.forEach { row ->
            suggestList.addView(suggestionRow(row))
        }
        suggestHeader.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
        suggestList.visibility = if (rows.isEmpty()) View.GONE else View.VISIBLE
    }

    /**
     * 一条联想词。
     *
     * 左边放大镜、中间词、右边一行灰字说明这一条是什么（剧名 / 题材 / 常见搜索）。
     * 说明文字只是提示，不影响点击行为：点哪一条都是用那个词去搜。
     */
    private fun suggestionRow(row: SearchSuggestion): View =
        LinearLayout(this).apply {
            val compact = resources.configuration.orientation ==
                android.content.res.Configuration.ORIENTATION_LANDSCAPE
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(PhoneDimen.GAP_LG), dp(PhoneDimen.GAP_MD), dp(PhoneDimen.GAP_LG), dp(PhoneDimen.GAP_MD))
            applySoft(SoftStyle.RAISED, PhoneStyle.surface, PhoneStyle.RADIUS_CARD, PhoneStyle.SOFT_BAND)
            attachSoftPress()
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT,
            ).apply { bottomMargin = dp(PhoneDimen.GAP_SM) }
            addView(PhoneGlyph(this@PhoneSearchActivity, PhoneGlyph.Kind.SEARCH).apply {
                tint = PhoneStyle.textFaint
            }, LinearLayout.LayoutParams(
                dp(AppConfig.Ui.Phone.SEARCH_BAR_ICON_DP),
                dp(AppConfig.Ui.Phone.SEARCH_BAR_ICON_DP),
            ).apply { rightMargin = dp(PhoneDimen.GAP_MD) })
            addView(TextView(this@PhoneSearchActivity).apply {
                text = row.name
                setTextColor(PhoneStyle.text)
                phoneSize(PhoneType.body(compact))
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val hint = wordTypeLabel(row.wordType)
            if (hint.isNotEmpty()) {
                addView(TextView(this@PhoneSearchActivity).apply {
                    text = hint
                    setTextColor(PhoneStyle.textFaint)
                    phoneSize(PhoneType.micro(compact))
                    setPadding(dp(PhoneDimen.GAP_MD), 0, dp(AppConfig.Ui.Phone.PAD_2_DP), 0)
                })
            }
            setOnClickListener { runSearch(row.name) }
        }

    /** 服务端的 `word_type` → 手机上那一行灰字。认不出来的不显示。 */
    private fun wordTypeLabel(wordType: String): String = when (wordType) {
        "short_play_name", "title", "album" -> "剧名"
        "category" -> "题材"
        "common_query" -> "大家在搜"
        else -> ""
    }

    // ---------------------------------------------------------------- 搜索

    /** 点「搜索」按钮 / 键盘确认。 */
    private fun search() {
        val text = input.text?.toString()?.trim().orEmpty()
        if (text.isEmpty()) return
        runSearch(text)
    }

    /**
     * 用这个词搜一次。
     *
     * 顺手记进本机搜索记录（与 TV 的 `runSearch` 同一个入口 `library.rememberSearch`）：
     * 不记的话「最近搜索」永远是空的，那个区就成了摆设。
     */
    private fun runSearch(word: String) {
        val clean = word.trim()
        if (clean.isEmpty()) return
        keyword = clean
        page = 1
        // 回填关键词要在置位**之前**、并且屏蔽监听：否则 afterTextChanged 会把
        // `showingResults` 重新打回 false，提示区又盖住刚拿到的结果，还多发一次联想请求。
        if (input.text?.toString() != clean) {
            suppressWatch = true
            input.setText(clean)
            input.setSelection(clean.length)
            suppressWatch = false
        }
        showingResults = true
        input.clearFocus()
        // 收键盘：结果要占满屏幕，键盘挡着看不见。
        runCatching {
            (getSystemService(INPUT_METHOD_SERVICE) as? android.view.inputmethod.InputMethodManager)
                ?.hideSoftInputFromWindow(input.windowToken, 0)
        }
        searchController.remember(clean)

        hintPanel.visibility = View.GONE
        feed.visibility = View.VISIBLE
        // 搜索源（设置 → 内容管理与来源）：App 接口 / 官网接口。
        // 与 TV 的 `library.searchSource` 同一份落盘值，只影响搜索（分类 / 榜单 / 播放不走它）。
        feed.load { p, _ -> loadSearchPage(p) }
    }

    /** 搜索结果的一页；恢复重建时也走这里继续翻页。 */
    private suspend fun loadSearchPage(p: Int): CatalogPage? {
        val result = searchController.page(keyword, p, source)
        // 这一次是不是「App 接口没数据、自动改走官网」（见 `ContentRepository.search`）。
        // 只提示第 1 页，翻页时不重复打扰。
        if (p == 1 && com.hgtv.star.core.SearchDiag.last?.degraded == true) {
            withContext(Dispatchers.Main) {
                android.widget.Toast.makeText(
                    this@PhoneSearchActivity,
                    "App 搜索暂不可用，已改用官网搜索",
                    android.widget.Toast.LENGTH_SHORT,
                ).show()
            }
        }
        return result
    }

    private fun statusBarHeight(): Int {
        val id = resources.getIdentifier("status_bar_height", "dimen", "android")
        return if (id > 0) resources.getDimensionPixelSize(id) else dp(AppConfig.Ui.Phone.STATUS_BAR_FALLBACK_DP)
    }

    /**
     * 热门标签芯片的实际高度（文字行高 + 上下内边距）。
     *
     * 芯片在 [PhoneChipRow] 里按内容自测量，没有固定高度令牌；横屏搜索框 / 按钮
     * 要和它严格同高，就用同样的字阶与内边距量一次。
     */
    private fun hintChipHeightPx(): Int {
        val probe = TextView(this).apply {
            text = "标签"
            phoneSize(PhoneType.body(true))
            maxLines = 1
            setPadding(0, dp(PhoneDimen.GAP_XS), 0, dp(PhoneDimen.GAP_XS))
            // 芯片的柔光带会再加一圈 SOFT_BAND 内边距，这里必须一并算上。
            applySoft(SoftStyle.RAISED, PhoneStyle.surface, PhoneStyle.RADIUS_PILL, PhoneStyle.SOFT_BAND)
        }
        probe.measure(
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        return probe.measuredHeight
    }

    @Suppress("DEPRECATION")
    override fun onBackPressed() {
        // 输入框未聚焦（键盘已收起）时走这里：同样一次返回直接退出。
        finish()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        val text = input.text?.toString().orEmpty()
        val hintScroll = hintPanel.scrollY
        outState.putString(STATE_KEYWORD, keyword)
        outState.putString(STATE_INPUT, text)
        outState.putBoolean(STATE_SHOWING_RESULTS, showingResults)
        outState.putInt(STATE_HINT_SCROLL, hintScroll)
        // 同进程重建（转屏 / 改分辨率）时直接用这份快照，不重新请求。
        pendingKeyword = keyword
        pendingInput = text
        pendingShowingResults = showingResults
        pendingFeed = if (showingResults) feed.snapshot().takeIf { it.loaded } else null
        pendingHintScroll = hintScroll
        pendingValid = true
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private companion object {
        const val STATE_KEYWORD = "phone_search_keyword"
        const val STATE_INPUT = "phone_search_input"
        const val STATE_SHOWING_RESULTS = "phone_search_showing_results"
        const val STATE_HINT_SCROLL = "phone_search_hint_scroll"

        /**
         * 同进程重建前的现场。
         *
         * 与主页的 `pending*` 同一思路：`recreate()` 触发的重建不保证走
         * `onSaveInstanceState`，所以补一份内存快照；只在 `savedInstanceState != null`
         * 时消费，冷启动不会误恢复上一次的搜索。
         */
        var pendingFeed: PhonePosterFeed.Snapshot? = null
        var pendingKeyword = ""
        var pendingInput = ""
        var pendingShowingResults = false
        var pendingHintScroll = 0
        var pendingValid = false
    }
}
