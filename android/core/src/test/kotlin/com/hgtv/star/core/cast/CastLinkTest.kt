// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.cast

import org.junit.Assert.assertEquals
import org.junit.Test

class CastLinkTest {
    @Test
    fun `disabled and busy win over endpoint state`() {
        assertEquals("关闭", CastLink.snapshot(false, "电视").label())
        assertEquals(
            "手机已连接其他电视：客厅",
            CastLink.snapshot(true, "电视", busyClientName = "客厅").label(),
        )
    }

    @Test
    fun `unpaired paired and connected labels match the old strings`() {
        assertEquals("未连接", CastLink.snapshot(true).label())
        assertEquals("未连接 · 电视", CastLink.snapshot(true, "电视", paired = false).label())
        assertEquals("已配对 · 电视", CastLink.snapshot(true, "电视", paired = true).label())
        assertEquals(
            "已连接 · 电视",
            CastLink.snapshot(true, "电视", paired = true, online = true).label(),
        )
    }
}
