// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/**
 * 内容插件可选能力：返回壳布局清单 {@code layout.json} 原文。
 *
 * <p>清单是纯 JSON 数据（导航页 / tab / 栏目 / 数据源绑定），壳负责解析、校验与三层合并；
 * 插件只负责按本接口提供原文。解析与格式约定见 {@code docs/壳布局声明协议-JSON方案.md}。</p>
 *
 * <p>插件未实现时（或返回 null / 抛异常），壳回退到上次良好缓存，再回退到内置出厂布局。</p>
 */
public interface LayoutManifestProvider {
    /** @return layout.json 原文（UTF-8 文本）；null 表示本插件不提供布局清单。 */
    String layoutManifestJson() throws ContentException;
}
