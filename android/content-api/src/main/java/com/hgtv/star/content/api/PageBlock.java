// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 插件自定义界面与详情扩展区的标准区块模型。
 */
public final class PageBlock {
    public static final String KIND_BANNER = "banner";
    public static final String KIND_CAROUSEL = "carousel";
    public static final String KIND_GRID = "grid";
    public static final String KIND_CHIPS = "chips";
    public static final String KIND_TEXT_CARD = "text_card";
    public static final String KIND_ACTION_ROW = "action_row";

    private final String kind;
    private final String id;
    private final String title;
    private final String subtitle;
    private final String body;
    private final String badge;
    private final String coverUrl;
    private final int columns;
    private final List<MediaCard> cards;
    private final List<PageChip> chips;
    private final PageAction action;

    private PageBlock(Builder builder) {
        this.kind = nonNull(builder.kind);
        this.id = nonNull(builder.id);
        this.title = nonNull(builder.title);
        this.subtitle = nonNull(builder.subtitle);
        this.body = nonNull(builder.body);
        this.badge = nonNull(builder.badge);
        this.coverUrl = nonNull(builder.coverUrl);
        this.columns = Math.max(0, builder.columns);
        this.cards = builder.cards == null || builder.cards.isEmpty()
            ? Collections.emptyList()
            : Collections.unmodifiableList(new ArrayList<>(builder.cards));
        this.chips = builder.chips == null || builder.chips.isEmpty()
            ? Collections.emptyList()
            : Collections.unmodifiableList(new ArrayList<>(builder.chips));
        this.action = builder.action;
    }

    public String kind() { return kind; }
    public String id() { return id; }
    public String title() { return title; }
    public String subtitle() { return subtitle; }
    public String body() { return body; }
    public String badge() { return badge; }
    public String coverUrl() { return coverUrl; }
    public int columns() { return columns; }
    public List<MediaCard> cards() { return cards; }
    public List<PageChip> chips() { return chips; }
    public PageAction action() { return action; }

    public static Builder builder(String kind, String id) {
        return new Builder(kind, id);
    }

    public static final class Builder {
        private final String kind;
        private final String id;
        private String title = "";
        private String subtitle = "";
        private String body = "";
        private String badge = "";
        private String coverUrl = "";
        private int columns = 0;
        private List<MediaCard> cards = Collections.emptyList();
        private List<PageChip> chips = Collections.emptyList();
        private PageAction action;

        private Builder(String kind, String id) {
            this.kind = kind;
            this.id = id;
        }

        public Builder title(String value) { this.title = value; return this; }
        public Builder subtitle(String value) { this.subtitle = value; return this; }
        public Builder body(String value) { this.body = value; return this; }
        public Builder badge(String value) { this.badge = value; return this; }
        public Builder coverUrl(String value) { this.coverUrl = value; return this; }
        public Builder columns(int value) { this.columns = value; return this; }
        public Builder cards(List<MediaCard> value) { this.cards = value; return this; }
        public Builder chips(List<PageChip> value) { this.chips = value; return this; }
        public Builder action(PageAction value) { this.action = value; return this; }
        public PageBlock build() { return new PageBlock(this); }
    }

    private static String nonNull(String value) {
        return value == null ? "" : value;
    }
}
