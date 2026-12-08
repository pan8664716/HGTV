// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;

/** 弹幕分页回调；宿主用 isCancelled 通知插件停止后续请求。 */
public interface DanmakuSink {
    boolean isCancelled();

    void onWindow(List<DanmakuItem> items);
}
