package com.hongguotv.core

import java.io.IOException
import okhttp3.*
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ProducersTest {
    private fun creators(id: String = "123", name: String = "制作方甲", uid: String = "456", group: String = "出品方") =
        """{"code":0,"data":{"$id":{"base_info":{"main_creator_user_groups":[{"group_type":"$group","ugc_user_infos":[{"base_info":{"user_id":"$uid","user_name":"$name"}}]}]}}}}"""

    private fun legacy(id: String = "123", media: String = "456", name: String = "制作方甲") =
        """{"code":0,"data":[{"book_id":"$id","media_id":"$media","author":"$name"}]}"""

    @Test fun readsCreatorFromTheContentDistributionPack() {
        assertEquals(Producer("456", "制作方甲"), Producers.parseCreators(JSONObject(creators())).getValue("123"))
        // 制作方优先于出品方，演员之类的其他分组靠后。
        val groups =
            """{"code":0,"data":{"1":{"base_info":{"main_creator_user_groups":[
                {"group_type":"演员","ugc_user_infos":[{"base_info":{"user_id":"9","user_name":"演员甲"}}]},
                {"group_type":"出品方","ugc_user_infos":[{"base_info":{"user_id":"8","user_name":"出品方乙"}}]},
                {"group_type":"制作方","ugc_user_infos":[{"base_info":{"user_id":"7","user_name":"制作方丙"}}]}]}}}}"""
        assertEquals(Producer("7", "制作方丙"), Producers.parseCreators(JSONObject(groups)).getValue("1"))
        // 没有主体资料的条目直接跳过，不算失败。
        assertTrue(
            Producers.parseCreators(
                JSONObject("""{"code":0,"data":{"1":{"base_info":{"main_creator_user_groups":[]}}}}"""),
            ).isEmpty(),
        )
        assertThrows(IOException::class.java) { Producers.parseCreators(JSONObject("""{"code":0,"data":[]}""")) }
        assertThrows(IOException::class.java) { Producers.parseCreators(JSONObject("""{"code":-1,"data":{}}""")) }
    }

    @Test fun legacyCreditIsStillParsedAndBlankAuthorsAreSkipped() {
        assertEquals(Producer("456", "制作方甲"), Producers.parse(JSONObject(legacy())).getValue("123"))
        assertTrue(Producers.parse(JSONObject("""{"code":0,"data":[{"book_id":"123","media_id":"456"}]}""")).isEmpty())
        assertThrows(IOException::class.java) { Producers.parse(JSONObject("""{"code":0,"data":{}}""")) }
        assertThrows(IOException::class.java) { Producers.parse(JSONObject("""{"code":-1,"data":[]}""")) }
    }

    @Test fun sameNameDoesNotMergeDifferentProvidersAndUnknownCreditsAreExcluded() {
        val candidates = listOf(Series("1", "一"), Series("2", "二"), Series("3", "未知"), Series("1", "重复"))
        val credits =
            mapOf(
                "1" to Producer("10", "同名"),
                "2" to Producer("20", "同名"),
            )
        assertEquals(listOf("1"), Producers.verified(Producer("10", "同名"), candidates, credits).map { it.id })
        assertFalse(Producers.matches(Producer("10", "同名"), Producer("", "同名")))
        assertTrue(Producers.matches(Producer("", "制作方甲"), Producer("10", "制作方甲")))
    }

    private fun repository(answer: (Request) -> String) = ContentRepository(OkHttpClient.Builder().addInterceptor { chain ->
        Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(answer(chain.request()).toResponseBody()).build()
    }.build())

    @Test fun searchCandidatesAreVerifiedAndEmptyFilteredPageKeepsPagination() {
        val repo = repository { request ->
            if (request.url.encodedPath == "/api/search/result") {
                assertEquals("制作方甲", request.url.queryParameter("query"))
                """{"pageNum":1,"hasMore":true,"searchList":[{"video_data":{"series_id":"123","series_name":"同名制作方的其他剧","genre":"205"}}]}"""
            } else {
                assertEquals("/reading/distribution/book_pack_fields/inner_feed_detail/v1/", request.url.encodedPath)
                creators(uid = "999")
            }
        }
        val page = repo.producerWorks(Producer("456", "制作方甲"))
        assertTrue(page.items.isEmpty())
        assertTrue(page.hasMore)
    }

    @Test fun rejectedSearchIsNotReportedAsAnEmptyCompleteFilmography() {
        val repo = repository { """{"code":"search_rejected","message":"Search is temporarily unavailable."}""" }
        assertThrows(IOException::class.java) { repo.producerWorks(Producer("456", "制作方甲")) }
    }

    @Test fun creatorPackIsPreferredOverLegacyBookApi() {
        val paths = mutableListOf<String>()
        val repo = repository { request ->
            paths += request.url.encodedPath
            if (request.url.encodedPath == "/reading/distribution/book_pack_fields/inner_feed_detail/v1/")
                creators() else legacy()
        }
        assertEquals(Producer("456", "制作方甲"), repo.producer("123"))
        assertEquals(listOf("/reading/distribution/book_pack_fields/inner_feed_detail/v1/"), paths)
    }

    @Test fun legacyBookApiIsUsedOnlyWhenTheCreatorPackFails() {
        val paths = mutableListOf<String>()
        val repo = repository { request ->
            paths += request.url.encodedPath
            if (request.url.encodedPath == "/reading/distribution/book_pack_fields/inner_feed_detail/v1/")
                """{"code":-1,"data":{}}""" else legacy()
        }
        assertEquals(Producer("456", "制作方甲"), repo.producer("123"))
        assertEquals(
            listOf(
                "/reading/distribution/book_pack_fields/inner_feed_detail/v1/",
                "/reading/bookapi/multi-detail/v1/",
            ),
            paths,
        )
    }

    @Test fun creditCacheAvoidsRepeatedRequestsAndDoesNotCacheFailures() {
        var requests = 0
        val repo = repository { requests++; if (requests <= 2) """{"code":-1}""" else creators() }
        assertThrows(IOException::class.java) { repo.producer("123") }
        assertEquals(Producer("456", "制作方甲"), repo.producer("123"))
        assertEquals(Producer("456", "制作方甲"), repo.producer("123"))
        // 首次失败两条链路各一次，成功一次，第三次命中缓存。
        assertEquals(3, requests)
    }
}
