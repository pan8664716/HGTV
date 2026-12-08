// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.huangguo;

import com.hgtv.star.content.api.PlatformCapabilities;
import com.hgtv.star.content.api.PlatformDescriptor;

/** 黄果短剧官方源内容插件。 */
public final class HuangguoPlatform {
    public static final String ID = "huangguo";
    public static final String VERSION = "1.0.1";

    public static final PlatformDescriptor DESCRIPTOR = PlatformDescriptor.builder(ID, "黄果短剧")
            .version(VERSION)
            .minSdk(19)
            .capabilities(PlatformCapabilities.of(
                    PlatformCapabilities.HOME,
                    PlatformCapabilities.CATALOG,
                    PlatformCapabilities.DETAIL,
                    PlatformCapabilities.SEARCH,
                    PlatformCapabilities.SUGGEST,
                    PlatformCapabilities.HOT_SEARCH,
                    PlatformCapabilities.FILTERS,
                    PlatformCapabilities.RELATED,
                    PlatformCapabilities.PLAYBACK,
                    PlatformCapabilities.RECOMMEND,
                    PlatformCapabilities.RANK
            ))
            .description("黄果短剧官方内容源。")
            .homepage("https://github.com/pan8664716/HGTV-content-plugins")
            .build();

    private HuangguoPlatform() {}
}
