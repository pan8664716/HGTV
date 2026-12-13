// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import org.json.JSONArray
import org.json.JSONObject

/**
 * 账号信息。
 *
 * 数据来自两个接口，两者都给得出昵称与头像：
 * * `GET /reading/user/info/v1/`（不带参数 = 当前登录用户）——给昵称 / 头像 / 平台号；
 * * `GET /reading/user/basic_info/get/v1/`——同一个人，另外给关注 / 粉丝 / 获赞三个计数。
 *
 * [mobile] 平台不给（只在短信里出现），因此留空由界面跳过。
 */
data class AccountProfile(
    val userId: String,
    val nickname: String,
    val avatar: String,
    /** 平台号（App 里显示为「平台号：066831371270」）。 */
    val displayId: String = "",
    val signature: String = "",
    /** 关注 / 粉丝 / 获赞；取不到时为 null，界面据此决定要不要显示这一行。 */
    val follows: Int? = null,
    val fans: Int? = null,
    val likes: Int? = null,
    /**
     * 这份「资料」其实是**匿名设备**的临时账号。
     *
     * 平台对无效 / 过期的 `sessionid` 不报错，而是把请求当成匿名设备，返回一个按
     * `device_id` 现造的账号（昵称形如「用户19058925」，平台号就是 device_id）。
     * 这种响应必须挡住——否则一份坏凭据会被当成导入成功，界面上只是「一条记录都没有」。
     */
    val anonymous: Boolean = false
)

/** 「我的收藏」里的一项（`/reading/bookapi/bookshelf/video/info/v`）。 */
data class AccountFavorite(val series: Series, val collectTime: Long, val episodes: Int)

/** 「观看历史」里的一项。 */
data class AccountHistory(
    val series: Series,
    /** 看到第几集（从 0 起；平台给的是 `vid_index`，从 1 起）。 */
    val episodeIndex: Int,
    val episodeId: String,
    val updatedAt: Long,
    /** 这部剧一共多少集；未知时为 0。 */
    val episodes: Int = 0,
    /**
     * 这一集看到第几毫秒（平台的 `current_play_time`；上传时用的就是毫秒，见
     * `ContentRepository.accountUploadProgress`）。
     *
     * 有了它，从账号侧的历史点进去才能续到那一集的那个位置，而不是从第 1 集重新开始；
     * 老数据 / 平台没给时为 0（当作「从这一集开头起」）。
     */
    val position: Long = 0
)

/** 「点赞」里的一项（`/reading/ugc/action/mget/v` 的 `action_type=3` 记录）。 */
data class AccountLike(val series: Series, val updatedAt: Long)

/** 「预约 / 追更」里的一项（`/reading/user/subscribe/list/v0/` 的 `tab_type=13`）。 */
data class AccountReserve(
    val series: Series,
    val updatedAt: Long,
    val online: Boolean = false,
    /** 官方删除接口使用的 `item_id`；它与 `series_id` 不一定相同（已上线预约尤其如此）。 */
    val itemId: String = "",
)

/**
 * 账号相关的四条列表 + 资料，一次拉齐。
 *
 * 界面拿到这一份就可以把「个人信息」页整页铺出来；四条列表各自独立，
 * 某一条失败只让那一栏空着（[errors] 里记原因），不影响其余三条。
 */
data class AccountData(
    val profile: AccountProfile?,
    val favorites: List<AccountFavorite>,
    val history: List<AccountHistory>,
    val likes: List<AccountLike>,
    val reserves: List<AccountReserve>,
    val errors: Map<String, String> = emptyMap()
) {
    /** 资料拿到了就算「参数已验证通过」：四条列表各自可以为空。 */
    val usable: Boolean get() = profile != null
}

/**
 * 一页观看历史。
 *
 * [nextOffset] 按服务端原始条目数前进，不能按 [rows] 算：本地墓碑过滤或元数据缺失
 * 都可能让展示条数少于服务端这一页的条数，用它做下一次 offset 会重复拉同一页。
 */
