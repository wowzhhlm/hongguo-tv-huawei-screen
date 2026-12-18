// SPDX-License-Identifier: GPL-3.0-only
package com.hongguotv.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class NoticesTest {
    private val raw = """{"schema":1,"notices":[
        {"id":"n-old","title":"旧公告","body":"b","minVersionCode":1,"maxVersionCode":10,"updatedAt":10},
        {"id":"n-cur","title":"当前公告","body":"正文\n第二行","minVersionCode":60,"updatedAt":20},
        {"id":"n-force","title":"强制公告","body":"请升级","minVersionCode":1,"force":true,"updatedAt":5,"expiresAt":9999999999999},
        {"id":"n-expired","title":"过期","body":"x","minVersionCode":1,"expiresAt":5}
    ]}"""

    @Test fun parsesAndFiltersByVersionAndExpiry() {
        val list = AppNotices.parse(raw)
        assertEquals(4, list.size)
        val active = AppNotices.active(list, versionCode = 66, now = 1000)
        assertEquals(listOf("n-force", "n-cur"), active.map { it.id })
        assertTrue(active.first().force)
        assertTrue("正文换行应保留", active.last().body.contains("\n"))
    }

    @Test fun pickSkipsSeenIdsAndPrefersForceNotice() {
        val list = AppNotices.parse(raw)
        assertEquals("n-force", AppNotices.pick(list, 66, 1000, emptySet())?.id)
        assertEquals("n-cur", AppNotices.pick(list, 66, 1000, setOf("n-force"))?.id)
        assertNull(AppNotices.pick(list, 66, 1000, setOf("n-force", "n-cur")))
        assertTrue(AppNotices.active(list, 66, 1000).none { it.id == "n-expired" })
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsUnknownSchema() {
        AppNotices.parse("""{"schema":2,"notices":[]}""")
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsBlankTitle() {
        AppNotices.parse("""{"schema":1,"notices":[{"id":"a","title":"","body":"x"}]}""")
    }
}
