// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core

import okhttp3.CipherSuite
import okhttp3.ConnectionSpec
import okhttp3.OkHttpClient
import okhttp3.TlsVersion
import java.io.ByteArrayInputStream
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509TrustManager

/**
 * 全工程共用的 TLS 协商参数。
 *
 * ## 为什么需要它
 *
 * OkHttp 3.12 的默认值 `ConnectionSpec.MODERN_TLS` 是 **1.3 / 1.2 / 1.1 / 1.0 全开**，
 * 而本工程的服务端（`*.fqnovel.com` / `*.hongguoduanju.com` / `*.byteimg.com`）
 * 实测**只接受 TLS 1.2 / 1.3**：用 1.1 去连会被回 `protocol_version` alert 掐断，
 * 客户端看到的就是
 *
 * ```
 * javax.net.ssl.SSLProtocolException: SSL handshake aborted:
 *   ssl=0x70daaa28: Failure in SSL library, usually a protocol error
 * ```
 *
 * ## 为什么光加 ConnectionSpec 不够（关键）
 *
 * OkHttp 的 `ConnectionSpec.supportedSpec()` 求交集的对象是
 * `socket.getEnabledProtocols()`，**不是** `getSupportedProtocols()`。
 *
 * Android 4.4（API 19）的 Conscrypt **支持** TLS 1.2，但**默认不启用**
 * （`TLSv1.2` 要到 API 20 才进默认列表）。于是：
 *
 * - 不干预 → socket 只启用 `TLSv1` / `SSLv3` → 服务端拒绝握手（就是上面那条崩溃）；
 * - 只把 spec 改成 1.2/1.3 → 交集为空 → OkHttp 抛
 *   `UnknownServiceException: Unable to find acceptable protocols`，连 TCP 都不会发。
 *
 * 因此必须在 **socket 造出来的那一刻**先把 `TLSv1.2`（和可用的 `TLSv1.3`）打开，
 * 再交给 OkHttp。本文件的 [socketFactory] 就是干这件事的。
 *
 * ## 套件
 *
 * 在 `MODERN_TLS` 的 14 个套件之外补 4 个 CBC：API 19/20 的旧 Conscrypt 不一定带
 * `TLS_ECDHE_RSA_WITH_AES_128_GCM_SHA256`（GCM 套件 API 21+ 才普遍可用），
 * 而服务端实测也接受 `ECDHE-RSA-AES128-SHA` / `AES128-SHA` 这类 CBC 套件。
 * 不补的话，4.4 上即使强制 1.2 也可能因无套件可用而 abort。
 *
 * ## 证书链
 *
 * 正常域名走系统信任库（PKIX）；部分内容平台在老设备（Android 5.1 / 6.0）系统根库
 * 缺失特定根证书时，可由该平台插件通过 [registerRootCertificates] 补充额外根锚，
 * 宿主本身不内置任何平台私有证书。
 *
 * 处理分两档（见 [SKIP_CERT_CHECK]）：
 *
 * - **API < 22（Android 5.1 以下）**：直接跳过证书链校验；
 * - **API ≥ 22**：插件补充根（若有）+ 系统信任库，均走 PKIX。
 *
 * 两档都不改动 OkHttp 的主机名校验，TLS 版本同样只走 1.2 / 1.3。
 */
object HgtvTls {
    /**
     * 配置版本标记。
     *
     * 每改一次 TLS/证书策略就 +1：客户装的是不是最新包，看日志第一行就知道，
     * 不用再猜「他到底装的哪一版」。
     */
    private const val TLS_BUILD = "tls-8"

    private val LEGACY_CBC_SUITES = listOf(
        CipherSuite.TLS_ECDHE_RSA_WITH_AES_128_CBC_SHA,
        CipherSuite.TLS_ECDHE_RSA_WITH_AES_256_CBC_SHA,
        CipherSuite.TLS_RSA_WITH_AES_128_CBC_SHA,
        CipherSuite.TLS_RSA_WITH_AES_256_CBC_SHA,
    )

