// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/** 可选：分类页顶部一级入口；未实现时宿主退回默认「全部」或内置分类。 */
public interface CatalogTabProvider {
    List<CatalogTabDescriptor> catalogTabs() throws ContentException;
}
