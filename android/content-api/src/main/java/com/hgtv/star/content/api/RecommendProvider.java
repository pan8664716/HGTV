// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.Collections;
import java.util.List;

/** 可选：推荐流。 */
public interface RecommendProvider {
    /** 推荐页顶部入口；返回空表时宿主使用内置四栏。 */
    default List<RecommendTabDescriptor> recommendTabs() throws ContentException {
        return Collections.emptyList();
    }

    MediaPage recommend(RecommendRequest request) throws ContentException;

    void report(RecommendEvent event) throws ContentException;
}
