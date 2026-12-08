// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import java.io.IOException

/**
 * 内容协议的错误模型（宿主与插件共用）。
 *
 * 这些类型只描述「发生了什么」，不实现协议；判读与重试策略在宿主
 * （`core/error`、各播放恢复链路），抛出点在插件协议实现里。
 * 物理位置在宿主 core：搜索诊断（`SearchDiag`）与播放恢复要在宿主侧判型。
 */
class V5SignatureFailedException : IOException("v5签名已失败")

/** 递归检查异常链；v5 签名失败原样上抛，调用方的重试闸门据此停止重试。 */
fun Throwable.throwIfV5() {
    if (this is V5SignatureFailedException) throw this
    cause?.takeIf { it !== this }?.throwIfV5()
}

class SearchSessionExpiredException : IOException("搜索结果已过期，请从第 1 页重新搜索")

class SearchApiException(val reason: String, message: String) : IOException(message)

class DeviceNotRegisteredException(
    message: String = "设备正在初始化，请稍后重试",
) : IOException(message)

class AddressTimeoutException(message: String, cause: Throwable? = null) :
    IOException(message, cause)

class SignInRequiredException(
    message: String = "需要先导入账号参数（sessionid）",
) : IOException(message)