data class AccountHistoryPage(
    val rows: List<AccountHistory>,
    val hasMore: Boolean,
    val nextOffset: Int,
)

/**
 * 从模拟器导出的凭据（`cookieStore.xml` 解析后的结果）。
 *
 * 与 [ContentRepository.sessionToken] 的区别：这里存的是**结构化的整套登录态**
 * （Cookie 串 + 设备参数），因为 App 接口既要 Cookie 又要与之一致的设备档案。
 */
data class AccountCredentials(
    /** 可直接当 `Cookie:` 头用的整段串（`sessionid=…; uid_tt=…`）。 */
    val cookie: String,
    /**
     * 会话 `X-Tt-Token`（响应头）。
     *
     * 与 [cookie] 是**两套并行凭证**，必须分头送：`X-Tt-Token` 只放它、`Cookie` 只放 cookie。
     * 导入 `cookieStore.xml` 时为空（那份文件里不存 token），此时会话靠心跳的响应头把 token
     * 换回来（见 `SessionKeeper`）；为空就说明还没换到，不代表没登录。
     */
    val token: String = "",
    /** TicketGuard 静态签名（`bd-ticket-guard-sign-res-static-ts-sign`），可空。 */
    val tsSign: String = "",
    val deviceId: String = "",
    val installId: String = "",
    val cdid: String = "",
    val openudid: String = "",
    /** `sid_guard` 里的过期时间（秒）；解析不出来时为 0。 */
    val expiresAt: Long = 0,
    /**
     * 真机设备档案（`device_profile.json` 的字段 → 值）。
     *
     * 这些**只能从设备上读**，sessionid 拿不到（平台侧的 `passport/account/info/v2`
     * 里 `device_id` 就是 0，说明它不存设备指纹）：
     * `device_id` / `cdid` / `klink_egdi` 在 `shared_prefs` 里，
     * 机型 / 系统版本 / 分辨率要读 `getprop` 与 `wm`。
     *
     * 签名里的 `x-medusa` 要上报这套档案，写接口（追剧 / 进度）会拿它做一致性判定，
     * 因此导入凭据时**一并带上**，缺哪项就回落到 [VendorConstants.device] 的内置值。
     */
    val device: Map<String, String> = emptyMap()
) {
    val configured: Boolean get() = cookie.isNotBlank()

    /** 剩余天数；未知时为 null。 */
    fun remainingDays(now: Long = System.currentTimeMillis()): Double? =
        if (expiresAt <= 0) null else (expiresAt * 1000 - now) / 86_400_000.0
}

/**
 * `cookieStore.xml` → [AccountCredentials]。
 *
 * 该文件是 App 自己写的 `SerializableHttpCookie` 序列化结果：
 * 每个 `<string name="http://<host>/|cookieName">` 的值是一段 Java 序列化流（十六进制），
 * 里面的字符串按 `TC_STRING(0x74) + u2 长度 + UTF-8` 排列，形如 `[name, value, domain, path]`。
 *
 * **同一份登录态在文件里有十几个 host 的副本**（`snssdk.com` / `doupay.com` / `fqnovel.com` …），
 * 内容一致，取哪一个都行——这里取 `snssdk.com`（App 自己的主域）。
 *
 * 只做「取需要的字段」这一件事，不做任何网络校验——校验交给 [ContentRepository.accountData]。
 */
object AccountCredentialsParser {
    /** 组装 `Cookie:` 头时要带的字段（顺序固定，便于比对）。 */
    val COOKIE_KEYS = listOf("sessionid", "sessionid_ss", "sid_tt", "uid_tt", "uid_tt_ss", "d_ticket",
        "sid_guard", "session_tlb_tag", "store-region", "store-region-src", "install_id", "n_mh", "odin_tt", "ttreq",
        "passport_csrf_token", "passport_csrf_token_default")

    /** 默认取哪个 host 下的 cookie（文件里每个 host 都有一份同样的值）。 */
    const val DEFAULT_HOST = "snssdk.com"

