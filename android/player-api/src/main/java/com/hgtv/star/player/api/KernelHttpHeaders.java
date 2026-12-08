// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import java.util.Map;

/**
 * 按 URL 取请求头。
 *
 * <p>HLS 的播放列表和分片 URL 会变，宿主的签名头 / Cookie 不能只在初始化时给一次；
 * 内核每次发请求前都应该调用它。</p>
 */
public interface KernelHttpHeaders {
    Map<String, String> headersFor(String url);
}
