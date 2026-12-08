// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * 进程级内容平台注册表。
 *
 * 内置红果与动态插件都注册到这里；界面只通过 {@link #active()} 取当前平台。
 * 注册是幂等的：同一 id 重新注册会替换旧提供者（插件热更新走这条路）。
 */
public final class ContentPluginRegistry {
    private static final ContentPluginRegistry GLOBAL = new ContentPluginRegistry();

    private final Object lock = new Object();
    private final Map<String, PlatformHandle> handles = new LinkedHashMap<>();
    private final CopyOnWriteArrayList<Listener> listeners = new CopyOnWriteArrayList<>();
    private volatile String activeId = "";

    private ContentPluginRegistry() {}

    public static ContentPluginRegistry global() {
        return GLOBAL;
    }

    public PlatformHandle register(PlatformDescriptor descriptor, ContentProvider provider) {
        PlatformHandle handle = new PlatformHandle(descriptor, provider);
        synchronized (lock) {
            handles.put(descriptor.getId(), handle);
            if (activeId.isEmpty()) activeId = descriptor.getId();
        }
        notifyChanged();
        return handle;
    }

    public PlatformHandle register(ContentPlugin plugin, ProviderContext context) throws ContentException {
        if (plugin == null) throw new IllegalArgumentException("plugin 不能为空");
        PlatformDescriptor descriptor = plugin.descriptor();
        ContentProvider provider = plugin.create(context);
        if (provider == null) throw ContentException.of(ContentException.PLUGIN, "插件没有返回 ContentProvider");
        return register(descriptor, provider);
    }

    public boolean unregister(String id) {
        boolean removed;
        synchronized (lock) {
            removed = handles.remove(id) != null;
            if (removed && id.equals(activeId)) {
                activeId = handles.isEmpty() ? "" : handles.keySet().iterator().next();
            }
        }
        if (removed) notifyChanged();
        return removed;
    }

    public PlatformHandle get(String id) {
        if (id == null) return null;
        synchronized (lock) {
            return handles.get(id);
        }
    }

    public PlatformHandle active() {
        synchronized (lock) {
            PlatformHandle handle = handles.get(activeId);
            if (handle != null) return handle;
            return handles.isEmpty() ? null : handles.values().iterator().next();
        }
    }

    public String getActiveId() {
        PlatformHandle handle = active();
        return handle == null ? "" : handle.getDescriptor().getId();
    }

    public boolean setActiveId(String id) {
        synchronized (lock) {
            if (id == null || !handles.containsKey(id)) return false;
            activeId = id;
        }
        notifyChanged();
        return true;
    }

    public List<PlatformHandle> all() {
        ArrayList<PlatformHandle> result;
        synchronized (lock) {
            result = new ArrayList<>(handles.values());
        }
        Collections.sort(result, new Comparator<PlatformHandle>() {
            @Override
            public int compare(PlatformHandle left, PlatformHandle right) {
                boolean leftBuiltIn = left.getDescriptor().isBuiltIn();
                boolean rightBuiltIn = right.getDescriptor().isBuiltIn();
                if (leftBuiltIn != rightBuiltIn) return leftBuiltIn ? -1 : 1;
                return left.getDescriptor().getName().compareTo(right.getDescriptor().getName());
            }
        });
        return Collections.unmodifiableList(result);
    }

    public void addListener(Listener listener) {
        if (listener != null) listeners.addIfAbsent(listener);
    }

    public void removeListener(Listener listener) {
        listeners.remove(listener);
    }

    private void notifyChanged() {
        for (Listener listener : listeners) {
            try {
                listener.onPlatformsChanged();
            } catch (Throwable ignored) {
                // 监听器不能影响注册表本身。
            }
        }
    }

    public interface Listener {
        void onPlatformsChanged();
    }
}
