// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.data

import com.hgtv.star.core.AccountCredentials
import com.hgtv.star.core.session.CookieRecord
import com.hgtv.star.shared.debug.Diagnostics
import com.hgtv.star.shared.debug.StartupDeferredTasks
import com.hgtv.star.shared.session.SessionGateway

/**
 * 设备注册（匿名）的**唯一实现**：电视与手机共用。
 *
 * ## 为什么抽出来
 *
 * 「本机这台设备在平台上注册过没有」决定了三件事能不能成立：搜索出不出数据、
 * 播放取不取得到地址、弹幕有没有一条。这段逻辑原先只有电视端有（`registerDeviceOnce`），
 * 手机端是后来补的一个简化版——只判「有没有身份」，于是下面三种情况在手机上都得不到处理：
 *
 * * 旧版本用随机档案注册过、这一版把档案换成了派生值 → 身份与档案对不上，
 *   平台按陌生设备处理（搜索 `200 + 0 字节`、播放 `110001`）；
 * * 上一次换新失败（无网络 / 被风控）→ 本机记着「待换新」，却没有人再试；
 * * 注册成功之后必须**先转正候选档案、再落身份**，顺序反了下次启动又会判成对不上。
 *
 * ## 会话归属（P1.5 起）
 *
 * 全部平台交互走 [SessionGateway]：本机书库是身份与凭据的真源，插件里的会话是运行时
 * 缓存。宿主不再持有任何平台仓库对象。
 *
 * ## 换新是「先注册、成功才替换」
 *
 * 注册之前**绝不先抹掉旧身份**：失败时旧身份继续可用，用户仍然能看片；
 * 只在失败时记一个待重试标记，下次启动 / 下次取播放地址前再试。
 */
object DeviceRegistration {

    /** 一次注册尝试的结果。调用方据此决定要不要刷新界面 / 记现场。 */
    enum class Outcome {
        /** 本来就已经注册好，什么都没做。 */
        ALREADY,

        /** 这一次注册成功，身份已落盘。 */
        REGISTERED,

        /** 这一次失败了（旧身份仍在，已记待重试）。 */
        FAILED,
    }

    /**
     * 现在需不需要注册。
     *
     * 三个条件任一成立就要：档案被重建过、上一次换新失败过、或者本机根本没有身份。
     */
    fun needsRegister(library: Library): Boolean {
        // 「档案被重建过」这一条已经删掉：设备档案与种子现在都只从盘上读，
        // 不会在读取时就地重建（见 `Library.deviceProfile`）。要换身份只有一条路——
        // 用户主动重新注册，它会把候选档案挂上 `registration-pending`，由下面这一条接住。
        if (library.registrationPending()) return true
        return !library.deviceRegistered()
    }

    /**
     * 确保运行时会话已经绑定磁盘上的主设备身份。
     *
     * 书库可能已经 `deviceRegistered()`，但插件里的会话仍是空身份；推荐流若只看书库
     * 状态直接发请求，新安装首屏就会拿匿名设备取流。这里在 ID 不一致时补绑，已经一致
     * 则不做任何事，避免每次补页都短暂清空会话 Cookie。
     */
    @Synchronized
    fun ensureBound(library: Library): Outcome {
        if (!library.deviceRegistered()) {
            return registerOnce(library)
        }
        val saved = library.deviceIdentity()
        val current = SessionGateway.deviceIdentity()
        val same = current["device_id"] == saved["device_id"] &&
            current["iid"] == saved["iid"]
        if (same) return Outcome.ALREADY
        bindRegisteredIdentity(library)
        return Outcome.ALREADY
    }

