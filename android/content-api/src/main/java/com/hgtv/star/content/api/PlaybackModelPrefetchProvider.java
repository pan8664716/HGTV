// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.api;

import java.util.List;
import java.util.Map;

/**
 * 可选能力：批量预取播放地址模型（列表页滑动预热）。
 *
 * 平台把「一批集 ID」批量换成一批播放地址并写入自己的地址缓存；
 * 宿主在推荐流预取与播放页「后面几集」预热时调用，减少逐集请求。
 * {@code playbackExtras} 的键约定与 {@link PlaybackRequest} extras 一致
 * （{@code contentType} / {@code videoPlatform}）。没实现本接口的平台由宿主
 * 逐集走 {@link PlaybackProvider} 兜底（行为一致，请求数多）。
 */
public interface PlaybackModelPrefetchProvider {
    int prefetchModels(List<String> episodeIds, Map<String, String> playbackExtras);
}
