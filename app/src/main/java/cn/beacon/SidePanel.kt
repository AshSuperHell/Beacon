package cn.beacon

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import ui.feice.mochi.basic.*
import ui.feice.mochi.theme.MochiDefaults
import ui.feice.mochi.theme.MochiTheme

//所有二级面板统一从右侧滑出：宽屏占右半，窄屏占 92%，不再使用底部弹层
@Composable
fun SidePanelFrame(
    title: String,
    onClose: () -> Unit,
    closeNavId: String,
    modifier: Modifier = Modifier,
    docked: Boolean = false,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = MochiTheme.colorScheme
    val styles = MochiTheme.textStyles
    val shape = if (docked) RoundedCornerShape(0.dp) else RoundedCornerShape(topStart = 28.dp, bottomStart = 28.dp)
    val consume = remember { MutableInteractionSource() }
    Column(
        modifier.fillMaxSize()
            .then(if (docked) Modifier else Modifier.shadow(18.dp, shape))
            .clip(shape)
            .background(MochiDefaults.groupedBackground())
            .clickable(interactionSource = consume, indication = null) {},
    ) {
        Row(
            Modifier.fillMaxWidth().windowInsetsPadding(
                if (docked) WindowInsets(0) else WindowInsets.systemBars
            ).padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                title,
                Modifier.weight(1f),
                style = styles.titleMedium.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            actions()
            MochiBarButton("关闭", onClose, navId = closeNavId)
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(colors.outlineVariant.copy(alpha = .45f)))
        content()
    }
}

@Composable
fun SidePanelOverlay(
    open: Boolean,
    onClose: () -> Unit,
    panel: @Composable (Modifier) -> Unit,
) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val panelFraction = if (maxWidth >= 780.dp) 0.5f else 0.92f
        AnimatedVisibility(
            visible = open,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.fillMaxSize(),
        ) {
            Box(
                Modifier.fillMaxSize().background(Color.Black.copy(alpha = .28f)).clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onClose,
                )
            )
        }
        AnimatedVisibility(
            visible = open,
            enter = slideInHorizontally { it },
            exit = slideOutHorizontally { it },
            modifier = Modifier.align(Alignment.CenterEnd),
        ) {
            panel(Modifier.fillMaxHeight().fillMaxWidth(panelFraction))
        }
    }
}
