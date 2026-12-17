package com.fpvboy.pulse

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.longOrNull

@Serializable
enum class FeedType { TOP, NEW, BEST }

data class FeedDefinition(val id: FeedType, val label: String, val hint: String)

val FEEDS = listOf(
    FeedDefinition(FeedType.TOP, "Топ", "самые обсуждаемые"),
    FeedDefinition(FeedType.NEW, "Новые", "только что с сервера"),
    FeedDefinition(FeedType.BEST, "Лучшие", "высокий рейтинг"),
)

@Serializable
data class Story(
    val id: Int,
    val title: String,
    val url: String? = null,
    val domain: String? = null,
    val by: String,
    val score: Int,
    val time: Long,
    val comments: Int,
    val hnUrl: String,
)

class HnApiException(message: String) : Exception(message)

const val HN_API_BASE = "https://hacker-news.firebaseio.com/v0"
const val HN_WEB_BASE = "https://news.ycombinator.com"

fun feedEndpoint(type: FeedType): String = "$HN_API_BASE/${type.name.lowercase()}stories.json"

fun itemEndpoint(id: Int): String = "$HN_API_BASE/item/$id.json"

private val HTTP_URL = Regex("^https?://", RegexOption.IGNORE_CASE)

fun storyDomain(url: String?): String? {
    if (url == null) return null
    val scheme = Regex("^[a-zA-Z][a-zA-Z0-9+.-]*://")
    if (!scheme.containsMatchIn(url)) return null
    val withoutScheme = url.replaceFirst(scheme, "")
    val authority = withoutScheme.substringBefore('/').substringBefore('?').substringBefore('#')
    val host = authority.substringBefore(':').replaceFirst(Regex("^www\\."), "").lowercase()
    if (host.isEmpty() || host.any { it.isWhitespace() }) return null
    return host
}

