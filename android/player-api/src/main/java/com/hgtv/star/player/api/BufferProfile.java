// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 缓冲偏好。宿主按设备性能 / 网络给出档位，内核按自己的缓冲模型解释。 */
public final class BufferProfile {
    public static final int LOW = 0;
    public static final int BALANCED = 1;
    public static final int HIGH = 2;

    private BufferProfile() {
    }
}
