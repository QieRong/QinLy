package com.qinly.music.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.qinly.music.ui.Hint
import com.qinly.music.ui.Hints
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.DarkPalette
import com.qinly.music.ui.theme.Palette
import kotlinx.coroutines.delay

private const val HINT_DURATION_MS = 3200L

/**
 * 精致浮层轻提示条。挂在 AppShell 最外层、迷你条上方，不遮挡播控。
 * - 深色采用低对比柔炭浮层 + 细腻描边 + 柔阴影，告别刺眼纯白大底；
 * - 浅色采用温润深炭反色条 + 提亮青绿主操作色，两套色板均高对比且克制；
 * - 无按钮走紧凑居中胶囊；单按钮默认同行左右对齐；双按钮或超大字号才紧凑折行。
 */
@Composable
fun HintHost(palette: Palette, modifier: Modifier = Modifier) {
    val hint by Hints.state.collectAsState()
    var last by remember { mutableStateOf<Hint?>(null) }
    hint?.let { last = it }
    val accessibility = LocalAccessibilityManager.current
    LaunchedEffect(hint?.id) {
        val id = hint?.id ?: return@LaunchedEffect
        delay(accessibility?.calculateRecommendedTimeoutMillis(
            originalTimeoutMillis = HINT_DURATION_MS, containsText = true,
            containsControls = hint?.actions?.isNotEmpty() == true,
        ) ?: HINT_DURATION_MS)
        Hints.dismiss(id)
    }
    AnimatedVisibility(
        visible = hint != null,
        modifier = modifier,
        enter = fadeIn() + slideInVertically { it / 2 },
        exit = fadeOut() + slideOutVertically { it / 2 },
    ) {
        val shown = last ?: return@AnimatedVisibility
        val containerColor = if (palette.isDark) {
            MaterialTheme.colorScheme.surfaceContainerHigh
        } else {
            palette.onBackground
        }
        val contentColor = if (palette.isDark) palette.onBackground else palette.background
        val actionAccent = if (palette.isDark) palette.accent else DarkPalette.accent
        val secondaryActionColor = contentColor.copy(alpha = 0.78f)
        val border = if (palette.isDark) BorderStroke(1.dp, palette.divider) else null
        val shape = RoundedCornerShape(if (shown.actions.isEmpty()) 999.dp else 14.dp)

        Surface(
            shape = shape,
            color = containerColor,
            border = border,
            shadowElevation = if (palette.isDark) 6.dp else 4.dp,
            modifier = Modifier
                .widthIn(max = 364.dp)
                .semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            BoxWithConstraints(
                Modifier.padding(
                    start = 16.dp,
                    end = if (shown.actions.isEmpty()) 16.dp else 8.dp,
                    top = if (shown.actions.isEmpty()) 10.dp else 4.dp,
                    bottom = if (shown.actions.isEmpty()) 10.dp else 4.dp,
                ),
            ) {
                val stack = shown.actions.size > 1 && (maxWidth < 312.dp || LocalDensity.current.fontScale > 1.15f)
                @Composable
                fun Message(modifier: Modifier) {
                    Text(
                        text = shown.message,
                        modifier = modifier.padding(vertical = if (shown.actions.isEmpty()) 0.dp else 8.dp),
                        style = AppTypography.bodyMedium,
                        color = contentColor,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                @Composable
                fun Actions() {
                    // 快速换提示时取消旧按钮按压态，松手不会误触新提示的动作。
                    key(shown.id) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            shown.actions.forEachIndexed { idx, action ->
                                val isPrimary = idx == 0
                                Box(
                                    Modifier
                                        .sizeIn(minWidth = 48.dp, minHeight = 44.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .clickable(enabled = shown.id == hint?.id, role = Role.Button) {
                                            if (Hints.dismiss(shown.id)) action.run()
                                        }
                                        .padding(horizontal = 10.dp),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Text(
                                        text = action.label,
                                        style = AppTypography.bodyMedium.copy(
                                            fontWeight = if (isPrimary) FontWeight.SemiBold else FontWeight.Medium,
                                        ),
                                        color = if (isPrimary) actionAccent else secondaryActionColor,
                                        maxLines = 1,
                                    )
                                }
                            }
                        }
                    }
                }
                if (stack) {
                    Column(horizontalAlignment = Alignment.End) {
                        Message(Modifier.align(Alignment.Start))
                        Actions()
                    }
                } else {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Message(Modifier.weight(1f, fill = false))
                        if (shown.actions.isNotEmpty()) {
                            Spacer(Modifier.width(8.dp))
                            Actions()
                        }
                    }
                }
            }
        }
    }
}
