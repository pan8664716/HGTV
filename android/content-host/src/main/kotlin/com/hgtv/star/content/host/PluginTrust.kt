// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.content.host

import android.util.Base64
import java.security.KeyFactory
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

/**
 * trusted 插件权限不由 `plugin.json` 自报生效。
 *
 * 官方插件必须携带 `plugin.sig`：用发布私钥对 `classes.dex` 做 SHA256withRSA 签名，
 * 宿主内置公钥验签成功才允许进入 trusted ClassLoader。第三方包即使把 manifest 写成
 * `trusted=true`，也只会按普通插件加载。
 */
internal object PluginTrust {
    private const val SIGNATURE_ENTRY = "plugin.sig"
    private const val DEX_ENTRY = "classes.dex"
    private const val MAX_SIGNATURE_BYTES = 8 * 1024

    // 由 tools/content-plugins/build.sh 的发布私钥生成；只放公钥，不放私钥。
    private const val TRUSTED_PLUGIN_PUBLIC_KEY =
        "MIIBojANBgkqhkiG9w0BAQEFAAOCAY8AMIIBigKCAYEAvUXJ0Eh02F4Jaypp8J81kyp0EwqaWqsLXzjncO93eTDHU161hTqqa7UjE22k2hkCL+m+MSPj323SGQwLn86+DiOUeK7WaobZ2YWzy7jR7DnjyAuIc9vctNfecMh5MtG+sWHYNPBFIW+QPO2kDMpkFf3vsDVutQPiPnopQ7a2sp5Bh++XSU3Zss8N73cYIGaqfovMldliQByObrUY6wJ8qC+MX0yVyfKmZwDo6cGFci/GOOKKi4DXFsjyVy7Yz8NfsBovn0YrFFOh9uwQkAz1MVSQz6aJ7M34gYfL9xC0q5GM5H2JVqZV4lvkrVY85sQVNlBprmlteBinxwIjfkVNn668hf7OXCp5QAQ0U2wo3kOmmpTDqDtK3Y+Qc2Yd18nfh3Pi6hvGS1GmDYqi0TOBVZPYWW5ZcttPkQ1duIAreYhw/lFuvCvqgHLpDICw8rNkMp68RtZRnipehiN6jGC0ESnMqkUT+PAt8nGvY4ULFpITQG2cXfabZoIF0kCCDpY5AgMBAAE="

    fun resolveTrusted(zip: ZipFile, requestedTrusted: Boolean): Boolean {
        if (!requestedTrusted) return false
        val dexEntry = zip.getEntry(DEX_ENTRY) ?: return false
        val signatureEntry = zip.getEntry(SIGNATURE_ENTRY) ?: return false
        if (signatureEntry.size <= 0L || signatureEntry.size > MAX_SIGNATURE_BYTES) return false

        val signature = runCatching {
            zip.getInputStream(signatureEntry).use { input ->
                val encoded = input.readBytes()
                Base64.decode(encoded, Base64.DEFAULT)
            }
        }.getOrNull() ?: return false

        val publicKey = runCatching {
            val spec = X509EncodedKeySpec(Base64.decode(TRUSTED_PLUGIN_PUBLIC_KEY, Base64.DEFAULT))
            KeyFactory.getInstance("RSA").generatePublic(spec)
        }.getOrNull() ?: return false

        return runCatching {
            val verifier = Signature.getInstance("SHA256withRSA")
            verifier.initVerify(publicKey)
            zip.getInputStream(dexEntry).use { input ->
                val buffer = ByteArray(64 * 1024)
                while (true) {
                    val read = input.read(buffer)
                    if (read <= 0) break
                    verifier.update(buffer, 0, read)
                }
            }
            verifier.verify(signature)
        }.getOrDefault(false)
    }
}