    /**
     * 注册一次（**阻塞**，调用方负责放到 IO 线程）。
     *
     * @param force true = 无条件换一套新身份（档案重建之后必须这么做）。
     * @param detail 现场前缀（各端自己拼：机型、页面、账号态）。只进诊断，不影响判定。
     */
    @Synchronized
    fun registerOnce(
        library: Library,
        /** true = 无条件注册一次（已经有身份也照做，用于「换新失败后重试」）。 */
        force: Boolean = false,
        /**
         * true = **换一台设备**：生成新随机种子 → 重新派生 `cdid` / `openudid` → 新身份。
         *
         * 只有「服务端明确不认这份身份」的自愈路径才用它。普通注册（首次 / 重试）绝不能开，
         * 否则每次启动都会换一台设备，平台侧的「这台设备」就彻底没有连续性了。
         */
        regenerate: Boolean = false,
        stage: String = "device_register",
        detail: String = "",
    ): Outcome {
        if (!force && !regenerate && library.deviceRegistered()) {
            // 注册可能刚由另一条线程完成。这时运行时会话仍是注册前的空身份，必须重新
            // 绑定磁盘上的结果，否则首屏会拿着未注册设备去取播放地址，直到下一次启动
            // 重新读盘才恢复。
            bindRegisteredIdentity(library)
            return Outcome.ALREADY
        }
        // 换设备：先挂一套新的候选身份，再按它去注册。已经有候选（上一次没换成的）
        // 就不覆盖，免得把待转正的那套丢掉。
        if (regenerate && !library.hasPendingProfile()) library.queueNewDeviceIdentity()
        // 有待换的候选档案时按候选注册：平台才会把新身份绑在新档案上，
        // 而当前请求仍用旧档案 + 旧身份继续可用。
        val pendingProfile = library.hasPendingProfile()
        // 签名与 query 用的是会话里这一份档案，必须与注册请求**同一套**，
        // 否则同一次会话里会出现两台设备（风控按异常客户端处理）。
        SessionGateway.setRegisterProfile(library.registrationProfile())
        // 换新时不带旧身份：带着它，平台会原样回同一对 `device_id` / `iid`。
        // 首次注册也必须匿名：此时本机没有身份，带上登录 Cookie / token 会被平台
        // 当成“已有设备重注册”，容易直接回 device_id=0。
        val registered = SessionGateway.registerDevice(
            library.registrationProfile(),
            withIdentity = !pendingProfile && library.deviceIdentity().isNotEmpty(),
        ) ?: run {
            // 失败原因从会话的 `lastRegisterError` 拿：`registerDevice` 的契约是
            // 「失败返回 null」，异常在它内部就被吃掉了。
            val problem = SessionGateway.lastRegisterError()
            Diagnostics.fail(
                stage,
                "设备注册失败",
                if (detail.isBlank()) problem
                else "$detail cause=$problem",
                null,
            )
            // 记一个待重试标记：下次启动 / 下次取播放地址前会再试一次换新。
            library.markRegistrationPending()
            return Outcome.FAILED
        }
        library.clearRegistrationPending()
        // 先转正候选档案、再落身份：顺序反了的话 `saveDeviceIdentity` 会把旧档案的指纹
        // 写进去，下一次启动会又判成「身份与档案对不上」。
        if (pendingProfile) library.commitPendingProfile()
        commit(library, registered)
        return Outcome.REGISTERED
    }

    /** 把已经落盘的主设备身份与 Cookie 同步到运行时会话。 */
    internal fun bindRegisteredIdentity(library: Library) {
        SessionGateway.clearDeviceIdentity()
        SessionGateway.setRegisterProfile(library.registrationProfile())
        SessionGateway.setCustomDeviceId(library.customDeviceId())
        SessionGateway.setDeviceIdentity(library.deviceIdentity())
        SessionGateway.restoreDeviceCookies(library.registrationCookies())
    }

