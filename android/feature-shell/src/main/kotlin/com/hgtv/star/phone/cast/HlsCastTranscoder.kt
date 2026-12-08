// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.cast

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.core.cast.CastHlsSession
import com.hgtv.star.core.cast.CastHlsTranscoder
import com.hgtv.star.core.cast.CastSessionRequest
import java.io.BufferedOutputStream
import java.io.ByteArrayOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.LinkedHashMap
import java.util.Locale
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.ceil

private const val H264_MIN_SOURCE_BITRATE = 500_000

/**
 * 将手机端已解密的媒体转成可边转边播的 HLS。
 *
 * 视频由 MediaCodec 解成 Surface，再编码为 H.264；音频保留 AAC 样本并补 ADTS 头。
 * 分片容器使用 MPEG-TS，PlaybackPlayer HLS 可直接读取；首个约 3 秒分片写完后会话即可返回。
 */
class HlsCastTranscoder(
    private val onEvent: (String) -> Unit = {},
) : CastHlsTranscoder {
    override fun start(
        remote: RemoteVideo,
        request: CastSessionRequest,
        workDir: File,
    ): CastHlsSession {
        val directory = File(
            File(workDir, "hgtv-cast-hls"),
            "session-${UUID.randomUUID()}",
        ).apply {
            if (!exists() && !mkdirs()) throw IOException("无法创建 HLS 缓存目录")
        }
        return HlsJob(directory, remote, request, onEvent).also { it.start() }
    }
}