private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
private fun JsonObject.longValue(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
private fun JsonObject.intValue(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
private fun JsonObject.boolValue(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

object HnJson {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun parseIds(raw: String): List<Int> {
        val element = try {
            json.parseToJsonElement(raw)
        } catch (error: Exception) {
            throw HnApiException("Hacker News вернул некорректный JSON")
        }
        val array = element as? JsonArray
            ?: throw HnApiException("Hacker News вернул не список историй")
        return array.mapNotNull { item ->
            (item as? JsonPrimitive)?.intOrNull?.takeIf { it > 0 }
        }
    }

    fun parseStory(raw: String): Story? {
        val element = try {
            json.parseToJsonElement(raw)
        } catch (error: Exception) {
            throw HnApiException("Hacker News вернул некорректный JSON")
        }
        val obj = element as? JsonObject ?: return null
        return normalizeStory(obj)
    }
}

/** Приводит объект item/{id}.json к Story. Удалённые, мёртвые и не-истории возвращают null. */
fun normalizeStory(raw: JsonObject): Story? {
    if (raw.str("type") != "story") return null
    if (raw.boolValue("deleted") == true || raw.boolValue("dead") == true) return null
    val id = raw.intValue("id")?.takeIf { it > 0 } ?: return null
    val title = raw.str("title")?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    val time = raw.longValue("time") ?: return null
    val rawUrl = raw.str("url")
    val url = rawUrl?.takeIf { HTTP_URL.containsMatchIn(it) }
    return Story(
        id = id,
        title = title,
        url = url,
        domain = storyDomain(url),
        by = raw.str("by")?.takeIf { it.isNotEmpty() } ?: "unknown",
        score = raw.intValue("score") ?: 0,
        time = time,
        comments = raw.intValue("descendants") ?: 0,
        hnUrl = "$HN_WEB_BASE/item?id=$id",
    )
}

// ---------- форматирование ----------

fun pluralize(count: Long, one: String, few: String, many: String): String {
    val mod10 = count % 10
    val mod100 = count % 100
    if (mod10 == 1L && mod100 != 11L) return one
    if (mod10 in 2..4 && (mod100 < 12 || mod100 > 14)) return few
    return many
}

fun formatNumber(value: Int): String {
    val negative = value < 0
    val digits = kotlin.math.abs(value.toLong()).toString()
    val builder = StringBuilder()
    if (negative) builder.append('−')
    for ((index, ch) in digits.withIndex()) {
        if (index > 0 && (digits.length - index) % 3 == 0) builder.append('\u00A0')
        builder.append(ch)
    }
    return builder.toString()
}

private val MONTHS_SHORT = listOf("янв", "фев", "мар", "апр", "май", "июн", "июл", "авг", "сен", "окт", "ноя", "дек")

private fun civilFromDays(days: Long): Triple<Int, Int, Int> {
    val z = days + 719468
    val era = (if (z >= 0) z else z - 146096) / 146097
    val doe = z - era * 146097
    val yoe = (doe - doe / 1460 + doe / 36524 - doe / 146096) / 365
    var year = yoe + era * 400
    val doy = doe - (365 * yoe + yoe / 4 - yoe / 100)
    val mp = (5 * doy + 2) / 153
    val day = doy - (153 * mp + 2) / 5 + 1
    val month = mp + (if (mp < 10) 3 else -9)
    year += if (month <= 2) 1 else 0
    return Triple(year.toInt(), month.toInt(), day.toInt())
}

private fun formatCalendarDate(unixSeconds: Long): String {
    val days = if (unixSeconds >= 0) unixSeconds / 86_400 else (unixSeconds - 86_399) / 86_400
    val (year, month, day) = civilFromDays(days)
    val name = MONTHS_SHORT.getOrElse(month - 1) { "" }
    return "$day $name $year"
}

/** Относительное время для unix-секунд HN API. */
fun timeAgo(unixSeconds: Long, currentMs: Long): String {
    val diff = maxOf(0L, currentMs / 1000L - unixSeconds)
    if (diff < 60) return "только что"
    val minutes = diff / 60
    if (minutes < 60) return "$minutes ${pluralize(minutes, "минуту", "минуты", "минут")} назад"
    val hours = minutes / 60
    if (hours < 24) return "$hours ${pluralize(hours, "час", "часа", "часов")} назад"
    val days = hours / 24
    if (days < 30) return "$days ${pluralize(days, "день", "дня", "дней")} назад"
    return formatCalendarDate(unixSeconds)
}

// ---------- кэш, закладки и загрузка ----------

@Serializable
data class CachedFeed(val updatedAt: Long, val ids: List<Int>)

@Serializable
data class CachedStory(val updatedAt: Long, val story: Story)

const val STORE_PREFIX = "pulse.cache.v1:"
const val BOOKMARKS_KEY = "pulse.bookmarks.v1"
const val PAGE_SIZE = 8
const val FEED_TTL_MS = 5 * 60_000L
const val ITEM_TTL_MS = 30 * 60_000L
const val CONCURRENCY = 4

data class FeedLoadResult(
    val ids: List<Int>,
    val updatedAt: Long,
    val source: String,
    val stale: Boolean,
)

data class ResolvedItems(
    val items: List<Story>,
    val failedIds: List<Int>,
    val skippedIds: List<Int>,
    val fetched: Int,
    val usedStale: Boolean,
)

class PulseRepository(
    private val fetcher: HttpFetcher,
    private val store: KeyValueStore,
    private val clock: () -> Long = { nowMs() },
) {
    private val json = Json { ignoreUnknownKeys = true; encodeDefaults = true }

    fun now(): Long = clock()

    private fun feedCacheKey(type: FeedType): String = "${STORE_PREFIX}feed:${type.name.lowercase()}"

    private fun storyCacheKey(id: Int): String = "${STORE_PREFIX}story:$id"

    private fun isFresh(updatedAt: Long, now: Long, ttlMs: Long): Boolean {
        val age = now - updatedAt
        return age >= 0 && age < ttlMs
    }

    fun loadBookmarks(): List<Story> {
        val raw = store.get(BOOKMARKS_KEY) ?: return emptyList()
        val parsed = try {
            json.decodeFromString<List<Story>>(raw)
        } catch (error: Exception) {
            return emptyList()
        }
        val seen = mutableSetOf<Int>()
        return parsed.filter { seen.add(it.id) }
    }

    fun saveBookmarks(bookmarks: List<Story>) {
        runCatching { store.put(BOOKMARKS_KEY, json.encodeToString(bookmarks)) }
    }

    fun toggleBookmark(bookmarks: List<Story>, story: Story): List<Story> =
        if (bookmarks.any { it.id == story.id }) bookmarks.filter { it.id != story.id }
        else listOf(story) + bookmarks

    fun readCachedFeed(type: FeedType): CachedFeed? {
        val raw = store.get(feedCacheKey(type)) ?: return null
        return runCatching { json.decodeFromString<CachedFeed>(raw) }.getOrNull()
    }

    private fun writeCachedFeed(type: FeedType, ids: List<Int>, updatedAt: Long) {
        runCatching { store.put(feedCacheKey(type), json.encodeToString(CachedFeed(updatedAt, ids))) }
    }

    fun readCachedStory(id: Int): CachedStory? {
        val raw = store.get(storyCacheKey(id)) ?: return null
        val cached = runCatching { json.decodeFromString<CachedStory>(raw) }.getOrNull() ?: return null
        return cached.takeIf { it.story.id == id }
    }

    private fun writeCachedStory(id: Int, story: Story, updatedAt: Long) {
        runCatching { store.put(storyCacheKey(id), json.encodeToString(CachedStory(updatedAt, story))) }
    }

    private fun removeCachedStory(id: Int) {
        runCatching { store.put(storyCacheKey(id), null) }
    }

    suspend fun loadFeed(type: FeedType, force: Boolean = false): FeedLoadResult {
        val now = now()
        val cached = readCachedFeed(type)
        if (cached != null && !force && isFresh(cached.updatedAt, now, FEED_TTL_MS)) {
            return FeedLoadResult(cached.ids, cached.updatedAt, "cache", stale = false)
        }
        return try {
            val ids = HnJson.parseIds(fetcher.get(feedEndpoint(type)))
            writeCachedFeed(type, ids, now)
            FeedLoadResult(ids, now, "network", stale = false)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (cached != null) {
                return FeedLoadResult(cached.ids, cached.updatedAt, "stale-cache", stale = true)
            }
            throw if (error is HnApiException) error else HnApiException("Не удалось связаться с Hacker News")
        }
    }

    private suspend fun fetchStory(id: Int): Story? =
        HnJson.parseStory(fetcher.get(itemEndpoint(id)))

    suspend fun resolveItems(ids: List<Int>, force: Boolean = false): ResolvedItems {
        val now = now()
        val uniqueIds = ids.distinct()
        val cachedById = LinkedHashMap<Int, CachedStory>()
        val toRefresh = mutableListOf<Int>()
        for (id in uniqueIds) {
            val cached = readCachedStory(id)
            if (cached != null) {
                cachedById[id] = cached
                if (force || !isFresh(cached.updatedAt, now, ITEM_TTL_MS)) toRefresh += id
            } else {
                toRefresh += id
            }
        }

        val outcomes = mapLimit(toRefresh, CONCURRENCY) { id ->
            try {
                FetchOutcome.Done(fetchStory(id))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                FetchOutcome.Failed
            }
        }

        val fetched = LinkedHashMap<Int, Story>()
        val skipped = mutableSetOf<Int>()
        var usedStale = false
        outcomes.forEachIndexed { index, outcome ->
            val id = toRefresh[index]
            when (outcome) {
                is FetchOutcome.Done -> {
                    val story = outcome.story
                    if (story == null) {
                        skipped += id
                        removeCachedStory(id)
                    } else {
                        fetched[id] = story
                        writeCachedStory(id, story, now)
                    }
                }
                FetchOutcome.Failed -> {
                    if (cachedById.containsKey(id)) usedStale = true
                }
            }
        }

        val items = mutableListOf<Story>()
        val failedIds = mutableListOf<Int>()
        val skippedIds = mutableListOf<Int>()
        for (id in uniqueIds) {
            val fresh = fetched[id]
            if (fresh != null) {
                items += fresh
                continue
            }
            if (id in skipped) {
                skippedIds += id
                continue
            }
            val cached = cachedById[id]
            if (cached != null) {
                items += cached.story
                continue
            }
            failedIds += id
        }
        return ResolvedItems(items, failedIds, skippedIds, fetched.size, usedStale)
    }

    private sealed interface FetchOutcome {
        data class Done(val story: Story?) : FetchOutcome
        data object Failed : FetchOutcome
    }

    private suspend fun <T, R> mapLimit(
        items: List<T>,
        limit: Int,
        worker: suspend (T) -> R,
    ): List<R> = coroutineScope {
        val results = ArrayList<R>(items.size)
        for (chunk in items.chunked(limit.coerceAtLeast(1))) {
            results += chunk.map { item -> async { worker(item) } }.awaitAll()
        }
        results
    }
}
