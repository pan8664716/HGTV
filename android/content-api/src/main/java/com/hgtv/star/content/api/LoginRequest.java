// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

public final class LoginRequest {
    private final String platformId;
    private final String methodId;

    public LoginRequest(String platformId, String methodId) {
        if (methodId == null || methodId.trim().isEmpty()) throw new IllegalArgumentException("methodId 不能为空");
        this.platformId = platformId == null ? "" : platformId;
        this.methodId = methodId.trim();
    }

    public String getPlatformId() { return platformId; }
    public String getMethodId() { return methodId; }
}
