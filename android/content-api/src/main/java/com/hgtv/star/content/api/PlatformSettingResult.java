// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashSet;
import java.util.Set;

/**
 * 插件响应 {@link PlatformSettingsProvider#applySetting(PlatformSettingAction)} 的标准化结果。
 *
 * <p>插件通过它声明：变更是否生效、提示文本、是否需要刷新设置列表、需要使哪类宿主缓存失效，
 * 以及是否请求宿主拉起文本/扫码输入或托管操作。
 */
public final class PlatformSettingResult {
    public static final String INVALIDATE_RECOMMEND = "recommend";
    public static final String INVALIDATE_CATALOG = "catalog";
    public static final String INVALIDATE_ACCOUNT = "account";
    public static final String INVALIDATE_PLAYBACK = "playback";

    public static final String INTERACT_NONE = "";
    public static final String INTERACT_HOST_ACTION = "host_action";
    public static final String INTERACT_TEXT_INPUT = "text_input";

    private final boolean supported;
    private final boolean applied;
    private final String message;
    private final boolean refreshSettings;
    private final Set<String> invalidations;
    private final String interactionType;
    private final String interactionTarget;
    private final String interactionTitle;
    private final String interactionMessage;
    private final String interactionHint;

    private PlatformSettingResult(
        boolean supported,
        boolean applied,
        String message,
        boolean refreshSettings,
        Set<String> invalidations,
        String interactionType,
        String interactionTarget,
        String interactionTitle,
        String interactionMessage,
        String interactionHint
    ) {
        this.supported = supported;
        this.applied = applied;
        this.message = message == null ? "" : message;
        this.refreshSettings = refreshSettings;
        this.invalidations = invalidations == null || invalidations.isEmpty()
            ? Collections.<String>emptySet()
            : Collections.unmodifiableSet(new LinkedHashSet<>(invalidations));
        this.interactionType = interactionType == null ? INTERACT_NONE : interactionType;
        this.interactionTarget = interactionTarget == null ? "" : interactionTarget;
        this.interactionTitle = interactionTitle == null ? "" : interactionTitle;
        this.interactionMessage = interactionMessage == null ? "" : interactionMessage;
        this.interactionHint = interactionHint == null ? "" : interactionHint;
    }

    public static PlatformSettingResult ok() {
        return ok("", true, Collections.<String>emptySet());
    }

    public static PlatformSettingResult ok(String message) {
        return ok(message, true, Collections.<String>emptySet());
    }

    public static PlatformSettingResult ok(
        String message,
        boolean refreshSettings,
        Set<String> invalidations
    ) {
        return new PlatformSettingResult(
            true, true, message, refreshSettings, invalidations,
            INTERACT_NONE, "", "", "", ""
        );
    }

    public static PlatformSettingResult rejected(String message) {
        return new PlatformSettingResult(
            true, false, message, true, Collections.<String>emptySet(),
            INTERACT_NONE, "", "", "", ""
        );
    }

    public static PlatformSettingResult unsupported() {
        return new PlatformSettingResult(
            false, false, "", false, Collections.<String>emptySet(),
            INTERACT_NONE, "", "", "", ""
        );
    }

    public static PlatformSettingResult delegateHost(String target, String message) {
        return new PlatformSettingResult(
            true, true, message, false, Collections.<String>emptySet(),
            INTERACT_HOST_ACTION, target, "", "", ""
        );
    }

    public static PlatformSettingResult requestTextInput(
        String targetId,
        String title,
        String message,
        String hint
    ) {
        return new PlatformSettingResult(
            true, true, "", false, Collections.<String>emptySet(),
            INTERACT_TEXT_INPUT, targetId, title, message, hint
        );
    }

    public boolean isSupported() { return supported; }
    public boolean isApplied() { return applied; }
    public String getMessage() { return message; }
    public boolean shouldRefreshSettings() { return refreshSettings; }
    public Set<String> getInvalidations() { return invalidations; }
    public String getInteractionType() { return interactionType; }
    public String getInteractionTarget() { return interactionTarget; }
    public String getInteractionTitle() { return interactionTitle; }
    public String getInteractionMessage() { return interactionMessage; }
    public String getInteractionHint() { return interactionHint; }
}
