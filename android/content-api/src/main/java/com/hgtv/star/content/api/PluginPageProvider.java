// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/**
 * 内容插件可选能力：向宿主挂载自定义页面与声明式区块。
 */
public interface PluginPageProvider {
    /** 列出本插件提供的可挂载页面入口（可按 TV / 手机形态过滤）。 */
    List<PageDescriptor> pages() throws ContentException;

    /** 按 pageId 与上下文加载或续页页面区块数据。 */
    PageSchema loadPage(PageRequest request) throws ContentException;

    /** 执行区块上的命令动作（默认未处理）。 */
    default PageActionResult executeAction(PageAction action) throws ContentException {
        return PageActionResult.unhandled();
    }
}
