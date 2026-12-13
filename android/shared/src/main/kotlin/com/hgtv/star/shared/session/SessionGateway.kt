// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.session

import com.hgtv.star.content.api.SessionProvider
import com.hgtv.star.core.AccountCredentials
import com.hgtv.star.shared.content.ContentService
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 会话的**唯一宿主入口**。
 *
 * 登录态 / 设备身份 / 网络预热的真源是本机书库；插件里的会话只是运行时缓存。
 * 这里把宿主的状态灌进当前平台的 [SessionProvider]，并在插件尚未加载完成时
 * 把绑定操作挂起，等 provider 出现（`ContentPluginRegistry` 通知）再执行——
 * 冷启动时书库先就绪、插件 dex 后加载，顺序天然如此。
 *
 * 插件没实现会话能力（旧插件包）时一切操作安全降级：查询返回默认值、
 * 写入进挂起队列不丢。
 */
object SessionGateway {
    private val listenerAttached = AtomicBoolean(false)
    private val pending = CopyOnWriteArrayList<(SessionProvider) -> Unit>()

    private fun provider(): SessionProvider? {
        return runCatching {
            val registry = com.hgtv.star.content.api.ContentPluginRegistry.global()
            val activeId = com.hgtv.star.shared.content.ContentService.activeSourceId()
            registry.get(activeId.ifBlank { registry.activeId })?.provider
        }.getOrNull() as? SessionProvider
    }

    /**
     * 平台侧手动录入 device_id 的协议校验（SessionProvider.normalizeManualDeviceId）。
     * 插件未就绪或未实现时返回 null（视为非法）——设备身份设置本身依赖平台会话能力。
     */
    fun normalizeManualDeviceId(raw: String): String? =
        runCatching { provider()?.normalizeManualDeviceId(raw) }.getOrNull()

    /** provider 就绪时执行；没就绪就排队，注册表变化后补执行。 */
    fun apply(block: (SessionProvider) -> Unit) {
        val current = provider()
        if (current != null) {
            block(current)
            return
        }
        pending += block
        attachListener()
        // 排队后 provider 可能刚好就绪：再试一次，命中就把队列清空。
        provider()?.let(::drain)
    }

    private fun attachListener() {
        if (!listenerAttached.compareAndSet(false, true)) return
        com.hgtv.star.content.api.ContentPluginRegistry.global()
            .addListener(object : com.hgtv.star.content.api.ContentPluginRegistry.Listener {
                override fun onPlatformsChanged() {
                    provider()?.let(::drain)
                }
            })
    }

    private fun drain(provider: SessionProvider) {
        if (pending.isEmpty()) return
        val tasks = pending.toList()
        pending.removeAll(tasks)
        tasks.forEach { task -> runCatching { task(provider) } }
    }

    /** 当前平台是否支持会话能力。 */
    fun available(): Boolean = provider() != null

    // ---- 登录态 ----

    fun isSignedIn(): Boolean = provider()?.isSignedIn ?: false

    /** 凭据快照（键约定见 SessionProvider）；平台未就绪时返回空表。 */
    fun credentialSnapshot(): Map<String, String> = provider()?.credentialSnapshot() ?: emptyMap()

    /** 把一份凭据快照灌进运行时会话；返回 false = 平台未就绪或快照无效。 */
    fun applyCredentials(snapshot: Map<String, String>): Boolean =
        provider()?.applyCredentials(snapshot) ?: false

    fun clearCredentials() = apply { it.clearCredentials() }

    fun sessionToken(): String = provider()?.sessionToken().orEmpty()

    fun setSessionToken(token: String) = apply { it.setSessionToken(token) }

    fun accountProfile() = provider()?.accountProfile()

    // ---- 设备身份 ----

    fun deviceIdentity(): Map<String, String> = provider()?.deviceIdentity() ?: emptyMap()

    fun effectiveDeviceProfile(): Map<String, String> = provider()?.effectiveDeviceProfile() ?: emptyMap()

    fun setDeviceIdentity(identity: Map<String, String>) = apply { it.setDeviceIdentity(identity) }

    fun setRegisterProfile(profile: Map<String, String>) = apply { it.setRegisterProfile(profile) }

    fun setCustomDeviceId(id: String) = apply { it.setCustomDeviceId(id) }

