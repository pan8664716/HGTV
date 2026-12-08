// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.feature.home

import com.hgtv.star.content.api.PlatformCapabilities
import com.hgtv.star.content.api.PlatformDescriptor
import com.hgtv.star.core.Series
import com.hgtv.star.core.content.platform.HomeShelf
import com.hgtv.star.shared.content.HomeResult
import com.hgtv.star.shared.content.SourceFailure
import com.hgtv.star.shared.content.SourceMode
import com.hgtv.star.shared.content.Sourced
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class HomeFeedStoreTest {
    @Test
    fun reportsOnboardingWithoutNetworkCallWhenNoPluginActive() = runBlocking {
        var fetchCalls = 0
        val backend = object : HomeFeedBackend {
            override fun activeSourceId(): String = ""
            override fun needsOnboarding(): Boolean = true
            override suspend fun fetchHome(page: Int, pageSize: Int, mode: SourceMode): HomeResult {
                fetchCalls++
                return HomeResult(emptyList(), emptyList())
            }
        }
        val store = HomeFeedStore(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), backend, Dispatchers.Unconfined)
        store.load()
        assertTrue(store.state.value.needsOnboarding)
        assertFalse(store.state.value.loading)
        assertEquals(0, fetchCalls)
    }

    @Test
    fun loadsShelvesAndSkipsDuplicateLoadUnlessForced() = runBlocking {
        var fetchCalls = 0
        val backend = object : HomeFeedBackend {
            override fun activeSourceId(): String = "demo"
            override fun needsOnboarding(): Boolean = false
            override suspend fun fetchHome(page: Int, pageSize: Int, mode: SourceMode): HomeResult {
                fetchCalls++
                val desc = PlatformDescriptor.builder("demo", "Demo")
                    .capabilities(PlatformCapabilities.of(PlatformCapabilities.HOME))
                    .build()
                val shelf = HomeShelf("s1", "热播推荐", "grid", listOf(Series("id1", "测试短剧", platformId = "demo")), false, "", emptyMap())
                return HomeResult(listOf(Sourced(desc, shelf)), emptyList())
            }
        }
        val store = HomeFeedStore(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), backend, Dispatchers.Unconfined)
        store.load()
        assertEquals(1, store.state.value.shelves.size)
        assertEquals(1, fetchCalls)

        store.load(force = false)
        assertEquals(1, fetchCalls)

        store.load(force = true)
        assertEquals(2, fetchCalls)
    }

    @Test
    fun capturesFetchFailuresCleanly() = runBlocking {
        val backend = object : HomeFeedBackend {
            override fun activeSourceId(): String = "demo"
            override fun needsOnboarding(): Boolean = false
            override suspend fun fetchHome(page: Int, pageSize: Int, mode: SourceMode): HomeResult {
                return HomeResult(emptyList(), listOf(SourceFailure("demo", "Demo", "网络异常")))
            }
        }
        val store = HomeFeedStore(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), backend, Dispatchers.Unconfined)
        store.load()
        assertEquals(1, store.state.value.failures.size)
        assertEquals("网络异常", store.state.value.failures.single().message)
    }
}
