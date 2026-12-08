// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.io.File;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 插件创建时的宿主上下文。
 *
 * {@link #getHost()} 返回受信的 {@link ContentHostBridge}；宿主未注入时为 null，
 * 插件应自持运行时会话。插件配置持久化请使用 {@link #getSettingsStore()}。
 */
public final class ProviderContext {
    private final String appVersion;
    private final int sdkInt;
    private final Map<String, String> deviceProfile;
    private final File cacheDir;
    private final File filesDir;
    private final ProviderLogger logger;
    private final ContentHostBridge host;
    private final PluginSettingsStore settingsStore;

    public ProviderContext(
        String appVersion,
        int sdkInt,
        Map<String, String> deviceProfile,
        File cacheDir,
        File filesDir,
        ProviderLogger logger,
        ContentHostBridge host
    ) {
        this(appVersion, sdkInt, deviceProfile, cacheDir, filesDir, logger, host, null);
    }

    public ProviderContext(
        String appVersion,
        int sdkInt,
        Map<String, String> deviceProfile,
        File cacheDir,
        File filesDir,
        ProviderLogger logger,
        ContentHostBridge host,
        PluginSettingsStore settingsStore
    ) {
        this.appVersion = appVersion == null ? "" : appVersion;
        this.sdkInt = sdkInt;
        this.deviceProfile = deviceProfile == null || deviceProfile.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(deviceProfile));
        this.cacheDir = cacheDir;
        this.filesDir = filesDir;
        this.logger = logger;
        this.host = host;
        this.settingsStore = settingsStore == null ? PluginSettingsStore.inMemory() : settingsStore;
    }

    public String getAppVersion() { return appVersion; }
    public int getSdkInt() { return sdkInt; }
    public Map<String, String> getDeviceProfile() { return deviceProfile; }
    public File getCacheDir() { return cacheDir; }
    public File getFilesDir() { return filesDir; }
    public ProviderLogger getLogger() { return logger; }
    public ContentHostBridge getHost() { return host; }
    public PluginSettingsStore getSettingsStore() { return settingsStore; }
}
