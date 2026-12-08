// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

public final class AccountRequest {
    private final String platformId;

    public AccountRequest(String platformId) {
        this.platformId = platformId == null ? "" : platformId;
    }

    public String getPlatformId() { return platformId; }
}
