// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/**
 * 内核 → 宿主的回调。
 *
 * <p><b>线程约定</b>：全部回调必须在主线程触发。内核内部可以用任意工作线程，
 * 但跨到宿主之前要自己 `Handler.post` 到主线程；宿主不替内核做线程切换。</p>
 *
 * <p>所有方法都有默认空实现，插件只覆写自己关心的事件。</p>
 */
public interface KernelListener {
    default void onStateChanged(int state) {
    }

    default void onPlayWhenReadyChanged(boolean playWhenReady) {
    }

    default void onIsPlayingChanged(boolean isPlaying) {
    }

    default void onVideoSizeChanged(int width, int height) {
    }

    /**
     * 内核解封装到的视频格式。
     *
     * <p>这是可选回调：内核在准备完成、拿到真实轨道信息后调用一次即可。宿主用它补全
     * 调试面板里的编码、分辨率、帧率与码率；旧插件不实现也不影响播放。</p>
     *
     * @param mimeType         视频 sample MIME，例如 {@code video/hevc}
     * @param codecs           codec string，例如 {@code hvc1.1.6.L120.90}；未知传空串
     * @param width            视频宽（像素）；未知传 0
     * @param height           视频高（像素）；未知传 0
     * @param frameRate        帧率；未知传 0
     * @param bitrate          码率（bit/s）；未知传 0
     * @param rotationDegrees  旋转角度；未知传 0
     */
    default void onVideoFormat(
            String mimeType,
            String codecs,
            int width,
            int height,
            float frameRate,
            int bitrate,
            int rotationDegrees) {
    }

    /**
     * 内核实际选中的视频解码器。
     *
     * <p>可选回调。系统播放器（MediaPlayer）拿不到真实组件名时可以传
     * {@code "系统自选"}；第三方内核拿不到时传空串。宿主会把它显示在调试面板的
     * 「解码」一行，旧插件不调用时面板显示「内核未上报」。</p>
     *
     * @param decoderName             解码器实现名
     * @param initializationDurationMs 初始化耗时；未知传 -1
     */
    default void onVideoDecoderInitialized(String decoderName, long initializationDurationMs) {
    }

    default void onFirstFrameRendered() {
    }

    /**
     * 内核真实解码并准备渲染视频帧时回调（按需节流）。
     *
     * <p>用于驱动真实视频帧监控（{@code PictureWatchdog}），避免宿主只能用定时器猜测仍在出画。</p>
     */
    default void onVideoFrameRendered() {
    }

    default void onBufferedPositionChanged(long positionMs) {
    }

    default void onPositionDiscontinuity(long positionMs) {
    }

    /**
     * 内核即将内部切到下一集（例如单实例播放列表到达当前集末尾）。
     *
     * 宿主可在此时保留当前画面末帧，直到下一集首帧真正上屏再撤下。
     */
    default void onSeamlessTransitionStarting() {
    }

    /**
     * 内核自己完成了下一集切换（预加载 / 播放列表 / next player）。
     *
     * 宿主收到后只更新集号与界面，不再调用 [PlayerKernel#setSource] 重建播放器。
     */
    default void onMediaItemTransition(String mediaId) {
    }

    default void onSpeedChanged(float speed) {
    }

    /** 上报真实 AudioSessionId，供宿主可选做非 TV 响度均衡或音频焦点关联。 */
    default void onAudioSessionId(int audioSessionId) {
    }

    default void onError(KernelError error) {
    }

    default void onReleased() {
    }
}
