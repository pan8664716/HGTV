// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.kernel.mpv;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

/**
 * B2（END_FILE 早到分流）与内建 playlist 推进判定的回归钉子。
 *
 * 语义来源：MpvPlaybackKernel 修复记录——1 秒守卫吞掉真失败会让播放页
 * 永远停在 READY；误报正常 EOF 会把用户领进错误页。这里的每条用例
 * 对应一个真机出现过或评审确认过的场景。
 */
public class MpvEventPolicyTest {

    @Test
    public void truncatedPlayback_zeroDurationIsConservativeEof() {
        // 时长未知（直播类流）：宁可走 EOF 兜底，不误报失败。
        assertFalse(MpvEventPolicy.isTruncatedPlayback(0L, 0L));
        assertFalse(MpvEventPolicy.isTruncatedPlayback(-1L, 0L));
    }

    @Test
    public void truncatedPlayback_nearEndIsNaturalEof() {
        // 播到片尾 1s 内：正常 EOF（超短视频播完 / seek 到片尾）。
        assertFalse(MpvEventPolicy.isTruncatedPlayback(600_000L, 599_500L));
        assertFalse(MpvEventPolicy.isTruncatedPlayback(600_000L, 600_000L));
    }

    @Test
    public void truncatedPlayback_immediatelyAfterLoadIsFailure() {
        // FILE_LOADED 后立刻失败：进度为 0、时长已就绪 → 真失败。
        assertTrue(MpvEventPolicy.isTruncatedPlayback(600_000L, 0L));
        assertTrue(MpvEventPolicy.isTruncatedPlayback(600_000L, 1_500L));
    }

    @Test
    public void truncatedPlayback_halfwayThroughIsFailure() {
        // 1s 内播到中段就 END_FILE： decoder init 失败 / header 被拒类中断。
        assertTrue(MpvEventPolicy.isTruncatedPlayback(600_000L, 100_000L));
        assertTrue(MpvEventPolicy.isTruncatedPlayback(600_000L, 299_000L));
    }

    @Test
    public void truncatedPlayback_ultraShortVideoTailIsEof() {
        // <1s 的超短视频：尾长阈值吸收掉整个文件，按 EOF 处理（保守方向的已知边界）。
        assertFalse(MpvEventPolicy.isTruncatedPlayback(800L, 700L));
        // 1s 以上但很短的片源：刚 load 完就 END_FILE 仍按真失败上报。
        assertTrue(MpvEventPolicy.isTruncatedPlayback(1_500L, 0L));
    }

    @Test
    public void nextLoaded_requiresQueuedNext() {
        assertFalse(MpvEventPolicy.isNextLoaded(false, "u", "id", "u", 1));
        assertFalse(MpvEventPolicy.isNextLoaded(true, "u", null, "u", 1));
    }

    @Test
    public void nextLoaded_pathMatchWinsEvenAtFirstPosition() {
        // playlist-clear 之后下一集固定排在 pos=0 前的判断失效区间，
        // 路径精确匹配是唯一可靠信号。
        assertTrue(MpvEventPolicy.isNextLoaded(true, "u", "id", "u", 0));
    }

    @Test
    public void nextLoaded_positionAdvanceDetectsTransition() {
        // 路径读不到（重定向等）：pos > 0 兜底判定。
        assertTrue(MpvEventPolicy.isNextLoaded(true, "u", "id", null, 1));
        assertFalse(MpvEventPolicy.isNextLoaded(true, "u", "id", null, 0));
    }

    @Test
    public void nextLoaded_missingUriOrPathFallsToPosition() {
        assertTrue(MpvEventPolicy.isNextLoaded(true, null, "id", null, 1));
        assertFalse(MpvEventPolicy.isNextLoaded(true, null, "id", "u", 0));
    }

    @Test
    public void manualTransition_requiresMediaId() {
        assertFalse(MpvEventPolicy.shouldDispatchManualTransition(null));
        assertFalse(MpvEventPolicy.shouldDispatchManualTransition(""));
        assertTrue(MpvEventPolicy.shouldDispatchManualTransition("ep-2"));
    }
}
