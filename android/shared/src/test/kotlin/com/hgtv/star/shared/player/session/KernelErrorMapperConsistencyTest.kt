// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.core.PlaybackStage
import com.hgtv.star.player.api.KernelErrorCode
import com.hgtv.star.player.api.PlaybackException
import com.hgtv.star.player.host.KernelErrorMapper
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * P1-01：两张 canonical code 映射表的一致性契约。

 * `player-host/KernelErrorMapper` 把内核错误翻译成诊断层 [AppFailure]（stage /
 * severity / retryable），`shared` 的 [exoCode] 把同一批 canonical code 翻译成
 * 页面层的 Exo 错误码。分层是刻意设计（诊断与行为消费不同的投影），
 * 但两张表必须对齐：**凡是页面层给了具体 Exo 分类的错误，诊断层必须有具体
 * stage**——否则同一个故障在错误页上写着「解码失败：xxx」，调试面板里却是
 * 一条「播放失败」的 OTHER，归并就失去意义。
 */
class KernelErrorMapperConsistencyTest {

    /** 反射枚举 KernelErrorCode 全部公开常量，防止新增 code 绕过检查。 */
    private fun allCanonicalCodes(): List<String> =
        KernelErrorCode::class.java.declaredFields
            .filter { java.lang.reflect.Modifier.isStatic(it.modifiers) && it.type == String::class.java }
            .map { it.get(null) as String }

    @Test
    fun everyPageSpecificCodeHasConcreteDiagnosticStage() {
        val pageSpecific = allCanonicalCodes()
            .filter { exoCode(it) != PlaybackException.ERROR_CODE_UNSPECIFIED }

        // 页面层必须真的覆盖了内核 code 的主体（不少于 15 类），
        // 否则过滤失效会让本测试对空集恒真。
        assertTrue("exoCode 覆盖不足：${pageSpecific.size}", pageSpecific.size >= 15)

        pageSpecific.forEach { canonical ->
            val diagnosticCanonical = KernelErrorMapper.canonicalCode(canonical)
            val stage = KernelErrorMapper.stageOf(diagnosticCanonical)
            assertNotEquals(
                "canonical=$canonical 在页面层映射为具体 Exo 错误码，" +
                    "但诊断层 stage 退化为 OTHER（diagnosticCanonical=$diagnosticCanonical）",
                PlaybackStage.OTHER,
                stage,
            )
        }
    }

    @Test
    fun retryableAgreementBetweenLayers() {
        // 诊断层标记为「值得重试」的传输类错误，页面层必须是可感知的超时/网络类，
        // 而不是 UNSPECIFIED——否则自动重试决策拿不到具体错误类型。
        listOf(
            KernelErrorCode.NET_TIMEOUT,
            KernelErrorCode.PLAYER_TIMEOUT,
            KernelErrorCode.NET_CONNECT,
            KernelErrorCode.NET_DNS,
            KernelErrorCode.NET_TLS,
            KernelErrorCode.NET_IO,
        ).forEach { canonical ->
            assertTrue(
                "诊断层认定 retryable 的 $canonical 必须在诊断层有非 OTHER 的 stage",
                KernelErrorMapper.stageOf(KernelErrorMapper.canonicalCode(canonical)) != PlaybackStage.OTHER,
            )
            assertNotEquals(
                "页面层 $canonical 不得退化为 UNSPECIFIED",
                PlaybackException.ERROR_CODE_UNSPECIFIED,
                exoCode(canonical),
            )
        }
    }
}
