package com.peng.ainewshub.ui.nav

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.peng.ainewshub.R
import com.peng.ainewshub.data.repo.hostOf
import com.peng.ainewshub.ui.anim.Motion
import com.peng.ainewshub.ui.theme.AppAlpha
import com.peng.ainewshub.ui.theme.AppText
import kotlinx.coroutines.delay

/** 剪贴板轻提示浮条的自动收起时长：给足确认窗口，忽略则自动淡出不打扰。 */
private const val CLIPBOARD_BANNER_DURATION_MS = 8_000L

/**
 * 剪贴板链接非模态轻提示浮条 —— 替代强打断居中弹窗，浮于页面底部：
 * 不抢焦点、不拦截页面其余区域滑动与返回键，8 秒未操作自动淡出收起。
 * 视觉与悬浮药丸家族一致（纸墨容器底 + 玻璃细描边 + 轻阴影）。
 */
@Composable
internal fun ClipboardLinkBanner(
    link: SharedLink?,
    onOpen: (SharedLink) -> Unit,
    onSave: (SharedLink) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    // 保留最近一次非空链接供退场动画渲染，避免 visible→false 瞬间内容掏空。
    var renderedLink by remember { mutableStateOf<SharedLink?>(null) }
    LaunchedEffect(link) {
        if (link != null) {
            renderedLink = link
            delay(CLIPBOARD_BANNER_DURATION_MS)
            onDismiss()
        }
    }

    AnimatedVisibility(
        visible = link != null,
        modifier = modifier
            .navigationBarsPadding()
            .padding(horizontal = 16.dp, vertical = 14.dp),
        enter = fadeIn(tween(Motion.SHORT, easing = Motion.EmphasizedDecel)) +
            slideInVertically(
                initialOffsetY = { it / 2 },
                animationSpec = tween(Motion.MEDIUM, easing = Motion.EmphasizedDecel)
            ),
        exit = fadeOut(tween(Motion.SHORT, easing = Motion.EmphasizedAccel)) +
            slideOutVertically(
                targetOffsetY = { it / 2 },
                animationSpec = tween(Motion.SHORT, easing = Motion.EmphasizedAccel)
            )
    ) {
        val current = renderedLink ?: return@AnimatedVisibility
        val cs = MaterialTheme.colorScheme
        val host = hostOf(current.url).ifEmpty { current.url }
        val primaryLine = current.title.ifEmpty { host }
        val secondaryLine = if (current.title.isNotEmpty()) host else current.url

        Surface(
            modifier = Modifier
                .widthIn(max = 460.dp)
                .fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = cs.surfaceContainer.copy(alpha = AppAlpha.bottomBarSurface),
            shadowElevation = 4.dp,
            border = BorderStroke(1.dp, cs.outlineVariant)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Link,
                        contentDescription = null,
                        tint = cs.primary,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = stringResource(R.string.clipboard_link_banner_label),
                        style = AppText.caption,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .clickable(onClick = onDismiss)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = stringResource(R.string.common_ignore),
                            tint = cs.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }

                Spacer(Modifier.height(6.dp))

                Text(
                    text = primaryLine,
                    style = AppText.bodySmall,
                    fontWeight = FontWeight.Medium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = secondaryLine,
                    style = AppText.caption,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = stringResource(R.string.share_link_action_save),
                        style = AppText.caption,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onSurface,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(cs.surfaceContainerHighest)
                            .clickable { onSave(current) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                    Text(
                        text = stringResource(R.string.share_link_action_open),
                        style = AppText.caption,
                        fontWeight = FontWeight.SemiBold,
                        color = cs.onPrimary,
                        maxLines = 1,
                        modifier = Modifier
                            .clip(CircleShape)
                            .background(cs.primary)
                            .clickable { onOpen(current) }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}
