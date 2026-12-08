// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.shared.player

import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.PlaybackCache
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.player.api.KernelStreamProvider
import java.io.IOException
import java.util.concurrent.Executors

/**
 * 进程内零回环流提供者：为 Exo / Media3 / IJK / API 23+ System 与 [SystemStreamProxy]
 * 提供统一的 `512KB` 对齐分块读写能力。
 *
 * 特性：
 * - **4 块（2MB）有界内存 LRU 池**：解封装音视频交错读与短距往返拖动全命中内存；
 * - **无锁网络拉取 + 同块并发去重**：`RemoteVideo.read` 在锁外执行，且同一块只发一次请求；
 * - **后台超前预读（Read-Ahead）**：消费当前块时异步把下一块 `512KB` 拉入内存，顺序播放近乎 0 等待；
 * - **有界磁盘分块复用（`PlaybackCache`）**：`blockStart > 0` 的已解块异步落盘，支持长距回看秒开。
 *
 * 注意：[RemoteVideo] 的生命周期由宿主播放器管理，这里 [close] 只释放局部缓存与中止预读。
 */
internal class RemoteVideoStreamProvider(
    private val remote: RemoteVideo,
) : KernelStreamProvider {
    private val lock = Any()
    @Volatile
    private var closed = false
    private val cacheKey: String? = remote.streamCacheKey

    private val ramLru = object : LinkedHashMap<Long, ByteArray>(MAX_RAM_BLOCKS + 2, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>?): Boolean =
            size > MAX_RAM_BLOCKS
    }
    private val inFlight = HashMap<Long, InFlightBlock>()

    override fun length(): Long {
        if (closed) return -1L
        if (remote.total <= 0L) {
            runCatching { remote.prepare() }
        }
        return remote.total.takeIf { it > 0L } ?: -1L
    }

    override fun read(position: Long, buffer: ByteArray, offset: Int, length: Int): Int {
        if (length <= 0) return 0
        if (closed) throw IOException("播放请求已取消")
        if (position < 0L) throw IOException("无效读取位置：$position")

        if (remote.total <= 0L) {
            remote.prepare()
        }
        val total = remote.total
        if (total <= 0L || position >= total) return -1

        val blockStart = (position / BLOCK_BYTES) * BLOCK_BYTES
        val block = getOrFetchBlock(blockStart, total)
        if (block.isEmpty()) return -1

        val inBlockOffset = (position - blockStart).toInt()
        val available = block.size - inBlockOffset
        if (available <= 0) return -1
        val toCopy = minOf(length, available)
        System.arraycopy(block, inBlockOffset, buffer, offset, toCopy)

        // 只要进入当前块，即在后台超前预取下一块 512KB，让顺序播放尽量 0 阻塞。
        val nextBlockStart = blockStart + BLOCK_BYTES
        if (nextBlockStart < total) {
            schedulePrefetch(nextBlockStart, total)
        }
        return toCopy
    }

    private fun getOrFetchBlock(blockStart: Long, total: Long): ByteArray {
        val want = minOf(BLOCK_BYTES, total - blockStart).toInt()
        if (want <= 0) return ByteArray(0)

        var owner = false
        var slot: InFlightBlock? = null
        synchronized(lock) {
            if (closed) throw IOException("播放请求已取消")
            ramLru[blockStart]?.let { return it }
            val existing = inFlight[blockStart]
            if (existing != null) {
                slot = existing
            } else {
                val created = InFlightBlock()
                inFlight[blockStart] = created
                slot = created
                owner = true
            }
        }

        if (!owner) {
            return awaitSlot(slot!!, blockStart)
        }

        val targetSlot = slot!!
        var loaded: ByteArray? = null
        var failure: Throwable? = null
        try {
            loaded = loadBlockOutsideLock(blockStart, want, total)
        } catch (problem: Throwable) {
            failure = problem
        }

        synchronized(lock) {
            inFlight.remove(blockStart)
            if (failure == null && loaded != null && loaded.isNotEmpty() && !closed) {
                ramLru[blockStart] = loaded
            }
            targetSlot.complete(loaded, failure)
        }

        if (failure != null) {
            if (failure is IOException) throw failure
            throw IOException("读取流块失败：${failure.message.orEmpty()}", failure)
        }
        return loaded ?: ByteArray(0)
    }

    private fun awaitSlot(slot: InFlightBlock, blockStart: Long): ByteArray {
        val outcome = slot.await()
        outcome.failure?.let { err ->
            if (err is IOException) throw err
            throw IOException("等待流块失败($blockStart)：${err.message.orEmpty()}", err)
        }
        return outcome.data ?: ByteArray(0)
    }

    private fun loadBlockOutsideLock(blockStart: Long, want: Int, total: Long): ByteArray {
        if (closed) throw IOException("播放请求已取消")
        if (blockStart > 0L) {
            PlaybackCache.loadStreamChunk(cacheKey, total, blockStart)?.let { cached ->
                if (cached.size >= want || blockStart + cached.size >= total) {
                    return cached
                }
            }
        }
        val fetched = remote.read(blockStart, want)
        if (!closed && blockStart > 0L && fetched.isNotEmpty()) {
            PlaybackCache.saveStreamChunkLater(cacheKey, total, blockStart, fetched)
        }
        return fetched
    }

    private fun schedulePrefetch(nextBlockStart: Long, total: Long) {
        if (closed || nextBlockStart >= total) return
        synchronized(lock) {
            if (closed || ramLru.containsKey(nextBlockStart) || inFlight.containsKey(nextBlockStart)) {
                return
            }
        }
        runCatching {
            PREFETCH_EXECUTOR.execute {
                if (closed) return@execute
                runCatching { getOrFetchBlock(nextBlockStart, total) }
            }
        }
    }

    override fun close() {
        closed = true
        val cancelError = IOException("播放请求已取消")
        synchronized(lock) {
            ramLru.clear()
            inFlight.values.forEach { it.complete(null, cancelError) }
            inFlight.clear()
        }
    }

    private class InFlightBlock {
        private val monitor = Object()
        private var done = false
        private var data: ByteArray? = null
        private var failure: Throwable? = null

        fun complete(bytes: ByteArray?, err: Throwable?) {
            synchronized(monitor) {
                if (done) return
                done = true
                data = bytes
                failure = err
                monitor.notifyAll()
            }
        }

        fun await(): Outcome {
            synchronized(monitor) {
                while (!done) {
                    try {
                        monitor.wait()
                    } catch (interrupted: InterruptedException) {
                        Thread.currentThread().interrupt()
                        return Outcome(null, IOException("读取流块中断", interrupted))
                    }
                }
                return Outcome(data, failure)
            }
        }
    }

    private class Outcome(val data: ByteArray?, val failure: Throwable?)

    companion object {
        private const val BLOCK_BYTES = AppConfig.Playback.DATA_BUFFER_CHUNK_BYTES
        private const val MAX_RAM_BLOCKS = 4
        private val PREFETCH_EXECUTOR = Executors.newFixedThreadPool(2) { runnable ->
            Thread(runnable, "hgtv-stream-ahead").apply { isDaemon = true }
        }
    }
}
