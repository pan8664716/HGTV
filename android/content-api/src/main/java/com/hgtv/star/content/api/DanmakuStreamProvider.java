// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/**
 * 可选：边拉边画的弹幕。实现应在一个调用内按窗口回调 sink，并在取消时尽快返回。
 *
 * 不实现该接口时，宿主退回 {@link DanmakuProvider#load} 的一次性结果。
 */
public interface DanmakuStreamProvider extends DanmakuProvider {
    void loadStream(DanmakuRequest request, DanmakuSink sink) throws ContentException;
}
