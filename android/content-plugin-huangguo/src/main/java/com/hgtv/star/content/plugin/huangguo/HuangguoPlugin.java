// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.plugin.huangguo;

import com.hgtv.star.content.api.ContentPlugin;
import com.hgtv.star.content.api.ContentProvider;
import com.hgtv.star.content.api.PlatformDescriptor;
import com.hgtv.star.content.api.ProviderContext;

/** huangguo 官方源内容插件入口。 */
public final class HuangguoPlugin implements ContentPlugin {
    @Override
    public PlatformDescriptor descriptor() {
        return HuangguoPlatform.DESCRIPTOR;
    }

    @Override
    public ContentProvider create(ProviderContext context) {
        return new HuangguoProvider(context);
    }
}
