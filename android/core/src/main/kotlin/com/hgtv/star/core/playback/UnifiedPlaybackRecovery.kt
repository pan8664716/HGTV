// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

/**
 * 播放恢复的操作层。
 *
 * 每层独立计数，互不占用额度。层与层之间可以嵌套：例如播放器网络错误会触发
 * 一次新的取地址操作，但那次取地址失败只消耗 [ADDRESS] 的额度，不会把 [PLAYER]
 * 的剩余次数一起吃掉。
 */
enum class RecoveryLayer {
    ADDRESS,
    PREPARE,
    PLAYER,
    TRANSPORT,
    PICTURE,
    QUEUE,
}

/** 错误发生在哪个播放界面。恢复动作相同，展示位置由平台决定。 */
enum class RecoverySurface {
    FORMAL,
    RECOMMEND,
}

/** 统一错误分类只由 canonical code 与已经归一化的事实决定。 */
enum class RecoveryErrorKind {
    NETWORK,
    SOURCE,
    PREPARE,
    PARSE,
    DECODER_INIT,
    DECODER_QUERY,
    DECODING,
    FORMAT_EXCEEDS,
    FORMAT_UNSUPPORTED,
    AUDIO,
    DRM,
    PICTURE,
    BUFFER,
    NON_RETRYABLE,
    UNKNOWN,
}

/**
 * 平台层只负责把现场读成这份事实，不再决定重试几次、先做什么。
 */
data class RecoveryRequest(
    val layer: RecoveryLayer,
    val surface: RecoverySurface = RecoverySurface.FORMAL,
    val errorCode: Int = 0,
    val stage: String = "",
    val media: MediaKind = MediaKind.VIDEO,
    val retryable: Boolean = false,
    val streamExpired: Boolean = false,
    val videoChanged: Boolean = false,
    val hostUnresolved: Boolean = false,
    val transportDead: Boolean = false,
    val currentQuality: Int = 0,
    val available: List<Int> = emptyList(),
    val currentMode: VideoDecoderMode = VideoDecoderMode.HARDWARE,
    val networkAvailable: Boolean = true,
    val queued: Boolean = false,
    val queuedNearEnd: Boolean = false,
    /** 推荐页连续失败了几部；由平台层维护，决策层只读。 */
    val recommendFailures: Int = 0,
)

sealed interface RecoveryAction {
    data object RefetchAddress : RecoveryAction
    data object RetryPrepare : RecoveryAction
    data object RebuildPlayer : RecoveryAction
    data class SwitchSoftware(val maxQuality: Int?) : RecoveryAction
    data class LowerQuality(val targetQuality: Int) : RecoveryAction
    data object SwitchHostAndRefetch : RecoveryAction
    data object RecoverQueuedCurrent : RecoveryAction
    data object WaitForNetwork : RecoveryAction
    data object ShowPassiveHint : RecoveryAction

    /** P1-04：错误页 + 可选自动重试倒计时，从 [FailureAction.ShowError] 合并过来。 */
    data class ShowError(val reason: GiveUpReason?, val autoRetryDelayMs: Long?) : RecoveryAction

    /** P1-04：推荐页换下一部。 */
    data object SkipRecommend : RecoveryAction

    /** P1-04：推荐页连续失败，停在一句提示上。 */
    data object GiveUpRecommend : RecoveryAction

    /** P1-04：降档 / 换解码的完整计划（[PlaybackRetryPlan]），从 [FailureAction.Replay] 合并过来。 */
    data class ReplayWithPlan(val plan: PlaybackRetryPlan) : RecoveryAction

    /**
     * P1-04：带参数的地址重取，从 [FailureAction.RefetchStream] 合并过来。
     *
     * [RecoveryAction.RefetchAddress] 是简单重取（当前集、当前位置）；这条带
     * `episodeOffset`（救队列项）、`fromStart`（从头播）、`dropTransport`（清连接池）
     * 和 `consumeStreamBudget`（是否记账），执行层按参数走对应分支。
     */
    data class RefetchStream(
        val episodeOffset: Int = 0,
        val fromStart: Boolean = false,
        val dropTransport: Boolean = false,
        val consumeStreamBudget: Boolean = true,
    ) : RecoveryAction
}

