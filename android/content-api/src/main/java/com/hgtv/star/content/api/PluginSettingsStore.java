// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.concurrent.ConcurrentHashMap;

/**
 * 宿主按插件 id 隔离提供的轻量级键值设置存储。
 *
 * <p>插件无需依赖 Android Context 或自己管理文件并发锁即可持久化自身配置；
 * 卸载插件时宿主会清理该存储。
 */
public interface PluginSettingsStore {
    String getString(String key, String defaultValue);

    boolean getBoolean(String key, boolean defaultValue);

    float getFloat(String key, float defaultValue);

    void putString(String key, String value);

    void putBoolean(String key, boolean value);

    void putFloat(String key, float value);

    void remove(String key);

    void clear();

    /** 线程安全的内存实现；用于单测或旧版 7 参 ProviderContext 兜底。 */
    static PluginSettingsStore inMemory() {
        return new InMemoryPluginSettingsStore();
    }
}

final class InMemoryPluginSettingsStore implements PluginSettingsStore {
    private final ConcurrentHashMap<String, Object> values = new ConcurrentHashMap<>();

    @Override
    public String getString(String key, String defaultValue) {
        if (key == null) return defaultValue;
        Object raw = values.get(key);
        return raw instanceof String ? (String) raw : defaultValue;
    }

    @Override
    public boolean getBoolean(String key, boolean defaultValue) {
        if (key == null) return defaultValue;
        Object raw = values.get(key);
        return raw instanceof Boolean ? (Boolean) raw : defaultValue;
    }

    @Override
    public float getFloat(String key, float defaultValue) {
        if (key == null) return defaultValue;
        Object raw = values.get(key);
        return raw instanceof Float ? (Float) raw : defaultValue;
    }

    @Override
    public void putString(String key, String value) {
        if (key == null) return;
        if (value == null) values.remove(key);
        else values.put(key, value);
    }

    @Override
    public void putBoolean(String key, boolean value) {
        if (key == null) return;
        values.put(key, value);
    }

    @Override
    public void putFloat(String key, float value) {
        if (key == null) return;
        values.put(key, value);
    }

    @Override
    public void remove(String key) {
        if (key != null) values.remove(key);
    }

    @Override
    public void clear() {
        values.clear();
    }
}
