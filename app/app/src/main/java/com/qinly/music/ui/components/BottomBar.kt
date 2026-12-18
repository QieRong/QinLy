package com.qinly.music.ui.components

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.qinly.music.i18n.LocalStrings
import com.qinly.music.ui.icons.Lucide
import com.qinly.music.ui.theme.AppTypography
import com.qinly.music.ui.theme.Palette
import com.qinly.music.ui.theme.rememberReducedMotion

enum class Tab(val icon: ImageVector) {
    Local(Lucide.ListMusic),
    Search(Lucide.Search),
    Profile(Lucide.User),
}

@Composable
internal fun Tab.label(): String {
    val s = LocalStrings.current
    return when (this) {
        Tab.Local -> s.local
        Tab.Search -> s.tabSearch
        Tab.Profile -> s.tabProfile
    }
}

@Composable
fun BottomBar(
    current: Tab,
    palette: Palette,
    onSelect: (Tab) -> Unit,
    modifier: Modifier = Modifier,
) {
    val reducedMotion = rememberReducedMotion()
    // 底栏底色向下延伸至系统手势导航条区域，彻底消除底部割裂色块。
    Column(
        modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .navigationBarsPadding(),
    ) {
        Hairline(palette)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val tabWidth = maxWidth / Tab.entries.size
            // 快速连点底栏时指示器以临界阻尼弹簧平滑追随最新目标，绝不排队堆积。
            val selection by animateFloatAsState(
                targetValue = current.ordinal.toFloat(),
                animationSpec = if (reducedMotion) tween(0) else spring(dampingRatio = 0.86f, stiffness = 420f),
                label = "tabIndicator",
            )
            Box(
                Modifier
                    .align(Alignment.TopStart)
                    .offset { IntOffset((tabWidth * (selection + 0.5f) - 32.dp).roundToPx(), 6.dp.roundToPx()) }
                    .size(width = 64.dp, height = 32.dp)
                    .background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
            )
            Row(Modifier.fillMaxWidth().selectableGroup()) {
                Tab.entries.forEach { tab ->
                    val active = tab == current
                    val interaction = remember { MutableInteractionSource() }
                    val pressed by interaction.collectIsPressedAsState()
                    val scale by animateFloatAsState(
                        targetValue = if (pressed) 0.93f else 1f,
                        animationSpec = tween(if (reducedMotion) 0 else 120),
                        label = "tabPress",
                    )
                    val color by animateColorAsState(
                        targetValue = if (active) palette.accent else palette.onBackgroundMuted,
                        animationSpec = tween(if (reducedMotion) 0 else 180),
                        label = "tabColor",
                    )
                    Box(
                        Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .selectable(
                                selected = active,
                                role = Role.Tab,
                                interactionSource = interaction,
                                indication = null,
                                onClick = { onSelect(tab) },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            Modifier.padding(top = 10.dp, bottom = 8.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Icon(
                                imageVector = tab.icon,
                                contentDescription = null,
                                tint = color,
                                modifier = Modifier
                                    .size(24.dp)
                                    .graphicsLayer {
                                        scaleX = scale
                                        scaleY = scale
                                    },
                            )
                            Spacer(Modifier.height(5.dp))
                            Text(text = tab.label(), style = AppTypography.bodySmall, color = color, maxLines = 1)
                        }
                    }
                }
            }
        }
    }
}