data class RecoveryDecision(
    val layer: RecoveryLayer,
    val kind: RecoveryErrorKind,
    val action: RecoveryAction,
    val attempt: Int,
    val maxAttempts: Int,
)

/**
 * P1-04：从旧决策入口 [FailureFacts] 构造 [RecoveryRequest]。
 *
 * 两套决策引擎合并的第一步：调用方把已经读好的 [FailureFacts] 喂进来，
 * 再补上当前会话的档位 / 解码方式 / 网络状态，走同一条 `RecoveryAction` 出口。
 * 后续 `PlaybackFailurePolicy.decide` 的调用点逐步迁到这里，最终只剩一份规则。
 */
fun recoveryRequestFromFacts(
    facts: FailureFacts,
    layer: RecoveryLayer,
    currentQuality: Int,
    available: List<Int>,
    currentMode: VideoDecoderMode,
    networkAvailable: Boolean = true,
): RecoveryRequest = RecoveryRequest(
    layer = layer,
    surface = if (facts.onRecommend) RecoverySurface.RECOMMEND else RecoverySurface.FORMAL,
    errorCode = facts.errorCode,
    stage = facts.stage,
    media = facts.media,
    retryable = facts.retryable,
    streamExpired = facts.streamExpired,
    videoChanged = facts.videoChanged,
    hostUnresolved = facts.hostUnresolved,
    transportDead = facts.transportDead,
    currentQuality = currentQuality,
    available = available,
    currentMode = currentMode,
    networkAvailable = networkAvailable,
    queued = facts.queued,
    queuedNearEnd = facts.queuedNearEnd,
)

/**
 * 每次播放事件共用一份分层额度。
 *
 * 只有真正准备执行一次恢复动作时才 [consume]；等待网络、显示提示、用户退出都不扣次数。
 * 稳定播放、换集或用户主动重试时整体清零。
 */
class UnifiedRecoveryBudget(
    private val maxAttempts: Int = AppConfig.Playback.RECOVERY_ATTEMPTS,
) {
    private val used = HashMap<RecoveryLayer, Int>()
    private var queueNearEndAttempts = 0

    val limit: Int get() = maxAttempts

    fun attempts(layer: RecoveryLayer): Int = used[layer] ?: 0
    fun remaining(layer: RecoveryLayer): Int = (maxAttempts - attempts(layer)).coerceAtLeast(0)
    fun canAttempt(layer: RecoveryLayer): Boolean = attempts(layer) < maxAttempts

    fun consume(layer: RecoveryLayer): Int {
        val next = (attempts(layer) + 1).coerceAtMost(maxAttempts)
        used[layer] = next
        return next
    }

    fun reset(layer: RecoveryLayer) {
        used.remove(layer)
    }

    fun resetAll() {
        used.clear()
        queueNearEndAttempts = 0
    }

    /** 片尾队列项只允许重切一次，避免反复黑屏。 */
    fun canRetryQueueNearEnd(): Boolean = queueNearEndAttempts < 1

    fun consumeQueueNearEnd(): Int {
        queueNearEndAttempts++
        return queueNearEndAttempts
    }
}

/**
 * 两端唯一的播放恢复决策入口。
 *
 * 关键约束：
 * * 每层最多 3 次，中间没有固定等待；
 * * 不更换设备号；
 * * 永不自动切换下一集或下一部；
 * * 自动软解、自动降档只写当前播放会话；
 * * 不可恢复错误直接进入非阻塞提示。
 */
object UnifiedPlaybackRecoveryPolicy {