    /** 从 `cookieStore.xml` 里取某个 host 下所有 cookie 的 `name → value`。 */
    fun parse(xml: String, host: String = DEFAULT_HOST): Map<String, String> {
        val result = linkedMapOf<String, String>()
        val pattern = Regex("""<string name="(https?://[^"|]+)/\|([^"]+)">([^<]*)</string>""")
        pattern.findAll(xml).forEach { match ->
            val site = match.groupValues[1].removePrefix("http://").removePrefix("https://").trimEnd('/')
            if (site != host) return@forEach
            val name = match.groupValues[2]
            val value = cookieValue(match.groupValues[3], name) ?: return@forEach
            result[name] = value
        }
        return result
    }

    /**
     * 从一段十六进制序列化流里取 [name] 后面的那个字符串。
     *
     * 手工按字节扫 `0x74 + u2 长度`，不依赖任何 Java 序列化实现：
     * 值里可能带 `%7C`（`sid_guard`）等转义，但长度前缀是字节数，因此不会错位。
     */
    private fun cookieValue(hex: String, name: String): String? {
        val bytes = hexToBytes(hex) ?: return null
        val fields = mutableListOf<String>()
        var index = 0
        while (index < bytes.size - 2) {
            if (bytes[index] == 0x74.toByte()) {
                val length = ((bytes[index + 1].toInt() and 255) shl 8) or (bytes[index + 2].toInt() and 255)
                if (length in 1..2048 && index + 3 + length <= bytes.size) {
                    val chunk = bytes.copyOfRange(index + 3, index + 3 + length)
                    if (chunk.all { it.toInt() and 255 in 0x20..0x7E }) {
                        fields += String(chunk, Charsets.US_ASCII)
                        index += 3 + length
                        continue
                    }
                }
            }
            index++
        }
        val at = fields.indexOf(name)
        return if (at >= 0 && at + 1 < fields.size) fields[at + 1] else null
    }

