// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/** 可选：榜单列表与榜单翻页。 */
public interface RankProvider {
    List<RankDescriptor> ranks() throws ContentException;

    MediaPage rank(RankRequest request) throws ContentException;
}