    /** 只协商 1.2 / 1.3，含旧机可用的 CBC 兜底套件。 */
    val SPEC: ConnectionSpec = ConnectionSpec.Builder(ConnectionSpec.MODERN_TLS)
        .tlsVersions(TlsVersion.TLS_1_3, TlsVersion.TLS_1_2)
        .cipherSuites(
            *((ConnectionSpec.MODERN_TLS.cipherSuites.orEmpty() + LEGACY_CBC_SUITES).toTypedArray())
        )
        .build()

    /**
     * 直接喂给 `OkHttpClient.Builder.connectionSpecs(...)`。
     *
     * [ConnectionSpec.CLEARTEXT] 必须留着：播放地址与部分图片 CDN 会下发 `http://`，
     * 去掉会让这些请求直接抛 `UnknownServiceException`。
     */
    val SPECS: List<ConnectionSpec> = listOf(SPEC, ConnectionSpec.CLEARTEXT)

    /**
     * 平台根证书库 → 自建 PKIX 校验器。
     *
     * **不能**直接用 `TrustManagerFactory.init(null)` 拿到的那个：在声明了
     * `networkSecurityConfig` 的应用里，它是 `android.security.net.config.RootTrustManager`，
     * 其 **2 参 `checkServerTrusted` 一律抛**
     * `SSLHandshakeException: Domain specific configurations require that hostname aware
     * checkServerTrusted(X509Certificate[], String, String) is used`。
     *
     * 而 OkHttp 3.x 的证书链清理（`CertificateChainCleaner`）恰恰只用 2 参版本——
     * 于是握手成功后立刻失败，表现出来就是所有 HTTPS 一起挂。
     *
     * 这里改成把系统 CA 库（Android 上是 `AndroidCAStore`）装进一个普通 `KeyStore`，
     * 再用 `TrustManagerFactory` 造 PKIX 校验器：证书链校验规则与系统一致，
     * 但不带「按域配置」那层包装，2 参 / 3 参都能用。
     */
    private val SYSTEM_TRUST_MANAGER: X509TrustManager = trustManager(systemCaStore())

    /** 系统 CA 库；拿不到（桌面 JVM 单测）时返回 null，退回平台默认库。 */
    private fun systemCaStore(): KeyStore? = runCatching {
        val store = KeyStore.getInstance("AndroidCAStore")
        store.load(null, null)
        store
    }.onFailure {
        NetLog.log("AndroidCAStore 不可用，退回平台默认信任库：${it.javaClass.simpleName} ${it.message}")
    }.getOrNull()

    /** 插件按需补充的额外根证书（宿主不内置任何平台私有证书）。 */
    private val extraCertLock = Any()
    private val extraCertsByOwner = LinkedHashMap<String, List<X509Certificate>>()
    @Volatile private var extraTrustManager: X509TrustManager? = null
    @Volatile private var extraCertArray: Array<X509Certificate> = emptyArray()

    /** 注册平台补充根证书（例如红果插件为老系统补充其服务端根锚）。 */
    fun registerRootCertificates(owner: String, pems: List<String>) {
        val key = owner.trim()
        if (key.isEmpty()) return
        val factory = java.security.cert.CertificateFactory.getInstance("X.509")
        val certs = pems.mapNotNull { pem ->
            val trimmed = pem.trim()
            if (trimmed.isEmpty()) null
            else runCatching {
                factory.generateCertificate(ByteArrayInputStream(trimmed.toByteArray())) as X509Certificate
            }.getOrNull()
        }
        synchronized(extraCertLock) {
            if (certs.isEmpty()) {
                extraCertsByOwner.remove(key)
            } else {
                extraCertsByOwner[key] = certs
            }
            rebuildExtraTrustLocked()
        }
    }

    /** 卸载 / 移除平台时收回该平台补充的根证书。 */
    fun unregisterRootCertificates(owner: String) {
        val key = owner.trim()
        if (key.isEmpty()) return
        synchronized(extraCertLock) {
            if (extraCertsByOwner.remove(key) != null) {
                rebuildExtraTrustLocked()
            }
        }
    }

