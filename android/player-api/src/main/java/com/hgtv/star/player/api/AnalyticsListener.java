// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

/** 诊断事件。Exo 内核把 AnalyticsListener 翻译成这一层，其他内核按能力上报。 */
public interface AnalyticsListener {
    default void onVideoInputFormatChanged(
            EventTime eventTime,
            Format format,
            DecoderReuseEvaluation decoderReuseEvaluation) {
    }

    default void onVideoDecoderInitialized(
            EventTime eventTime,
            String decoderName,
            long initializedTimestampMs,
            long initializationDurationMs) {
    }

    default void onVideoSizeChanged(EventTime eventTime, VideoSize videoSize) {
    }

    default void onRenderedFirstFrame(EventTime eventTime, Object output, long renderTimeMs) {
    }

    default void onDroppedVideoFrames(EventTime eventTime, int droppedFrames, long elapsedMs) {
    }

    default void onAudioUnderrun(
            EventTime eventTime,
            int bufferSize,
            long bufferSizeMs,
            long elapsedSinceLastFeedMs) {
    }

    default void onVideoCodecError(EventTime eventTime, Exception videoCodecError) {
    }

    final class EventTime {
        public final long realtimeMs;

        public EventTime(long realtimeMs) {
            this.realtimeMs = realtimeMs;
        }
    }

    final class DecoderReuseEvaluation {
        public DecoderReuseEvaluation() {
        }
    }
}
