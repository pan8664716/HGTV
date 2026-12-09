// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 页面持有的统一播放器类型。所有内核都通过宿主会话实现这个接口。 */
public interface PlaybackPlayer extends Player {
    /**
     * 会话是否已经释放。
     *
     * 全局复用池在把实例交给新页面之前必须检查这一位；release() 后的实例不能
     * 再参与 play / prepare / seek，否则会表现为所有命令都 no-op。
     */
    boolean isReleased();
}
