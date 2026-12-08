// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 与引擎无关的播放状态。 */
public final class KernelState {
    public static final int IDLE = 1;
    public static final int BUFFERING = 2;
    public static final int READY = 3;
    public static final int ENDED = 4;
    public static final int ERROR = 5;

    private KernelState() {
    }
}
