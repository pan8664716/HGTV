// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player.session

/**
 * P1-01 拆分第一步：代理（[AutoCloseable]）生命周期集中管理。
 *
 * [SessionPlaybackPlayer] 原先把三条代理路径散落在三个字段上：
 * * `proxies`：当前播放列表里每一集的 HTTP 传输代理，按 mediaId 索引；
 * * `standbyProxy`：宿主双实例预备内核正在预加载的下一集代理；
 * * `retiringProxy`：无缝换集后旧内核尚在读尾块的代理（延迟关闭）。
 *
 * 漏关任何一条都会让底层连接池卡住；把它们收进同一个类，close 语义只有一份。
 */
internal class ProxyLifecycle {
    private val proxies = HashMap<String, AutoCloseable>()
    private var standbyProxy: AutoCloseable? = null
    private var retiringProxy: AutoCloseable? = null

    /** 存入当前播放代理（同一集覆盖旧值时旧值先关掉）。 */
    fun put(mediaId: String, proxy: AutoCloseable) {
        proxies[mediaId]?.let { runCatching { it.close() } }
        proxies[mediaId] = proxy
    }

    /** 摘掉并返回指定集的代理（不移交给 standby / retiring 时调用方自行关闭）。 */
    fun take(mediaId: String): AutoCloseable? = proxies.remove(mediaId)

    /** 只读检查；测试与 prepare 前的失效判断需要知道当前源代理是否还在。 */
    fun hasProxy(mediaId: String): Boolean = proxies.containsKey(mediaId)

    /** 只关不摘：通常用于手动移除列表项后立刻释放传输。 */
    fun close(mediaId: String) {
        proxies.remove(mediaId)?.let { runCatching { it.close() } }
    }

    /** 关掉并清空全部当前播放代理（stop / release / 清列表）。 */
    fun closeAll() {
        proxies.values.forEach { runCatching { it.close() } }
        proxies.clear()
    }

    /** 设置（或替换）standby 代理；旧 standby 代理立刻关闭。 */
    fun setStandby(proxy: AutoCloseable?) {
        standbyProxy?.let { runCatching { it.close() } }
        standbyProxy = proxy
    }

    /** 无缝换集成功：standby 代理晋升为当前播放代理（所有权转移，不关）。 */
    fun promoteStandby(mediaId: String) {
        standbyProxy?.let {
            proxies[mediaId] = it
            standbyProxy = null
        }
    }

    /** 无缝换集：旧内核的代理标记为延迟关闭（native 线程可能还在读尾块）。 */
    fun setRetiring(proxy: AutoCloseable?) {
        retiringProxy?.let { runCatching { it.close() } }
        retiringProxy = proxy
    }

    /** 旧内核已经完全停完：把 retiring 代理关掉。 */
    fun flushRetiring() {
        retiringProxy?.let { runCatching { it.close() } }
        retiringProxy = null
    }

    /** release 全量清理：三条路径一起关。 */
    fun releaseAll() {
        closeAll()
        flushRetiring()
        standbyProxy?.let { runCatching { it.close() } }
        standbyProxy = null
    }
}
