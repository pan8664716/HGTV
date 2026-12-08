// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.data

import android.content.Context
import com.hgtv.star.shared.debug.Diagnostics
import com.hgtv.star.shared.feature.account.AccountController

/**
 * TV 与手机共用的进程级运行时。
 *
 * 这里只放「整个进程应该只有一份」的数据对象：
 *
 * * 会话与设备身份经 SessionGateway 灌进当前平台插件（真源是本机书库）；
 * * [Library] 带本机数据写队列；
 * * [ArtworkLoader] 带封面内存缓存与下载队列。
 *
 * Activity / Fragment 可以反复创建销毁，但不能关闭这些实例。页面离开时只保存进度、
 * 冲刷待写数据和取消属于页面的任务；真正的收尾交给进程退出。
 */
object AppRuntime {
    private val lock = Any()

    @Volatile private var libraryInstance: Library? = null
    @Volatile private var artworkInstance: ArtworkLoader? = null
    @Volatile private var accountControllerInstance: AccountController? = null

    fun library(context: Context): Library =
        libraryInstance ?: synchronized(lock) {
            libraryInstance ?: Library(context.applicationContext).also { libraryInstance = it }
        }

    fun artwork(context: Context): ArtworkLoader =
        artworkInstance ?: synchronized(lock) {
            artworkInstance ?: ArtworkLoader(context.applicationContext).also { artworkInstance = it }
        }

    /** 账号数据与同步的唯一状态入口；进程内只有一份。 */
    fun accountController(context: Context): AccountController =
        accountControllerInstance ?: synchronized(lock) {
            accountControllerInstance ?: AccountController(
                library = library(context),
            ).also { accountControllerInstance = it }
        }

    /** 已初始化时读取账号控制器；供不需要 Context 的兼容层使用。 */
    fun accountControllerOrNull(): AccountController? = accountControllerInstance

}
