// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.feature.account

import com.hgtv.star.content.api.LoginMethod
import com.hgtv.star.content.api.LoginSession
import com.hgtv.star.content.api.LoginState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class LoginStoreTest {
    @Test
    fun beginsPollsSubmitsAndCancelsOldSessionOnMethodSwitch() = runBlocking {
        var cancelledCount = 0
        val fakeSession = object : LoginSession {
            override fun start(): LoginState = LoginState.waiting("请扫码")
            override fun poll(): LoginState = LoginState.success("测试用户", mapOf("token" to "ok"))
            override fun sendCode(phone: String): LoginState = LoginState.waiting("已发送")
            override fun submitCode(phone: String, code: String): LoginState =
                LoginState.success("手机用户", mapOf("token" to "phone-ok"))
            override fun resumeUpsms(): LoginState = LoginState.waiting("验证中")
            override fun cancel() { cancelledCount++ }
        }
        val backend = object : LoginBackend {
            override fun activeSourceId(): String = "demo"
            override fun methods(sourceId: String) = listOf(
                LoginMethod("qr", "扫码登录", LoginMethod.QR, ""),
                LoginMethod("sms", "短信登录", LoginMethod.PHONE, ""),
            )
            override fun begin(sourceId: String, methodId: String): LoginSession = fakeSession
        }

        val store = LoginStore(CoroutineScope(SupervisorJob() + Dispatchers.Unconfined), backend, Dispatchers.Unconfined)
        assertEquals("qr", store.state.value.selectedMethodId)

        store.beginSession()
        assertEquals(LoginState.WAITING, store.state.value.loginState?.phase)

        store.pollSession()
        assertTrue(store.state.value.loginState?.isSuccess == true)
        assertEquals("测试用户", store.state.value.loginState?.nickname)

        store.selectMethod("sms", autoBegin = true)
        assertEquals(1, cancelledCount)
        assertEquals("sms", store.state.value.selectedMethodId)

        store.submitCode("13800000000", "1234")
        assertTrue(store.state.value.loginState?.isSuccess == true)
        assertEquals("手机用户", store.state.value.loginState?.nickname)
    }
}
