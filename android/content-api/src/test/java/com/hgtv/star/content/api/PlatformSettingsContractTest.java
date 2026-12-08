// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import org.junit.Assert;
import org.junit.Test;

import java.util.Arrays;
import java.util.Collections;

public class PlatformSettingsContractTest {

    @Test
    public void sliderPreservesNumericValueAndBounds() {
        PlatformSettingItem item = PlatformSettingItem.slider(
            "cache.limit",
            "缓存上限",
            75f,
            10f,
            100f,
            5f,
            "75 MB"
        ).withUnit("MB");

        Assert.assertEquals(75f, item.getNumericValue(), 0.001f);
        Assert.assertEquals(10f, item.getMin(), 0.001f);
        Assert.assertEquals(100f, item.getMax(), 0.001f);
        Assert.assertEquals(5f, item.getStep(), 0.001f);
        Assert.assertEquals("75 MB", item.getValue());
        Assert.assertEquals("MB", item.getUnit());

        PlatformSettingItem clamped = PlatformSettingItem.slider(
            "cache.limit",
            "缓存上限",
            200f,
            10f,
            100f,
            0f,
            "100 MB"
        );
        Assert.assertEquals(100f, clamped.getNumericValue(), 0.001f);
        Assert.assertEquals(1f, clamped.getStep(), 0.001f);
    }

    @Test
    public void choiceWithOptionsSeparatesIdsAndLabels() {
        PlatformSettingItem item = PlatformSettingItem.choiceWithOptions(
            "recommend.audience",
            "受众",
            "male",
            Arrays.asList(
                new PlatformSettingOption("", "全部"),
                new PlatformSettingOption("male", "男频"),
                new PlatformSettingOption("female", "女频")
            )
        );

        Assert.assertEquals("male", item.getValue());
        Assert.assertEquals(Arrays.asList("全部", "男频", "女频"), item.getOptions());
        Assert.assertEquals(3, item.getChoiceOptions().size());
        Assert.assertEquals("male", item.getChoiceOptions().get(1).getId());
        Assert.assertEquals("男频", item.getChoiceOptions().get(1).getLabel());
    }

    @Test
    public void inMemorySettingsStoreSupportsTypedRoundTrips() {
        PluginSettingsStore store = PluginSettingsStore.inMemory();
        store.putBoolean("flag", true);
        store.putString("mode", "fast");
        store.putFloat("ratio", 1.5f);

        Assert.assertTrue(store.getBoolean("flag", false));
        Assert.assertEquals("fast", store.getString("mode", "auto"));
        Assert.assertEquals(1.5f, store.getFloat("ratio", 1.0f), 0.001f);

        store.remove("mode");
        Assert.assertEquals("auto", store.getString("mode", "auto"));

        store.clear();
        Assert.assertFalse(store.getBoolean("flag", false));
    }

    @Test
    public void providerDefaultApplyReturnsUnsupported() throws ContentException {
        PlatformSettingsProvider legacyProvider = new PlatformSettingsProvider() {
            @Override
            public java.util.List<PlatformSettingGroup> settings() {
                return Collections.emptyList();
            }
        };

        PlatformSettingResult result = legacyProvider.applySetting(
            PlatformSettingAction.triggerAction("test.action")
        );
        Assert.assertFalse(result.isSupported());
        Assert.assertFalse(result.isApplied());
    }
}
