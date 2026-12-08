// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

/**
 * 可选能力：作废某集的全部档位播放地址。
 *
 * 「队列里那一集失败了」这类场景只知道集 ID，不知道当初取地址时的画质上限，
 * 精确键算不出来——平台需要能把该集**所有档位**的地址缓存整体作废，
 * 否则重切时会原样命中同一条坏地址。没实现本接口的平台默认没有地址缓存
 * （或由平台自己决定失效策略），宿主跳过这一步。
 */
public interface PlaybackInvalidationProvider {
    void forgetStreamAllQualities(String episodeId) throws ContentException;

    /** 重试自愈用：清空平台侧的批量播放模型缓存（地址缓存仍按集失效）。 */
    void clearModelCaches() throws ContentException;
}
