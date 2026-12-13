// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.tv.device

import android.content.Context
import com.hgtv.star.core.cast.TvLinkAuthStore
import com.hgtv.star.core.cast.TvLinkPairedClient
import org.json.JSONArray
import org.json.JSONObject

/** 电视端长期配对表：只存手机标识、显示名和令牌 SHA-256。 */
class TvLinkAuthStoreImpl(context: Context) : TvLinkAuthStore {
    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @Synchronized
    override fun savePairedClient(clientId: String, clientName: String, tokenHash: String) {
        val clients = read().filterNot { it.clientId == clientId }.toMutableList()
        clients += TvLinkPairedClient(clientId, clientName, tokenHash)
        write(clients)
    }

    @Synchronized
    override fun hasTokenHash(tokenHash: String): Boolean =
        read().any { it.tokenHash == tokenHash }

    @Synchronized
    override fun clientForTokenHash(tokenHash: String): Pair<String, String>? =
        read().firstOrNull { it.tokenHash == tokenHash }?.let { it.clientId to it.clientName }

    @Synchronized
    override fun revokeTokenHash(tokenHash: String) {
        write(read().filterNot { it.tokenHash == tokenHash })
    }

    @Synchronized
    override fun clients(): List<TvLinkPairedClient> = read()

    @Synchronized
    fun revokeClient(clientId: String) {
        write(read().filterNot { it.clientId == clientId })
    }

    @Synchronized
    fun clear() {
        prefs.edit().remove(KEY_CLIENTS).apply()
    }

    private fun read(): List<TvLinkPairedClient> {
        val raw = prefs.getString(KEY_CLIENTS, "").orEmpty()
        if (raw.isBlank()) return emptyList()
        val array = runCatching { JSONArray(raw) }.getOrNull() ?: return emptyList()
        return buildList {
            for (index in 0 until array.length()) {
                val item = array.optJSONObject(index) ?: continue
                val id = item.optString("id").trim()
                val name = item.optString("name").trim()
                val hash = item.optString("hash").trim()
                if (id.isBlank() || hash.isBlank()) continue
                add(TvLinkPairedClient(id, name.ifBlank { id }, hash))
            }
        }
    }

    private fun write(clients: List<TvLinkPairedClient>) {
        val array = JSONArray()
        clients.forEach { client ->
            array.put(
                JSONObject()
                    .put("id", client.clientId)
                    .put("name", client.clientName)
                    .put("hash", client.tokenHash),
            )
        }
        prefs.edit().putString(KEY_CLIENTS, array.toString()).apply()
    }

    private companion object {
        const val PREFS = "hgtv-tv-link"
        const val KEY_CLIENTS = "clients"
    }
}
