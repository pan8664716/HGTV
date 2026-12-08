// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.content

import com.hgtv.star.content.api.PlatformSettingAction
import com.hgtv.star.content.api.PlatformSettingGroup
import com.hgtv.star.content.api.PlatformSettingItem
import com.hgtv.star.content.api.PlatformSettingOption
import com.hgtv.star.content.api.PlatformSettingResult
import com.hgtv.star.content.api.PluginSettingsStore
import com.hgtv.star.shared.content.ContentService.toSpecOrNull
import com.hgtv.star.shared.feature.settings.SettingRowSpec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlatformSettingsCoordinatorTest {

    private class FakeBackend(
        private var currentSource: String = "huangguo",
    ) : PluginSettingsBackend {
        private val stores = mutableMapOf<String, PluginSettingsStore>()

        fun storeFor(sourceId: String): PluginSettingsStore =
            stores.getOrPut(sourceId) { PluginSettingsStore.inMemory() }

        override fun activeSourceId(): String = currentSource

        override fun groups(page: String, sourceId: String): List<PlatformSettingGroupSpec> {
            if (page != PlatformSettingGroup.PAGE_CONTENT) return emptyList()
            val store = storeFor(sourceId)
            val lineId = store.getString("line", "auto") ?: "auto"
            val highQuality = store.getBoolean("hq", true)
            val preload = store.getFloat("preload", 3f)
            val items = listOfNotNull(
                PlatformSettingItem.choiceWithOptions(
                    "line",
                    "线路选择",
                    lineId,
                    listOf(
                        PlatformSettingOption("auto", "自动优选"),
                        PlatformSettingOption("cdn1", "电信专线"),
                    ),
                ).toSpecOrNull(),
                PlatformSettingItem.switchItem("hq", "优先高清", highQuality).toSpecOrNull(),
                PlatformSettingItem.slider("preload", "预加载集数", preload, 1f, 10f, 1f, "${preload.toInt()} 集")
                    .withUnit(" 集")
                    .toSpecOrNull(),
                PlatformSettingItem.action("token", "自定义密钥", store.getString("token", "未设置"), false)
                    .toSpecOrNull(),
            )
            return listOf(
                PlatformSettingGroupSpec(
                    title = "黄果高级设置",
                    specs = items,
                    sourceId = sourceId,
                    sourceName = "黄果短剧",
                    groupId = "hg.advanced",
                    order = 1,
                ),
            )
        }

        override fun applySetting(sourceId: String, action: PlatformSettingAction): PlatformSettingResult {
            val store = storeFor(sourceId)
            return when (action.id) {
                "line" -> {
                    store.putString("line", action.value)
                    PlatformSettingResult.ok("线路已切换", true, setOf(PlatformSettingResult.INVALIDATE_PLAYBACK))
                }
                "hq" -> {
                    if (!action.isChecked) {
                        return PlatformSettingResult.rejected("该源必须开启高清")
                    }
                    store.putBoolean("hq", action.isChecked)
                    PlatformSettingResult.ok("已更新", true, emptySet())
                }
                "preload" -> {
                    store.putFloat("preload", action.numericValue)
                    PlatformSettingResult.ok("", true, emptySet())
                }
                "token" -> {
                    if (action.type == PlatformSettingAction.TYPE_ACTION) {
                        PlatformSettingResult.requestTextInput("token", "输入密钥", "请输入授权码", "纯数字或字母")
                    } else {
                        store.putString("token", action.value)
                        PlatformSettingResult.ok("密钥已保存", true, emptySet())
                    }
                }
                else -> PlatformSettingResult.unsupported()
            }
        }
    }

    @Test
    fun genericPluginSettingsSupportChoiceSliderRejectionAndInputRoundTrip() {
        val backend = FakeBackend("huangguo")
        val coordinator = PlatformSettingsCoordinator(backend)

        val groups = coordinator.groupsFor(PlatformSettingGroup.PAGE_CONTENT)
        assertEquals(1, groups.size)
        val specs = groups.first().specs

        val lineChoice = specs[0] as SettingRowSpec.Choice
        assertEquals("plugin:huangguo:line", lineChoice.id)
        assertEquals("自动优选", lineChoice.value)
        assertEquals("auto", lineChoice.selectedId)

        val slider = specs[2] as SettingRowSpec.Slider
        assertEquals("plugin:huangguo:preload", slider.id)
        assertEquals(3f, slider.value, 0.001f)
        assertEquals("5 集", slider.formatValue(5f))

        // 1. Choice selects optionId ("cdn1") instead of display label
        val choiceOutcome = coordinator.dispatch(
            "plugin:huangguo:line",
            SettingIntent.Choice(index = 1, optionId = "cdn1", label = "电信专线"),
        )
        assertTrue(choiceOutcome.applied)
        assertEquals("电信专线", (choiceOutcome.updatedSpec as SettingRowSpec.Choice).value)
        assertEquals("cdn1", choiceOutcome.updatedSpec.selectedId)
        assertTrue(
            choiceOutcome.effects.contains(
                SettingUiEffect.Invalidate(setOf(PlatformSettingResult.INVALIDATE_PLAYBACK)),
            ),
        )

        // 2. Rejected switch reverts updatedSpec back to persisted true
        val rejectedOutcome = coordinator.dispatch(
            "plugin:huangguo:hq",
            SettingIntent.Switch(false),
        )
        assertFalse(rejectedOutcome.applied)
        assertTrue((rejectedOutcome.updatedSpec as SettingRowSpec.Switch).checked)
        assertTrue(rejectedOutcome.effects.contains(SettingUiEffect.Toast("该源必须开启高清")))

        // 3. Slider persists numeric value
        val sliderOutcome = coordinator.dispatch(
            "plugin:huangguo:preload",
            SettingIntent.Slider(7f),
        )
        assertTrue(sliderOutcome.applied)
        assertEquals(7f, (sliderOutcome.updatedSpec as SettingRowSpec.Slider).value, 0.001f)
        assertEquals("7 集", sliderOutcome.updatedSpec.valueLabel)

        // 4. Action triggers RequestTextInput -> SubmitInput updates action subtitle
        val actionOutcome = coordinator.dispatch("plugin:huangguo:token", SettingIntent.Action)
        assertTrue(actionOutcome.applied)
        val inputEffect = actionOutcome.effects.filterIsInstance<SettingUiEffect.RequestTextInput>().first()
        assertEquals("输入密钥", inputEffect.title)

        val submitOutcome = coordinator.dispatch(
            inputEffect.specId,
            SettingIntent.SubmitInput("abc123"),
        )
        assertTrue(submitOutcome.applied)
        assertEquals("abc123", (submitOutcome.updatedSpec as SettingRowSpec.Action).subtitle)
    }

    @Test
    fun decodeKeyRejectsMalformedOrNonMountedIds() {
        assertNull(PlatformSettingsCoordinator.decodeKey("recommend.pageSize"))
        assertNull(PlatformSettingsCoordinator.decodeKey("plugin:"))
        assertNull(PlatformSettingsCoordinator.decodeKey("plugin:hongguo:"))
        assertNull(PlatformSettingsCoordinator.decodeKey("plugin::item"))

        val parsed = PlatformSettingsCoordinator.decodeKey("plugin:hongguo:recommend.genre.short")
        assertNotNull(parsed)
        assertEquals("hongguo", parsed?.sourceId)
        assertEquals("recommend.genre.short", parsed?.itemId)
    }

    @Test
    fun itemWithBlankIdOrInvalidSliderIsFilteredOutSafely() {
        assertNull(PlatformSettingItem.switchItem("   ", "空ID", true).toSpecOrNull())
        assertNull(PlatformSettingItem.slider("bad", "无效滑杆", 5f, 10f, 10f, 1f, "").toSpecOrNull())
    }
}
