package com.qinly.music.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.qinly.music.data.AppPrefs
import com.qinly.music.data.SongEdits
import com.qinly.music.data.Track
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.i18n.lyricPicker
import com.qinly.music.i18n.wbUi
import com.qinly.music.playback.OnlineLyrics
import com.qinly.music.ui.adaptive.rememberWindowMetrics
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette

private data class LyricsQuery(val title: String, val artist: String, val attempt: Int)

internal fun lyricMatchesNeedsOuterScroll(maxHeight: Dp): Boolean = maxHeight < 240.dp

@Composable
internal fun LyricsSearchSheet(
    track: Track,
    palette: Palette,
    onUseLyrics: (String) -> Unit,
    onDismiss: () -> Unit,
    appliedLyrics: String? = null,
) = key(track.id) {
    val s = LocalStrings.current
    val context = LocalContext.current
    val offline by remember(context) { AppPrefs.offlineOnlyFlow(context) }.collectAsStateWithLifecycle()
    val offset = remember(track.id) { SongEdits.getLyricOffsetMs(context, track) }
    var title by rememberSaveable { mutableStateOf(track.title.trim()) }
    var artist by rememberSaveable {
        mutableStateOf(track.artist.trim().takeUnless { it == "未知艺人" || it == "<unknown>" }.orEmpty())
    }
    var query by remember { mutableStateOf(LyricsQuery(title, artist, 0)) }
    var result by remember(query) { mutableStateOf<OnlineLyrics.SearchResult?>(null) }
    val candidates = (result as? OnlineLyrics.SearchResult.Found)?.candidates.orEmpty()
    val unchanged = title.trim() == query.title && artist.trim() == query.artist
    val canSearch = !offline && title.isNotBlank() && (!unchanged || result != null)
    var submitted by remember { mutableStateOf(false) }

    LaunchedEffect(query, offline) {
        if (offline) return@LaunchedEffect
        val request = query
        // 快速换词只接纳最后一次提交。旧响应不能覆盖新列表或其他曲目。
        val response = if (request.title.isBlank()) OnlineLyrics.SearchResult.Found(emptyList())
            else OnlineLyrics.search(context, track, request.title, request.artist)
        if (request == query) result = response
    }

    // 直挂 Activity 主窗口全屏覆层（与首启协议同策略），彻底避开 Android 15/16 全屏 Dialog 窗口下移导致底部按钮截断。
    BackHandler(onBack = onDismiss)
    val focus = LocalFocusManager.current
    val pager = key(query) { rememberPagerState { candidates.size } }
    fun search() {
        if (!canSearch) return
        focus.clearFocus()
        query = LyricsQuery(title.trim(), artist.trim(), query.attempt + 1)
    }
    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .zIndex(20f)
            .background(palette.background)
            .pointerInput(Unit) { detectTapGestures(onTap = {}) }
            .windowInsetsPadding(WindowInsets.safeDrawing),
        contentAlignment = Alignment.TopCenter,
    ) {
        val metrics = rememberWindowMetrics(maxWidth, maxHeight)
        val split = metrics.splitLyricPicker
        val height = maxHeight
        val form: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier.verticalScroll(rememberScrollState()).padding(bottom = 8.dp)) {
                Row(
                    Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 4.dp, bottom = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconAction(Lucide.ChevronLeft, palette, s.back, onClick = onDismiss)
                    Text(s.searchLyrics, Modifier.semantics { heading() }, style = AppTypography.titleLarge,
                        color = palette.onBackground)
                }
                LyricsQueryFields(title, { title = it }, artist, { artist = it }, palette, canSearch, ::search)
            }
        }
        val body: @Composable (Modifier) -> Unit = { modifier ->
            Box(modifier, contentAlignment = Alignment.Center) {
                if (candidates.isNotEmpty() && !offline) {
                    LyricsMatches(candidates, pager, palette, track.id, offset, appliedLyrics, unchanged && !submitted) {
                        if (!submitted && unchanged && !pager.isScrollInProgress) {
                            submitted = true
                            onUseLyrics(it)
                        }
                    }
                } else {
                    Column(
                        Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        val message = when {
                            offline -> s.wbUi.offlineModeBanner
                            result == null -> s.searching
                            result == OnlineLyrics.SearchResult.RateLimited -> s.lyricsSearchLimited
                            result == OnlineLyrics.SearchResult.Failed -> s.searchFailed
                            else -> s.noSearchResults
                        }
                        Text(message, color = palette.onBackgroundMuted, textAlign = TextAlign.Center)
                        if (offline) {
                            TextButton(
                                onClick = { AppPrefs.setOfflineOnly(context, false) },
                                modifier = Modifier.heightIn(min = 48.dp),
                            ) {
                                Text(s.wbUi.offlineModeTurnOff, color = palette.accent)
                            }
                        } else if (canSearch && result !is OnlineLyrics.SearchResult.Found) {
                            TextButton(onClick = ::search, modifier = Modifier.heightIn(min = 48.dp)) {
                                Text(s.retry, color = palette.accent)
                            }
                        }
                    }
                }
            }
        }
        if (split) {
            Row(Modifier.widthIn(max = 1200.dp).fillMaxSize()) {
                form(Modifier.weight(0.42f).fillMaxHeight())
                body(Modifier.weight(0.58f).fillMaxHeight())
            }
        } else {
            // 竖屏平板限宽居中。矮窗口或键盘展开时表单可滚动，保留候选浏览区域。
            Column(Modifier.widthIn(max = 680.dp).fillMaxSize()) {
                form(Modifier.fillMaxWidth().heightIn(max = height * 0.52f))
                body(Modifier.fillMaxWidth().weight(1f))
            }
        }
    }
}

