// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/**
 * 可选：平台插件向设置页挂载自己的设置分组并响应交互。
 *
 * <p>{@link #applySetting(PlatformSettingAction)} 与 {@link #setSettingsObserver(Observer)}
 * 提供默认实现，以保持对已有 ABI v1 只读声明插件的二进制兼容。
 */
public interface PlatformSettingsProvider {
    List<PlatformSettingGroup> settings();

    default PlatformSettingResult applySetting(PlatformSettingAction action) throws ContentException {
        return PlatformSettingResult.unsupported();
    }

    default void setSettingsObserver(Observer observer) {}

    interface Observer {
        void onSettingsChanged();
    }
}
