// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/** 一条通用弹幕；平台没有弹幕能力时不实现 DanmakuProvider。 */
public final class DanmakuItem {
    private final long offsetMs;
    private final String text;
    private final int color;
    private final String mode;
    private final Map<String, String> extras;

    public DanmakuItem(long offsetMs, String text, int color, String mode, Map<String, String> extras) {
        if (text == null || text.trim().isEmpty()) throw new IllegalArgumentException("DanmakuItem.text 不能为空");
        this.offsetMs = Math.max(0L, offsetMs);
        this.text = text.trim();
        this.color = color;
        this.mode = mode == null ? "" : mode.trim();
        this.extras = extras == null || extras.isEmpty()
            ? Collections.<String, String>emptyMap()
            : Collections.unmodifiableMap(new LinkedHashMap<>(extras));
    }

    public long getOffsetMs() { return offsetMs; }
    public String getText() { return text; }
    public int getColor() { return color; }
    public String getMode() { return mode; }
    public Map<String, String> getExtras() { return extras; }
}