    private fun rebuildExtraTrustLocked() {
        val all = extraCertsByOwner.values.flatten()
        if (all.isEmpty()) {
            extraCertArray = emptyArray()
            extraTrustManager = null
            return
        }
        val store = KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            all.forEachIndexed { index, cert ->
                setCertificateEntry("plugin_root_$index", cert)
            }
        }
        extraCertArray = all.toTypedArray()
        extraTrustManager = trustManager(store)
    }

    private val SDK_INT: Int = runCatching {
        Class.forName("android.os.Build\$VERSION").getField("SDK_INT").getInt(null)
    }.getOrElse {
        // 反射失败时兜底：Dalvik 只出现在 Android 4.x，按 API 19 处理。
        if (System.getProperty("java.vm.name").orEmpty().contains("Dalvik", ignoreCase = true)) 19
        else Int.MAX_VALUE
    }

    /** 低于 Android 5.1 的机器跳过证书链校验。 */
    val SKIP_CERT_CHECK: Boolean = SDK_INT < 22

    /** 系统信任库 + 已注册的插件补充根，全部走 PKIX。 */
    private val STRICT_TRUST_MANAGER: X509TrustManager = object : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) =
            SYSTEM_TRUST_MANAGER.checkClientTrusted(chain, authType)

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
            val extra = extraTrustManager
            if (extra != null) {
                try {
                    extra.checkServerTrusted(chain, authType)
                    return
                } catch (_: CertificateException) {
                    // 不是插件补充根的链路：交给系统根库判定。
                }
            }
            SYSTEM_TRUST_MANAGER.checkServerTrusted(chain, authType)
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> {
            val system = WARM_ISSUERS ?: acceptedIssuersFromSystem()?.also { WARM_ISSUERS = it } ?: emptyArray()
            val extra = extraCertArray
            if (extra.isEmpty()) return system
            if (system.isEmpty()) return extra
            return system + extra
        }
    }

    /** 后台解出来的完整系统根表；`null` = 还没好。 */
    @Volatile private var WARM_ISSUERS: Array<X509Certificate>? = null

    /**
     * 低版本用的「不校验」实现。
     *
     * `checkServerTrusted` 直接返回，只留一行日志说明这台设备的 SDK；
     * 主机名校验不受影响（OkHttp 在校验链之后仍会比对 CN / SAN）。
     */
    private val RELAXED_TRUST_MANAGER: X509TrustManager = object : X509TrustManager {
        private val reported = java.util.concurrent.atomic.AtomicBoolean(false)

        override fun checkClientTrusted(chain: Array<out X509Certificate>, authType: String) = Unit

        override fun checkServerTrusted(chain: Array<out X509Certificate>, authType: String) {
            if (reported.compareAndSet(false, true)) {
                NetLog.log("SDK $SDK_INT < 22：已跳过证书链校验 ${chain.firstOrNull()?.subjectDN}")
            }
        }

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    /** 对外只暴露一个：按系统版本选严格或放宽。 */
    val TRUST_MANAGER: X509TrustManager =
        if (SKIP_CERT_CHECK) RELAXED_TRUST_MANAGER else STRICT_TRUST_MANAGER

    private fun trustManager(store: KeyStore?): X509TrustManager {
        val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
        factory.init(store)
        return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
    }

    /**
     * 在 socket 造出来的第一时间打开 TLS 1.2 / 1.3。
     *
     * 只保留这两个版本：`TLSv1` / `SSLv3` 留着只会让「降级到 1.1」的路径
     * 变成一次必然被服务端拒绝的握手。
     */
    /**
     * 注意：握手时用的是 **SSLContext 里装的 TrustManager**。
     *
     * [OkHttpClient.Builder.sslSocketFactory] 的第二个参数只被 OkHttp 拿去建
     * `CertificateChainCleaner`，**不参与握手校验**——所以这里必须把
     * [TRUST_MANAGER] 真正塞进 `SSLContext.init(...)`，否则「跳过证书链」形同虚设
     * （这正是 tls-4 上 `跳过证书链=true` 却仍然报 Trust anchor 的原因）。
     */
    private val sslContext: SSLContext = SSLContext.getInstance("TLS").apply {
        init(null, arrayOf<javax.net.ssl.TrustManager>(TRUST_MANAGER), null)
    }

    val socketFactory: SSLSocketFactory = PrepareTlsSocketFactory(
        sslContext.socketFactory
    )

    /**
     * 给某个 client 一次性配好 TLS。
     *
     * 六个出口（内容接口 / 登录 / 更新 / 探针 / 播放 / 封面）都必须走这里：
     * 只配 `connectionSpecs` 不配 `sslSocketFactory` 的话，API 19 上会退化成
     * 「交集为空 → UnknownServiceException」。
     */
    private val configured = java.util.concurrent.atomic.AtomicBoolean(false)

    fun configure(builder: OkHttpClient.Builder): OkHttpClient.Builder {
        if (configured.compareAndSet(false, true)) {
            NetLog.log("TLS 配置 $TLS_BUILD sdk=$SDK_INT 跳过证书链=$SKIP_CERT_CHECK")
        }
        return builder
            .connectionSpecs(SPECS)
            .sslSocketFactory(socketFactory, TRUST_MANAGER)
            // 带缓存的解析器：这台盒子的 `getaddrinfo` 单次 60~450ms，而冷启动要碰
            // 十来个域名、每个域名建连时各问一遍（见 [HgtvDns]）。
            .dns(HgtvDns)
    }

    /**
     * 把「解系统根证书表 + 建第一个 client」这两件重活提前做完。
     *
     * **必须在后台线程调**（一次 2~3 秒，见 [WARM_ISSUERS] 的说明）。
     * 由 `HgtvApplication.onCreate` 起一条线程来跑，与界面建视图并行；
     * 解好之后写进 [WARM_ISSUERS]，此后任何线程建 client 都立刻拿到完整表。
     * 解好之前也不是「没有」——[BOOTSTRAP_ISSUERS] 那张根对本工程的所有域名都够用。
     */
    fun warm() {
        if(WARM_ISSUERS==null) WARM_ISSUERS=acceptedIssuersFromSystem()
        runCatching { configure(OkHttpClient.Builder()).build() }
    }

    /** 真正去解系统根表；失败就留 `null`，让调用方继续用 [BOOTSTRAP_ISSUERS]。 */
    private fun acceptedIssuersFromSystem(): Array<X509Certificate>? = runCatching {
        SYSTEM_TRUST_MANAGER.acceptedIssuers
    }.getOrElse {
        NetLog.log("系统根证书表读取失败：${it.javaClass.simpleName} ${it.message}")
        null
    }?.takeIf { it.isNotEmpty() }
}

