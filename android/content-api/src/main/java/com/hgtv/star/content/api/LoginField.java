// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 手机号 / 验证码这类通用输入框。 */
public final class LoginField {
    public static final String TEXT = "text";
    public static final String PHONE = "phone";
    public static final String CODE = "code";

    private final String key;
    private final String label;
    private final String hint;
    private final String inputType;
    private final int maxLength;
    private final boolean required;

    public LoginField(String key, String label, String hint, String inputType, int maxLength, boolean required) {
        if (key == null || key.trim().isEmpty()) throw new IllegalArgumentException("LoginField.key 不能为空");
        this.key = key.trim();
        this.label = label == null ? "" : label.trim();
        this.hint = hint == null ? "" : hint.trim();
        this.inputType = inputType == null || inputType.trim().isEmpty() ? TEXT : inputType.trim();
        this.maxLength = Math.max(1, maxLength);
        this.required = required;
    }

    public String getKey() { return key; }
    public String getLabel() { return label; }
    public String getHint() { return hint; }
    public String getInputType() { return inputType; }
    public int getMaxLength() { return maxLength; }
    public boolean isRequired() { return required; }
}
