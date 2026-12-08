// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 登录会话的一次快照；宿主只按 phase 渲染，不解释平台协议。 */
public final class LoginState {
    public static final String WAITING = "waiting";
    public static final String SCANNED = "scanned";
    public static final String NEED_INPUT = "need_input";
    public static final String NEED_UPSMS = "need_upsms";
    public static final String SUCCESS = "success";
    public static final String FAILED = "failed";
    public static final String EXPIRED = "expired";

    private final String phase;
    private final String message;
    private final byte[] qrPng;
    private final List<LoginField> fields;
    private final Map<String, String> credentials;
    private final String nickname;
    private final int cooldownSeconds;
    private final String upsmsNumber;
    private final String upsmsContent;

    public LoginState(
        String phase,
        String message,
        byte[] qrPng,
        List<LoginField> fields,
        Map<String, String> credentials,
        String nickname,
        int cooldownSeconds,
        String upsmsNumber,
        String upsmsContent
    ) {
        this.phase = phase == null || phase.trim().isEmpty() ? FAILED : phase.trim();
        this.message = message == null ? "" : message.trim();
        this.qrPng = qrPng == null ? new byte[0] : qrPng.clone();
        this.fields = fields == null || fields.isEmpty()
            ? Collections.<LoginField>emptyList()
            : Collections.unmodifiableList(new ArrayList<>(fields));
        this.credentials = credentials == null || credentials.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(credentials));
        this.nickname = nickname == null ? "" : nickname.trim();
        this.cooldownSeconds = Math.max(0, cooldownSeconds);
        this.upsmsNumber = upsmsNumber == null ? "" : upsmsNumber;
        this.upsmsContent = upsmsContent == null ? "" : upsmsContent;
    }

    public static LoginState waiting(String message) {
        return new LoginState(WAITING, message, null, null, null, "", 0, "", "");
    }

    public static LoginState failed(String message) {
        return new LoginState(FAILED, message, null, null, null, "", 0, "", "");
    }

    public static LoginState success(String nickname, Map<String, String> credentials) {
        return new LoginState(SUCCESS, "", null, null, credentials, nickname, 0, "", "");
    }

    public String getPhase() { return phase; }
    public String getMessage() { return message; }
    public byte[] getQrPng() { return qrPng.clone(); }
    public boolean hasQrPng() { return qrPng.length > 0; }
    public List<LoginField> getFields() { return fields; }
    public Map<String, String> getCredentials() { return credentials; }
    public String getNickname() { return nickname; }
    public int getCooldownSeconds() { return cooldownSeconds; }
    public String getUpsmsNumber() { return upsmsNumber; }
    public String getUpsmsContent() { return upsmsContent; }
    public boolean isSuccess() { return SUCCESS.equals(phase); }
    public boolean isFailed() { return FAILED.equals(phase) || EXPIRED.equals(phase); }
}
