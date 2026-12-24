package com.qinly.music.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.rememberReducedMotion

/** 1px 分隔线。整套界面靠它分组，不用卡片。 */
@Composable
fun Hairline(palette: Palette, modifier: Modifier = Modifier) {
    Box(
        modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(palette.divider)
    )
}

/**
 * 深浅双主题统一浮层下拉菜单：
 * 使用高阶表面色 surfaceContainerHigh + 1dp divider 描边 + 圆角阴影，
 * 确保浅色暖纸与深色近黑背景下菜单轮廓始终清晰，不与底层列表混为一体。
 */
@Composable
internal fun QinlyDropdownMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    palette: Palette,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        modifier = modifier,
        shape = RoundedCornerShape(16.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        tonalElevation = 0.dp,
        shadowElevation = if (palette.isDark) 10.dp else 6.dp,
        border = BorderStroke(1.dp, palette.divider),
        content = content,
    )
}

/** 大标题 + 右侧可选动作。 */
@Composable
fun SectionHeading(
    text: String,
    palette: Palette,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
) {
    Row(
        modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = text,
            style = AppTypography.displaySmall,
            color = palette.onBackground,
        )
        trailing?.invoke()
    }
}

/** 小号灰色分组标签（PLAYLISTS / ARTISTS / ALBUMS）。 */
@Composable
fun GroupLabel(text: String, palette: Palette) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(
            Modifier
                .size(width = 2.dp, height = 14.dp)
                .background(palette.accent)
        )
        Text(
            text = text,
            modifier = Modifier.padding(start = 6.dp),
            style = AppTypography.labelSmall,
            color = palette.onBackground,
        )
    }
}

/** 文字标签页（Newest / Hottest / Songs / Playlists）。激活态用下划线。 */
@Composable
fun TextTab(
    text: String,
    selected: Boolean,
    palette: Palette,
    compact: Boolean = false,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .width(IntrinsicSize.Max)
            .selectable(selected = selected, role = Role.Tab, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = text,
            style = if (compact) AppTypography.bodyMedium else AppTypography.bodyLarge,
            color = if (selected) palette.onBackground else palette.onBackgroundMuted,
            fontWeight = if (selected) FontWeight.Medium else FontWeight.Normal,
        )
        Box(
            Modifier
                .padding(top = 4.dp)
                .height(2.dp)
                .fillMaxWidth()
                .background(if (selected) palette.accent else Color.Transparent)
        )
    }
}

/** 线性图标按钮，统一 24dp。 */
@Composable
fun LineIcon(
    icon: ImageVector,
    palette: Palette,
    modifier: Modifier = Modifier,
    tint: Color? = null,
    onClick: (() -> Unit)? = null,
) {
    val m = if (onClick != null) modifier.clickable(onClick = onClick) else modifier
    Icon(
        imageVector = icon,
        contentDescription = null,
        tint = tint ?: palette.onBackground,
        modifier = m.size(24.dp),
    )
}

/**
 * 可点图标按钮：图标 24dp，触控区 48dp（AGENTS.md §3 触控目标）。
 * 带无障碍名称——独立的图标按钮不能没有 contentDescription。
 */
@Composable
fun IconAction(
    icon: ImageVector,
    palette: Palette,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    tint: Color? = null,
) {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reducedMotion = rememberReducedMotion()
    // 快速按下、滑出或取消都跟随当前按压状态，仅缩放图标，保留原有手势和完整触控区。
    val scale by animateFloatAsState(
        targetValue = if (pressed && !reducedMotion) 0.93f else 1f,
        animationSpec = tween(if (reducedMotion) 0 else 120),
        label = "iconActionPress",
    )
    Box(
        modifier
            .size(48.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = interaction,
                indication = LocalIndication.current,
                role = Role.Button,
                onClick = onClick,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = tint ?: palette.onBackground,
            modifier = Modifier.size(24.dp).graphicsLayer { scaleX = scale; scaleY = scale },
        )
    }
}

/** 将不可变 List<String> 显式以 ArrayList 保存进 Bundle，避免 MutableCollectionMutableState 与 EmptyList 序列化崩溃。 */
internal val StringListSaver: Saver<List<String>, Any> = listSaver(
    save = { ArrayList(it) },
    restore = { it.toList() },
)

/** 缺图封面占位块：渐变底居中叠加低对比 Lucide.Disc3，保持原函数签名不破坏调用点。 */
@Composable
fun CoverBlock(
    brush: Brush,
    modifier: Modifier = Modifier,
    size: Int? = null,
    circular: Boolean = false,
) {
    BoxWithConstraints(
        modifier
            .then(if (size != null) Modifier.size(size.dp) else Modifier)
            .then(if (circular) Modifier.clip(CircleShape) else Modifier)
            .background(brush),
        contentAlignment = Alignment.Center,
    ) {
        val edge = minOf(maxWidth, maxHeight)
        val iconSize = (edge * 0.42f).coerceIn(18.dp, 88.dp)
        Icon(
            imageVector = Lucide.Disc3,
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.20f),
            modifier = Modifier.size(iconSize),
        )
    }
}

/** 小圆点，用于底栏激活态。 */
@Composable
fun ActiveDot(palette: Palette) {
    Box(
        Modifier
            .padding(top = 3.dp)
            .size(3.dp)
            .clip(CircleShape)
            .background(palette.accent)
    )
}

/**
 * 可滚动页面：LazyColumn + 右侧细滚动条，一体装配。
 * 长列表一律走这里，避免再出现「能滚但看不出来能滚」的页面。
 * 需要外部控制滚动位置时传入 state。
 */
@Composable
fun ScrollableList(
    palette: Palette,
    modifier: Modifier = Modifier,
    state: LazyListState? = null,
    content: LazyListScope.() -> Unit,
) {
    ScrollableListInternal(palette = palette, modifier = modifier, state = state, scrollAssist = null, content = content)
}

@Composable
internal fun ScrollableListInternal(
    palette: Palette,
    modifier: Modifier = Modifier,
    state: LazyListState? = null,
    scrollAssist: ScrollAssistState? = null,
    content: LazyListScope.() -> Unit,
) {
    val fallback = rememberLazyListState()
    val listState = state ?: fallback
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            content = content,
        )
        ThinScrollbarInternal(
            listState = listState,
            palette = palette,
            assist = scrollAssist,
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .padding(end = 2.dp),
        )
    }
}
