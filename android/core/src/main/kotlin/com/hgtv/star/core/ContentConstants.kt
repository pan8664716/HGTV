// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

/** 所有卡片列表统一的一页条数；首屏与后续页相同。 */
const val CATALOG_PAGE_SIZE = AppConfig.Catalog.PAGE_SIZE
const val CATALOG_FIRST_PAGE_SIZE = CATALOG_PAGE_SIZE
/** `cell/change` 榜单固定单页条数。 */
const val RANK_PAGE_SIZE = AppConfig.Catalog.RANK_API_LIMIT
/** HAR 中榜单 cell 的稳定标识。 */
const val RANK_CELL_ID = "7470092475068071998"
/** 已加载内容只剩这么多条时，界面提前请求下一页。 */
const val CATALOG_PREFETCH_REMAINING = AppConfig.Catalog.PREFETCH_REMAINING
