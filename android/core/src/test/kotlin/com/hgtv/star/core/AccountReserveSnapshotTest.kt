// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import org.junit.Assert.assertEquals
import org.junit.Test

class AccountReserveSnapshotTest {
    @Test
    fun reserveRoundTripKeepsOfficialItemId() {
        val data = AccountData(
            profile = null,
            favorites = emptyList(),
            history = emptyList(),
            likes = emptyList(),
            reserves = listOf(
                AccountReserve(
                    series = Series("7697091595459382297", "测试预约剧"),
                    updatedAt = 1_700_000_000_000L,
                    online = true,
                    itemId = "7697091595459382298",
                ),
            ),
        )

        val decoded = AccountSnapshot.decode(
            AccountSnapshot.encode(data, savedAt = 1_700_000_000_000L),
            now = 1_700_000_000_000L,
        )

        assertEquals("7697091595459382298", decoded?.data?.reserves?.single()?.itemId)
    }
}
