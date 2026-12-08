// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

public final class AccountReserveItem {
    private final MediaCard series;
    private final long updatedAt;
    private final boolean online;

    public AccountReserveItem(MediaCard series, long updatedAt, boolean online) {
        if (series == null) throw new IllegalArgumentException("series 不能为空");
        this.series = series;
        this.updatedAt = updatedAt;
        this.online = online;
    }

    public MediaCard getSeries() { return series; }
    public long getUpdatedAt() { return updatedAt; }
    public boolean isOnline() { return online; }
}
