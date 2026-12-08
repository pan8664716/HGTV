// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.feature.home

import com.hgtv.star.core.content.platform.HomeShelf
import com.hgtv.star.shared.content.ContentService
import com.hgtv.star.shared.content.HomeResult
import com.hgtv.star.shared.content.SourceFailure
import com.hgtv.star.shared.content.SourceMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 首页书架数据后端抽象，便于在无 Android 环境下进行纯 JVM 状态机测试。
 */
interface HomeFeedBackend {
    fun activeSourceId(): String
    fun needsOnboarding(): Boolean
    suspend fun fetchHome(page: Int, pageSize: Int, mode: SourceMode): HomeResult
}

object ServiceHomeFeedBackend : HomeFeedBackend {
    override fun activeSourceId(): String = ContentService.activeSourceId()
    override fun needsOnboarding(): Boolean = ContentService.needsOnboarding()
    override suspend fun fetchHome(page: Int, pageSize: Int, mode: SourceMode): HomeResult =
        ContentService.homeSuspend(page = page, pageSize = pageSize, mode = mode)
}

/**
 * 首页共享状态仓库（TV / 手机共用）。
 *
 * 隔离多源空载（[State.needsOnboarding]）、代次淘汰防串台及失败归因；页面只负责订阅渲染。
 */
class HomeFeedStore(
    private val scope: CoroutineScope,
    private val backend: HomeFeedBackend = ServiceHomeFeedBackend,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    data class State(
        val sourceId: String = "",
        val shelves: List<HomeShelf> = emptyList(),
        val loading: Boolean = false,
        val needsOnboarding: Boolean = false,
        val failures: List<SourceFailure> = emptyList(),
    )

    private val _state = MutableStateFlow(
        State(
            sourceId = backend.activeSourceId(),
            needsOnboarding = backend.needsOnboarding(),
        ),
    )
    val state: StateFlow<State> = _state.asStateFlow()

    private var generation = 0L
    private var loadJob: Job? = null

    fun load(
        page: Int = 1,
        pageSize: Int = 20,
        force: Boolean = false,
    ) {
        val currentSource = backend.activeSourceId()
        if (backend.needsOnboarding() || currentSource.isBlank()) {
            loadJob?.cancel()
            generation++
            _state.value = State(
                sourceId = currentSource,
                shelves = emptyList(),
                loading = false,
                needsOnboarding = true,
                failures = emptyList(),
            )
            return
        }
        val current = _state.value
        if (!force && current.sourceId == currentSource && current.shelves.isNotEmpty()) {
            return
        }
        loadJob?.cancel()
        val ticket = ++generation
        _state.update {
            it.copy(
                sourceId = currentSource,
                loading = true,
                needsOnboarding = false,
                failures = emptyList(),
            )
        }
        loadJob = scope.launch {
            try {
                val result = withContext(ioDispatcher) {
                    backend.fetchHome(page, pageSize, SourceMode.SINGLE)
                }
                if (ticket != generation) return@launch
                _state.value = State(
                    sourceId = currentSource,
                    shelves = result.shelves.map { it.value },
                    loading = false,
                    needsOnboarding = backend.needsOnboarding(),
                    failures = result.failures,
                )
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (t: Throwable) {
                if (ticket != generation) return@launch
                _state.update {
                    it.copy(
                        loading = false,
                        failures = listOf(
                            SourceFailure(
                                sourceId = currentSource,
                                sourceName = currentSource,
                                message = t.message.orEmpty().ifBlank { "首页加载失败" },
                            ),
                        ),
                    )
                }
            }
        }
    }

    fun reset() {
        loadJob?.cancel()
        generation++
        _state.value = State(
            sourceId = backend.activeSourceId(),
            needsOnboarding = backend.needsOnboarding(),
        )
    }
}
