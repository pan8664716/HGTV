// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

public final class AccountHistoryItem {
    private final MediaCard series;
    private final String episodeId;
    private final int episodeIndex;
    private final long position;
    private final long updatedAt;
    private final int episodes;

    public AccountHistoryItem(
        MediaCard series,
        String episodeId,
        int episodeIndex,
        long position,
        long updatedAt,
        int episodes
    ) {
        if (series == null) throw new IllegalArgumentException("series 不能为空");
        this.series = series;
        this.episodeId = episodeId == null ? "" : episodeId;
        this.episodeIndex = Math.max(0, episodeIndex);
        this.position = Math.max(0L, position);
        this.updatedAt = updatedAt;
        this.episodes = Math.max(0, episodes);
    }

    public MediaCard getSeries() { return series; }
    public String getEpisodeId() { return episodeId; }
    public int getEpisodeIndex() { return episodeIndex; }
    public long getPosition() { return position; }
    public long getUpdatedAt() { return updatedAt; }
    public int getEpisodes() { return episodes; }
}
