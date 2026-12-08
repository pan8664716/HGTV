// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/**
 * 可选能力：详情请求携带附加选项。
 *
 * {@code includeAuthor=false} 表示只要主体内容（卡片 + 分集），作者由宿主稍后
 * 通过 {@link AuthorLookupProvider} 批量补查。详情页先上屏、附加字段后台补，
 * 不让一个附加字段挡住整页；实现了本接口的平台应遵守该开关，没实现的平台
 * 默认在详情里直接给作者，宿主兼容两种行为。
 */
public interface DetailOptionsProvider {
    MediaDetail detail(DetailRequest request, boolean includeAuthor) throws ContentException;
}