    /**
     * 把一次注册结果**落盘并交给会话**：身份、注册 Cookie、运行时里那一份身份。
     *
     * 单独抽出来是因为登录流程（电视的 `registerForPhoneLogin`、手机的
     * `registerForLogin`）也要做同一件事：那条路上的注册是**按登录账号的档案**发的，
     * 结果同样必须先落盘、再交给会话，否则下一次启动会判成「身份与档案对不上」。
     *
     * 顺序不能反：`saveDeviceIdentity` 会把**当前档案**的指纹一起写进去，
     * 所以调用方必须在调用它之前把档案换好（候选档案转正见 [registerOnce]）。
     *
     * [registered] 的键：`device_id` / `install_id` / `klink_egdi` / `device_token`。
     */
    fun commit(library: Library, registered: Map<String, String>) {
        library.saveDeviceIdentity(
            registered["device_id"].orEmpty(),
            registered["install_id"].orEmpty(),
            registered["klink_egdi"].orEmpty(),
            registered["device_token"].orEmpty(),
        )
        SessionGateway.setDeviceIdentity(library.deviceIdentity())
        // 注册下发的 Cookie（`install_id` / `ttreq` / `store-region`）落盘：
        // 它们原本只活在这个进程的内存里，重启后第一条请求就会变回「裸设备」。
        val cookies = SessionGateway.deviceCookieSnapshot()
        if (cookies.isNotEmpty()) {
            library.saveRegistrationCookies(cookies)
            SessionBootstrap.sessionStore?.saveDeviceCookies(cookies)
            // 注册 Cookie 已落盘即可继续启动；TNC 刷新放到播放首帧后，
            // 避免首次注册时和推荐 / 详情 / 播放模型抢首帧带宽。
            StartupDeferredTasks.schedule("startup.tncAfterRegistration",20_000L) {
                runCatching { SessionGateway.refreshTnc(force=true) }
            }
        }
    }

    /**
     * 登录前缺少主设备身份时，补注册当前主设备。
     *
     * 登录不再创建第三套「登录用户设备」：注册结果直接落成主设备，并立即交给会话。
     */
    fun registerLoginDevice(
        library: Library,
        profile: Map<String,String>,
    ): Map<String,String>? {
        val clean=LinkedHashMap(profile).apply {
            remove("device_id")
            remove("iid")
            remove("install_id")
            remove("klink_egdi")
            remove("device_token")
        }
        SessionGateway.setRegisterProfile(clean)
        val registered=SessionGateway.registerDevice(clean,withIdentity=false) ?: return null
        commit(library,registered)
        return registered
    }

    /**
     * 给一份登录凭据补齐当前主设备。
     *
     * 登录请求优先使用主设备。只有账号凭据自带另一台完整设备时，登录后才以账号设备为准；
     * 缺少 did / iid 的导入凭据直接补当前主设备，不再生成第三套登录设备。
     */
    fun prepareLogin(
        library: Library,
        credentials: AccountCredentials,
    ): AccountCredentials {
        var id=credentials.device["device_id"].orEmpty()
        var iid=credentials.device["iid"].orEmpty()
            .ifBlank { credentials.device["install_id"].orEmpty() }
        var usingPrimary=false
        if(id.isBlank() || iid.isBlank()) {
            usingPrimary=true
            val identity=SessionGateway.deviceIdentity()
            if(identity["device_id"].isNullOrBlank() || identity["iid"].isNullOrBlank()) {
                val profile=library.registrationProfile()
                registerLoginDevice(library,profile)
                    ?: throw IllegalStateException("登录设备注册失败")
            }
            id=SessionGateway.deviceIdentity()["device_id"].orEmpty()
            iid=SessionGateway.deviceIdentity()["iid"].orEmpty()
        }
        val device=if(usingPrimary) {
            LinkedHashMap(credentials.device).apply {
                putAll(SessionGateway.deviceIdentity())
            }
        } else {
            LinkedHashMap(credentials.device)
        }
        if(id.isNotBlank()) device["device_id"]=id
        if(iid.isNotBlank()) {
            device["iid"]=iid
            device["install_id"]=iid
        }
        val cookies=CookieRecord.headerToMap(credentials.cookie).toMutableMap()
        if(usingPrimary) {
            SessionGateway.deviceCookieSnapshot().forEach { (key,value) ->
                if(key.isNotBlank() && value.isNotBlank()) cookies[key]=value
            }
        }
        if(iid.isNotBlank() && cookies["install_id"].isNullOrBlank()) cookies["install_id"]=iid
        val prepared=credentials.copy(
            cookie=CookieRecord.mapToHeader(cookies),
            deviceId=id,
            installId=iid,
            device=device,
        )
        SessionGateway.applyCredentials(SessionGateway.snapshotOf(prepared))
        return prepared
    }
}