    private fun hexToBytes(value: String): ByteArray? {
        if (value.isEmpty() || value.length % 2 != 0 || value.any { it !in "0123456789abcdefABCDEF" }) return null
        return ByteArray(value.length / 2) { value.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
    }

    /** 取 `sid_guard` 的过期时间：`sessionid|签发时间戳|max-age|人类可读`，**过期 = 签发 + max-age**。 */
    fun expiryOf(cookie: Map<String, String>): Long {
        val guard = cookie["sid_guard"]?.replace("%7C", "|") ?: return 0
        val parts = guard.split('|')
        if (parts.size < 3) return 0
        val issued = parts[1].trim().toLongOrNull() ?: return 0
        val maxAge = parts[2].trim().toLongOrNull() ?: return 0
        return issued + maxAge
    }

    /** 组装可直接发出去的 `Cookie:` 头。 */
    fun headerOf(cookie: Map<String, String>): String =
        COOKIE_KEYS.mapNotNull { name -> cookie[name]?.let { "$name=$it" } }.joinToString("; ")

    /** 一步到位：`cookieStore.xml` → [AccountCredentials]。 */
    fun parseCredentials(xml: String, device: Map<String, String> = emptyMap()): AccountCredentials {
        val cookie = parse(xml)
        return AccountCredentials(
            cookie = headerOf(cookie),
            deviceId = device["device_id"].orEmpty(),
            installId = device["install_id"].orEmpty(),
            cdid = device["cdid"].orEmpty(),
            openudid = device["openudid"].orEmpty(),
            expiresAt = expiryOf(cookie),
            // 整份档案一起存下来：签名要用机型 / 系统版本 / cdid / klink_egdi 这些，
            // 只留上面五个字段不够。
            device = device.filterValues { it.isNotBlank() }
        )
    }

    /**
     * 从 `device_profile.json`（`tools/login-lab/dump_device.py` 的产物）里取设备档案。
     *
     * 导入时用户可以把这个文件一起传上来；解析失败就当没有，签名回落内置档案。
     */
    fun parseDeviceProfile(text: String): Map<String, String> {
        val json = runCatching { JSONObject(text) }.getOrNull() ?: return emptyMap()
        return buildMap {
            for (key in DEVICE_KEYS) {
                val value = when (key) {
                    "iid" -> json.str("install_id")
                    else -> json.str(key)
                }
                if (value.isNotBlank()) put(key, value)
            }
        }
    }

    /** 签名与 query 会用到的设备字段（`device_profile.json` 里的键名）。 */
    val DEVICE_KEYS = listOf("device_id", "iid", "cdid", "openudid", "device_type", "device_brand",
        "os_version", "os_api", "resolution", "dpi", "klink_egdi", "rom_version")

    /** `sessionid` 的形状：32 位十六进制。 */
    fun looksLikeSessionId(value: String) = value.matches(Regex("[0-9a-fA-F]{32}"))

    /**
     * 从用户粘贴的**任意一段文本**里取出 `sessionid` 的值。
     *
     * 认这几种输入（都是用户手上真实会出现的东西）：
     * 1. 纯值 —— `cf98cf3c…`；
     * 2. `sessionid=值`；
     * 3. 整段 Cookie —— `sessionid=…; uid_tt=…; …`；
     * 4. `cookieStore.xml` 里的**整行** —— `<string name="http://snssdk.com/|sessionid">HEX</string>`；
     * 5. 那一行的**值本身** —— App 序列化出来的十六进制流（`ACED00057372…`）。
     *
     * 第 4、5 两种是最容易踩的：文件里搜 `sessionid` 时，看到的是那一长串十六进制，
     * 直接粘进来就会变成一个**非法的 sessionid**（平台不报错，只把请求降级成匿名设备）。
     * 因此这里按字节扫一遍序列化流，把真正的值取出来。
     */
    fun sessionIdOf(raw: String): String {
        val text = raw.trim()
        if (text.isEmpty()) return ""
        // 4) 整行 <string>：取出引号里那段十六进制，再按下面第 5 条解。
        Regex("""<string name="[^"]*\|sessionid">([^<]*)</string>""").find(text)?.let { match ->
            val inner = sessionIdOf(match.groupValues[1])
            if (inner.isNotEmpty()) return inner
        }
        // 5) 十六进制序列化流：按 TC_STRING 扫出字段，取 `sessionid` 后面那一个。
        if (text.length > 64 && text.length % 2 == 0 && text.all { it in "0123456789abcdefABCDEF" }) {
            cookieValue(text, "sessionid")?.let { return it }
        }
        // 2)/3) k=v 串：从中挑出 sessionid 那一段（没有就返回空，由调用方报错）。
        if (text.contains('=')) {
            return text.split(';').mapNotNull { part ->
                val at = part.indexOf('=')
                if (at <= 0) null else part.substring(0, at).trim() to part.substring(at + 1).trim()
            }.firstOrNull { it.first == "sessionid" }?.second.orEmpty()
        }
        // 1) 纯值。
        return text
    }

    /** 直接粘整段 Cookie 时的入口：`key=value; key=value` → [AccountCredentials]。 */
    fun parseHeader(text: String): AccountCredentials {
        val map = text.split(';').mapNotNull { part ->
            val at = part.indexOf('=')
            if (at <= 0) null else part.substring(0, at).trim() to part.substring(at + 1).trim()
        }.toMap()
        return AccountCredentials(headerOf(map), expiresAt = expiryOf(map))
    }
}

/**
 * 账号接口的解析：把平台 JSON 变成 [AccountData]。纯函数，便于单测。
 *
 * 每条接口的真实响应形状都在这里注释清楚（参数见 [ContentRepository] 里各接口的注释）：
 * 这个平台的字段名与「看起来应该叫什么」经常不一样（历史叫 `video_data`、
 * 点赞记录藏在 `mixed_data_list` 里），因此解析逻辑集中放在这一处、只认实测结构。
 */
