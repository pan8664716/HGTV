// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 一个平台设置项的不可变声明。
 *
 * <p>插件负责声明当前真实状态与边界校验；宿主负责双端（TV / 手机）统一渲染与交互派发。
 */
public final class PlatformSettingItem {
    public static final String TYPE_CHOICE = "choice";
    public static final String TYPE_SWITCH = "switch";
    public static final String TYPE_SLIDER = "slider";
    public static final String TYPE_ACTION = "action";
    public static final String TYPE_HINT = "hint";

    private final String type;
    private final String id;
    private final String title;
    private final String value;
    private final List<String> options;
    private final List<PlatformSettingOption> choiceOptions;
    private final boolean checked;
    private final float numericValue;
    private final float min;
    private final float max;
    private final float step;
    private final boolean badge;
    private final boolean enabled;
    private final String subtitle;
    private final String confirmTitle;
    private final String confirmMessage;
    private final String unit;

    private PlatformSettingItem(
        String type,
        String id,
        String title,
        String value,
        List<String> options,
        List<PlatformSettingOption> choiceOptions,
        boolean checked,
        float numericValue,
        float min,
        float max,
        float step,
        boolean badge,
        boolean enabled,
        String subtitle,
        String confirmTitle,
        String confirmMessage,
        String unit
    ) {
        this.type = type == null ? "" : type;
        this.id = id == null ? "" : id.trim();
        this.title = title == null ? "" : title;
        this.value = value == null ? "" : value;
        this.options = options == null
            ? Collections.<String>emptyList()
            : Collections.unmodifiableList(new ArrayList<>(options));
        this.choiceOptions = choiceOptions == null
            ? Collections.<PlatformSettingOption>emptyList()
            : Collections.unmodifiableList(new ArrayList<>(choiceOptions));
        this.checked = checked;
        this.numericValue = numericValue;
        this.min = min;
        this.max = max;
        this.step = step;
        this.badge = badge;
        this.enabled = enabled;
        this.subtitle = subtitle == null ? "" : subtitle;
        this.confirmTitle = confirmTitle == null ? "" : confirmTitle;
        this.confirmMessage = confirmMessage == null ? "" : confirmMessage;
        this.unit = unit == null ? "" : unit;
    }

    public static PlatformSettingItem choice(
        String id,
        String title,
        String value,
        List<String> options
    ) {
        List<String> safeOptions = options == null ? Collections.<String>emptyList() : options;
        List<PlatformSettingOption> mapped = new ArrayList<>(safeOptions.size());
        for (String label : safeOptions) {
            String text = label == null ? "" : label;
            mapped.add(new PlatformSettingOption(text, text));
        }
        return new PlatformSettingItem(
            TYPE_CHOICE, id, title, value, safeOptions, mapped,
            false, 0f, 0f, 1f, 1f, false, true, "", "", "", ""
        );
    }

    public static PlatformSettingItem choiceWithOptions(
        String id,
        String title,
        String valueId,
        List<PlatformSettingOption> options
    ) {
        List<PlatformSettingOption> safe = options == null
            ? Collections.<PlatformSettingOption>emptyList()
            : options;
        List<String> labels = new ArrayList<>(safe.size());
        for (PlatformSettingOption option : safe) {
            if (option != null) labels.add(option.getLabel());
        }
        List<PlatformSettingOption> cleanOptions = new ArrayList<>(safe.size());
        for (PlatformSettingOption option : safe) {
            if (option != null) cleanOptions.add(option);
        }
        return new PlatformSettingItem(
            TYPE_CHOICE, id, title, valueId, labels, cleanOptions,
            false, 0f, 0f, 1f, 1f, false, true, "", "", "", ""
        );
    }

    public static PlatformSettingItem switchItem(String id, String title, boolean checked) {
        return new PlatformSettingItem(
            TYPE_SWITCH, id, title, "", Collections.<String>emptyList(),
            Collections.<PlatformSettingOption>emptyList(),
            checked, 0f, 0f, 1f, 1f, false, true, "", "", "", ""
        );
    }

    public static PlatformSettingItem slider(
        String id,
        String title,
        float value,
        float min,
        float max,
        float step,
        String valueLabel
    ) {
        float low = Math.min(min, max);
        float high = Math.max(min, max);
        float safeStep = step > 0f ? step : 1f;
        float clamped = Math.max(low, Math.min(high, value));
        return new PlatformSettingItem(
            TYPE_SLIDER, id, title, valueLabel, Collections.<String>emptyList(),
            Collections.<PlatformSettingOption>emptyList(),
            false, clamped, low, high, safeStep, false, true, "", "", "", ""
        );
    }

    public static PlatformSettingItem action(
        String id,
        String title,
        String subtitle,
        boolean badge
    ) {
        return new PlatformSettingItem(
            TYPE_ACTION, id, title, subtitle, Collections.<String>emptyList(),
            Collections.<PlatformSettingOption>emptyList(),
            false, 0f, 0f, 1f, 1f, badge, true, subtitle, "", "", ""
        );
    }

    public static PlatformSettingItem hint(String id, String text) {
        return new PlatformSettingItem(
            TYPE_HINT, id, "", text, Collections.<String>emptyList(),
            Collections.<PlatformSettingOption>emptyList(),
            false, 0f, 0f, 1f, 1f, false, true, "", "", "", ""
        );
    }

    public PlatformSettingItem withEnabled(boolean enabled) {
        return new PlatformSettingItem(
            type, id, title, value, options, choiceOptions, checked, numericValue,
            min, max, step, badge, enabled, subtitle, confirmTitle, confirmMessage, unit
        );
    }

    public PlatformSettingItem withSubtitle(String subtitle) {
        return new PlatformSettingItem(
            type, id, title, value, options, choiceOptions, checked, numericValue,
            min, max, step, badge, enabled, subtitle, confirmTitle, confirmMessage, unit
        );
    }

    public PlatformSettingItem withBadge(boolean badge) {
        return new PlatformSettingItem(
            type, id, title, value, options, choiceOptions, checked, numericValue,
            min, max, step, badge, enabled, subtitle, confirmTitle, confirmMessage, unit
        );
    }

    public PlatformSettingItem withConfirm(String confirmTitle, String confirmMessage) {
        return new PlatformSettingItem(
            type, id, title, value, options, choiceOptions, checked, numericValue,
            min, max, step, badge, enabled, subtitle, confirmTitle, confirmMessage, unit
        );
    }

    public PlatformSettingItem withUnit(String unit) {
        return new PlatformSettingItem(
            type, id, title, value, options, choiceOptions, checked, numericValue,
            min, max, step, badge, enabled, subtitle, confirmTitle, confirmMessage, unit
        );
    }

    public String getType() { return type; }
    public String getId() { return id; }
    public String getTitle() { return title; }
    public String getValue() { return value; }
    public List<String> getOptions() { return options; }
    public List<PlatformSettingOption> getChoiceOptions() { return choiceOptions; }
    public boolean isChecked() { return checked; }
    public float getNumericValue() { return numericValue; }
    public float getMin() { return min; }
    public float getMax() { return max; }
    public float getStep() { return step; }
    public boolean hasBadge() { return badge; }
    public boolean isEnabled() { return enabled; }
    public String getSubtitle() { return subtitle; }
    public String getConfirmTitle() { return confirmTitle; }
    public String getConfirmMessage() { return confirmMessage; }
    public String getUnit() { return unit; }
}
