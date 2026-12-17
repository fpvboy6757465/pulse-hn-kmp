package com.fpvboy.pulse

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PulseTest {
    private val storyJson = """
        {
          "id": 123,
          "type": "story",
          "title": "  Show HN: Kotlin Multiplatform  ",
          "url": "https://www.Example.com/path?q=1",
          "by": "alice",
          "score": 321,
          "time": 1700000000,
          "descendants": 45
        }
    """.trimIndent()

    @Test
    fun normalizesValidStory() {
        val story = HnJson.parseStory(storyJson)
        assertNotNull(story)
        assertEquals(123, story.id)
        assertEquals("Show HN: Kotlin Multiplatform", story.title)
        assertEquals("https://www.Example.com/path?q=1", story.url)
        assertEquals("example.com", story.domain)
        assertEquals("alice", story.by)
        assertEquals(321, story.score)
        assertEquals(45, story.comments)
        assertEquals("https://news.ycombinator.com/item?id=123", story.hnUrl)
    }

    @Test
    fun rejectsDeletedDeadAndNonStories() {
        assertNull(HnJson.parseStory("""{"id":1,"type":"comment","title":"x","time":1}"""))
        assertNull(HnJson.parseStory("""{"id":1,"type":"story","title":"x","time":1,"deleted":true}"""))
        assertNull(HnJson.parseStory("""{"id":1,"type":"story","title":"x","time":1,"dead":true}"""))
        assertNull(HnJson.parseStory("""{"id":1,"type":"story","title":"   ","time":1}"""))
        assertNull(HnJson.parseStory("""{"id":1,"type":"story","title":"x"}"""))
        assertNull(HnJson.parseStory("null"))

        val ask = HnJson.parseStory("""{"id":2,"type":"story","title":"Ask HN","time":10,"by":"bob"}""")
        assertNotNull(ask)
        assertNull(ask.url)
        assertNull(ask.domain)
        assertEquals(0, ask.score)
        assertEquals(0, ask.comments)
        assertEquals("unknown", HnJson.parseStory("""{"id":3,"type":"story","title":"x","time":1}""")?.by)
    }

    @Test
    fun rejectsNonHttpUrlAndMalformedJson() {
        val story = HnJson.parseStory("""{"id":1,"type":"story","title":"x","time":1,"url":"javascript:alert(1)"}""")
        assertNotNull(story)
        assertNull(story.url)
        assertNull(story.domain)
        assertFailsWith<HnApiException> { HnJson.parseStory("{broken") }
        assertFailsWith<HnApiException> { HnJson.parseIds("{\"a\":1}") }
        assertFailsWith<HnApiException> { HnJson.parseIds("[not json") }
    }

    @Test
    fun parsesFeedsAndFiltersInvalidIds() {
        assertEquals(listOf(1, 2, 3), HnJson.parseIds("""[1, "x", -4, 0, 2, 3, null]"""))
        assertEquals("/topstories.json", feedEndpoint(FeedType.TOP).removePrefix(HN_API_BASE))
        assertEquals("/newstories.json", feedEndpoint(FeedType.NEW).removePrefix(HN_API_BASE))
        assertEquals("/beststories.json", feedEndpoint(FeedType.BEST).removePrefix(HN_API_BASE))
        assertEquals("$HN_API_BASE/item/42.json", itemEndpoint(42))
    }

    @Test
    fun formatsDomainTimeAndNumbers() {
        assertEquals("example.com", storyDomain("https://www.example.com/foo?a=1#b"))
        assertNull(storyDomain(null))
        assertNull(storyDomain("not a url"))
        assertEquals("только что", timeAgo(1_000, 1_000_000))
        assertEquals("1 минуту назад", timeAgo(1_000, 1_000_000 + 60_000))
        assertEquals("5 минут назад", timeAgo(1_000, 1_000_000 + 5 * 60_000))
        assertEquals("2 часа назад", timeAgo(1_000, 1_000_000 + 2 * 3_600_000))
        assertEquals("3 дня назад", timeAgo(1_000, 1_000_000 + 3 * 86_400_000))
        assertTrue(timeAgo(1_700_000_000, 1_900_000_000_000).contains("2023"))
        assertEquals("1\u00A0234\u00A0567", formatNumber(1_234_567))
        assertEquals("2 истории", "2 ${pluralize(2, "историю", "истории", "историй")}")
        assertEquals("11 историй", "11 ${pluralize(11, "историю", "истории", "историй")}")
    }
}
