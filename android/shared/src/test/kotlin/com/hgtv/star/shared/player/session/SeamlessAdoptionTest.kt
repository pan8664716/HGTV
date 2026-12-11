// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

import com.hgtv.star.player.host.KernelHandle
import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * P0-2 增量二：standby createAsync 回调的收养规则。
 *
 * 回调可能晚于下一次 syncStandbyNextSource 到达；这五种场景是竞态的完整
 * 分类，任何行为改动都必须在这里过一遍。
 */
class SeamlessAdoptionTest {
    private fun anyHandle(): KernelHandle =
        KernelHandle(FakeKernel.descriptor(), FakeKernel(), null)

    @Test
    fun releasedSession_discardsNewHandle() {
        assertEquals(
            StandbyAdoption.DISCARD_NEW,
            decideStandbyAdoption(
                released = true,
                handleCreated = true,
                targetMediaId = "ep-2",
                queuedMediaId = "ep-2",
                existingHandle = null,
            ),
        )
    }

    @Test
    fun creationFailure_disposesStandby() {
        assertEquals(
            StandbyAdoption.DISPOSE,
            decideStandbyAdoption(
                released = false,
                handleCreated = false,
                targetMediaId = "ep-2",
                queuedMediaId = "ep-2",
                existingHandle = null,
            ),
        )
    }

    @Test
    fun lateCallbackForReplacedTarget_discardsNewHandle() {
        // 回调带着 ep-2 的 handle 回来时，sync 已经把排队目标改写成 ep-3。
        assertEquals(
            StandbyAdoption.DISCARD_NEW,
            decideStandbyAdoption(
                released = false,
                handleCreated = true,
                targetMediaId = "ep-2",
                queuedMediaId = "ep-3",
                existingHandle = null,
            ),
        )
    }

    @Test
    fun duplicateCallbackWithExistingHandle_discardsNewHandle() {
        assertEquals(
            StandbyAdoption.DISCARD_NEW,
            decideStandbyAdoption(
                released = false,
                handleCreated = true,
                targetMediaId = "ep-2",
                queuedMediaId = "ep-2",
                existingHandle = anyHandle(),
            ),
        )
    }

    @Test
    fun freshTargetWithoutExistingHandle_adopts() {
        assertEquals(
            StandbyAdoption.ADOPT,
            decideStandbyAdoption(
                released = false,
                handleCreated = true,
                targetMediaId = "ep-2",
                queuedMediaId = "ep-2",
                existingHandle = null,
            ),
        )
    }
}
