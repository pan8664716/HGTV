// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/**
 * 内容平台的最小契约：首页、分类、详情。
 *
 * 搜索、联想、筛选、相关、播放、弹幕是可选能力，分别实现
 * {@link SearchProvider}、{@link SuggestProvider}、{@link FilterProvider}、
 * {@link RelatedProvider}、{@link PlaybackProvider}、{@link DanmakuProvider}。
 */
public interface ContentProvider {
    PlatformDescriptor descriptor();

    HomeFeed home(HomeRequest request) throws ContentException;

    MediaPage catalog(CatalogRequest request) throws ContentException;

    MediaDetail detail(DetailRequest request) throws ContentException;
}
