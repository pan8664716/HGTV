// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.feature.account

import com.hgtv.star.content.api.LoginMethod
import com.hgtv.star.content.api.LoginSession
import com.hgtv.star.content.api.LoginState
import com.hgtv.star.shared.content.ContentService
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

interface LoginBackend {
    fun activeSourceId(): String
    fun methods(sourceId: String): List<LoginMethod>
    fun begin(sourceId: String, methodId: String): LoginSession?
}

object ServiceLoginBackend : LoginBackend {
    override fun activeSourceId(): String = ContentService.activeSourceId()
    override fun methods(sourceId: String): List<LoginMethod> = ContentService.loginMethods(sourceId)
    override fun begin(sourceId: String, methodId: String): LoginSession? =
        ContentService.beginLogin(sourceId, methodId)
}

/**
 * 登录流程共享状态机（TV 扫码/表单登录与手机端登录页共用）。
 *
 * 隔离来源切换与方式切换时的在途会话，避免旧二维码轮询状态落到新来源或新方式上，
 * 并在切换 / 清理时幂等调用 [LoginSession.cancel]。
 */
class LoginStore(
    private val scope: CoroutineScope,
    private val backend: LoginBackend = ServiceLoginBackend,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    data class State(
        val sourceId: String = "",
        val methods: List<LoginMethod> = emptyList(),
        val selectedMethodId: String = "",
        val session: LoginSession? = null,
        val loginState: LoginState? = null,
        val busy: Boolean = false,
        val error: String? = null,
    )

    private val _state = MutableStateFlow(initialState())
    val state: StateFlow<State> = _state.asStateFlow()

    private var generation = 0L
    private var activeJob: Job? = null

    private fun initialState(): State {
        val sourceId = backend.activeSourceId()
        val methods = if (sourceId.isBlank()) emptyList() else backend.methods(sourceId)
        return State(
            sourceId = sourceId,
            methods = methods,
            selectedMethodId = methods.firstOrNull()?.id.orEmpty(),
        )
    }

    fun refreshSource() {
        cancelCurrentSession()
        _state.value = initialState()
    }

    fun selectMethod(methodId: String, autoBegin: Boolean = false) {
        if (methodId.isBlank()) return
        cancelCurrentSession()
        _state.update {
            it.copy(
                selectedMethodId = methodId,
                session = null,
                loginState = null,
                busy = false,
                error = null,
            )
        }
        if (autoBegin) beginSession(methodId)
    }

    fun beginSession(methodId: String = _state.value.selectedMethodId) {
        val sourceId = _state.value.sourceId
        if (sourceId.isBlank() || methodId.isBlank()) return
        cancelCurrentSession()
        val ticket = ++generation
        _state.update { it.copy(selectedMethodId = methodId, busy = true, error = null) }
        activeJob = scope.launch {
            try {
                val started = withContext(ioDispatcher) {
                    val created = backend.begin(sourceId, methodId) ?: return@withContext null
                    created to created.start()
                }
                if (ticket != generation) {
                    started?.first?.let { runCatching { it.cancel() } }
                    return@launch
                }
                if (started == null) {
                    _state.update {
                        it.copy(
                            session = null,
                            loginState = null,
                            busy = false,
                            error = "当前平台暂不支持该登录方式",
                        )
                    }
                    return@launch
                }
                val (created, firstState) = started
                _state.update {
                    it.copy(
                        session = created,
                        loginState = firstState,
                        busy = false,
                        error = firstState.message.takeIf { firstState.isFailed },
                    )
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (t: Throwable) {
                if (ticket != generation) return@launch
                _state.update {
                    it.copy(
                        busy = false,
                        error = t.message.orEmpty().ifBlank { "发起登录失败" },
                    )
                }
            }
        }
    }

    fun pollSession(onResult: (LoginState) -> Unit = {}) {
        val currentSession = _state.value.session ?: return
        val ticket = generation
        scope.launch {
            val polled = withContext(ioDispatcher) {
                runCatching { currentSession.poll() }.getOrNull()
            } ?: return@launch
            if (ticket != generation) return@launch
            _state.update {
                it.copy(
                    loginState = polled,
                    error = polled.message.takeIf { polled.isFailed },
                )
            }
            onResult(polled)
        }
    }

    fun sendCode(phone: String, onResult: (LoginState?) -> Unit = {}) {
        val session = _state.value.session ?: return
        runSessionOp("发送验证码失败", onResult) { session.sendCode(phone) }
    }

    fun submitCode(phone: String, code: String, onResult: (LoginState?) -> Unit = {}) {
        val session = _state.value.session ?: return
        runSessionOp("提交登录失败", onResult) { session.submitCode(phone, code) }
    }

    fun release() {
        cancelCurrentSession()
    }

    private fun runSessionOp(
        fallbackError: String,
        onResult: (LoginState?) -> Unit,
        op: () -> LoginState,
    ) {
        val ticket = generation
        activeJob?.cancel()
        _state.update { it.copy(busy = true, error = null) }
        activeJob = scope.launch {
            try {
                val result = withContext(ioDispatcher) { op() }
                if (ticket != generation) return@launch
                _state.update {
                    it.copy(
                        loginState = result,
                        busy = false,
                        error = result.message.takeIf { result.isFailed },
                    )
                }
                onResult(result)
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (t: Throwable) {
                if (ticket != generation) return@launch
                _state.update {
                    it.copy(
                        busy = false,
                        error = t.message.orEmpty().ifBlank { fallbackError },
                    )
                }
                onResult(null)
            }
        }
    }

    private fun cancelCurrentSession() {
        activeJob?.cancel()
        generation++
        val existing = _state.value.session
        if (existing != null) {
            runCatching { existing.cancel() }
        }
    }
}
