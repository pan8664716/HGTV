// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 通用卡片模型：所有平台的海报卡、列表卡、搜索结果都归一到这里。
 *
 * 平台私有字段放 {@link #getExtras()}，宿主不解释、只透传；这样新增平台不需要改 UI。
 */
public final class MediaCard {
    private final String id;
    private final String title;
    private final String cover;
    private final String description;
    private final String author;
    private final String badge;
    private final String label;
    private final String labelColors;
    private final String notice;
    private final String ranking;
    private final String rankingColors;
    private final String platformId;
    private final List<String> tags;
    private final int episodeCount;
    private final int seasonIndex;
    private final int playCount;
    private final long heat;
    private final boolean vertical;
    private final boolean upcoming;
    private final Map<String, String> extras;

    private MediaCard(Builder builder) {
        this.id = builder.id;
        this.title = builder.title;
        this.cover = builder.cover;
        this.description = builder.description;
        this.author = builder.author;
        this.badge = builder.badge;
        this.label = builder.label;
        this.labelColors = builder.labelColors;
        this.notice = builder.notice;
        this.ranking = builder.ranking;
        this.rankingColors = builder.rankingColors;
        this.platformId = builder.platformId;
        this.tags = builder.tags;
        this.episodeCount = builder.episodeCount;
        this.seasonIndex = builder.seasonIndex;
        this.playCount = builder.playCount;
        this.heat = builder.heat;
        this.vertical = builder.vertical;
        this.upcoming = builder.upcoming;
        this.extras = builder.extras;
    }

    public String getId() { return id; }
    public String getTitle() { return title; }
    public String getCover() { return cover; }
    public String getDescription() { return description; }
    public String getAuthor() { return author; }
    public String getBadge() { return badge; }
    public String getLabel() { return label; }
    public String getLabelColors() { return labelColors; }
    public String getNotice() { return notice; }
    public String getRanking() { return ranking; }
    public String getRankingColors() { return rankingColors; }
    public String getPlatformId() { return platformId; }
    public List<String> getTags() { return tags; }
    public int getEpisodeCount() { return episodeCount; }
    public int getSeasonIndex() { return seasonIndex; }
    public int getPlayCount() { return playCount; }
    public long getHeat() { return heat; }
    public boolean isVertical() { return vertical; }
    public boolean isUpcoming() { return upcoming; }
    public Map<String, String> getExtras() { return extras; }

    public String extra(String key) {
        String value = extras.get(key);
        return value == null ? "" : value;
    }

    public static Builder builder() {
        return new Builder();
    }

    public static final class Builder {
        private String id = "";
        private String title = "";
        private String cover = "";
        private String description = "";
        private String author = "";
        private String badge = "";
        private String label = "";
        private String labelColors = "";
        private String notice = "";
        private String ranking = "";
        private String rankingColors = "";
        private String platformId = "";
        private List<String> tags = Collections.emptyList();
        private int episodeCount;
        private int seasonIndex;
        private int playCount;
        private long heat;
        private boolean vertical;
        private boolean upcoming;
        private Map<String, String> extras = Collections.emptyMap();

        public Builder id(String value) { this.id = value == null ? "" : value.trim(); return this; }
        public Builder title(String value) { this.title = value == null ? "" : value.trim(); return this; }
        public Builder cover(String value) { this.cover = value == null ? "" : value.trim(); return this; }
        public Builder description(String value) { this.description = value == null ? "" : value.trim(); return this; }
        public Builder author(String value) { this.author = value == null ? "" : value.trim(); return this; }
        public Builder badge(String value) { this.badge = value == null ? "" : value.trim(); return this; }
        public Builder label(String value) { this.label = value == null ? "" : value.trim(); return this; }
        public Builder labelColors(String value) { this.labelColors = value == null ? "" : value.trim(); return this; }
        public Builder notice(String value) { this.notice = value == null ? "" : value.trim(); return this; }
        public Builder ranking(String value) { this.ranking = value == null ? "" : value.trim(); return this; }
        public Builder rankingColors(String value) { this.rankingColors = value == null ? "" : value.trim(); return this; }
        public Builder platformId(String value) { this.platformId = value == null ? "" : value.trim(); return this; }
        public Builder tags(List<String> value) {
            if (value == null || value.isEmpty()) {
                this.tags = Collections.emptyList();
            } else {
                ArrayList<String> copy = new ArrayList<>();
                for (String item : value) {
                    if (item != null && !item.trim().isEmpty()) copy.add(item.trim());
                }
                this.tags = Collections.unmodifiableList(copy);
            }
            return this;
        }
        public Builder tag(String value) {
            if (value == null || value.trim().isEmpty()) return this;
            ArrayList<String> copy = new ArrayList<>(this.tags);
            copy.add(value.trim());
            this.tags = Collections.unmodifiableList(copy);
            return this;
        }
        public Builder episodeCount(int value) { this.episodeCount = Math.max(0, value); return this; }
        public Builder seasonIndex(int value) { this.seasonIndex = Math.max(0, value); return this; }
        public Builder playCount(int value) { this.playCount = Math.max(0, value); return this; }
        public Builder heat(long value) { this.heat = Math.max(0L, value); return this; }
        public Builder vertical(boolean value) { this.vertical = value; return this; }
        public Builder upcoming(boolean value) { this.upcoming = value; return this; }
        public Builder extras(Map<String, String> value) {
            this.extras = value == null || value.isEmpty()
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<>(value));
            return this;
        }
        public Builder extra(String key, String value) {
            if (key == null || key.trim().isEmpty() || value == null || value.isEmpty()) return this;
            LinkedHashMap<String, String> copy = new LinkedHashMap<>(this.extras);
            copy.put(key, value);
            this.extras = Collections.unmodifiableMap(copy);
            return this;
        }

        public MediaCard build() {
            if (id.isEmpty()) throw new IllegalArgumentException("MediaCard.id 不能为空");
            if (title.isEmpty()) throw new IllegalArgumentException("MediaCard.title 不能为空");
            return new MediaCard(this);
        }
    }
}
