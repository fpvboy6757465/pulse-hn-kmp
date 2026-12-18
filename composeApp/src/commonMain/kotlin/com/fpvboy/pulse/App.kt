package com.fpvboy.pulse

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private val Bg = Color(0xFF16181C)
private val Panel = Color(0xFF1E2127)
private val Panel2 = Color(0xFF262A31)
private val Ink = Color(0xFFEDEFF3)
private val Muted = Color(0xFF8E96A3)
private val Line = Color(0x33EDEFF3)
private val Cyan = Color(0xFFFF7A45)
private val Violet = Color(0xFFFFB27A)
private val Mint = Color(0xFF8FD6AB)
private val Gold = Color(0xFFFFC46B)
private val Pink = Color(0xFFFFAB8A)

private val PulseColors = darkColorScheme(
    primary = Color.White,
    onPrimary = Bg,
    secondary = Cyan,
    onSecondary = Bg,
    background = Bg,
    onBackground = Ink,
    surface = Panel,
    onSurface = Ink,
    surfaceVariant = Panel2,
    onSurfaceVariant = Muted,
    outline = Line,
)

private val labelFont = FontFamily.Monospace

private enum class View(val feed: FeedType?, val label: String) {
    TOP(FeedType.TOP, "Топ"),
    NEW(FeedType.NEW, "Новые"),
    BEST(FeedType.BEST, "Лучшие"),
    BOOKMARKS(null, "Закладки"),
}

private enum class LoadStatus { LOADING, REFRESHING, READY, ERROR }

private data class FeedUiState(
    val ids: List<Int> = emptyList(),
    val stories: Map<Int, Story> = emptyMap(),
    val page: Int = 1,
    val status: LoadStatus = LoadStatus.LOADING,
    val loadingMore: Boolean = false,
    val error: String? = null,
    val notice: String? = null,
    val updatedAt: Long? = null,
) {
    val targetIds: List<Int> get() = ids.take(page * PAGE_SIZE)
    val visibleStories: List<Story> get() = targetIds.mapNotNull { stories[it] }
    val hasMore: Boolean get() = ids.size > page * PAGE_SIZE
}

private fun failedStoriesNotice(count: Int): String =
    "Не удалось загрузить $count ${pluralize(count.toLong(), "историю", "истории", "историй")}. Попробуйте обновить."

