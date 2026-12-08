// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.data

import com.hgtv.star.core.VendorConstants
import com.hgtv.star.shared.compat.DeviceForm
import com.hgtv.star.shared.session.SessionGateway

/**
 * 把**本机身份与会话**灌进运行时会话：电视与手机共用这一份。
 *
 * ## 为什么必须有这一步
 *
 * 书库读完那一刻不灌回去，三件事同时不成立：
 *
 * * `SessionGateway.isSignedIn()` 永远是 false → 收藏 / 进度 / 历史全走「没登录就静默跳过」，
 *   用户明明登录了，看的十集一条都没上云；
 * * App 搜索按匿名设备请求，未注册设备回 `200 + 0 字节`，界面上就是「搜不到」；
 * * 播放取地址按陌生设备计额度，容易撞限流（`101000 服务异常`）。
 *
 * ## 为什么抽出来
 *
 * 这六项赋值原先在电视端 `applyAccount()` 里，手机端是后来照抄的一份。抄一份的后果
 * 是可预见的：漏一项（手机端最初就漏了 `sessionToken`）就只在那一端出现「搜索不对」，
 * 而两边的现象描述一模一样，排查时根本分不出是哪一端漏的。
 *
 * 幂等：只是把几份内存值抄进运行时会话，重复调没有副作用。
 *
 * ## 会话归属（P1.5 起）
 *
 * 本机书库是真源；运行时会话在当前平台的插件里（[SessionGateway]）。插件尚未加载完成
 * 时 [SessionGateway] 会把绑定挂起，provider 出现后自动补执行。
 */
object IdentityBinder {

    /**
     * 灌一次。书库没读完时**什么都不做**：那时 `deviceIdentity()` / `account()` 读到的
     * 都是空表，灌进去等于把会话清空一次。
     */
    fun bind(library: Library) {
        if (!library.isLoaded) return
        val tv = library.isTvDeviceForProfile()
        val tvProfile = if(tv) {
            VendorConstants.tvProfile(seed = library.deviceProfile()["cdid"].orEmpty())
        } else {
            emptyMap()
        }
        SessionGateway.setTvDeviceProfile(tvProfile)
        if(library.customDeviceId().isNotBlank()) SessionGateway.clearDeviceIdentity()
        // 设备身份：只有平台注册下发的那一对（没注册过时是空表，不自编随机值）。
        SessionGateway.setRegisterProfile(if(tv) tvProfile else library.deviceProfile())
        SessionGateway.setCustomDeviceId(library.customDeviceId())
        SessionGateway.setDeviceIdentity(library.deviceIdentity())
        // 账号凭据：`isSignedIn` 与所有账号接口都看它。
        runCatching { library.account() }.getOrNull()?.takeIf { it.configured }?.let { credentials ->
            SessionGateway.applyCredentials(SessionGateway.snapshotOf(credentials))
        }
        // 注册下发的 Cookie（`install_id` / `ttreq` / `store-region`）：少了它，
        // 新进程的第一轮请求是「裸设备」，平台按陌生设备处理。
        runCatching { SessionGateway.restoreDeviceCookies(library.registrationCookies()) }
        // 心跳的设备头与业务请求同源：登录后使用账号设备，未登录使用主设备。
        SessionGateway.apply { provider -> SessionBootstrap.updateDevice(provider.effectiveDeviceProfile()) }
        // 历史遗留的「只给搜索用的口令」：搜索接口认它。
        SessionGateway.setSessionToken(runCatching { library.searchToken }.getOrDefault("").ifBlank { "" })
    }
}

/**
 * 是否使用电视统一设备档案。
 *
 * 首次启动由用户明确选择界面形态，之后以这份选择为准，不再自动探测覆盖。
 */
internal fun Library.isTvDeviceForProfile(): Boolean {
    return DeviceForm.ofStored(deviceForm)==DeviceForm.TV
}
