// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import android.content.Context;
import android.view.Surface;

/**
 * 一个播放内核实例。
 *
 * <p>生命周期：</p>
 * <pre>
 * create() → initialize(config, listener)
 *          → setSurface(surface)?          // 可早于 setSource
 *          → setSource(source) → prepare()
 *          → play()/pause()/seekTo()/setSpeed()...
 *          → stop()                        // 可再次 setSource 复用实例
 *          → release()                     // 终态，之后不得再调用任何方法
 * </pre>
 *
 * <p>所有方法都必须在主线程调用（与 ExoPlayer 的 application thread 约定一致），
 * 除非某个内核在描述里显式声明了别的线程模型；宿主目前按主线程调用。</p>
 *
 * <p>实现方必须保证：</p>
 * <ul>
 *   <li>回调只在主线程触发；</li>
 *   <li>`release()` 后不再触发任何回调；</li>
 *   <li>任何失败都通过 {@link KernelListener#onError(KernelError)} 上报，
 *       不要静默吞掉，也不要把异常抛回宿主。</li>
 * </ul>
 */
public interface PlayerKernel {
    /** 绑定宿主配置与回调。只调用一次。 */
    void initialize(PlayerKernelConfig config, KernelListener listener);

    /** 绑定输出面。传 null 等价于 {@link #clearSurface()}。 */
    void setSurface(Surface surface);

    /** 解绑输出面。 */
    default void clearSurface() {
        setSurface(null);
    }

    /** 设置片源。可以在 stop() 之后再次调用以复用实例。 */
    void setSource(PlaybackSource source);

    /**
     * 是否支持把下一集预加载进内核，由内核自己在片尾无缝切换。
     *
     * 返回 true 时，宿主在 `addMediaSource` 阶段调用 [setNextSource]，片尾不再
     * `stop()` / `setSource()` 重建；内核切完后通过
     * [KernelListener#onMediaItemTransition] 通知宿主。
     */
    default boolean supportsSeamlessNext() {
        return false;
    }

    /** 预加载下一集。只有 [supportsSeamlessNext] 为 true 的内核需要实现。 */
    default void setNextSource(PlaybackSource source) {
    }

    /** 清掉尚未消费的下一集（手动换集 / 关自动连播 / 释放）。 */
    default void clearNextSource() {
    }

    /**
     * 立即平滑推进到已预备的下一集（用于手动切集或自动连播快速路径）。
     *
     * 返回 true 表示内核已完成内部无缝切换，宿主无需再 stop / setSource / prepare。
     */
    default boolean advanceToNext() {
        return false;
    }

    /** 开始准备。准备完成后通过 onStateChanged(READY) 通知。 */
    void prepare();

    void play();

    void pause();

    /** 停止播放但保留片源，之后可以再次 prepare()。 */
    void stop();

    /** 释放全部资源，终态。 */
    void release();

    void seekTo(long positionMs);

    void setPlayWhenReady(boolean playWhenReady);

    boolean getPlayWhenReady();

    void setVolume(float volume);

    float getVolume();

    void setSpeed(float speed);

    float getSpeed();

    /** 是否允许内核申请音频焦点。 */
    void setAudioFocusEnabled(boolean enabled);

    /** 是否允许内核在播放期间持有 CPU 唤醒锁。 */
    void setWakeLockEnabled(boolean enabled);

    /** 画面缩放方式，取值见 {@link VideoScalingMode}。 */
    void setVideoScalingMode(int mode);

    int getPlaybackState();

    boolean isPlaying();

    long getCurrentPosition();

    long getDuration();

    long getBufferedPosition();

    int getVideoWidth();

    int getVideoHeight();

    /** 最近一次错误；没有错误时返回 null。 */
    KernelError getLastError();

    default void setLooping(boolean looping) {
    }

    default boolean isLooping() {
        return false;
    }

    /** 连续拖拽进度条提示：内核可临时切到纯关键帧快速寻址，结束拖拽后恢复。 */
    default void setScrubbing(boolean scrubbing) {
    }
}
