// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.cast

/** 设备互联的连接状态（语义值，不绑定 TV / 手机各自的文案与颜色）。 */
enum class CastLinkState {
    DISABLED,
    UNPAIRED,
    PAIRED_OFFLINE,
    CONNECTED,
    BUSY,
}

/**
 * 一次设备互联状态快照。
 *
 * TV 设置页、手机设备互联页与后续 `CastProvider` SPI 都从这一份语义状态出发，
 * 再各自决定文案、图标与按钮；避免两端各写一套「未连接 / 已配对 / 已连接」判断。
 */
data class CastLinkSnapshot(
    val state: CastLinkState,
    val deviceName: String = "",
    val busyClientName: String = "",
) {
    /** 当前 UI 使用的中文短句；与改造前的 `TvCastRuntime.status` 逐字一致。 */
    fun label(): String = when (state) {
        CastLinkState.DISABLED -> "关闭"
        CastLinkState.UNPAIRED ->
            if (deviceName.isBlank()) "未连接" else "未连接 · $deviceName"
        CastLinkState.PAIRED_OFFLINE ->
            if (deviceName.isBlank()) "已配对" else "已配对 · $deviceName"
        CastLinkState.CONNECTED ->
            if (deviceName.isBlank()) "已连接" else "已连接 · $deviceName"
        CastLinkState.BUSY -> {
            val suffix = busyClientName.takeIf { it.isNotBlank() }?.let { "：$it" }.orEmpty()
            "手机已连接其他电视$suffix"
        }
    }
}

object CastLink {
    fun snapshot(
        enabled: Boolean,
        endpointName: String? = null,
        paired: Boolean = false,
        online: Boolean = false,
        busyClientName: String = "",
    ): CastLinkSnapshot {
        if (!enabled) return CastLinkSnapshot(CastLinkState.DISABLED)
        if (busyClientName.isNotBlank()) {
            return CastLinkSnapshot(CastLinkState.BUSY, busyClientName = busyClientName)
        }
        val name = endpointName.orEmpty()
        if (name.isBlank()) return CastLinkSnapshot(CastLinkState.UNPAIRED)
        if (!paired) return CastLinkSnapshot(CastLinkState.UNPAIRED, deviceName = name)
        return CastLinkSnapshot(
            state = if (online) CastLinkState.CONNECTED else CastLinkState.PAIRED_OFFLINE,
            deviceName = name,
        )
    }
}
