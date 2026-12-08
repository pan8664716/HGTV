// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/** 可选：分类筛选面板。 */
public interface FilterProvider {
    List<FilterRow> filters(String catalogId) throws ContentException;
}
