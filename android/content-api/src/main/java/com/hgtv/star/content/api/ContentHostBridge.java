// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/**
 * 宿主注入给插件的受信桥接（P2-06）。

 * <p>替代原先 {@code ProviderContext.host: Object}：插件不再对 {@code Any/Object}
 * 做不安全强转；宿主按需实现这个接口并把实例传给 [ProviderContext]。
 * 目前内置宿主传 null（插件自持运行时会话），接口只是把类型边界定下来，
 * 后续宿主要共享登录态 / 设备身份时在此扩展方法。</p>
 */
public interface ContentHostBridge {
    /** 宿主侧诊断透传标签；插件可以用它区分日志来源。 */
    default String hostTag() {
        return "content-host";
    }
}
