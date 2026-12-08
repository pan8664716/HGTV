// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

public final class AccountLikeItem {
    private final MediaCard series;
    private final long updatedAt;

    public AccountLikeItem(MediaCard series, long updatedAt) {
        if (series == null) throw new IllegalArgumentException("series 不能为空");
        this.series = series;
        this.updatedAt = updatedAt;
    }

    public MediaCard getSeries() { return series; }
    public long getUpdatedAt() { return updatedAt; }
}
