// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/**
 * 内容插件可选能力：在详情页扩展额外声明式区块（如演职员表、专题关联、榜单排名等）。
 */
public interface DetailExtensionProvider {
    List<PageBlock> detailBlocks(DetailRequest request) throws ContentException;
}
