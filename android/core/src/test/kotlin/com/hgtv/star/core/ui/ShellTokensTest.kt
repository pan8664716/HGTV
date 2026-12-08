// SPDX-License-Identifier: GPL-3.0-only
package com.hgtv.star.core.ui

import com.hgtv.star.core.AppConfig
import com.hgtv.star.core.shell.ShellForm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellTokensTest {
    @Test
    fun `three forms expose their own spacing and type scale`() {
        val tv = ShellTokenSets.of(ShellForm.TV)
        val portrait = ShellTokenSets.of(ShellForm.PHONE_PORTRAIT)
        val landscape = ShellTokenSets.of(ShellForm.PHONE_LANDSCAPE)

        assertEquals(AppConfig.Ui.Shell.TV_SPACING_PAGE, tv.spacing.page)
        assertEquals(AppConfig.Ui.Shell.PHONE_PORTRAIT_SPACING_PAGE, portrait.spacing.page)
        assertEquals(AppConfig.Ui.Shell.PHONE_LANDSCAPE_SPACING_PAGE, landscape.spacing.page)
        assertTrue(tv.typography.title > portrait.typography.title)
        assertTrue(tv.typography.display > tv.typography.title)
        assertTrue(tv.typography.title > tv.typography.body)
        assertTrue(tv.typography.body > tv.typography.caption)
        assertTrue(portrait.typography.display > portrait.typography.title)
        assertTrue(portrait.typography.title > portrait.typography.body)
        assertTrue(portrait.typography.body > portrait.typography.caption)
    }

    @Test
    fun `touch targets meet the design floor`() {
        assertTrue(AppConfig.Ui.Shell.TV_MIN_TOUCH_TARGET >= 48)
        assertTrue(AppConfig.Ui.Shell.TV_MIN_FOCUS_TARGET >= 48)
        assertTrue(AppConfig.Ui.Shell.PHONE_MIN_TOUCH_TARGET >= 44)
        assertTrue(AppConfig.Ui.Shell.PHONE_MIN_FOCUS_TARGET >= 44)
        ShellForm.entries.forEach { form ->
            val tokens = ShellTokenSets.of(form)
            assertTrue(tokens.metrics.minTouchTarget >= 44)
            assertTrue(tokens.metrics.minFocusTarget >= 44)
        }
    }

    @Test
    fun `global phone and tv dimension scales stay positive and ordered`() {
        assertTrue(AppConfig.Ui.Phone.TEXT_SCALE > 0f)
        assertTrue(AppConfig.Ui.Phone.TYPE_COMPRESS in 0.1f..1.5f)
        assertTrue(AppConfig.Ui.Phone.TEXT_DISPLAY_DP > AppConfig.Ui.Phone.TEXT_TITLE_DP)
        assertTrue(AppConfig.Ui.Phone.TEXT_TITLE_DP > AppConfig.Ui.Phone.TEXT_SUBTITLE_DP)
        assertTrue(AppConfig.Ui.Phone.TEXT_SUBTITLE_DP > AppConfig.Ui.Phone.TEXT_BODY_DP)
        assertTrue(AppConfig.Ui.Phone.TEXT_BODY_DP > AppConfig.Ui.Phone.TEXT_CAPTION_DP)
        assertTrue(AppConfig.Ui.Phone.TEXT_CAPTION_DP > AppConfig.Ui.Phone.TEXT_MICRO_DP)
        assertTrue(AppConfig.Ui.Phone.TEXT_MICRO_DP > AppConfig.Ui.Phone.TEXT_TINY_DP)

        assertTrue(AppConfig.Ui.Tv.TEXT_TITLE > AppConfig.Ui.Tv.TEXT_HEADING)
        assertTrue(AppConfig.Ui.Tv.TEXT_HEADING > AppConfig.Ui.Tv.TEXT_SUBHEAD)
        assertTrue(AppConfig.Ui.Tv.TEXT_SUBHEAD > AppConfig.Ui.Tv.TEXT_BODY)
        assertTrue(AppConfig.Ui.Tv.TEXT_BODY > AppConfig.Ui.Tv.TEXT_CAPTION)
        assertTrue(AppConfig.Ui.Tv.TEXT_CAPTION > AppConfig.Ui.Tv.TEXT_BADGE)

        assertTrue(AppConfig.Ui.Shell.LOADING_DOTS_WIDTH_DP > 0)
        assertTrue(AppConfig.Ui.Shell.LOADING_DOTS_HEIGHT_DP > 0)
        assertTrue(AppConfig.Ui.Shell.LOADING_DOTS_LABEL_SP > 0f)
        assertTrue(AppConfig.Ui.Phone.Detail.COVER_LOAD_HEIGHT_DP >= AppConfig.Ui.Phone.Detail.HEAD_HEIGHT_DP)
        assertTrue(AppConfig.Ui.Tv.DETAIL_POSTER_HEIGHT > AppConfig.Ui.Tv.DETAIL_POSTER_MIN)
    }
}
