// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** 详情页通用模型：卡片 + 分集 + 播放上下文。 */
public final class MediaDetail {
    private final MediaCard card;
    private final List<Episode> episodes;
    private final boolean upcoming;
    private final boolean reserved;
    private final Map<String, String> playbackContext;
    private final Map<String, String> episodeCovers;

    public MediaDetail(
        MediaCard card,
        List<Episode> episodes,
        boolean upcoming,
        boolean reserved,
        Map<String, String> playbackContext,
        Map<String, String> episodeCovers
    ) {
        if (card == null) throw new IllegalArgumentException("MediaDetail.card 不能为空");
        this.card = card;
        this.episodes = episodes == null || episodes.isEmpty()
            ? Collections.<Episode>emptyList()
            : Collections.unmodifiableList(new ArrayList<>(episodes));
        this.upcoming = upcoming;
        this.reserved = reserved;
        this.playbackContext = playbackContext == null || playbackContext.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(playbackContext));
        this.episodeCovers = episodeCovers == null || episodeCovers.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(episodeCovers));
    }

    public MediaCard getCard() { return card; }
    public List<Episode> getEpisodes() { return episodes; }
    public boolean isUpcoming() { return upcoming; }
    public boolean isReserved() { return reserved; }
    public Map<String, String> getPlaybackContext() { return playbackContext; }
    public Map<String, String> getEpisodeCovers() { return episodeCovers; }

    public String context(String key) {
        String value = playbackContext.get(key);
        return value == null ? "" : value;
    }
}
