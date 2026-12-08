// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/**
 * 内核插件 ABI 的版本与状态常量。
 *
 * <p>插件只认这里的整数，不认宿主内部的 ExoPlayer 常量。宿主负责把内核状态翻译成
 * 页面需要的 ExoPlayer 常量（见 {@code KernelExoPlayer}），页面因此不需要知道
 * 底下是 ExoPlayer、MediaPlayer、IJK、VLC 还是别的引擎。</p>
 */
public final class PlayerApi {
    /** 当前插件 ABI 版本。破坏性改动必须 +1，旧插件会被宿主拒绝加载。 */
    public static final int VERSION = 1;

    /** 时长未知。数值与 ExoPlayer 的 C.TIME_UNSET 一致，桥接时不需要再翻译。 */
    public static final long TIME_UNSET = Long.MIN_VALUE + 1;

    private PlayerApi() {
    }
}