@Composable
fun App() {
    MaterialTheme(colorScheme = PulseColors) {
        val repository = remember { PulseRepository(platformFetcher(), platformStore()) }
        var view by remember { mutableStateOf(View.TOP) }
        val currentView = rememberUpdatedState(view)
        var bookmarks by remember { mutableStateOf(repository.loadBookmarks()) }
        val bookmarkIds = remember(bookmarks) { bookmarks.map { it.id }.toSet() }
        var state by remember { mutableStateOf(FeedUiState()) }
        var reloadToken by remember { mutableStateOf(0) }
        var forceNext by remember { mutableStateOf(false) }
        var now by remember { mutableStateOf(nowMs()) }
        val scope = rememberCoroutineScope()

        LaunchedEffect(Unit) {
            while (true) {
                delay(60_000)
                now = nowMs()
            }
        }

        LaunchedEffect(view, reloadToken) {
            val feed = view.feed ?: return@LaunchedEffect
            val force = forceNext
            forceNext = false
            state = FeedUiState(
                ids = state.ids,
                stories = state.stories,
                page = state.page,
                status = if (state.ids.isEmpty() && state.stories.isEmpty()) LoadStatus.LOADING else LoadStatus.REFRESHING,
                updatedAt = state.updatedAt,
            )
            try {
                val loaded = repository.loadFeed(feed, force)
                val targetIds = loaded.ids.take(PAGE_SIZE)
                val resolved = repository.resolveItems(targetIds, force)
                val notice = when {
                    resolved.usedStale -> "Нет связи с Hacker News — показаны сохранённые данные."
                    resolved.failedIds.isNotEmpty() -> failedStoriesNotice(resolved.failedIds.size)
                    loaded.stale -> "Не удалось обновить ленту — показаны сохранённые данные."
                    else -> null
                }
                state = FeedUiState(
                    ids = loaded.ids,
                    stories = resolved.items.associateBy { it.id },
                    page = 1,
                    status = LoadStatus.READY,
                    notice = notice,
                    updatedAt = loaded.updatedAt,
                )
                now = nowMs()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                state = FeedUiState(
                    status = LoadStatus.ERROR,
                    error = error.message ?: "Не удалось загрузить ленту Hacker News",
                )
            }
        }

        val refresh = {
            forceNext = true
            reloadToken += 1
            Unit
        }

        val toggleBookmark: (Story) -> Unit = { story ->
            val next = repository.toggleBookmark(bookmarks, story)
            bookmarks = next
            repository.saveBookmarks(next)
        }

        val loadMore = {
            val snapshot = state
            val activeFeed = currentView.value
            if (!snapshot.loadingMore && snapshot.status == LoadStatus.READY && activeFeed.feed != null) {
                val nextPage = snapshot.page + 1
                val nextIds = snapshot.ids.drop(snapshot.page * PAGE_SIZE).take(PAGE_SIZE)
                if (nextIds.isNotEmpty()) {
                    state = snapshot.copy(loadingMore = true)
                    scope.launch {
                        try {
                            val resolved = repository.resolveItems(nextIds)
                            if (currentView.value == activeFeed) {
                                val merged = state.stories + resolved.items.associateBy { it.id }
                                val notice = when {
                                    resolved.usedStale -> "Нет связи с Hacker News — показаны сохранённые данные."
                                    resolved.failedIds.isNotEmpty() -> failedStoriesNotice(resolved.failedIds.size)
                                    else -> state.notice
                                }
                                state = state.copy(
                                    stories = merged,
                                    page = nextPage,
                                    loadingMore = false,
                                    notice = notice,
                                )
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            state = state.copy(
                                loadingMore = false,
                                notice = error.message ?: "Не удалось загрузить следующие истории",
                            )
                        }
                    }
                }
            }
            Unit
        }

        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0xFF1A1C21), Bg, Color(0xFF121417)))),
            contentAlignment = Alignment.TopCenter,
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 920.dp)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 20.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column {
                        Text("Pulse", color = Ink, fontSize = 26.sp, fontWeight = FontWeight.Bold)
                        Text("Hacker News reader", color = Muted, fontSize = 11.sp)
                    }
                    Text(
                        "KMP · ${platformName()}",
                        color = Cyan,
                        fontSize = 11.sp,
                        fontFamily = labelFont,
                    )
                }

                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    listOf(View.TOP, View.NEW, View.BEST, View.BOOKMARKS).forEach { item ->
                        ChoiceChip(
                            text = if (item == View.BOOKMARKS && bookmarks.isNotEmpty()) "${item.label} · ${bookmarks.size}" else item.label,
                            selected = view == item,
                        ) { view = item }
                    }
                }

                if (view == View.BOOKMARKS) {
                    BookmarksContent(
                        bookmarks = bookmarks,
                        now = now,
                        onToggleBookmark = toggleBookmark,
                        onOpenFeed = { view = View.TOP },
                    )
                } else {
                    FeedContent(
                        view = view,
                        state = state,
                        now = now,
                        bookmarkIds = bookmarkIds,
                        onRefresh = refresh,
                        onLoadMore = loadMore,
                        onToggleBookmark = toggleBookmark,
                    )
                }

                Text(
                    "Pulse KMP · Hacker News API · кэш 5 минут · закладки локально",
                    color = Muted,
                    fontSize = 10.sp,
                    fontFamily = labelFont,
                )
                Spacer(Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun FeedContent(
    view: View,
    state: FeedUiState,
    now: Long,
    bookmarkIds: Set<Int>,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onToggleBookmark: (Story) -> Unit,
) {
    val hint = FEEDS.firstOrNull { it.id == view.feed }?.hint.orEmpty()
    val visible = state.visibleStories
    val busy = state.status == LoadStatus.LOADING || state.status == LoadStatus.REFRESHING

    when {
        state.status == LoadStatus.LOADING && visible.isEmpty() -> {
            PanelBox {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    repeat(3) {
                        Box(
                            Modifier.fillMaxWidth().height(64.dp).background(Panel2, RoundedCornerShape(12.dp)),
                        )
                    }
                    Text("Слушаем сигнал Hacker News…", color = Muted, fontSize = 12.sp)
                }
            }
        }

        state.status == LoadStatus.ERROR && visible.isEmpty() -> {
            PanelBox {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Лента не отвечает", color = Ink, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Text(state.error ?: "Не удалось загрузить истории Hacker News.", color = Muted, fontSize = 12.sp)
                    WhiteButton("Попробовать снова", onClick = onRefresh)
                }
            }
        }

        else -> {
            PanelBox {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(hint, color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            "показано ${visible.size} из ${state.ids.size}",
                            color = Muted,
                            fontSize = 11.sp,
                            fontFamily = labelFont,
                        )
                        if (state.updatedAt != null) {
                            Text(
                                "обновлено ${timeAgo(state.updatedAt / 1000, now)}",
                                color = Muted,
                                fontSize = 10.sp,
                                fontFamily = labelFont,
                            )
                        }
                    }
                    Spacer(Modifier.width(8.dp))
                    GhostButton(
                        text = if (state.status == LoadStatus.REFRESHING) "Обновляем…" else "Обновить",
                        enabled = !busy,
                        onClick = onRefresh,
                    )
                }
            }

            if (state.notice != null) {
                Surface(
                    color = Color(0x14FF7A45),
                    shape = RoundedCornerShape(14.dp),
                    border = BorderStroke(1.dp, Color(0x47FF8A45)),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        state.notice,
                        color = Color(0xFFFFE4C2),
                        fontSize = 12.sp,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }

            if (visible.isEmpty()) {
                PanelBox {
                    Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("В ленте пока пусто", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                        Text(
                            "Hacker News не вернул ни одной истории для этого раздела.",
                            color = Muted,
                            fontSize = 12.sp,
                        )
                        WhiteButton("Обновить", onClick = onRefresh)
                    }
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    state.targetIds.forEachIndexed { index, id ->
                        val story = state.stories[id] ?: return@forEachIndexed
                        StoryCard(
                            story = story,
                            rank = index + 1,
                            bookmarked = story.id in bookmarkIds,
                            now = now,
                            onToggleBookmark = onToggleBookmark,
                        )
                    }
                }
            }

            if (visible.isNotEmpty()) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (state.hasMore) {
                        if (state.loadingMore) {
                            CircularProgressIndicator(color = Cyan, modifier = Modifier.size(22.dp), strokeWidth = 2.dp)
                        }
                        WhiteButton(
                            text = if (state.loadingMore) "Загружаем…" else "Загрузить ещё ${minOf(PAGE_SIZE, state.ids.size - state.page * PAGE_SIZE)}",
                            enabled = !state.loadingMore && state.status == LoadStatus.READY,
                            onClick = onLoadMore,
                        )
                        Text(
                            "Страница ${state.page} · всего в ленте ${state.ids.size} историй",
                            color = Muted,
                            fontSize = 10.sp,
                            fontFamily = labelFont,
                        )
                    } else {
                        Text(
                            "∎ Вы дошли до конца ленты — ${state.ids.size} историй",
                            color = Muted,
                            fontSize = 11.sp,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun BookmarksContent(
    bookmarks: List<Story>,
    now: Long,
    onToggleBookmark: (Story) -> Unit,
    onOpenFeed: () -> Unit,
) {
    if (bookmarks.isEmpty()) {
        PanelBox {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("Закладок пока нет", color = Ink, fontSize = 17.sp, fontWeight = FontWeight.Bold)
                Text(
                    "Нажмите «В закладки» на любой истории — она сохранится локально и будет доступна даже без сети.",
                    color = Muted,
                    fontSize = 12.sp,
                )
                WhiteButton("Открыть ленту", onClick = onOpenFeed)
            }
        }
        return
    }
    PanelBox {
        Row(
            modifier = Modifier.fillMaxWidth().padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column {
                Text("сохранённые истории", color = Ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Text("${bookmarks.size} шт.", color = Muted, fontSize = 11.sp, fontFamily = labelFont)
            }
            Text("хранятся локально", color = Muted, fontSize = 10.sp, fontFamily = labelFont)
        }
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        bookmarks.forEachIndexed { index, story ->
            StoryCard(
                story = story,
                rank = index + 1,
                bookmarked = true,
                now = now,
                onToggleBookmark = onToggleBookmark,
            )
        }
    }
}

@Composable
private fun StoryCard(
    story: Story,
    rank: Int,
    bookmarked: Boolean,
    now: Long,
    onToggleBookmark: (Story) -> Unit,
) {
    val targetUrl = story.url ?: story.hnUrl
    Surface(
        color = Panel,
        shape = RoundedCornerShape(18.dp),
        border = BorderStroke(1.dp, Line),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    rank.toString().padStart(2, '0'),
                    color = Cyan,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    fontFamily = labelFont,
                    modifier = Modifier.padding(top = 2.dp),
                )
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                            modifier = Modifier.weight(1f),
                        ) {
                            Box(
                                Modifier.size(6.dp).background(if (story.domain != null) Cyan else Gold, RoundedCornerShape(999.dp)),
                            )
                            Text(
                                story.domain ?: "обсуждение на HN",
                                color = if (story.domain != null) Cyan else Gold,
                                fontSize = 11.sp,
                                fontFamily = labelFont,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        Text(timeAgo(story.time, now), color = Muted, fontSize = 11.sp)
                    }
                    Text(
                        story.title,
                        color = Ink,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        lineHeight = 20.sp,
                        modifier = Modifier.clickable { openUrl(targetUrl) },
                    )
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("▲ ${formatNumber(story.score)}", color = Gold, fontSize = 11.sp, fontFamily = labelFont)
                        Text("by ${story.by}", color = Muted, fontSize = 11.sp)
                        Text(
                            "💬 ${formatNumber(story.comments)}",
                            color = Violet,
                            fontSize = 11.sp,
                            fontFamily = labelFont,
                            modifier = Modifier.clickable { openUrl(story.hnUrl) },
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                if (bookmarked) {
                    WhiteButton("★ В закладках", small = true) { onToggleBookmark(story) }
                } else {
                    GhostButton("☆ В закладки", small = true) { onToggleBookmark(story) }
                }
            }
        }
    }
}

@Composable
private fun PanelBox(content: @Composable () -> Unit) {
    Surface(
        color = Panel,
        shape = RoundedCornerShape(20.dp),
        modifier = Modifier.fillMaxWidth().border(1.dp, Line, RoundedCornerShape(20.dp)),
        content = content,
    )
}

@Composable
private fun WhiteButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    small: Boolean = false,
    onClick: () -> Unit,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(999.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.White,
            contentColor = Bg,
            disabledContainerColor = Color(0xFF2A2E35),
            disabledContentColor = Muted,
        ),
        contentPadding = PaddingValues(
            horizontal = if (small) 12.dp else 16.dp,
            vertical = if (small) 6.dp else 9.dp,
        ),
        modifier = modifier,
    ) {
        Text(text, fontWeight = FontWeight.Bold, fontSize = if (small) 12.sp else 13.sp)
    }
}

@Composable
private fun GhostButton(
    text: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    small: Boolean = false,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(999.dp),
        border = BorderStroke(1.dp, Line),
        colors = ButtonDefaults.outlinedButtonColors(
            containerColor = Color.Transparent,
            contentColor = Ink,
            disabledContentColor = Muted,
        ),
        contentPadding = PaddingValues(
            horizontal = if (small) 12.dp else 14.dp,
            vertical = if (small) 6.dp else 7.dp,
        ),
        modifier = modifier,
    ) {
        Text(text, fontWeight = FontWeight.SemiBold, fontSize = if (small) 12.sp else 12.sp)
    }
}

@Composable
private fun ChoiceChip(text: String, selected: Boolean, onClick: () -> Unit) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(999.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = if (selected) Color.White else Panel2,
            contentColor = if (selected) Bg else Ink,
        ),
        border = if (selected) null else BorderStroke(1.dp, Line),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
    ) {
        Text(text, fontSize = 12.sp, fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium)
    }
}
