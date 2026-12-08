// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/** 可选：联想词与热搜词。 */
public interface SuggestProvider {
    List<SearchHint> suggest(String keyword, int count) throws ContentException;

    List<String> hotSearches(int limit) throws ContentException;
}
