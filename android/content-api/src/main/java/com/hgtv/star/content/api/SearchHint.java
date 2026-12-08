// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 搜索联想词；card 非空表示这条本身就是一部剧，可直接进详情。 */
public final class SearchHint {
    private final String name;
    private final MediaCard card;
    private final String wordType;

    public SearchHint(String name, MediaCard card, String wordType) {
        if (name == null || name.trim().isEmpty()) throw new IllegalArgumentException("SearchHint.name 不能为空");
        this.name = name.trim();
        this.card = card;
        this.wordType = wordType == null ? "" : wordType.trim();
    }

    public String getName() { return name; }
    public MediaCard getCard() { return card; }
    public String getWordType() { return wordType; }
}