@Composable
private fun LyricsQueryFields(
    title: String, onTitle: (String) -> Unit,
    artist: String, onArtist: (String) -> Unit,
    palette: Palette, canSearch: Boolean, onSearch: () -> Unit,
) {
    val s = LocalStrings.current
    val colors = TextFieldDefaults.colors(
        focusedContainerColor = palette.surface, unfocusedContainerColor = palette.surface,
        focusedTextColor = palette.onBackground, unfocusedTextColor = palette.onBackground,
        focusedLabelColor = palette.accent, unfocusedLabelColor = palette.onBackgroundMuted,
        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent,
        cursorColor = palette.accent,
    )
    val keyboard = KeyboardOptions(imeAction = ImeAction.Search)
    val actions = KeyboardActions(onSearch = { onSearch() })
    val shape = RoundedCornerShape(24.dp)
    @Composable fun artistField(modifier: Modifier) {
        TextField(artist, onArtist, modifier, label = { Text(s.songArtist) }, singleLine = true,
            shape = shape, colors = colors, keyboardOptions = keyboard, keyboardActions = actions)
    }
    @Composable fun searchButton(modifier: Modifier, singleLine: Boolean) {
        Button(
            onClick = onSearch, enabled = canSearch, modifier = modifier.heightIn(min = 48.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = palette.accent, contentColor = palette.onAccent,
                disabledContainerColor = palette.surface, disabledContentColor = palette.onBackgroundMuted,
            ),
        ) {
            Text(
                text = s.tabSearch,
                style = AppTypography.bodyMedium,
                textAlign = TextAlign.Center,
                maxLines = if (singleLine) 1 else Int.MAX_VALUE,
                softWrap = !singleLine,
            )
        }
    }
    Column(Modifier.padding(horizontal = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        TextField(title, onTitle, Modifier.fillMaxWidth(), label = { Text(s.songTitle) }, singleLine = true,
            shape = shape, colors = colors, keyboardOptions = keyboard, keyboardActions = actions)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val measure = rememberTextMeasurer()
            val width = with(LocalDensity.current) {
                measure.measure(s.tabSearch, AppTypography.bodyMedium, maxLines = 1, softWrap = false).size.width.toDp()
            }
            if (maxWidth >= width + 228.dp) {
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    artistField(Modifier.weight(1f))
                    searchButton(Modifier, singleLine = true)
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    artistField(Modifier.fillMaxWidth())
                    searchButton(Modifier.fillMaxWidth(), singleLine = false)
                }
            }
        }
    }
}

@Composable
private fun LyricsMatches(
    candidates: List<OnlineLyrics.Candidate>, pager: PagerState, palette: Palette,
    trackId: String, offset: Long, applied: String?, enabled: Boolean, onUse: (String) -> Unit,
) {
    val s = LocalStrings.current
    val labels = s.lyricPicker
    val current = candidates.getOrNull(pager.settledPage) ?: return
    val inUse = current.lyrics == applied
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compactHeight = lyricMatchesNeedsOuterScroll(maxHeight)
        val side = if (maxWidth < 360.dp) 16.dp else 24.dp
        val containerModifier = if (compactHeight) {
            Modifier.fillMaxSize().verticalScroll(rememberScrollState())
        } else {
            Modifier.fillMaxSize()
        }
        Column(containerModifier, horizontalAlignment = Alignment.CenterHorizontally) {
            if (!compactHeight) {
                Text(
                    labels.results(candidates.size), Modifier.padding(top = 10.dp, bottom = 4.dp),
                    style = AppTypography.bodyMedium, color = palette.onBackgroundMuted,
                )
            }
            if (candidates.size > 1) {
                Row(
                    Modifier.padding(vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (candidates.size <= 7) {
                        repeat(candidates.size) { i ->
                            val selected = i == pager.currentPage
                            Box(Modifier.size(if (selected) 8.dp else 6.dp)
                                .background(if (selected) palette.accent else palette.onBackgroundMuted, CircleShape))
                        }
                    } else {
                        Text("${pager.currentPage + 1} / ${candidates.size}", color = palette.onBackgroundMuted,
                            style = AppTypography.bodySmall)
                    }
                }
            }
            val pagerModifier = if (compactHeight) {
                Modifier.fillMaxWidth().height(148.dp)
            } else {
                Modifier.fillMaxWidth().weight(1f)
            }
            HorizontalPager(
                state = pager,
                modifier = pagerModifier,
                pageSpacing = 12.dp, contentPadding = PaddingValues(horizontal = side),
                key = { candidates[it].key },
            ) { page ->
                LyricCandidateCard(candidates[page], trackId, offset, palette, page == pager.currentPage)
            }
            Button(
                onClick = { if (current === candidates.getOrNull(pager.settledPage)) onUse(current.lyrics) },
                enabled = enabled && !inUse && !pager.isScrollInProgress,
                modifier = Modifier.padding(horizontal = side, vertical = 14.dp).widthIn(max = 480.dp)
                    .fillMaxWidth().heightIn(min = 52.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = palette.accent, contentColor = palette.onAccent,
                    disabledContainerColor = palette.surface, disabledContentColor = palette.onBackgroundMuted,
                ),
            ) { Text(if (inUse) labels.inUse else s.useLyrics, textAlign = TextAlign.Center) }
        }
    }
}