private class HlsJob(
    private val directory: File,
    private val remote: RemoteVideo,
    private val request: CastSessionRequest,
    private val onEvent: (String) -> Unit,
) : CastHlsSession {
    override val playlistFile = File(directory, "index.m3u8")
    override val failure: Throwable? get() = failureRef.get()
    override val isFinished: Boolean get() = finished.count == 0L

    @Volatile override var durationMs: Long = 0L
        private set
    @Volatile override var width: Int = 0
        private set
    @Volatile override var height: Int = 0
        private set

    private val firstSegment = CountDownLatch(1)
    private val finished = CountDownLatch(1)
    private val cancelled = AtomicBoolean(false)
    private val failureRef = AtomicReference<Throwable?>()
    private val thread = Thread(::run, "hgtv-cast-hls-${request.videoId.take(8)}").apply {
        isDaemon = true
    }

    fun start() {
        thread.start()
    }

    override fun awaitFirstSegment(timeoutMs: Long): Boolean {
        val completed = runCatching {
            firstSegment.await(timeoutMs.coerceAtLeast(1L), TimeUnit.MILLISECONDS)
        }.getOrDefault(false)
        return completed && failure == null && playlistFile.exists()
    }

    override fun close() {
        if (!cancelled.compareAndSet(false, true)) return
        runCatching { remote.close() }
        firstSegment.countDown()
        runCatching { directory.deleteRecursively() }
    }

    private fun run() {
        try {
            onEvent("hls_start id=${request.videoId.take(12)}")
            transcode(remote)
            if (!cancelled.get()) {
                onEvent(
                    "hls_finished id=${request.videoId.take(12)} " +
                        "durationMs=$durationMs segments=${segmentCount()}",
                )
            }
        } catch (problem: Throwable) {
            if (!cancelled.get()) {
                failureRef.set(problem)
                onEvent(
                    "hls_failed id=${request.videoId.take(12)} " +
                        "reason=${problem.javaClass.simpleName}",
                )
            }
        } finally {
            firstSegment.countDown()
            finished.countDown()
            if (cancelled.get()) runCatching { directory.deleteRecursively() }
            runCatching { remote.close() }
        }
    }

    private fun transcode(source: RemoteVideo) {
        if (source.total <= 0) throw IOException("视频长度无效")
        val blockSource = RemoteVideoBlockSource(source)
        val videoExtractor = MediaExtractor()
        val audioExtractor = MediaExtractor()
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        var audioReader: HlsAudioReader? = null
        try {
            videoExtractor.setDataSource(RemoteVideoDataSource(blockSource, source.total))
            audioExtractor.setDataSource(RemoteVideoDataSource(blockSource, source.total))
            val videoTrack = findTrack(videoExtractor, "video/")
                ?: throw IOException("没有视频轨道")
            val videoFormat = videoExtractor.getTrackFormat(videoTrack)
            val videoMime = videoFormat.string(MediaFormat.KEY_MIME)
                ?: throw IOException("视频轨道缺少编码信息")
            width = videoFormat.integer(MediaFormat.KEY_WIDTH, 1920)
            height = videoFormat.integer(MediaFormat.KEY_HEIGHT, 1080)
            durationMs = videoFormat.durationMs()
            val frameRate = videoFormat.integer(MediaFormat.KEY_FRAME_RATE, 30)
                .coerceIn(15, 60)
            val sourceBitrate = videoFormat.integer(MediaFormat.KEY_BIT_RATE, 0)
            val bitrate = targetH264Bitrate(sourceBitrate, width, height)

            val decoderCodec = MediaCodec.createDecoderByType(videoMime)
            val encoderCodec = MediaCodec.createEncoderByType("video/avc")
            decoder = decoderCodec
            encoder = encoderCodec
            encoderCodec.configure(
                MediaFormat.createVideoFormat("video/avc", width, height).apply {
                    setInteger(
                        MediaFormat.KEY_COLOR_FORMAT,
                        MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface,
                    )
                    setInteger(MediaFormat.KEY_BIT_RATE, bitrate)
                    setInteger(MediaFormat.KEY_FRAME_RATE, frameRate)
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
                },
                null,
                null,
                MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            val inputSurface = encoderCodec.createInputSurface()
            decoderCodec.configure(videoFormat, inputSurface, null, 0)
            decoderCodec.start()
            encoderCodec.start()
            videoExtractor.selectTrack(videoTrack)

            audioReader = HlsAudioReader(audioExtractor)
            onEvent(
                "hls_audio id=${request.videoId.take(12)} " +
                    "available=${audioReader?.hasAudio == true}",
            )
            var collector: HlsSegmentCollector? = null
            val encoded = encodeVideo(decoderCodec, encoderCodec, videoExtractor) { format, sample ->
                val current = collector ?: HlsSegmentCollector(
                    directory = directory,
                    playlistFile = playlistFile,
                    audioReader = audioReader,
                    avcConfig = avcConfig(format),
                    frameRate = frameRate,
                    onSegment = { index, count, durationSeconds ->
                        if (index == 0) {
                            firstSegment.countDown()
                            onEvent(
                                "hls_first_segment id=${request.videoId.take(12)} " +
                                    "segments=$count duration=${"%.3f".format(Locale.US, durationSeconds)}",
                            )
                        }
                    },
                ).also { collector = it }
                current.acceptVideo(sample)
            }
            if (encoded.samples == 0) throw IOException("编码器没有输出视频帧")
            collector?.finish()
            writePlaylist(complete = true, collector?.durations.orEmpty())
        } finally {
            runCatching { audioReader?.close() }
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { videoExtractor.release() }
            runCatching { audioExtractor.release() }
        }
    }

    private fun encodeVideo(
        decoder: MediaCodec,
        encoder: MediaCodec,
        extractor: MediaExtractor,
        onVideoSample: (MediaFormat, EncodedSample) -> Unit,
    ): EncodedVideo {
        val info = MediaCodec.BufferInfo()
        val encoded = EncodedVideo()
        val pacer = HlsPacer()
        var outputFormat: MediaFormat? = null
        var inputDone = false
        var decoderDone = false
        var encoderDone = false
        while (!encoderDone) {
            checkCancelled()
            if (!inputDone) {
                val index = decoder.dequeueInputBuffer(10_000)
                if (index >= 0) {
                    val input = decoder.getInputBuffer(index)
                    val size = if (input == null) -1 else extractor.readSampleData(input, 0)
                    if (size < 0) {
                        decoder.queueInputBuffer(
                            index,
                            0,
                            0,
                            0,
                            MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                        )
                        inputDone = true
                    } else {
                        decoder.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }

            if (!decoderDone) {
                when (val index = decoder.dequeueOutputBuffer(info, 10_000)) {
                    MediaCodec.INFO_TRY_AGAIN_LATER,
                    MediaCodec.INFO_OUTPUT_FORMAT_CHANGED,
                    MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED,
                    -> Unit
                    else -> if (index >= 0) {
                        decoder.releaseOutputBuffer(index, true)
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                            decoderDone = true
                            encoder.signalEndOfInputStream()
                        }
                    }
                }
            }
            encoderDone = drainEncoder(encoder, encoded, pacer) { format, sample ->
                outputFormat = format
                onVideoSample(format, sample)
            } ?: false
            if (decoderDone && !encoderDone) {
                encoderDone = drainEncoder(encoder, encoded, pacer) { format, sample ->
                    outputFormat = format
                    onVideoSample(format, sample)
                } ?: false
            }
        }
        if (outputFormat == null) throw IOException("编码器没有输出格式")
        return encoded
    }

    /**
     * 返回 null 表示暂时没有 EOS；true 表示编码器已经结束。
     */
    private fun drainEncoder(
        encoder: MediaCodec,
        encoded: EncodedVideo,
        pacer: HlsPacer,
        onSample: (MediaFormat, EncodedSample) -> Unit,
    ): Boolean? {
        val info = MediaCodec.BufferInfo()
        var sawEnd = false
        while (true) {
            when (val index = encoder.dequeueOutputBuffer(info, 0)) {
                MediaCodec.INFO_TRY_AGAIN_LATER -> return if (sawEnd) true else null
                MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                    encoded.format = encoder.outputFormat
                    continue
                }
                MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED -> continue
                else -> {
                    if (index < 0) continue
                    val format = encoded.format ?: encoder.outputFormat
                    encoded.format = format
                    val buffer = encoder.getOutputBuffer(index)
                    if (buffer != null && info.size > 0) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val data = ByteArray(info.size)
                        buffer.get(data)
                        val sample = EncodedSample(
                            data = data,
                            presentationTimeUs = info.presentationTimeUs,
                            flags = info.flags,
                        )
                        encoded.samples++
                        onSample(format, sample)
                        pacer.await(sample.presentationTimeUs)
                    }
                    encoder.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) sawEnd = true
                }
            }
        }
    }

    private class HlsPacer {
        private var startedAtNanos = 0L
        private var startPtsUs = -1L

        fun await(ptsUs: Long) {
            if (startPtsUs < 0L) {
                startPtsUs = ptsUs
                startedAtNanos = System.nanoTime()
                return
            }
            val elapsedUs = (System.nanoTime() - startedAtNanos) / 1_000L
            val allowedUs = INITIAL_LEAD_US + elapsedUs * SPEED_NUMERATOR / SPEED_DENOMINATOR
            val aheadUs = (ptsUs - startPtsUs) - allowedUs
            if (aheadUs <= 0L) return
            val sleepMs = (aheadUs / 1_000L).coerceAtMost(250L)
            if (sleepMs <= 0L) return
            try {
                Thread.sleep(sleepMs)
            } catch (problem: InterruptedException) {
                Thread.currentThread().interrupt()
                throw IOException("HLS 转码已取消", problem)
            }
        }

        private companion object {
            const val INITIAL_LEAD_US = 3_000_000L
            const val SPEED_NUMERATOR = 5L
            const val SPEED_DENOMINATOR = 1L
        }
    }

    private fun writePlaylist(complete: Boolean, durations: List<Double>) {
        val target = maxOf(4L, ceil(durations.maxOrNull() ?: 0.0).toLong())
        val text = buildString {
            appendLine("#EXTM3U")
            appendLine("#EXT-X-VERSION:3")
            appendLine("#EXT-X-PLAYLIST-TYPE:EVENT")
            appendLine("#EXT-X-TARGETDURATION:$target")
            appendLine("#EXT-X-MEDIA-SEQUENCE:0")
            appendLine("#EXT-X-INDEPENDENT-SEGMENTS")
            durations.forEachIndexed { index, duration ->
                appendLine("#EXTINF:${"%.3f".format(Locale.US, duration)},")
                appendLine(segmentName(index))
            }
            if (complete) appendLine("#EXT-X-ENDLIST")
        }
        val temp = File(playlistFile.parentFile, "${playlistFile.name}.tmp")
        temp.writeText(text, Charsets.UTF_8)
        if (!temp.renameTo(playlistFile)) {
            temp.copyTo(playlistFile, overwrite = true)
            temp.delete()
        }
    }

    private fun segmentCount(): Int =
        directory.listFiles()?.count { it.name.startsWith("segment-") && it.name.endsWith(".ts") } ?: 0

    private fun checkCancelled() {
        if (cancelled.get()) throw IOException("HLS 转码已取消")
    }

    private fun targetH264Bitrate(sourceBitrate: Int, width: Int, height: Int): Int {
        if (sourceBitrate >= H264_MIN_SOURCE_BITRATE) {
            return sourceBitrate
        }
        return if (width * height >= 1920 * 1080) 8_000_000 else 3_000_000
    }

    private inner class HlsSegmentCollector(
        private val directory: File,
        private val playlistFile: File,
        private val audioReader: HlsAudioReader?,
        private val avcConfig: ByteArray,
        private val frameRate: Int,
        private val onSegment: (index: Int, count: Int, durationSeconds: Double) -> Unit,
    ) {
        val durations = mutableListOf<Double>()
        private val videoSamples = mutableListOf<EncodedSample>()
        private var basePtsUs = -1L
        private var segmentStartUs = -1L
        private var lastVideoPtsUs = -1L
        private var segmentIndex = 0
        private val writer = HlsTsWriter()

        fun acceptVideo(raw: EncodedSample) {
            val keyFrame = raw.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0 ||
                hasIdr(raw.data)
            if (basePtsUs < 0L) {
                if (!keyFrame) return
                basePtsUs = raw.presentationTimeUs
            }
            val pts = normalize(raw.presentationTimeUs)
            if (videoSamples.isEmpty()) segmentStartUs = pts
            if (keyFrame && videoSamples.isNotEmpty() && pts - segmentStartUs >= SEGMENT_TARGET_US) {
                flush(pts, complete = false)
                segmentStartUs = pts
            }
            val annexB = toAnnexB(raw.data)
            // PlaybackPlayer 的 HLS TS 路径默认不开 detectAccessUnits，H264Reader 依赖
            // AUD（NAL type 9）结束并切出上一个视频样本；没有 AUD 时会只剩音频。
            val payload = AUD_NAL + (if (keyFrame) avcConfig else byteArrayOf()) + annexB
            videoSamples += EncodedSample(
                data = payload,
                presentationTimeUs = pts,
                flags = raw.flags,
            )
            lastVideoPtsUs = pts
        }

        fun finish() {
            if (videoSamples.isEmpty()) return
            flush(-1L, complete = true)
        }

        private fun flush(boundaryUs: Long, complete: Boolean) {
            if (videoSamples.isEmpty()) return
            val audio = if (audioReader == null) {
                emptyList()
            } else if (complete) {
                audioReader.readRemaining(basePtsUs)
            } else {
                audioReader.readBefore(boundaryUs, basePtsUs)
            }
            val endUs = if (complete) {
                maxOf(
                    lastVideoPtsUs + 1_000_000L / frameRate.coerceAtLeast(1),
                    audio.maxOfOrNull { it.presentationTimeUs + it.durationUs } ?: 0L,
                )
            } else {
                boundaryUs
            }
            val duration = ((endUs - segmentStartUs).coerceAtLeast(1L) / 1_000_000.0)
            val file = File(directory, segmentName(segmentIndex))
            writer.writeSegment(
                file,
                (videoSamples.map { HlsTsSample(it.presentationTimeUs, true, it.data) } +
                    audio.map { HlsTsSample(it.presentationTimeUs, false, it.data) })
                    .sortedBy { it.presentationTimeUs },
                includeAudio = audioReader?.hasAudio == true,
            )
            durations += duration
            writePlaylist(complete = false, durations = durations)
            onSegment(segmentIndex, segmentIndex + 1, duration)
            segmentIndex++
            videoSamples.clear()
            segmentStartUs = -1L
            lastVideoPtsUs = -1L
        }

        private fun normalize(rawUs: Long): Long =
            (rawUs - basePtsUs).coerceAtLeast(0L)
    }

    private class HlsAudioReader(
        private val extractor: MediaExtractor,
    ) : Closeable {
        private val track: Int
        private val sampleRate: Int
        private val channelCount: Int
        private val adtsHeader: ByteArray?
        private val buffer: ByteBuffer
        private var pending: EncodedSample? = null
        private var ended = false
        val hasAudio: Boolean
            get() = track >= 0 && adtsHeader != null

        init {
            val found = findTrack(extractor, "audio/")
            if (found == null) {
                track = -1
                sampleRate = 0
                channelCount = 0
                adtsHeader = null
                buffer = ByteBuffer.allocate(0)
            } else {
                val format = extractor.getTrackFormat(found)
                val mime = format.string(MediaFormat.KEY_MIME).orEmpty()
                track = if (mime.equals("audio/mp4a-latm", true)) found else -1
                sampleRate = format.integer(MediaFormat.KEY_SAMPLE_RATE, 44_100)
                channelCount = format.integer(MediaFormat.KEY_CHANNEL_COUNT, 2)
                adtsHeader = if (track >= 0) audioSpecificHeader(format, sampleRate, channelCount) else null
                buffer = ByteBuffer.allocate(format.integer(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024))
                if (track >= 0) extractor.selectTrack(track)
            }
        }

        fun readBefore(endUs: Long, basePtsUs: Long): List<EncodedSample> {
            if (track < 0 || adtsHeader == null) return emptyList()
            val result = mutableListOf<EncodedSample>()
            while (true) {
                val sample = pending ?: readNext()?.also { pending = it } ?: break
                val pts = (sample.presentationTimeUs - basePtsUs).coerceAtLeast(0L)
                if (pts >= endUs) break
                result += sample.copy(presentationTimeUs = pts)
                pending = null
            }
            return result
        }

        fun readRemaining(basePtsUs: Long): List<EncodedSample> {
            if (track < 0 || adtsHeader == null) return emptyList()
            val result = mutableListOf<EncodedSample>()
            pending?.let {
                result += it.copy(
                    presentationTimeUs = (it.presentationTimeUs - basePtsUs).coerceAtLeast(0L),
                )
                pending = null
            }
            while (true) {
                val sample = readNext() ?: break
                result += sample.copy(
                    presentationTimeUs = (sample.presentationTimeUs - basePtsUs).coerceAtLeast(0L),
                )
            }
            return result
        }

        private fun readNext(): EncodedSample? {
            if (ended || track < 0) return null
            buffer.clear()
            val size = extractor.readSampleData(buffer, 0)
            if (size < 0) {
                ended = true
                return null
            }
            val raw = ByteArray(size)
            buffer.position(0)
            buffer.limit(size)
            buffer.get(raw)
            val header = adtsHeader ?: return null
            val frame = ByteArray(header.size + raw.size)
            header.copyInto(frame)
            raw.copyInto(frame, header.size)
            val frameLength = frame.size
            frame[3] = (frame[3].toInt() or ((frameLength shr 11) and 0x03)).toByte()
            frame[4] = ((frameLength shr 3) and 0xFF).toByte()
            frame[5] = (((frameLength and 0x07) shl 5) or 0x1F).toByte()
            frame[6] = 0xFC.toByte()
            val sample = EncodedSample(
                data = frame,
                presentationTimeUs = extractor.sampleTime,
                flags = 0,
                durationUs = 1_024L * 1_000_000L / sampleRate.coerceAtLeast(1),
            )
            extractor.advance()
            return sample
        }

        override fun close() {
            if (track >= 0) runCatching { extractor.unselectTrack(track) }
        }
    }

    private data class EncodedVideo(
        var format: MediaFormat? = null,
        var samples: Int = 0,
    )

    private data class EncodedSample(
        val data: ByteArray,
        val presentationTimeUs: Long,
        val flags: Int,
        val durationUs: Long = 0L,
    )

    private data class HlsTsSample(
        val presentationTimeUs: Long,
        val video: Boolean,
        val data: ByteArray,
    )

    /**
     * 给 MediaExtractor 提供可随机读取的明文窗口。
     *
     * HLS 不把整集写入临时 MP4：Extractor 读到哪个样本，就按 512KB 块解密哪一段。
     * 保留 8MB 最近窗口，顺序转码和短距离回读都命中内存。
     */
    private class RemoteVideoBlockSource(
        private val remote: RemoteVideo,
    ) {
        private val cache = object : LinkedHashMap<Long, ByteArray>(16, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>): Boolean =
                size > MAX_BLOCKS
        }

        @Synchronized
        fun readAt(position: Long, target: ByteArray, offset: Int, size: Int): Int {
            if (position < 0 || size == 0) return 0
            if (position >= remote.total) return -1
            var written = 0
            var current = position
            while (written < size && current < remote.total) {
                val blockIndex = current / BLOCK_SIZE
                val block = cache[blockIndex] ?: load(blockIndex)
                val inBlock = (current % BLOCK_SIZE).toInt()
                val count = minOf(size - written, block.size - inBlock)
                if (count <= 0) break
                block.copyInto(target, offset + written, inBlock, inBlock + count)
                written += count
                current += count
            }
            return if (written > 0) written else -1
        }

        private fun load(index: Long): ByteArray {
            val start = index * BLOCK_SIZE
            val length = minOf(BLOCK_SIZE, remote.total - start).toInt()
            val bytes = remote.read(start, length)
            if (bytes.isEmpty()) throw IOException("远程视频提前结束")
            cache[index] = bytes
            return bytes
        }

        private companion object {
            const val BLOCK_SIZE = 512 * 1024L
            const val MAX_BLOCKS = 16
        }
    }

    private class RemoteVideoDataSource(
        private val source: RemoteVideoBlockSource,
        private val sourceSize: Long,
    ) : MediaDataSource() {
        override fun readAt(position: Long, buffer: ByteArray, offset: Int, size: Int): Int =
            source.readAt(position, buffer, offset, size)

        override fun getSize(): Long = sourceSize

        override fun close() = Unit
    }

    private class HlsTsWriter {
        private val continuity = mutableMapOf<Int, Int>()

        fun writeSegment(file: File, samples: List<HlsTsSample>, includeAudio: Boolean) {
            BufferedOutputStream(FileOutputStream(file), 64 * 1024).use { output ->
                writePat(output)
                writePmt(output, includeAudio)
                var pcrWritten = false
                samples.forEach { sample ->
                    val pcr = if (!pcrWritten && sample.video) {
                        pcrWritten = true
                        sample.presentationTimeUs
                    } else null
                    writePes(
                        output,
                        if (sample.video) VIDEO_PID else AUDIO_PID,
                        if (sample.video) 0xE0 else 0xC0,
                        sample.presentationTimeUs,
                        sample.data,
                        pcr,
                    )
                }
            }
        }

        private fun writePat(output: BufferedOutputStream) {
            val section = ByteArray(16)
            section[0] = 0x00
            section[1] = 0xB0.toByte()
            section[2] = 0x0D
            section[3] = 0x00
            section[4] = 0x01
            section[5] = 0xC1.toByte()
            section[6] = 0x00
            section[7] = 0x00
            section[8] = 0x00
            section[9] = 0x01
            section[10] = 0xF0.toByte()
            section[11] = 0x00
            writeCrc(section, 12)
            writePsi(output, PAT_PID, section)
        }

        private fun writePmt(output: BufferedOutputStream, includeAudio: Boolean) {
            val section = ByteArray(if (includeAudio) 26 else 21)
            val sectionLength = if (includeAudio) 23 else 18
            section[0] = 0x02
            section[1] = 0xB0.toByte()
            section[2] = sectionLength.toByte()
            section[3] = 0x00
            section[4] = 0x01
            section[5] = 0xC1.toByte()
            section[6] = 0x00
            section[7] = 0x00
            section[8] = 0xE1.toByte()
            section[9] = 0x00
            section[10] = 0xF0.toByte()
            section[11] = 0x00
            section[12] = 0x1B
            section[13] = 0xE1.toByte()
            section[14] = 0x00
            section[15] = 0xF0.toByte()
            section[16] = 0x00
            if (includeAudio) {
                section[17] = 0x0F
                section[18] = 0xE1.toByte()
                section[19] = 0x01
                section[20] = 0xF0.toByte()
                section[21] = 0x00
                writeCrc(section, 22)
            } else {
                writeCrc(section, 17)
            }
            writePsi(output, PMT_PID, section)
        }

        private fun writePsi(output: BufferedOutputStream, pid: Int, section: ByteArray) {
            val payload = ByteArray(184) { 0xFF.toByte() }
            payload[0] = 0
            section.copyInto(payload, 1)
            writePacket(output, pid, payload, payloadUnitStart = true, pcrUs = null)
        }

        private fun writePes(
            output: BufferedOutputStream,
            pid: Int,
            streamId: Int,
            ptsUs: Long,
            data: ByteArray,
            pcrUs: Long?,
        ) {
            val pes = ByteArray(14 + data.size)
            pes[0] = 0
            pes[1] = 0
            pes[2] = 1
            pes[3] = streamId.toByte()
            val packetLength = if (streamId == 0xE0) 0 else data.size + 8
            pes[4] = (packetLength shr 8).toByte()
            pes[5] = packetLength.toByte()
            pes[6] = 0x80.toByte()
            pes[7] = 0x80.toByte()
            pes[8] = 0x05
            writePts(pes, 9, ptsUs)
            data.copyInto(pes, 14)
            var offset = 0
            var first = true
            while (offset < pes.size) {
                val limit = if (first && pcrUs != null) 176 else 184
                val count = minOf(limit, pes.size - offset)
                writePacket(
                    output,
                    pid,
                    pes.copyOfRange(offset, offset + count),
                    payloadUnitStart = first,
                    pcrUs = if (first) pcrUs else null,
                )
                first = false
                offset += count
            }
        }

        private fun writePacket(
            output: BufferedOutputStream,
            pid: Int,
            payload: ByteArray,
            payloadUnitStart: Boolean,
            pcrUs: Long?,
        ) {
            val cc = continuity.getOrDefault(pid, 0)
            continuity[pid] = (cc + 1) and 0x0F
            val packet = ByteArray(188)
            packet[0] = 0x47
            packet[1] = ((if (payloadUnitStart) 0x40 else 0) or ((pid shr 8) and 0x1F)).toByte()
            packet[2] = pid.toByte()
            if (pcrUs == null && payload.size == 184) {
                packet[3] = (0x10 or cc).toByte()
                payload.copyInto(packet, 4)
            } else {
                packet[3] = (0x30 or cc).toByte()
                val adaptationLength = 183 - payload.size
                if (adaptationLength < 0) throw IOException("TS 分片过大")
                packet[4] = adaptationLength.toByte()
                if (adaptationLength > 0) {
                    var cursor = 5
                    packet[cursor++] = if (pcrUs != null) 0x10 else 0x00
                    if (pcrUs != null) {
                        writePcr(packet, cursor, pcrUs)
                        cursor += 6
                    }
                    while (cursor < 5 + adaptationLength) packet[cursor++] = 0xFF.toByte()
                }
                payload.copyInto(packet, 5 + adaptationLength)
            }
            output.write(packet)
        }

        private fun writePts(target: ByteArray, offset: Int, ptsUs: Long) {
            val pts = (ptsUs.coerceAtLeast(0L) * 90L / 1_000L) and 0x1FFFFFFFFL
            target[offset] = (0x21 or ((pts shr 29) and 0x0E).toInt()).toByte()
            target[offset + 1] = (pts shr 22).toByte()
            target[offset + 2] = (0x01 or ((pts shr 14) and 0xFE).toInt()).toByte()
            target[offset + 3] = (pts shr 7).toByte()
            target[offset + 4] = (0x01 or ((pts shl 1) and 0xFE).toInt()).toByte()
        }

        private fun writePcr(target: ByteArray, offset: Int, ptsUs: Long) {
            val base = (ptsUs.coerceAtLeast(0L) * 90L / 1_000L) and 0x1FFFFFFFFL
            target[offset] = (base shr 25).toByte()
            target[offset + 1] = (base shr 17).toByte()
            target[offset + 2] = (base shr 9).toByte()
            target[offset + 3] = (base shr 1).toByte()
            target[offset + 4] = (((base and 1L) shl 7) or 0x7E).toByte()
            target[offset + 5] = 0
        }

        private fun writeCrc(section: ByteArray, offset: Int) {
            var crc = 0xFFFFFFFFL
            for (index in 0 until offset) {
                crc = crc xor ((section[index].toLong() and 0xFFL) shl 24)
                repeat(8) {
                    crc = if (crc and 0x80000000L != 0L) {
                        (crc shl 1) xor 0x04C11DB7L
                    } else {
                        crc shl 1
                    }
                    crc = crc and 0xFFFFFFFFL
                }
            }
            section[offset] = (crc shr 24).toByte()
            section[offset + 1] = (crc shr 16).toByte()
            section[offset + 2] = (crc shr 8).toByte()
            section[offset + 3] = crc.toByte()
        }
    }

    private companion object {
        const val SEGMENT_TARGET_US = 3_000_000L
        const val PAT_PID = 0
        const val PMT_PID = 0x1000
        const val VIDEO_PID = 0x100
        const val AUDIO_PID = 0x101
        val AUD_NAL = byteArrayOf(0, 0, 0, 1, 9, 0xF0.toByte())

        fun segmentName(index: Int): String = "segment-${"%05d".format(Locale.US, index)}.ts"

        fun findTrack(extractor: MediaExtractor, prefix: String): Int? {
            for (index in 0 until extractor.trackCount) {
                val mime = extractor.getTrackFormat(index).string(MediaFormat.KEY_MIME).orEmpty()
                if (mime.startsWith(prefix)) return index
            }
            return null
        }

        fun MediaFormat.string(key: String): String? = runCatching { getString(key) }.getOrNull()

        fun MediaFormat.integer(key: String, fallback: Int): Int =
            runCatching { getInteger(key) }.getOrDefault(fallback)

        fun MediaFormat.durationMs(): Long =
            runCatching { getLong(MediaFormat.KEY_DURATION) / 1_000L }.getOrDefault(0L)

        fun toAnnexB(data: ByteArray): ByteArray {
            if (startsWithStartCode(data)) return data
            val output = ByteArrayOutputStream(data.size + 16)
            var offset = 0
            while (offset + 4 <= data.size) {
                val length = ((data[offset].toInt() and 0xFF) shl 24) or
                    ((data[offset + 1].toInt() and 0xFF) shl 16) or
                    ((data[offset + 2].toInt() and 0xFF) shl 8) or
                    (data[offset + 3].toInt() and 0xFF)
                offset += 4
                if (length <= 0 || offset + length > data.size) return data
                output.write(0)
                output.write(0)
                output.write(0)
                output.write(1)
                output.write(data, offset, length)
                offset += length
            }
            return if (output.size() > 0) output.toByteArray() else data
        }

        fun startsWithStartCode(data: ByteArray): Boolean =
            data.size >= 3 && data[0].toInt() == 0 && data[1].toInt() == 0 &&
                (data[2].toInt() == 1 || (data.size >= 4 && data[2].toInt() == 0 && data[3].toInt() == 1))

        fun hasIdr(data: ByteArray): Boolean {
            var index = 0
            while (index + 3 < data.size) {
                val start = when {
                    data[index].toInt() == 0 && data[index + 1].toInt() == 0 &&
                        data[index + 2].toInt() == 1 -> index + 3
                    data[index].toInt() == 0 && data[index + 1].toInt() == 0 &&
                        data[index + 2].toInt() == 0 && data[index + 3].toInt() == 1 -> index + 4
                    else -> {
                        index++
                        continue
                    }
                }
                if (start < data.size && data[start].toInt() and 0x1F == 5) return true
                index = start + 1
            }
            return false
        }

        fun avcConfig(format: MediaFormat): ByteArray {
            val csd0 = runCatching { format.getByteBuffer("csd-0") }.getOrNull()
                ?.let { buffer ->
                    val copy = ByteArray(buffer.limit())
                    val duplicate = buffer.duplicate()
                    duplicate.rewind()
                    duplicate.get(copy)
                    copy
                }
            val csd1 = runCatching { format.getByteBuffer("csd-1") }.getOrNull()
                ?.let { buffer ->
                    val copy = ByteArray(buffer.limit())
                    val duplicate = buffer.duplicate()
                    duplicate.rewind()
                    duplicate.get(copy)
                    copy
                }
            if (csd0 == null || csd0.isEmpty()) return byteArrayOf()
            if (csd0[0].toInt() != 1) {
                val first = toAnnexB(csd0)
                val second = csd1?.let(::toAnnexB) ?: byteArrayOf()
                return first + second
            }
            val output = ByteArrayOutputStream()
            var offset = 5
            val spsCount = csd0[offset++].toInt() and 0x1F
            repeat(spsCount) {
                if (offset + 2 > csd0.size) return@repeat
                val length = ((csd0[offset].toInt() and 0xFF) shl 8) or
                    (csd0[offset + 1].toInt() and 0xFF)
                offset += 2
                if (offset + length > csd0.size) return@repeat
                output.write(byteArrayOf(0, 0, 0, 1))
                output.write(csd0, offset, length)
                offset += length
            }
            if (offset < csd0.size) {
                val ppsCount = csd0[offset++].toInt() and 0xFF
                repeat(ppsCount) {
                    if (offset + 2 > csd0.size) return@repeat
                    val length = ((csd0[offset].toInt() and 0xFF) shl 8) or
                        (csd0[offset + 1].toInt() and 0xFF)
                    offset += 2
                    if (offset + length > csd0.size) return@repeat
                    output.write(byteArrayOf(0, 0, 0, 1))
                    output.write(csd0, offset, length)
                    offset += length
                }
            }
            return output.toByteArray()
        }

        fun audioSpecificHeader(format: MediaFormat, sampleRate: Int, channels: Int): ByteArray? {
            val csd = runCatching { format.getByteBuffer("csd-0") }.getOrNull()
                ?.let { buffer ->
                    val copy = ByteArray(buffer.limit())
                    val duplicate = buffer.duplicate()
                    duplicate.rewind()
                    duplicate.get(copy)
                    copy
                }
            val objectType: Int
            val frequencyIndex: Int
            val channelConfig: Int
            if (csd != null && csd.size >= 2) {
                objectType = (csd[0].toInt() ushr 3) and 0x1F
                frequencyIndex = ((csd[0].toInt() and 0x07) shl 1) or
                    ((csd[1].toInt() ushr 7) and 0x01)
                channelConfig = (csd[1].toInt() ushr 3) and 0x0F
            } else {
                objectType = 2
                frequencyIndex = frequencyIndex(sampleRate)
                channelConfig = channels.coerceIn(1, 7)
            }
            val safeObjectType = if (objectType in 1..4) objectType else 2
            val safeFrequency = if (frequencyIndex in 0..12) frequencyIndex else frequencyIndex(sampleRate)
            val safeChannels = if (channelConfig in 1..7) channelConfig else channels.coerceIn(1, 7)
            val profile = safeObjectType - 1
            return byteArrayOf(
                0xFF.toByte(),
                0xF1.toByte(),
                ((profile shl 6) or (safeFrequency shl 2) or (safeChannels shr 2)).toByte(),
                ((safeChannels and 3) shl 6).toByte(),
                0x00,
                0x1F.toByte(),
                0xFC.toByte(),
            )
        }

        fun frequencyIndex(sampleRate: Int): Int {
            val rates = intArrayOf(
                96_000, 88_200, 64_000, 48_000, 44_100, 32_000, 24_000,
                22_050, 16_000, 12_000, 11_025, 8_000, 7_350,
            )
            return rates.indexOf(sampleRate).takeIf { it >= 0 } ?: 4
        }
    }
}
