// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.kernel.mpv;

/**
 * MPV 内核事件决策（纯函数，无 Android 依赖）。
 *
 * <p>从 {@link MpvPlaybackKernel} 抽出的判定规则集中在这一处。
 * {@code :player-kernel-test} 用纯 JVM 方式编译同一份源码并逐条钉死：
 * 内核行为改动必须先改这里并补测试，避免真机回归才发现语义漂移。</p>
 */
public final class MpvEventPolicy {

    private MpvEventPolicy() {
    }

    /**
     * FILE_LOADED 后早到的 END_FILE 里「明显没播完」的尾部长度阈值。
     * 距片尾不足 1s 的 END_FILE 按正常 EOF 处理（超短视频 / seek 到片尾）。
     */
    static final long TRUNCATE_TAIL_MS = 1_000L;

    /**
     * 判断一次 END_FILE 是否为「明显没播完就中断」。
     *
     * <p>调用点：FILE_LOADED 后 1 秒内到达、且 {@code stopped == false} 的 END_FILE。
     * {@code durationMs <= 0}（时长未知，直播类流）时保守返回 false 走 EOF 兜底；
     * 超短视频在片尾前 1s 内自然结束同样返回 false——这两类宁可少报一次失败，
     * 也不能把正常 EOF 误报成错误页。</p>
     *
     * @return true = 上报真失败（decoder init 失败 / header 被拒 / CDN 403 类中断）
     */
    public static boolean isTruncatedPlayback(long durationMs, long positionMs) {
        if (durationMs <= 0L) {
            return false;
        }
        return positionMs < durationMs - TRUNCATE_TAIL_MS
                && positionMs < durationMs / 2;
    }

    /**
     * FILE_LOADED 是否对应排队的下一集（内建 playlist 自动推进或手动 advanceToNext）。
     *
     * <p>判定与内核内联实现逐字一致：路径精确匹配，或播放位置已经前进
     * （playlist-pos &gt; 0）。playlist-clear 之后固定回到 pos=0 起步，
     * 因此两个条件缺一不可。</p>
     */
    public static boolean isNextLoaded(
            boolean nextQueued,
            String nextUri,
            String nextMediaId,
            String loadedPath,
            int playlistPosition) {
        return nextQueued
                && nextMediaId != null
                && ((nextUri != null && loadedPath != null && nextUri.equals(loadedPath))
                || playlistPosition > 0);
    }

    /**
     * header 不兼容时，片尾会走 {@code setSource(pending)} 而不是 mpv 原生 playlist。
     * 这次加载完成后必须补发一次 {@code onMediaItemTransition}，否则宿主 currentIndex
     * 会停在上一集，后续 syncNextSource 会重复排队同一集。
     */
    public static boolean shouldDispatchManualTransition(String mediaId) {
        return mediaId != null && !mediaId.isEmpty();
    }
}
