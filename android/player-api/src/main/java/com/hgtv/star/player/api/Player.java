// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.player.api;

import java.util.Collections;
import java.util.List;

/**
 * 页面看到的统一播放器接口。
 *
 * <p>这不是 ExoPlayer 的兼容层：页面只依赖本接口，ExoPlayer 只是 {@code :player-exo}
 * 编译期内置模块里的一个实现。常量数值刻意与 ExoPlayer 保持一致，方便页面从旧 API
 * 机械迁移，但页面代码不再 import 任何 {@code com.google.android.exoplayer2} 类型。</p>
 */
public interface Player {
    int STATE_IDLE = 1;
    int STATE_BUFFERING = 2;
    int STATE_READY = 3;
    int STATE_ENDED = 4;

    int MEDIA_ITEM_TRANSITION_REASON_REPEAT = 0;
    int MEDIA_ITEM_TRANSITION_REASON_AUTO = 1;
    int MEDIA_ITEM_TRANSITION_REASON_SEEK = 2;
    int MEDIA_ITEM_TRANSITION_REASON_PLAYLIST_CHANGED = 3;

    int PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST = 1;
    int PLAY_WHEN_READY_CHANGE_REASON_AUDIO_FOCUS_LOSS = 2;
    int PLAY_WHEN_READY_CHANGE_REASON_AUDIO_BECOMING_NOISY = 3;
    int PLAY_WHEN_READY_CHANGE_REASON_REMOTE = 4;
    int PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM = 5;

    int DISCONTINUITY_REASON_SEEK = 3;

    int REPEAT_MODE_OFF = 0;
    int REPEAT_MODE_ONE = 1;
    int REPEAT_MODE_ALL = 2;

    int TIMELINE_CHANGE_REASON_SOURCE_UPDATE = 2;

    int VIDEO_SCALING_MODE_SCALE_TO_FIT = 1;
    int VIDEO_SCALING_MODE_SCALE_TO_FIT_WITH_CROPPING = 2;

    int EVENT_PLAYBACK_STATE_CHANGED = 0;
    int EVENT_PLAY_WHEN_READY_CHANGED = 1;
    int EVENT_IS_PLAYING_CHANGED = 2;
    int EVENT_TIMELINE_CHANGED = 3;
    int EVENT_MEDIA_ITEM_TRANSITION = 4;
    int EVENT_POSITION_DISCONTINUITY = 5;
    int EVENT_PLAYER_ERROR = 6;
    int EVENT_VIDEO_SIZE_CHANGED = 7;
    int EVENT_RENDERED_FIRST_FRAME = 8;
    int EVENT_PLAYBACK_PARAMETERS_CHANGED = 9;
    int EVENT_VOLUME_CHANGED = 10;

    void addListener(Listener listener);

    void removeListener(Listener listener);

    void setPlayWhenReady(boolean playWhenReady);

    boolean getPlayWhenReady();

    int getPlaybackState();

    boolean isPlaying();

    long getCurrentPosition();

    long getDuration();

    long getBufferedPosition();

    int getBufferedPercentage();

    android.os.Looper getPlaybackLooper();

    int getMediaItemCount();

    MediaItem getMediaItemAt(int index);

    MediaItem getCurrentMediaItem();

    int getCurrentMediaItemIndex();

    boolean hasNextMediaItem();

    boolean hasPreviousMediaItem();

    void seekToNextMediaItem();

    void seekToPreviousMediaItem();

    void seekTo(long positionMs);

    void seekTo(int mediaItemIndex, long positionMs);

    void setPlaybackSpeed(float speed);

    PlaybackParameters getPlaybackParameters();

    float getVolume();

    void setVolume(float volume);

    int getRepeatMode();

    void setRepeatMode(int repeatMode);

    VideoSize getVideoSize();

    Tracks getCurrentTracks();

    PlaybackException getPlayerError();

    void prepare();

    void play();

    void pause();

    void stop();

    void release();

    void setMediaItem(MediaItem mediaItem);

    void setMediaItem(MediaItem mediaItem, long startPositionMs);

    void addMediaItem(MediaItem mediaItem);

    void addMediaItem(int index, MediaItem mediaItem);

    void removeMediaItem(int index);

    void removeMediaItems(int fromIndex, int toIndex);

    void clearMediaItems();

    void setVideoSurface(android.view.Surface surface);

    void clearVideoSurface();

    android.view.Surface getVideoSurface();

    void setAudioAttributes(AudioAttributes audioAttributes, boolean handleAudioFocus);

    void setHandleAudioBecomingNoisy(boolean handleAudioBecomingNoisy);

    void setWakeMode(int wakeMode);

    void setVideoScalingMode(int videoScalingMode);

    void setVideoTrackEnabled(boolean enabled);

    void setVideoFrameMetadataListener(VideoFrameMetadataListener listener);

    void clearVideoFrameMetadataListener(VideoFrameMetadataListener listener);

    void addAnalyticsListener(AnalyticsListener listener);

    void removeAnalyticsListener(AnalyticsListener listener);

    /** 兼容旧页面：把 SurfaceView 当作输出面。 */
    void setVideoSurfaceView(android.view.SurfaceView surfaceView);

    default List<MediaItem> getMediaItems() {
        return Collections.emptyList();
    }

    /** 通知底层正在连续拖动进度条（可切到关键帧快寻，松手后恢复精度）。 */
    default void setScrubbing(boolean scrubbing) {
    }

    interface Listener {
        default void onPlaybackStateChanged(int playbackState) {
        }

        default void onPlayWhenReadyChanged(boolean playWhenReady, int reason) {
        }

        default void onIsPlayingChanged(boolean isPlaying) {
        }

        default void onMediaItemTransition(MediaItem mediaItem, int reason) {
        }

        default void onTimelineChanged(Timeline timeline, int reason) {
        }

        default void onVideoSizeChanged(VideoSize videoSize) {
        }

        default void onRenderedFirstFrame() {
        }

        default void onPlayerError(PlaybackException error) {
        }

        default void onPositionDiscontinuity(
                PositionInfo oldPosition,
                PositionInfo newPosition,
                int reason) {
        }

        default void onPlaybackParametersChanged(PlaybackParameters playbackParameters) {
        }

        default void onTracksChanged(Tracks tracks) {
        }

        default void onEvents(Player player, Events events) {
        }
    }

    final class PositionInfo {
        public final Object mediaItem;
        public final int mediaItemIndex;
        public final Object periodUid;
        public final int periodIndex;
        public final long positionMs;
        public final long contentPositionMs;
        public final int adGroupIndex;
        public final int adIndexInAdGroup;

        public PositionInfo(
                Object mediaItem,
                int mediaItemIndex,
                Object periodUid,
                int periodIndex,
                long positionMs,
                long contentPositionMs,
                int adGroupIndex,
                int adIndexInAdGroup) {
            this.mediaItem = mediaItem;
            this.mediaItemIndex = mediaItemIndex;
            this.periodUid = periodUid;
            this.periodIndex = periodIndex;
            this.positionMs = positionMs;
            this.contentPositionMs = contentPositionMs;
            this.adGroupIndex = adGroupIndex;
            this.adIndexInAdGroup = adIndexInAdGroup;
        }
    }

    final class Events {
        public final boolean contains(int event) {
            return true;
        }
    }
}
