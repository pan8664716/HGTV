// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.hongguo

import com.hgtv.star.content.api.PlatformSettingAction
import com.hgtv.star.content.api.PlatformSettingResult
import com.hgtv.star.content.api.PlatformSettingsProvider
import com.hgtv.star.content.api.PluginSettingsStore
import com.hgtv.star.content.api.ProviderContext
import com.hgtv.star.content.api.ProviderLogger
import com.hgtv.star.core.ContentRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class HongguoPluginTest {

    @Test
    fun descriptorIsTheHongguoSource() {
        val plugin = HongguoPlugin.bundled { ContentRepository() }

        assertEquals("hongguo", plugin.descriptor().id)
        assertTrue(!plugin.descriptor().isBuiltIn)
    }

    @Test
    fun createReturnsProviderWithoutNetwork() {
        val plugin = HongguoPlugin.bundled { ContentRepository() }
        val context = ProviderContext(
            "test",
            34,
            emptyMap<String, String>(),
            File("."),
            File("."),
            object : ProviderLogger {
                override fun log(tag: String, message: String, error: Throwable?) = Unit
            },
            null as com.hgtv.star.content.api.ContentHostBridge?,
        )

        assertNotNull(plugin.create(context))
    }

    @Test
    fun providerMountsPlatformSettings() {
        val plugin = HongguoPlugin.bundled { ContentRepository() }
        val provider = plugin.create(
            ProviderContext(
                "test",
                34,
                emptyMap<String, String>(),
                File("."),
                File("."),
                object : ProviderLogger {
                    override fun log(tag: String, message: String, error: Throwable?) = Unit
                },
                null,
            ),
        )

        val settings = (provider as PlatformSettingsProvider).settings()
        assertEquals(2, settings.size)
        assertTrue(settings.any { it.title == "红果推荐范围" })
        assertTrue(settings.any { it.title == "红果设备与身份" })
        val recommend = settings.first { it.title == "红果推荐范围" }
        val labels = recommend.items.map { it.title }
        assertTrue(!labels.contains("漫剧"))
        assertTrue(!labels.contains("AI剧"))
        assertTrue(!labels.contains("真人"))
    }

    @Test
    fun settingsRoundTripUpdatesStoreAndInvalidatesRecommend() {
        val store = PluginSettingsStore.inMemory()
        val plugin = HongguoPlugin.bundled { ContentRepository() }
        val provider = plugin.create(
            ProviderContext(
                "test",
                34,
                emptyMap<String, String>(),
                File("."),
                File("."),
                object : ProviderLogger {
                    override fun log(tag: String, message: String, error: Throwable?) = Unit
                },
                null,
                store,
            ),
        ) as PlatformSettingsProvider

        val toggleResult = provider.applySetting(
            PlatformSettingAction.switchToggle("recommend.horizontal", true),
        )
        assertTrue(toggleResult.isApplied)
        assertTrue(toggleResult.invalidations.contains(PlatformSettingResult.INVALIDATE_RECOMMEND))

        val audienceResult = provider.applySetting(
            PlatformSettingAction.choiceSelect("recommend.audience", "male", 1),
        )
        assertTrue(audienceResult.isApplied)

        val invalidAudience = provider.applySetting(
            PlatformSettingAction.choiceSelect("recommend.audience", "unknown", 0),
        )
        assertTrue(!invalidAudience.isApplied)

        val deviceResult = provider.applySetting(
            PlatformSettingAction.triggerAction("platform.deviceId"),
        )
        assertEquals(PlatformSettingResult.INTERACT_HOST_ACTION, deviceResult.interactionType)
        assertEquals("platform.deviceId", deviceResult.interactionTarget)

        val refreshed = provider.settings().first { it.title == "红果推荐范围" }.items
        assertTrue(refreshed.first { it.id == "recommend.horizontal" }.isChecked)
        assertEquals("male", refreshed.first { it.id == "recommend.audience" }.value)
    }
}
