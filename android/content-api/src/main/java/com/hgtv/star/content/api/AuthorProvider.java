// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/** 可选：作者作品 / 同出品方作品。 */
public interface AuthorProvider {
    List<MediaCard> authorWorks(AuthorRequest request) throws ContentException;
}
