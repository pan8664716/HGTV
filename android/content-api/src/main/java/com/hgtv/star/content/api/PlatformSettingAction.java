// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/**
 * 宿主向插件派发的一次设置项交互事件。
 */
public final class PlatformSettingAction {
    public static final String TYPE_SWITCH = "switch";
    public static final String TYPE_CHOICE = "choice";
    public static final String TYPE_SLIDER = "slider";
    public static final String TYPE_ACTION = "action";
    public static final String TYPE_INPUT = "input";

    private final String type;
    private final String id;
    private final boolean checked;
    private final String value;
    private final float numericValue;
    private final int optionIndex;

    private PlatformSettingAction(
        String type,
        String id,
        boolean checked,
        String value,
        float numericValue,
        int optionIndex
    ) {
        this.type = type == null ? "" : type;
        this.id = id == null ? "" : id.trim();
        this.checked = checked;
        this.value = value == null ? "" : value;
        this.numericValue = numericValue;
        this.optionIndex = optionIndex;
    }

    public static PlatformSettingAction switchToggle(String id, boolean checked) {
        return new PlatformSettingAction(TYPE_SWITCH, id, checked, "", 0f, -1);
    }

    public static PlatformSettingAction choiceSelect(String id, String optionId, int optionIndex) {
        return new PlatformSettingAction(TYPE_CHOICE, id, false, optionId, 0f, optionIndex);
    }

    public static PlatformSettingAction sliderChange(String id, float value) {
        return new PlatformSettingAction(TYPE_SLIDER, id, false, "", value, -1);
    }

    public static PlatformSettingAction triggerAction(String id) {
        return new PlatformSettingAction(TYPE_ACTION, id, false, "", 0f, -1);
    }

    public static PlatformSettingAction submitInput(String id, String text) {
        return new PlatformSettingAction(TYPE_INPUT, id, false, text, 0f, -1);
    }

    public String getType() { return type; }
    public String getId() { return id; }
    public boolean isChecked() { return checked; }
    public String getValue() { return value; }
    public float getNumericValue() { return numericValue; }
    public int getOptionIndex() { return optionIndex; }
}
