// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/** 可选：搜索。 */
public interface SearchProvider {
    MediaPage search(SearchRequest request) throws ContentException;
}
