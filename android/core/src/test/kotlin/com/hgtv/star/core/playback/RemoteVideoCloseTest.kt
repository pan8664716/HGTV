// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.playback

import com.hgtv.star.core.RemoteVideo
import com.hgtv.star.core.StreamInfo
import okhttp3.OkHttpClient
import java.io.IOException
import org.junit.Assert.assertThrows
import org.junit.Test

class RemoteVideoCloseTest {
    @Test
    fun `closed stream cannot be prepared again`() {
        val video = RemoteVideo(
            OkHttpClient(),
            StreamInfo(
                url = "https://cdn.invalid/ep-1.mp4",
                key = null,
                quality = "1080P",
                requestedQuality = 1080,
                actualQuality = 1080,
                contentLength = 1_024L,
                plainText = true,
            ),
        )
        video.prepare()
        video.close()

        assertThrows(IOException::class.java) {
            video.prepare()
        }
    }
}
