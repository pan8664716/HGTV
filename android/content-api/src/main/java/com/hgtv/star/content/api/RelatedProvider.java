// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/** 可选：相关作品 / 同系列季。 */
public interface RelatedProvider {
    List<MediaCard> related(String mediaId) throws ContentException;
}
