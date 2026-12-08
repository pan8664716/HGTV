// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

public final class AccountFavoriteItem {
    private final MediaCard series;
    private final long collectTime;
    private final int episodes;

    public AccountFavoriteItem(MediaCard series, long collectTime, int episodes) {
        if (series == null) throw new IllegalArgumentException("series 不能为空");
        this.series = series;
        this.collectTime = collectTime;
        this.episodes = Math.max(0, episodes);
    }

    public MediaCard getSeries() { return series; }
    public long getCollectTime() { return collectTime; }
    public int getEpisodes() { return episodes; }
}
