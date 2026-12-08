// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 弹幕请求；durationSeconds=0 表示平台按自身窗口上限拉取。 */
public final class DanmakuRequest {
    private final String platformId;
    private final String mediaId;
    private final String episodeId;
    private final long durationSeconds;
    private final long startMs;

    public DanmakuRequest(String platformId, String mediaId, String episodeId, long durationSeconds, long startMs) {
        if (mediaId == null || mediaId.trim().isEmpty()) throw new IllegalArgumentException("mediaId 不能为空");
        this.platformId = platformId == null ? "" : platformId;
        this.mediaId = mediaId.trim();
        this.episodeId = episodeId == null ? "" : episodeId.trim();
        this.durationSeconds = Math.max(0L, durationSeconds);
        this.startMs = Math.max(0L, startMs);
    }

    public String getPlatformId() { return platformId; }
    public String getMediaId() { return mediaId; }
    public String getEpisodeId() { return episodeId; }
    public long getDurationSeconds() { return durationSeconds; }
    public long getStartMs() { return startMs; }
}