    fun decide(
        request: RecoveryRequest,
        budget: UnifiedRecoveryBudget,
    ): RecoveryDecision {
        val kind = classify(request)
        if (!request.networkAvailable && kind in setOf(RecoveryErrorKind.NETWORK, RecoveryErrorKind.SOURCE)) {
            return decision(request, kind, RecoveryAction.WaitForNetwork, budget.attempts(request.layer))
        }
        val staleCache = request.streamExpired || request.videoChanged ||
            request.hostUnresolved || request.transportDead
        // 推荐页：放不了就换下一部；连续失败达到上限才停手。
        // 地址 / 索引 / 连接层过期仍先走重取，不直接跳过。
        if (!staleCache && request.surface == RecoverySurface.RECOMMEND) {
            val action = if (request.recommendFailures + 1 >
                AppConfig.Playback.FAILURE_RECOMMEND_SKIP_LIMIT
            ) {
                RecoveryAction.GiveUpRecommend
            } else {
                RecoveryAction.SkipRecommend
            }
            return decision(request, kind, action, budget.attempts(request.layer))
        }
        // 队列项：片尾窗口内从下一集开头重切一次；中段报错只接回当前集。
        if (request.queued) {
            if (request.queuedNearEnd) {
                if (budget.canRetryQueueNearEnd()) {
                    val attempt = budget.consumeQueueNearEnd()
                    return decision(
                        request,
                        kind,
                        RecoveryAction.RefetchStream(
                            episodeOffset = 1,
                            fromStart = true,
                            dropTransport = false,
                            consumeStreamBudget = false,
                        ),
                        attempt,
                        layer = RecoveryLayer.QUEUE,
                    )
                }
            } else {
                return decision(
                    request,
                    kind,
                    RecoveryAction.RecoverQueuedCurrent,
                    budget.attempts(RecoveryLayer.QUEUE),
                    layer = RecoveryLayer.QUEUE,
                )
            }
        }
        if (kind == RecoveryErrorKind.NON_RETRYABLE) {
            return terminal(request, kind, budget)
        }
        return when (request.layer) {
            RecoveryLayer.ADDRESS -> addressDecision(request, kind, budget)
            RecoveryLayer.PREPARE -> prepareDecision(request, kind, budget)
            RecoveryLayer.PLAYER -> playerDecision(request, kind, budget)
            RecoveryLayer.PICTURE -> pictureDecision(request, kind, budget)
            RecoveryLayer.QUEUE -> queueDecision(request, kind, budget)
            RecoveryLayer.TRANSPORT -> addressDecision(request, kind, budget)
        }
    }

    fun classify(request: RecoveryRequest): RecoveryErrorKind {
        val code = request.errorCode
        return when {
            request.layer == RecoveryLayer.PICTURE -> RecoveryErrorKind.PICTURE
            request.stage == PlaybackStage.STALL_FRAME -> RecoveryErrorKind.PICTURE
            request.stage == PlaybackStage.STALL_BUFFER -> RecoveryErrorKind.BUFFER
            code == PlaybackErrorCode.DECODER_INIT_FAILED -> RecoveryErrorKind.DECODER_INIT
            code == PlaybackErrorCode.DECODER_QUERY_FAILED -> RecoveryErrorKind.DECODER_QUERY
            code == PlaybackErrorCode.DECODING_FAILED -> RecoveryErrorKind.DECODING
            code == PlaybackErrorCode.FORMAT_EXCEEDS_CAPABILITIES -> RecoveryErrorKind.FORMAT_EXCEEDS
            code == PlaybackErrorCode.FORMAT_UNSUPPORTED -> RecoveryErrorKind.FORMAT_UNSUPPORTED
            code in 4000..4999 -> RecoveryErrorKind.DECODING
            code in 5000..5999 -> RecoveryErrorKind.AUDIO
            code in 6000..6999 -> RecoveryErrorKind.DRM
            code in 3000..3999 -> RecoveryErrorKind.PARSE
            // 系统 / 部分内核在「解码器实际解不了这个 profile」时只给一个
            // PLAYER_UNKNOWN（code=0、retryable=false），不会映射成 4004。
            // 对视频直接按“格式超出能力”处理，先降档，而不是立刻弹不可重试提示。
            code == 0 && request.layer == RecoveryLayer.PLAYER &&
                request.media == MediaKind.VIDEO && !request.retryable ->
                RecoveryErrorKind.FORMAT_EXCEEDS
            request.streamExpired || request.videoChanged ||
                request.hostUnresolved || request.transportDead -> RecoveryErrorKind.SOURCE
            request.stage == PlaybackStage.PREPARE -> RecoveryErrorKind.PREPARE
            request.stage == PlaybackStage.IO || request.stage == PlaybackStage.TIMEOUT -> RecoveryErrorKind.NETWORK
            code in 2000..2999 || code == 1003 -> RecoveryErrorKind.NETWORK
            request.retryable -> RecoveryErrorKind.NETWORK
            else -> RecoveryErrorKind.NON_RETRYABLE
        }
    }

