// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 内核无缝换集实现方式。 */
public enum PlayerSeamlessMode {
    /** 宿主不要做无缝换集；片尾走普通 stop + setSource。 */
    NONE,
    /** 内核自己的 playlist / next source 能力。 */
    NATIVE,
    /** 宿主双实例 + 备用 Surface 能力。 */
    HOST_DUAL,
    /** 旧插件未声明；宿主先保留兼容判定。 */
    UNSPECIFIED,
}
