// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 内核解码偏好。具体能落到哪一档由内核自己决定。 */
public final class DecoderMode {
    public static final int AUTO = 0;
    public static final int HARDWARE = 1;
    public static final int SOFTWARE = 2;

    private DecoderMode() {
    }
}
