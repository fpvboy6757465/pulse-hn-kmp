package com.fpvboy.pulse

import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

private class MemoryStore : KeyValueStore {
    val data = mutableMapOf<String, String>()
    override fun get(key: String): String? = data[key]
    override fun put(key: String, value: String?) {
        if (value == null) data.remove(key) else data[key] = value
    }
}

private class FakeFetcher(
    var handler: (String) -> String = { error("no handler for $it") },
) : HttpFetcher {
    val calls = mutableListOf<String>()
    override suspend fun get(url: String): String {
        calls += url
        return handler(url)
    }
}

private fun storyJson(id: Int, title: String = "Story $id", type: String = "story"): String =
    """{"id":$id,"type":"$type","title":"$title","url":"https://example.com/$id","by":"user$id","score":$id,"time":1700000000,"descendants":${id * 2}}"""

class PulseRepositoryTest {
    private val feedIdsUrl = feedEndpoint(FeedType.TOP)
    private val itemUrl = itemEndpoint(1)

    @Test
    fun feedUsesFreshCacheAndFallsBackToStaleOnFailure() = runBlocking {
        val store = MemoryStore()
        val fetcher = FakeFetcher { url ->
            when (url) {
                feedIdsUrl -> "[1,2,3]"
                else -> error("unexpected $url")
            }
        }
        var now = 1_000_000L
        val repository = PulseRepository(fetcher, store, clock = { now })

        val first = repository.loadFeed(FeedType.TOP)
        assertEquals(listOf(1, 2, 3), first.ids)
        assertEquals("network", first.source)
        assertFalse(first.stale)
        assertEquals(1, fetcher.calls.size)

        val cached = repository.loadFeed(FeedType.TOP)
        assertEquals("cache", cached.source)
        assertFalse(cached.stale)
        assertEquals(1, fetcher.calls.size)

        now += FEED_TTL_MS + 1
        fetcher.handler = { throw HnApiException("offline") }
        val stale = repository.loadFeed(FeedType.TOP)
        assertEquals(listOf(1, 2, 3), stale.ids)
        assertEquals("stale-cache", stale.source)
        assertTrue(stale.stale)
        assertEquals(2, fetcher.calls.size)

        now += 1_000_000
        val forced = repository.loadFeed(FeedType.TOP, force = true)
        assertEquals("stale-cache", forced.source)
        assertTrue(forced.stale)
    }

    @Test
    fun feedFailureWithoutCacheThrowsApiError() = runBlocking {
        val repository = PulseRepository(
            FakeFetcher { throw RuntimeException("boom") },
            MemoryStore(),
            clock = { 5L },
        )
        val error = assertFailsWith<HnApiException> { repository.loadFeed(FeedType.NEW) }
        assertTrue(error.message!!.contains("связаться"))
    }

    @Test
    fun resolvesStoriesWithCacheAndFallback() = runBlocking {
        val store = MemoryStore()
        val fetcher = FakeFetcher { url ->
            when (url) {
                itemEndpoint(1) -> storyJson(1)
                itemEndpoint(2) -> storyJson(2)
                itemEndpoint(3) -> """{"id":3,"type":"comment","deleted":true}"""
                else -> error("unexpected $url")
            }
        }
        var now = 10_000L
        val repository = PulseRepository(fetcher, store, clock = { now })

        val first = repository.resolveItems(listOf(1, 2, 3))
        assertEquals(listOf(1, 2), first.items.map { it.id })
        assertEquals(listOf(3), first.skippedIds)
        assertTrue(first.failedIds.isEmpty())
        assertEquals(2, first.fetched)
        assertEquals(3, fetcher.calls.size)

        val second = repository.resolveItems(listOf(1, 2))
        assertEquals(listOf(1, 2), second.items.map { it.id })
        assertEquals(0, second.fetched)
        assertEquals(3, fetcher.calls.size)

        now += ITEM_TTL_MS + 1
        fetcher.handler = { url ->
            if (url == itemEndpoint(1)) storyJson(1, "Updated") else throw HnApiException("offline")
        }
        val stale = repository.resolveItems(listOf(1, 2))
        assertEquals("Updated", stale.items.first { it.id == 1 }.title)
        assertEquals("Story 2", stale.items.first { it.id == 2 }.title)
        assertTrue(stale.usedStale)
        assertTrue(stale.failedIds.isEmpty())
    }

    @Test
    fun reportsFailedStoriesWithoutCache() = runBlocking {
        val fetcher = FakeFetcher { throw HnApiException("offline") }
        val repository = PulseRepository(fetcher, MemoryStore(), clock = { 10L })
        val result = repository.resolveItems(listOf(7, 8))
        assertTrue(result.items.isEmpty())
        assertEquals(listOf(7, 8), result.failedIds)
        assertFalse(result.usedStale)
    }

    @Test
    fun bookmarksToggleAndPersist() {
        val store = MemoryStore()
        val repository = PulseRepository(FakeFetcher(), store, clock = { 1L })
        val story = Story(1, "One", "https://one.test", "one.test", "alice", 10, 200, 3, "https://news.ycombinator.com/item?id=1")
        val second = story.copy(id = 2, title = "Two")

        assertTrue(repository.loadBookmarks().isEmpty())
        var bookmarks = repository.toggleBookmark(emptyList(), story)
        assertEquals(listOf(1), bookmarks.map { it.id })
        repository.saveBookmarks(bookmarks)
        assertEquals(listOf(story), repository.loadBookmarks())

        bookmarks = repository.toggleBookmark(bookmarks, second)
        assertEquals(listOf(2, 1), bookmarks.map { it.id })
        repository.saveBookmarks(bookmarks)

        bookmarks = repository.toggleBookmark(bookmarks, story)
        assertEquals(listOf(2), bookmarks.map { it.id })
        repository.saveBookmarks(bookmarks)
        assertEquals(listOf(2), repository.loadBookmarks().map { it.id })

        store.put(BOOKMARKS_KEY, "{broken")
        assertTrue(repository.loadBookmarks().isEmpty())

        store.put(BOOKMARKS_KEY, """[{"id":5,"title":"A","by":"u","score":1,"time":2,"comments":0,"hnUrl":"h"},{"id":5,"title":"B","by":"u","score":1,"time":2,"comments":0,"hnUrl":"h"}]""")
        val deduped = repository.loadBookmarks()
        assertEquals(1, deduped.size)
        assertEquals("A", deduped.single().title)
    }

    @Test
    fun cachedStoryIsReadBack() = runBlocking {
        val store = MemoryStore()
        val fetcher = FakeFetcher { storyJson(9) }
        val repository = PulseRepository(fetcher, store, clock = { 100L })
        repository.resolveItems(listOf(9))
        val cached = repository.readCachedStory(9)
        assertNotNull(cached)
        assertEquals("Story 9", cached.story.title)
        assertNull(repository.readCachedStory(10))
    }
}