    fun setTvDeviceProfile(profile: Map<String, String>) = apply { it.setTvDeviceProfile(profile) }

    /** 由当前平台生成电视端设备档案；平台未实现时返回 null（宿主用自己的档案）。 */
    fun createTvDeviceProfile(seed: String): Map<String, String>? =
        provider()?.createTvDeviceProfile(seed)

    /** 由当前平台生成 User-Agent；平台未实现时返回空串（宿主用通用值）。 */
    fun userAgent(device: Map<String, String>, video: Boolean): String =
        provider()?.userAgent(device, video).orEmpty()

    /**
     * 注册设备（阻塞，调用方放 IO 线程）。返回 null = 失败；
     * 结果键：`device_id` / `install_id` / `klink_egdi` / `device_token`。
     */
    fun registerDevice(profile: Map<String, String>, withIdentity: Boolean): Map<String, String>? =
        provider()?.registerDevice(profile, withIdentity)

    fun lastRegisterError(): String = provider()?.lastRegisterError().orEmpty()

    fun clearDeviceIdentity() = apply { it.clearDeviceIdentity() }

    fun deviceCookieSnapshot(): Map<String, String> = provider()?.deviceCookieSnapshot() ?: emptyMap()

    fun primaryCookieSnapshot(): Map<String, String> = provider()?.primaryCookieSnapshot() ?: emptyMap()

    fun restoreDeviceCookies(cookies: Map<String, String>) = apply { it.restoreDeviceCookies(cookies) }

    fun deviceLevel(): Int = provider()?.deviceLevel() ?: 4

    // ---- 网络预热 ----

    fun preconnect() = apply { it.preconnect() }

    fun warmSignature() = apply { it.warmSignature() }

    fun refreshTnc(force: Boolean) {
        apply { it.refreshTnc(force) }
    }

    /** TNC 选主（会话心跳等基础设施用）；平台未就绪或无配置时返回 null。 */
    fun preferredHost(group: String): String? = provider()?.preferredHost(group)?.takeIf { it.isNotBlank() }

    fun refreshRecommendStatConfig() = apply { it.refreshRecommendStatConfig() }

    /**
     * 起一个「手机扫码 → 在手机上完成手机号登录」的一次性局域网页面
     * （见 SessionProvider.startWebLoginServer）。平台未就绪 / 不支持时返回 null。
     */
    fun startWebLoginServer(
        address: String,
        callback: com.hgtv.star.content.api.WebLoginCallback,
    ): com.hgtv.star.content.api.WebLoginHandle? =
        provider()?.startWebLoginServer(address, callback)

    // ---- 凭据快照映射（宿主类型 ↔ SPI 键值表）----

    private val credentialKeys = setOf(
        "cookie", "token", "tsSign", "deviceId", "installId", "cdid", "openudid", "expiresAt",
    )

    fun snapshotOf(credentials: AccountCredentials): Map<String, String> = buildMap {
        put("cookie", credentials.cookie)
        if (credentials.token.isNotBlank()) put("token", credentials.token)
        if (credentials.tsSign.isNotBlank()) put("tsSign", credentials.tsSign)
        if (credentials.deviceId.isNotBlank()) put("deviceId", credentials.deviceId)
        if (credentials.installId.isNotBlank()) put("installId", credentials.installId)
        if (credentials.cdid.isNotBlank()) put("cdid", credentials.cdid)
        if (credentials.openudid.isNotBlank()) put("openudid", credentials.openudid)
        if (credentials.expiresAt > 0) put("expiresAt", credentials.expiresAt.toString())
        putAll(credentials.device)
    }

    fun credentialsOf(snapshot: Map<String, String>): AccountCredentials = AccountCredentials(
        cookie = snapshot["cookie"].orEmpty(),
        token = snapshot["token"].orEmpty(),
        tsSign = snapshot["tsSign"].orEmpty(),
        deviceId = snapshot["deviceId"].orEmpty(),
        installId = snapshot["installId"].orEmpty(),
        cdid = snapshot["cdid"].orEmpty(),
        openudid = snapshot["openudid"].orEmpty(),
        expiresAt = snapshot["expiresAt"]?.toLongOrNull() ?: 0L,
        device = snapshot.filterKeys { it !in credentialKeys },
    )
}