    private fun addressDecision(
        request: RecoveryRequest,
        kind: RecoveryErrorKind,
        budget: UnifiedRecoveryBudget,
    ): RecoveryDecision {
        if (budget.canAttempt(RecoveryLayer.ADDRESS)) {
            val attempt = budget.consume(RecoveryLayer.ADDRESS)
            return decision(request, kind, RecoveryAction.RefetchAddress, attempt)
        }
        if (kind in setOf(RecoveryErrorKind.NETWORK, RecoveryErrorKind.SOURCE) &&
            budget.canAttempt(RecoveryLayer.TRANSPORT)
        ) {
            val attempt = budget.consume(RecoveryLayer.TRANSPORT)
            budget.reset(RecoveryLayer.ADDRESS)
            return decision(
                request,
                kind,
                RecoveryAction.SwitchHostAndRefetch,
                attempt,
                layer = RecoveryLayer.TRANSPORT,
            )
        }
        return terminal(request, kind, budget)
    }

    private fun prepareDecision(
        request: RecoveryRequest,
        kind: RecoveryErrorKind,
        budget: UnifiedRecoveryBudget,
    ): RecoveryDecision {
        if (budget.canAttempt(RecoveryLayer.PREPARE)) {
            val attempt = budget.consume(RecoveryLayer.PREPARE)
            return decision(request, kind, RecoveryAction.RetryPrepare, attempt)
        }
        return terminal(request, kind, budget)
    }

    private fun playerDecision(
        request: RecoveryRequest,
        kind: RecoveryErrorKind,
        budget: UnifiedRecoveryBudget,
    ): RecoveryDecision {
        if (!budget.canAttempt(RecoveryLayer.PLAYER)) return terminal(request, kind, budget)
        val attempt = budget.consume(RecoveryLayer.PLAYER)
        val lower = PlaybackDegradation.lowerThan(request.available, request.currentQuality)
        val softwareQuality = PlaybackDegradation.softwareQuality(
            request.available,
            lower ?: request.currentQuality,
        )
        val action = when (kind) {
            RecoveryErrorKind.NETWORK,
            RecoveryErrorKind.SOURCE,
            RecoveryErrorKind.PREPARE -> RecoveryAction.RefetchAddress

            RecoveryErrorKind.PARSE -> when (attempt) {
                1 -> RecoveryAction.RefetchAddress
                2 -> if (lower != null) RecoveryAction.LowerQuality(lower) else RecoveryAction.RefetchAddress
                else -> RecoveryAction.SwitchHostAndRefetch
            }

            RecoveryErrorKind.DECODER_INIT -> when (attempt) {
                1 -> RecoveryAction.RebuildPlayer
                2 -> softwareAction(request, softwareQuality)
                else -> lower?.let(RecoveryAction::LowerQuality) ?: softwareAction(request, softwareQuality)
            }

            RecoveryErrorKind.DECODER_QUERY -> when (attempt) {
                1 -> softwareAction(request, softwareQuality)
                2 -> lower?.let(RecoveryAction::LowerQuality) ?: RecoveryAction.RebuildPlayer
                else -> RecoveryAction.RefetchAddress
            }

            RecoveryErrorKind.DECODING -> when (attempt) {
                1 -> RecoveryAction.RebuildPlayer
                2 -> softwareAction(request, softwareQuality)
                else -> lower?.let(RecoveryAction::LowerQuality) ?: RecoveryAction.RefetchAddress
            }

            RecoveryErrorKind.FORMAT_EXCEEDS,
            RecoveryErrorKind.FORMAT_UNSUPPORTED -> {
                lower?.let(RecoveryAction::LowerQuality)
                    ?: softwareAction(request, softwareQuality)
            }

            RecoveryErrorKind.AUDIO -> RecoveryAction.RebuildPlayer
            RecoveryErrorKind.DRM -> when (attempt) {
                1 -> RecoveryAction.RebuildPlayer
                2 -> RecoveryAction.RefetchAddress
                else -> RecoveryAction.RebuildPlayer
            }

            RecoveryErrorKind.PICTURE,
            RecoveryErrorKind.BUFFER -> when (attempt) {
                1, 2 -> RecoveryAction.RebuildPlayer
                else -> RecoveryAction.RefetchAddress
            }

            RecoveryErrorKind.NON_RETRYABLE,
            RecoveryErrorKind.UNKNOWN -> RecoveryAction.ShowPassiveHint
        }
        return decision(request, kind, action, attempt)
    }

