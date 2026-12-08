// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.phone.cast

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaDataSource
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.core.cast.CastRawSession
import com.hgtv.star.core.cast.CastRawTranscoder
import com.hgtv.star.core.cast.CastSessionRequest
import com.hgtv.star.core.cast.RawCodecConfig
import com.hgtv.star.core.cast.RawFrameSink
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.LinkedHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 手机端按需 HEVC -> H.264 裸流转码。
 *
 * 不把整集写入 MP4：MediaExtractor 通过 RemoteVideo 的随机解密读取样本，
 * 编码器输出 Annex-B Access Unit 后立即交给 RawFrameSink。
 */
class RawCastTranscoder(
    private val onEvent: (String) -> Unit = {},
) : CastRawTranscoder {
    override fun start(
        remote: RemoteVideo,
        request: CastSessionRequest,
        startPositionMs: Long,
        sink: RawFrameSink,
    ): CastRawSession {
        if (Build.VERSION.SDK_INT < 23) {
            throw IOException("原始转码需要 Android 6.0 以上")
        }
        return RawJob(remote, request, startPositionMs, sink, onEvent).also { it.start() }
    }
}

private class RawJob(
    private val remote: RemoteVideo,
    private val request: CastSessionRequest,
    private val startPositionMs: Long,
    private val sink: RawFrameSink,
    private val onEvent: (String) -> Unit,
) : CastRawSession {
    private val cancelled = AtomicBoolean(false)
    private val thread = Thread(::run, "hgtv-cast-raw-${request.videoId.take(8)}").apply {
        isDaemon = true
    }

    fun start() {
        thread.start()
    }

    override fun await() {
        runCatching { thread.join() }
    }

    override fun close() {
        if (!cancelled.compareAndSet(false, true)) return
        runCatching { remote.close() }
        thread.interrupt()
    }

    private fun run() {
        var videoExtractor: MediaExtractor? = null
        var audioExtractor: MediaExtractor? = null
        var decoder: MediaCodec? = null
        var encoder: MediaCodec? = null
        try {
            onEvent("raw_start id=${request.videoId.take(12)} startMs=$startPositionMs")
            remote.prepare()
            val source = RemoteVideoBlockSource(remote)
            val total = remote.total
            videoExtractor = MediaExtractor().apply {
                setDataSource(RemoteVideoDataSource(source, total))
            }
            audioExtractor = MediaExtractor().apply {
                setDataSource(RemoteVideoDataSource(source, total))
            }
            val videoTrack = findTrack(videoExtractor, "video/")
                ?: throw IOException("没有视频轨道")
            val videoFormat = videoExtractor.getTrackFormat(videoTrack)
            val videoMime = videoFormat.string(MediaFormat.KEY_MIME)
                ?: throw IOException("视频轨道缺少编码信息")
            if (!videoMime.equals("video/hevc", true) && !videoMime.equals("video/avc", true)) {
                throw IOException("不支持的视频编码：$videoMime")
            }
            val width = videoFormat.integer(MediaFormat.KEY_WIDTH, 1920)
            val height = videoFormat.integer(MediaFormat.KEY_HEIGHT, 1080)
            val frameRate = videoFormat.integer(MediaFormat.KEY_FRAME_RATE, 30).coerceIn(15, 60)
            val bitrate = videoFormat.integer(MediaFormat.KEY_BIT_RATE, 3_000_000)
                .coerceIn(800_000, 8_000_000)
            val durationMs = videoFormat.long(MediaFormat.KEY_DURATION, 0L) / 1_000L
            videoExtractor.selectTrack(videoTrack)
            val startUs = startPositionMs.coerceAtLeast(0L) * 1_000L
            videoExtractor.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val videoEpochUs = videoExtractor.sampleTime
                .takeIf { it >= 0L }
                ?: throw IOException("视频轨道没有可用样本")
            if (startUs > 0L) videoExtractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            val audioSource = prepareAudio(audioExtractor, startUs)
            val timelineBaseUs = minOf(videoEpochUs, audioSource?.epochUs ?: videoEpochUs)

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
                    setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
                },
                null,
                null,
                MediaCodec.CONFIGURE_FLAG_ENCODE,
            )
            val inputSurface = encoderCodec.createInputSurface()
            decoderCodec.configure(videoFormat, inputSurface, null, 0)
            decoderCodec.start()
            encoderCodec.start()

            val audioFormat = audioSource?.format
            val audioRelay = audioSource?.let {
                AudioRelay(
                    extractor = it.extractor,
                    format = it.format,
                    timelineBaseUs = timelineBaseUs,
                    startUs = startUs,
                    sink = sink,
                )
            }
            onEvent(
                "raw_config id=${request.videoId.take(12)} durationMs=$durationMs " +
                    "audio=${audioFormat != null} sourceBasePtsUs=$timelineBaseUs",
            )

            var videoStarted = false
            var configSent = false
            val info = MediaCodec.BufferInfo()
            var inputDone = false
            var decoderDone = false
            var encoderDone = false
            var videoFrames = 0
            while (!encoderDone) {
                checkCancelled()
                if (!inputDone) {
                    val index = decoderCodec.dequeueInputBuffer(10_000)
                    if (index >= 0) {
                        val input = decoderCodec.getInputBuffer(index)
                        val size = if (input == null) -1 else videoExtractor.readSampleData(input, 0)
                        if (size < 0) {
                            decoderCodec.queueInputBuffer(
                                index,
                                0,
                                0,
                                0,
                                MediaCodec.BUFFER_FLAG_END_OF_STREAM,
                            )
                            inputDone = true
                        } else {
                            val sourcePtsUs = videoExtractor.sampleTime
                            decoderCodec.queueInputBuffer(
                                index,
                                0,
                                size,
                                sourcePtsUs,
                                0,
                            )
                            videoExtractor.advance()
                        }
                    }
                }
                if (!decoderDone) {
                    when (val index = decoderCodec.dequeueOutputBuffer(info, 10_000)) {
                        MediaCodec.INFO_TRY_AGAIN_LATER,
                        MediaCodec.INFO_OUTPUT_FORMAT_CHANGED,
                        MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED,
                        -> Unit
                        else -> if (index >= 0) {
                            decoderCodec.releaseOutputBuffer(index, true)
                            if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                                decoderDone = true
                                encoderCodec.signalEndOfInputStream()
                            }
                        }
                    }
                }
                while (true) {
                    val index = encoderCodec.dequeueOutputBuffer(info, 0)
                    if (index == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val encoderFormat = encoderCodec.outputFormat
                        val config = RawCodecConfig(
                            durationMs = durationMs,
                            width = width,
                            height = height,
                            videoCsd0 = bufferBytes(encoderFormat, "csd-0"),
                            videoCsd1 = bufferBytes(encoderFormat, "csd-1"),
                            audioCsd0 = audioFormat?.let { bufferBytes(it, "csd-0") },
                            sampleRate = audioFormat?.integer(MediaFormat.KEY_SAMPLE_RATE, 0) ?: 0,
                            channelCount = audioFormat?.integer(MediaFormat.KEY_CHANNEL_COUNT, 0) ?: 0,
                        )
                        sink.sendConfig(config)
                        configSent = true
                        continue
                    }
                    if (index < 0) continue
                    val buffer = encoderCodec.getOutputBuffer(index)
                    if (buffer != null && info.size > 0) {
                        buffer.position(info.offset)
                        buffer.limit(info.offset + info.size)
                        val bytes = ByteArray(info.size)
                        buffer.get(bytes)
                        val key = info.flags and MediaCodec.BUFFER_FLAG_KEY_FRAME != 0
                        if (videoStarted || key) {
                            videoStarted = true
                            val ptsUs = (info.presentationTimeUs - timelineBaseUs).coerceAtLeast(0L)
                            sink.sendVideo(toAnnexB(bytes), ptsUs, key)
                            videoFrames++
                            if (configSent) {
                                audioRelay?.sendUntil(ptsUs + AUDIO_LEAD_US)
                            }
                            if (videoFrames == 1 || videoFrames % 100 == 0) {
                                onEvent(
                                    "raw_progress id=${request.videoId.take(12)} " +
                                        "videoFrames=$videoFrames audioFrames=${audioRelay?.frameCount ?: 0} " +
                                        "ptsMs=${ptsUs / 1_000L}",
                                )
                            }
                        }
                    }
                    encoderCodec.releaseOutputBuffer(index, false)
                    if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) {
                        encoderDone = true
                        break
                    }
                }
            }
            audioRelay?.drain()
            if (!cancelled.get()) {
                onEvent("raw_finished id=${request.videoId.take(12)}")
            }
        } catch (problem: Throwable) {
            if (!cancelled.get()) {
                val detail = problem.message.orEmpty()
                    .replace('\n', ' ')
                    .take(160)
                onEvent(
                    "raw_failed id=${request.videoId.take(12)} " +
                        "reason=${problem.javaClass.simpleName} message=$detail",
                )
                runCatching { sink.sendError(problem.message ?: "原始转码失败") }
            }
        } finally {
            runCatching { encoder?.stop() }
            runCatching { encoder?.release() }
            runCatching { decoder?.stop() }
            runCatching { decoder?.release() }
            runCatching { videoExtractor?.release() }
            runCatching { audioExtractor?.release() }
            runCatching { sink.sendEos() }
            runCatching { remote.close() }
        }
    }

    private data class AudioSource(
        val extractor: MediaExtractor,
        val format: MediaFormat,
        val epochUs: Long,
    )

    private fun prepareAudio(extractor: MediaExtractor, startUs: Long): AudioSource? {
        val track = findTrack(extractor, "audio/") ?: return null
        val format = extractor.getTrackFormat(track)
        val mime = format.string(MediaFormat.KEY_MIME).orEmpty()
        if (!mime.equals("audio/mp4a-latm", true)) return null
        extractor.selectTrack(track)
        extractor.seekTo(0L, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val epochUs = extractor.sampleTime.takeIf { it >= 0L } ?: return null
        if (startUs > 0L) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        return AudioSource(extractor, format, epochUs)
    }

    private class AudioRelay(
        private val extractor: MediaExtractor,
        format: MediaFormat,
        private val timelineBaseUs: Long,
        private val startUs: Long,
        private val sink: RawFrameSink,
    ) {
        private val buffer = ByteBuffer.allocate(
            format.integer(MediaFormat.KEY_MAX_INPUT_SIZE, 64 * 1024).coerceAtLeast(64 * 1024),
        )
        private var done = false
        var frameCount = 0
            private set

        fun sendUntil(limitUs: Long) {
            while (!done) {
                val sourcePtsUs = extractor.sampleTime
                if (sourcePtsUs < 0L) {
                    done = true
                    return
                }
                val ptsUs = (sourcePtsUs - timelineBaseUs).coerceAtLeast(0L)
                if (ptsUs > limitUs) return
                buffer.clear()
                val size = extractor.readSampleData(buffer, 0)
                if (size < 0) {
                    done = true
                    return
                }
                if (sourcePtsUs >= startUs && size > 0) {
                    val bytes = ByteArray(size)
                    buffer.position(0)
                    buffer.limit(size)
                    buffer.get(bytes)
                    sink.sendAudio(bytes, ptsUs)
                    frameCount++
                }
                extractor.advance()
            }
        }

        fun drain() = sendUntil(Long.MAX_VALUE)
    }

    private fun checkCancelled() {
        if (cancelled.get()) throw IOException("原始转码已取消")
    }

    private class RemoteVideoBlockSource(private val remote: RemoteVideo) {
        private val cache = object : LinkedHashMap<Long, ByteArray>(64, 0.75f, true) {
            override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Long, ByteArray>): Boolean =
                size > 64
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

    private companion object {
        const val AUDIO_LEAD_US = 1_500_000L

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
        fun MediaFormat.long(key: String, fallback: Long): Long =
            runCatching { getLong(key) }.getOrDefault(fallback)

        fun bufferBytes(format: MediaFormat?, key: String): ByteArray? {
            val buffer = runCatching { format?.getByteBuffer(key) }.getOrNull() ?: return null
            val copy = ByteArray(buffer.limit())
            val duplicate = buffer.duplicate()
            duplicate.rewind()
            duplicate.get(copy)
            return copy
        }

        fun toAnnexB(data: ByteArray): ByteArray {
            if (data.size >= 4 && data[0].toInt() == 0 && data[1].toInt() == 0 &&
                data[2].toInt() == 0 && data[3].toInt() == 1
            ) return data
            if (data.size >= 3 && data[0].toInt() == 0 && data[1].toInt() == 0 &&
                data[2].toInt() == 1
            ) return data
            val output = ByteArrayOutputStream(data.size + 16)
            var offset = 0
            while (offset + 4 <= data.size) {
                val length = ((data[offset].toInt() and 0xFF) shl 24) or
                    ((data[offset + 1].toInt() and 0xFF) shl 16) or
                    ((data[offset + 2].toInt() and 0xFF) shl 8) or
                    (data[offset + 3].toInt() and 0xFF)
                offset += 4
                if (length <= 0 || offset + length > data.size) return data
                output.write(byteArrayOf(0, 0, 0, 1))
                output.write(data, offset, length)
                offset += length
            }
            return output.toByteArray()
        }
    }
}
