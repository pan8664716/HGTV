// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 注册表里的一项：描述 + 提供者。 */
public final class PlatformHandle {
    private final PlatformDescriptor descriptor;
    private final ContentProvider provider;

    public PlatformHandle(PlatformDescriptor descriptor, ContentProvider provider) {
        if (descriptor == null) throw new IllegalArgumentException("descriptor 不能为空");
        if (provider == null) throw new IllegalArgumentException("provider 不能为空");
        this.descriptor = descriptor;
        this.provider = provider;
    }

    public PlatformDescriptor getDescriptor() { return descriptor; }
    public ContentProvider getProvider() { return provider; }
}
