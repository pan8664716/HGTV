// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** 首页一次加载的全部剧架。 */
public final class HomeFeed {
    private final List<HomeSection> sections;

    public HomeFeed(List<HomeSection> sections) {
        this.sections = sections == null || sections.isEmpty()
            ? Collections.<HomeSection>emptyList()
            : Collections.unmodifiableList(new ArrayList<>(sections));
    }

    public static HomeFeed empty() {
        return new HomeFeed(null);
    }

    public List<HomeSection> getSections() { return sections; }
}
