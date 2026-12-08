// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

public final class ProgressUpdate {
    private final String platformId;
    private final String mediaId;
    private final String episodeId;
    private final int episodeIndex;
    private final long position;
    private final long duration;
    private final int episodeCount;

    public ProgressUpdate(
        String platformId,
        String mediaId,
        String episodeId,
        int episodeIndex,
        long position,
        long duration,
        int episodeCount
    ) {
        if (mediaId == null || mediaId.trim().isEmpty()) throw new IllegalArgumentException("mediaId 不能为空");
        this.platformId = platformId == null ? "" : platformId;
        this.mediaId = mediaId.trim();
        this.episodeId = episodeId == null ? "" : episodeId;
        this.episodeIndex = Math.max(0, episodeIndex);
        this.position = Math.max(0L, position);
        this.duration = Math.max(0L, duration);
        this.episodeCount = Math.max(0, episodeCount);
    }

    public String getPlatformId() { return platformId; }
    public String getMediaId() { return mediaId; }
    public String getEpisodeId() { return episodeId; }
    public int getEpisodeIndex() { return episodeIndex; }
    public long getPosition() { return position; }
    public long getDuration() { return duration; }
    public int getEpisodeCount() { return episodeCount; }
}