    private fun pictureDecision(
        request: RecoveryRequest,
        kind: RecoveryErrorKind,
        budget: UnifiedRecoveryBudget,
    ): RecoveryDecision {
        if (!budget.canAttempt(RecoveryLayer.PICTURE)) return terminal(request, kind, budget)
        val attempt = budget.consume(RecoveryLayer.PICTURE)
        val action = if (attempt < budget.limit) RecoveryAction.RebuildPlayer else RecoveryAction.RefetchAddress
        return decision(request, kind, action, attempt)
    }

    private fun queueDecision(
        request: RecoveryRequest,
        kind: RecoveryErrorKind,
        budget: UnifiedRecoveryBudget,
    ): RecoveryDecision {
        if (!budget.canAttempt(RecoveryLayer.QUEUE)) return terminal(request, kind, budget)
        val attempt = budget.consume(RecoveryLayer.QUEUE)
        return decision(request, kind, RecoveryAction.RecoverQueuedCurrent, attempt)
    }

    private fun softwareAction(request: RecoveryRequest, maxQuality: Int): RecoveryAction =
        if (request.currentMode == VideoDecoderMode.HARDWARE) {
            RecoveryAction.SwitchSoftware(maxQuality.takeIf { it > 0 })
        } else {
            RecoveryAction.RebuildPlayer
        }

    private fun decision(
        request: RecoveryRequest,
        kind: RecoveryErrorKind,
        action: RecoveryAction,
        attempt: Int,
        layer: RecoveryLayer = request.layer,
    ) = RecoveryDecision(
        layer = layer,
        kind = kind,
        action = action,
        attempt = attempt,
        maxAttempts = AppConfig.Playback.RECOVERY_ATTEMPTS,
    )

    private fun terminal(
        request: RecoveryRequest,
        kind: RecoveryErrorKind,
        budget: UnifiedRecoveryBudget,
    ) = RecoveryDecision(
        layer = request.layer,
        kind = kind,
        action = RecoveryAction.ShowPassiveHint,
        attempt = budget.attempts(request.layer),
        maxAttempts = budget.limit,
    )
}

/**
 * 一次播放事件的分层额度与稳定播放重置。
 */
class UnifiedPlaybackRecovery {
    val budget = UnifiedRecoveryBudget()

    fun decide(request: RecoveryRequest): RecoveryDecision =
        UnifiedPlaybackRecoveryPolicy.decide(request, budget)

    fun markStablePlayback() = budget.resetAll()
    fun onEpisodeStart() = budget.resetAll()
    fun onManualRetry() = budget.resetAll()
}
