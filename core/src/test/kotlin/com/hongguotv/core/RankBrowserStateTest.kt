package com.hongguotv.core

import org.junit.Assert.*
import org.junit.Test

class RankBrowserStateTest {
    private var now = 1_000_000L
    private fun state(ttl: Long = 10 * 60_000) = RankBrowserState(clock = { now }, ttlMillis = ttl)
    private fun snapshot(board: RankBoard = RankBoard.ALL_RECOMMEND) =
        RankSnapshot(board, listOf(Series("1", "作品")), ComicRanking(emptyMap(), 1, ""))

    @Test
    fun noCacheIsNeverFresh() {
        assertFalse(state().isFresh(RankBoard.ALL_RECOMMEND))
    }

    @Test
    fun successfulRefreshMakesBoardFreshUntilTtlExpires() {
        val state = state()
        state.beginRefresh(RankBoard.HUMAN_RECOMMEND)
        state.endRefresh(RankBoard.HUMAN_RECOMMEND, snapshot(RankBoard.HUMAN_RECOMMEND))
        assertTrue(state.isFresh(RankBoard.HUMAN_RECOMMEND))
        now += 10 * 60_000 + 1
        assertFalse(state.isFresh(RankBoard.HUMAN_RECOMMEND))
        // 过期不等于丢失：旧快照仍在，供静默续期期间展示。
        assertNotNull(state.snapshots[RankBoard.HUMAN_RECOMMEND])
    }

    @Test
    fun sameBoardRefreshIsDeduplicatedWhileBoardsRunInParallel() {
        val state = state()
        assertTrue(state.beginRefresh(RankBoard.ALL_RECOMMEND))
        assertFalse(state.beginRefresh(RankBoard.ALL_RECOMMEND)) // 同榜在途：去重
        assertTrue(state.beginRefresh(RankBoard.COMIC_RECOMMEND)) // 跨榜：并行不受影响
        state.endRefresh(RankBoard.ALL_RECOMMEND, snapshot())
        assertTrue(state.beginRefresh(RankBoard.ALL_RECOMMEND)) // 结束后可再次拉取
    }

    @Test
    fun failedRefreshKeepsOldSnapshotAndClearsInFlightOnly() {
        val state = state()
        state.endRefresh(RankBoard.ALL_RECOMMEND, snapshot())
        now += 10 * 60_000 + 1 // 旧数据过期
        state.beginRefresh(RankBoard.ALL_RECOMMEND)
        state.endRefresh(RankBoard.ALL_RECOMMEND, null)
        assertNotNull(state.snapshots[RankBoard.ALL_RECOMMEND]) // 旧榜单保留展示
        assertFalse(state.isRefreshing(RankBoard.ALL_RECOMMEND))
        assertFalse(state.isFresh(RankBoard.ALL_RECOMMEND)) // 仍过期，等待下次续期
    }
    @Test
    fun selectChannelKeepsSameSubBoardWhenAvailableOtherwiseFirst() {
        val state = RankBrowserState()
        assertEquals(RankBoard.ALL_RECOMMEND, state.board)
        // 「热播榜」在全部与漫剧频道都存在：跨频道沿用同名子榜。
        state.select(RankBoard.ALL_HOT)
        state.selectChannel(RankChannel.COMIC)
        assertEquals(RankBoard.COMIC_HOT, state.board)
        assertEquals("", state.topic)
        // 各频道都有「热播榜」：真人剧沿用同名子榜，AI 剧同样命中。
        state.selectChannel(RankChannel.HUMAN)
        assertEquals(RankBoard.HUMAN_HOT, state.board)
        state.selectChannel(RankChannel.AI)
        assertEquals(RankBoard.AI_HOT, state.board)
        // 回到全部：沿用「热播榜」。
        state.selectChannel(RankChannel.ALL)
        assertEquals(RankBoard.ALL_HOT, state.board)
    }
    
    @Test
    fun personalizedFlagMarksRecommendBoardsOnly() {
        assertTrue(RankBoard.ALL_RECOMMEND.personalized)
        assertTrue(RankBoard.COMIC_RECOMMEND.personalized)
        assertFalse(RankBoard.ALL_HOT.personalized)
        assertFalse(RankBoard.HUMAN_FOLLOWED.personalized)
    }
}