/**
 * 把 `TLSv1.2` / `TLSv1.3` 在 socket 创建时就启用。
 *
 * 其余方法全部原样转发；只有 `createSocket` 系列会在返回前调整一次协议列表。
 */
private class PrepareTlsSocketFactory(
    private val delegate: SSLSocketFactory
) : SSLSocketFactory() {
    private val wanted = arrayOf("TLSv1.3", "TLSv1.2")
    /** 只在第一次建 socket 时报告一次平台支持的协议，避免刷屏。 */
    private val reported = java.util.concurrent.atomic.AtomicBoolean(false)

    override fun getDefaultCipherSuites(): Array<String> = delegate.defaultCipherSuites
    override fun getSupportedCipherSuites(): Array<String> = delegate.supportedCipherSuites

    override fun createSocket(s: Socket, host: String, port: Int, autoClose: Boolean): Socket =
        prepare(delegate.createSocket(s, host, port, autoClose))

    override fun createSocket(host: String, port: Int): Socket =
        prepare(delegate.createSocket(host, port))

    override fun createSocket(host: String, port: Int, localHost: InetAddress, localPort: Int): Socket =
        prepare(delegate.createSocket(host, port, localHost, localPort))

    override fun createSocket(host: InetAddress, port: Int): Socket =
        prepare(delegate.createSocket(host, port))

    override fun createSocket(address: InetAddress, port: Int, localAddress: InetAddress, localPort: Int): Socket =
        prepare(delegate.createSocket(address, port, localAddress, localPort))

    private fun prepare(socket: Socket): Socket {
        if (socket is SSLSocket) {
            val supported = socket.supportedProtocols.toSet()
            val enable = wanted.filter { it in supported }
            // 一个都不支持（极老的 provider）时保持原状，交给上层报错，不在这里崩。
            if (enable.isNotEmpty()) {
                socket.enabledProtocols = enable.toTypedArray()
            }
            val available=supported.filter { it.startsWith("TLS") }
            if (reported.compareAndSet(false, true)) {
                TlsStatus.recordCapability(available,enable)
                NetLog.log("TLS 可用版本=$available 启用=$enable")
            }
        }
        return socket
    }
}
