// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/**
 * 单选设置项的一个可选项：把稳定的持久化标识（id）与展示文案（label）分开。
 */
public final class PlatformSettingOption {
    private final String id;
    private final String label;

    public PlatformSettingOption(String id, String label) {
        String cleanId = id == null ? "" : id.trim();
        String cleanLabel = label == null ? "" : label.trim();
        this.id = cleanId;
        this.label = cleanLabel.isEmpty() ? cleanId : cleanLabel;
    }

    public String getId() { return id; }

    public String getLabel() { return label; }
}
