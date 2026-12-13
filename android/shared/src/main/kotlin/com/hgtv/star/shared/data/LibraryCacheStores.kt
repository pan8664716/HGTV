// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.data

import com.hgtv.star.core.AccountData
import com.hgtv.star.core.AccountCacheEntry
import com.hgtv.star.core.AccountSnapshot
import com.hgtv.star.core.LatestWriteQueue

internal class LibraryAccountCacheStore(
    private val writes: LatestWriteQueue<String, () -> Any?>,
    private val identityKey: () -> String,
    private val identityAvailable: () -> Boolean,
) {
    private var cached: AccountCacheEntry? = null
    private var stamp = ""

    fun replace(entry: AccountCacheEntry?) {
        cached = entry
        stamp = fingerprint()
    }

    fun current(): AccountCacheEntry? {
        // 指纹对不上就是换了账号（或退出了）：那份缓存不属于当前登录态，直接丢掉。
        if (stamp != fingerprint()) {
            cached = null
            stamp = fingerprint()
        }
        // 没有任何可隔离的缓存身份时一律返回 null。
        if (cached != null && !identityAvailable()) {
            cached = null
            return null
        }
        return cached
    }

    fun cache(data: AccountData, now: Long = System.currentTimeMillis()) {
        val entry = AccountCacheEntry(AccountSnapshot.cacheable(data), now)
        cached = entry
        stamp = fingerprint()
        runCatching {
            writes.submit(mapOf("account" to {
                AccountSnapshot.encode(entry.data, entry.savedAt)
            }))
        }
    }

    fun clear() {
        cached = null
        stamp = fingerprint()
        runCatching { writes.submit(mapOf("account" to { null })) }
    }

    private fun fingerprint(): String {
        val identity = identityKey()
        if (identity.isBlank()) return ""
        var hash = 1125899906842597L
        identity.forEach { char -> hash = 31 * hash + char.code }
        return "%016x".format(hash)
    }
}
