// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.nativeapp

import org.junit.Assert.*
import org.junit.Test

class ViewingPreferencesTest {
    @Test fun crossSeasonAutoplayIsOptInAndPersistsDecodedChoice() {
        assertFalse(ViewingPreferences.decode(emptyMap<String, Any>()).seasonAutoplay)
        assertTrue(ViewingPreferences.decode(mapOf("seasonAutoplay" to true)).seasonAutoplay)
        assertFalse(ViewingPreferences.decode(mapOf("seasonAutoplay" to "true")).seasonAutoplay)
    }
    // 出厂默认：启动页落在「随心看」，播放时钟常显。
    @Test fun freshInstallStartsOnFeedWithAlwaysVisibleClock() {
        val p = ViewingPreferences.decode(emptyMap<String, Any>())
        assertEquals(8, p.initialTab())
        assertTrue(p.homeAutoplay)
        assertEquals(2, p.clockMode)
    }
    @Test fun everyNavigationTabCanBeSelectedDirectly() {
        for (tab in 0..8) {
            assertEquals(tab, ViewingPreferences.decode(mapOf("startupTab" to tab)).initialTab())
        }
    }
    @Test fun previousPreviewHistoryChoiceIsPreservedAndRememberChoiceFallsBackToFeed() {
        assertEquals(4, ViewingPreferences.decode(mapOf("startupPage" to 1)).initialTab())
        assertEquals(8, ViewingPreferences.decode(mapOf("startupPage" to 2, "lastTab" to 3)).initialTab())
        assertEquals(1, ViewingPreferences.decode(mapOf("startupTab" to 1, "startupPage" to 1)).initialTab())
    }
    @Test fun invalidStorageFallsBackWithoutBreakingStartup() {
        val p = ViewingPreferences.decode(mapOf("startupTab" to 9, "clockMode" to -1, "homeAutoplay" to "false"))
        assertEquals(8, p.initialTab())
        assertEquals(2, p.clockMode)
        assertTrue(p.homeAutoplay)
    }
}
