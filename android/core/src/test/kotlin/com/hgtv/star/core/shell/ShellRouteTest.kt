// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.shell

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class ShellRouteTest {
    @Test
    fun `top level routes map to shell page keys`() {
        assertEquals("search", ShellRoute.Search.pageKey())
        assertEquals("category", ShellRoute.Category.pageKey())
        assertEquals("rank", ShellRoute.Rank.pageKey())
        assertEquals("settings", ShellRoute.Settings.pageKey())
        assertEquals("profile", ShellRoute.Profile.pageKey())
    }

    @Test
    fun `home detail and player have no shell page key`() {
        assertNull(ShellRoute.Home.pageKey())
        assertNull(ShellRoute.Detail("1").pageKey())
        assertNull(ShellRoute.Player("1", "2").pageKey())
    }
}
