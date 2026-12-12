// SPDX-License-Identifier: GPL-3.0-only
// Derived from drpys 22261ad; GPL-3.0. See NOTICE.md.
package com.hgtv.star.core

import java.util.UUID

object VendorConstants {
    /**
     * 两个 UA 的**模板**：机型 / 系统版本 / 固件串三处按设备档案填。
     *
     * 官方 App 的 UA 形如
     * `com.phoenix.read/<version_code> (Linux; U; Android <os_version>; zh_CN; <机型>; Build/<固件>)`，
     * 也就是「同一台设备」的又一处体现。早先这里把机型写死成 `25053RT47C`、系统写死 `Android 16`，
     * 与本机真实设备（以及 query 里的 `device_type`）对不上——同一次会话里出现两台设备。
     *
     * 模板里的三个占位符由 [userAgent] 填：
     * * `%VC%` —— 版本号（视频路径 74332 / App 路径 72232）；
     * * `%OS%` —— `os_version`；
     * * `%MODEL%` —— `device_type`（机型）；
     * * `%BUILD%` —— 固件串（`rom_version`），认不出来时回落到模板里的默认值。
     */
    private const val VIDEO_UA_TEMPLATE = "com.phoenix.read/%VC% (Linux; U; Android %OS%; zh_CN; %MODEL%; Build/%BUILD%; Cronet/TTNetVersion:8d40f833 2026-03-03 QuicVersion:21ac1950 2025-11-18)"
    private const val APP_UA_TEMPLATE = "com.phoenix.read/%VC% (Linux; U; Android %OS%; zh_CN; %MODEL%; Build/%BUILD%)"
    /** 视频路径的版本号（`version_code`）。 */
    const val VIDEO_VERSION_CODE = "74332"
    /** App 路径（搜索 / 账号 / 分类）的版本号。 */
    const val APP_VERSION_CODE = "72232"
    /** 档案里没有固件串时 UA 里用的那个（与内置档案同源）。 */
    private const val DEFAULT_BUILD = "BP2A.250605.031.A3"
    /**
     * 把档案里的串收成「能放进 HTTP 头」的形态：只留可打印 ASCII（`0x20..0x7e`）。
     *
     * 为什么必须有这一层：OkHttp 的 `Headers.checkValue` 只认这一段，头值里出现
     * `0x7eaa`（「纪」）这类字符时，`Request.Builder.header()` 会直接抛
     * `IllegalArgumentException: Unexpected char 0x7eaa at 93 in User-Agent`，
     * 请求根本发不出去——注册就表现为「设备注册失败」，根因却只是这台机器的
     * `Build.DISPLAY` / `Build.MODEL` 带了汉字（官改 ROM、杂牌机常见）。
     * 过滤后为空则回落 [fallback]：宁可报成内置那台设备，也不拼出畸形 UA。
     */
    fun headerSafe(value: String?, fallback: String): String =
        value.orEmpty().filter { it in '\u0020'..'\u007e' }.trim().ifBlank { fallback }

    /**
     * 按设备档案拼 UA；[video] 决定用哪条路径的版本号。
     *
     * 档案里没有的字段一律回落到内置值（机型 `25053RT47C` / 系统 `16` / 固件 [DEFAULT_BUILD]），
     * 因此不注入档案时行为与改动前逐字节一致。
     *
     * 三个占位符都过 [headerSafe]：本机档案来自 `Build.*`，官改 ROM 会往里塞汉字，
     * 一旦原样进头就是上面那条 `Unexpected char`（见 [headerSafe] 的注释）。
     */
    fun userAgent(device: Map<String,String>, video: Boolean): String {
        val fallbackVersion = if(video) VIDEO_VERSION_CODE else APP_VERSION_CODE
        val version = device["version_code"]?.takeIf { it.isNotBlank() } ?: fallbackVersion
        val os = headerSafe(device["os_version"], "16")
        val model = headerSafe(device["device_type"], "25053RT47C")
        // `rom_version` 是 `Build.DISPLAY`（形如 `BP2A.250605.031.A3`）；
        // 它有时带 `release-keys` 后缀（`W528JS release-keys`），UA 里不带，因此截掉。
        // 截断放在过滤之后：`P230_纪念版 N2G47H` 过滤成 `P230_ N2G47H`，再取首个 token。
        val build = headerSafe(device["rom_version"], DEFAULT_BUILD)
            .substringBefore(" ").ifBlank { DEFAULT_BUILD }
        return (if(video) VIDEO_UA_TEMPLATE else APP_UA_TEMPLATE)
            .replace("%VC%", version).replace("%OS%", os)
            .replace("%MODEL%", model).replace("%BUILD%", build)
    }
    /** TTNet 的 trace-id 形态：`00-32hex-前16hex-01`。 */
    fun traceId(): String {
        val id = UUID.randomUUID().toString().replace("-", "")
        return "00-$id-${id.substring(0, 16)}-01"
    }
    /** 没有档案时的兜底 UA（内置那一台设备）。 */
    val VIDEO_UA: String get() = userAgent(emptyMap(), video = true)

