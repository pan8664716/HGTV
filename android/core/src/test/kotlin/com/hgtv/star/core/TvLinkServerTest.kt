// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import com.hgtv.star.core.cast.CastRemoteActions
import com.hgtv.star.core.cast.CastRemoteCommand
import com.hgtv.star.core.cast.CastRemoteState
import com.hgtv.star.core.cast.TvLinkAuthStore
import com.hgtv.star.core.cast.TvLinkMediaInfo
import com.hgtv.star.core.cast.TvLinkPairedClient
import com.hgtv.star.core.cast.TvLinkProtocol
import com.hgtv.star.core.cast.TvLinkServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.TimeUnit

class TvLinkServerTest {
    private lateinit var server: TvLinkServer
    private lateinit var authStore: FakeAuthStore
    private var paired: Pair<String, String>? = null
    private var disconnected: String? = null
    private var media: TvLinkMediaInfo? = null
    private var command: CastRemoteCommand? = null
    private var state = CastRemoteState(
        active = true,
        seriesTitle = "测试剧",
        episodeIndex = 1,
        episodeCount = 6,
        positionMs = 12_000L,
        durationMs = 60_000L,
        playing = true,
    )

    private val http = OkHttpClient.Builder()
        .connectTimeout(2, TimeUnit.SECONDS)
        .readTimeout(2, TimeUnit.SECONDS)
        .build()

    @Before
    fun setUp() {
        authStore = FakeAuthStore()
        server = TvLinkServer(
            bindAddress = "127.0.0.1",
            serviceId = "tv-test",
            serviceName = "测试电视",
            authStore = authStore,
            stateProvider = { state },
            onCommand = {
                command = it
                true
            },
            onPaired = { clientId, clientName, mediaInfo ->
                paired = clientId to clientName
                media = mediaInfo
            },
            onDisconnected = { disconnected = it },
            onMediaChanged = { media = it },
            preferredPort = 24_000 + (0..500).random(),
        )
        server.start()
    }

    @After
    fun tearDown() {
        server.close()
    }

    @Test
    fun `phone discovers tv info`() {
        val response = get("/v1/info")
        assertEquals(200, response.code)
        val json = JSONObject(response.body.orEmpty())
        assertEquals("tv", json.optString("role"))
        assertEquals("tv-test", json.optString("id"))
        assertEquals("测试电视", json.optString("name"))
    }

    @Test
    fun `phone pairs and sends remote command`() {
        val pair = pair("phone-1", "手机一", null)
        assertEquals(200, pair.code)
        val token = JSONObject(pair.body.orEmpty()).optString("token")
        assertTrue(token.isNotBlank())
        assertEquals("phone-1" to "手机一", paired)
        assertEquals(1, authStore.clients().size)

        val stateResponse = get("/v1/remote/state", token)
        assertEquals(200, stateResponse.code)
        val stateJson = JSONObject(stateResponse.body.orEmpty())
        assertTrue(stateJson.optBoolean("active"))
        assertEquals("测试剧", stateJson.optString("seriesTitle"))

        val commandResponse = post(
            "/v1/remote/command",
            """{"action":"${CastRemoteActions.PLAY_PAUSE}"}""",
            token,
        )
        assertEquals(200, commandResponse.code)
        assertEquals(CastRemoteActions.PLAY_PAUSE, command?.action)
    }

    @Test
    fun `second phone cannot replace active phone`() {
        assertEquals(200, pair("phone-1", "手机一", null).code)
        val second = pair("phone-2", "手机二", null)
        assertEquals(409, second.code)
        assertEquals("手机一", JSONObject(second.body.orEmpty()).optString("otherClientName"))
        assertEquals("phone-1" to "手机一", paired)
    }

    @Test
    fun `media endpoint is updated for active phone`() {
        val pair = pair(
            "phone-1",
            "手机一",
            TvLinkMediaInfo("192.168.1.5", 43127, decryptEnabled = true),
        )
        val token = JSONObject(pair.body.orEmpty()).optString("token")
        assertEquals("192.168.1.5", media?.host)
        assertTrue(media?.decryptEnabled == true)

        val update = post(
            "/v1/media",
            """{"host":"192.168.1.6","port":43128,"decrypt":false,"h264":false,"active":true}""",
            token,
        )
        assertEquals(200, update.code)
        assertEquals("192.168.1.6", media?.host)
        assertFalse(media?.decryptEnabled == true)
    }

    @Test
    fun `disconnect clears active phone but keeps pairing`() {
        val pair = pair("phone-1", "手机一", null)
        val token = JSONObject(pair.body.orEmpty()).optString("token")
        val response = post("/v1/disconnect", "", token)
        assertEquals(200, response.code)
        assertEquals("phone-1", disconnected)
        assertEquals(1, authStore.clients().size)
        assertEquals(409, get("/v1/remote/state", token).code)
    }

    private fun pair(clientId: String, clientName: String, media: TvLinkMediaInfo?): HttpResponse {
        val body = JSONObject()
            .put("clientId", clientId)
            .put("clientName", clientName)
            .apply { media?.let { put("media", it.toJson()) } }
            .toString()
        return post("/v1/pair", body, null)
    }

    private fun get(path: String, token: String? = null): HttpResponse {
        val builder = Request.Builder().url(baseUrl() + path).get()
        token?.let { builder.header(TvLinkProtocol.HEADER_TOKEN, it) }
        return execute(builder.build())
    }

    private fun post(path: String, body: String, token: String?): HttpResponse {
        val builder = Request.Builder()
            .url(baseUrl() + path)
            .post(body.toRequestBody(JSON_MEDIA))
        token?.let { builder.header(TvLinkProtocol.HEADER_TOKEN, it) }
        return execute(builder.build())
    }

    private fun execute(request: Request): HttpResponse =
        http.newCall(request).execute().use { response ->
            HttpResponse(response.code(), response.body()?.string())
        }

    private fun baseUrl(): String = "http://127.0.0.1:${server.port}"

    private data class HttpResponse(val code: Int, val body: String?)

    private class FakeAuthStore : TvLinkAuthStore {
        private val clients = mutableListOf<TvLinkPairedClient>()

        override fun savePairedClient(clientId: String, clientName: String, tokenHash: String) {
            clients.removeAll { it.clientId == clientId }
            clients += TvLinkPairedClient(clientId, clientName, tokenHash)
        }

        override fun hasTokenHash(tokenHash: String): Boolean =
            clients.any { it.tokenHash == tokenHash }

        override fun clientForTokenHash(tokenHash: String): Pair<String, String>? =
            clients.firstOrNull { it.tokenHash == tokenHash }?.let { it.clientId to it.clientName }

        override fun revokeTokenHash(tokenHash: String) {
            clients.removeAll { it.tokenHash == tokenHash }
        }

        override fun clients(): List<TvLinkPairedClient> = clients.toList()
    }

    private companion object {
        val JSON_MEDIA = "application/json; charset=utf-8".toMediaType()
    }
}