    /**
     * 红果视频 CDN 要求的最小请求头。
     *
     * 由红果内容插件写进 [StreamInfo.requestHeaders]；宿主 `RemoteVideo`
     * 不再硬编码这些厂商值，其他内容平台可以完全不带红果的 UA/Referer。
     */
    fun videoHeaders(): Map<String, String> = linkedMapOf(
        "User-Agent" to VIDEO_UA,
        "Referer" to "https://novel.snssdk.com/",
    )
    val APP_UA: String get() = userAgent(emptyMap(), video = false)
    val device = linkedMapOf(
        "iid" to "1905892595382586",
        "device_id" to "1905892595378490",
        "ac" to "wifi",
        "channel" to "update_64",
        "aid" to "8662",
        "app_name" to "novelread",
        "version_code" to "74332",
        "version_name" to "7.4.3.32",
        "device_platform" to "android",
        "os" to "android",
        "ssmix" to "a",
        "device_type" to "25053RT47C",
        "device_brand" to "Redmi",
        "language" to "zh",
        "os_api" to "36",
        "os_version" to "16",
        "manifest_version_code" to "74332",
        "resolution" to "1280*2772",
        "dpi" to "520",
        "update_version_code" to "74332",
        "host_abi" to "arm64-v8a",
        "dragon_device_type" to "phone",
        "pv_player" to "74332",
        "compliance_status" to "0",
        "need_personal_recommend" to "1",
        "player_so_load" to "1",
        "is_android_pad_screen" to "0"
    )

    /**
     * 电视端统一使用的手机兼容设备档案。
     *
     * 只保留 [identity] 中的设备身份字段；首次注册时 identity 为空，不携带旧 DID/IID。
     * `device_type` 从手机型号池按 seed 稳定选择，避免每次请求或每次窗口切换变型号。
     */
    fun tvProfile(
        identity: Map<String,String> = emptyMap(),
        seed: String = "",
    ): LinkedHashMap<String,String> {
        val effectiveSeed=seed.ifBlank {
            identity["device_id"].orEmpty().ifBlank { "hgtv-tv" }
        }
        val deviceType=TV_DEVICE_TYPES[
            (effectiveSeed.hashCode() and Int.MAX_VALUE) % TV_DEVICE_TYPES.size
        ]
        return LinkedHashMap(device).apply {
            put("ac","wifi")
            put("channel","update_64")
            put("aid","8662")
            put("app_name","novelread")
            put("version_code","74332")
            put("version_name","7.4.3.32")
            put("manifest_version_code","74332")
            put("update_version_code","74332")
            put("pv_player","74332")
            put("device_platform","android")
            put("os","android")
            put("os_api","36")
            put("os_version","16")
            put("device_type",deviceType)
            put("device_brand","Redmi")
            put("language","zh")
            put("resolution","1280*2772")
            put("dpi","520")
            put("host_abi","arm64-v8a")
            put("dragon_device_type","phone")
            put("ssmix","a")
            put("compliance_status","0")
            put("need_personal_recommend","1")
            put("player_so_load","1")
            put("is_android_pad_screen","0")
            remove("device_id")
            remove("iid")
            remove("install_id")
            identity.forEach { (key,value) ->
                if(key in TV_IDENTITY_KEYS && value.isNotBlank()) put(key,value)
            }
        }
    }

    private val TV_IDENTITY_KEYS=setOf(
        "device_id","iid","install_id","device_token","klink_egdi",
    )
    private val TV_DEVICE_TYPES=listOf(
        "23046PNC9C",
        "25053RT47C",
        "23127PN0CC",
        "22081212C",
        "2211133C",
        "23013RK75C",
        "24069RA21C",
    )

}
