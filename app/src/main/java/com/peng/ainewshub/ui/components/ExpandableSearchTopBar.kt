package com.peng.ainewshub.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import com.peng.ainewshub.R
import com.peng.ainewshub.ui.anim.Motion
import com.peng.ainewshub.ui.theme.AppText
import kotlinx.coroutines.delay

/**
 * 可展开内联搜索顶栏 —— 统一收藏 / 摘录 / AI 总结三页的搜索交互与视觉：
 *  - 常态与标准 [AppTopBar] 零差异，右侧搜索圆钮平滑向左展开为 34dp 搜索胶囊；
 *  - 左上角 `←` 原地旋变为 `×` 并自动接管系统返回键（[BackHandler]）；
 *  - 展开态自动清除底层 [AppTopBar] 的无障碍语义，避免 TalkBack 穿透到隐藏按钮；
 *  - 清空按钮 `×` 带完整 `contentDescription` 语义。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExpandableSearchTopBar(
    title: String,
    searchHint: String,
    query: String,
    searchExpanded: Boolean,
    onSearchExpandedChange: (Boolean) -> Unit,
    onQueryChange: (String) -> Unit,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
    subtitle: String? = null,
    showSearchAction: Boolean = true,
    extraActions: @Composable RowScope.() -> Unit = {}
) {
    val showSearchBar = searchExpanded || query.isNotEmpty()
    val closeSearch = {
        onSearchExpandedChange(false)
        if (query.isNotEmpty()) onQueryChange("")
    }
    BackHandler(enabled = showSearchBar, onBack = closeSearch)

    val searchProgress by animateFloatAsState(
        targetValue = if (showSearchBar) 1f else 0f,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioNoBouncy,
            stiffness = Motion.SPRING_STIFFNESS
        ),
        label = "expandableTopBarSearchProgress"
    )
    val titleAlpha = (1f - searchProgress * 1.6f).coerceIn(0f, 1f)
    val actionsAlpha = (1f - searchProgress * 2.2f).coerceIn(0f, 1f)
    val navBackAlpha = (1f - searchProgress).coerceIn(0f, 1f)

    Box(modifier = modifier) {
        val baseModifier = if (showSearchBar) {
            Modifier.clearAndSetSemantics {}
        } else {
            Modifier
        }
        AppTopBar(
            title = title,
            titleFontSize = AppTopBarDefaults.secondaryTitleFontSize,
            modifier = baseModifier,
            navigationIcon = {
                TopBarBackButton(
                    onClick = onBack,
                    modifier = Modifier.graphicsLayer {
                        alpha = navBackAlpha
                        rotationZ = -45f * searchProgress
                    }
                )
            },
            titleContent = {
                Column(
                    modifier = Modifier.graphicsLayer {
                        alpha = titleAlpha
                        translationX = -16.dp.toPx() * searchProgress
                    }
                ) {
                    Text(
                        text = title,
                        style = AppText.titleSection,
                        fontSize = AppTopBarDefaults.secondaryTitleFontSize,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    if (!subtitle.isNullOrBlank()) {
                        Text(
                            text = subtitle,
                            style = AppText.caption,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            },
            actions = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.graphicsLayer {
                        alpha = actionsAlpha
                        val s = 1f - 0.12f * searchProgress
                        scaleX = s
                        scaleY = s
                    }
                ) {
                    if (showSearchAction) {
                        TopBarIconButton(
                            onClick = { onSearchExpandedChange(true) },
                            icon = Icons.Outlined.Search,
                            contentDescription = stringResource(R.string.common_search)
                        )
                    }
                    extraActions()
                }
            }
        )

        if (showSearchBar || searchProgress > 0.01f) {
            Row(
                modifier = Modifier
                    .matchParentSize()
                    .windowInsetsPadding(TopAppBarDefaults.windowInsets)
                    .height(64.dp)
                    .then(
                        if (showSearchBar) {
                            Modifier.clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = null,
                                onClick = {}
                            )
                        } else {
                            Modifier
                        }
                    )
                    .padding(start = 4.dp, end = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                TopBarIconButton(
                    onClick = closeSearch,
                    icon = Icons.Outlined.Close,
                    contentDescription = stringResource(R.string.common_cancel),
                    modifier = Modifier.graphicsLayer {
                        alpha = searchProgress
                        rotationZ = 45f * (1f - searchProgress)
                    }
                )
                Spacer(Modifier.width(4.dp))
                TopBarSearchPill(
                    query = query,
                    hint = searchHint,
                    autoFocus = searchExpanded && query.isEmpty(),
                    expandProgress = searchProgress,
                    onQueryChange = onQueryChange,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun TopBarSearchPill(
    query: String,
    hint: String,
    autoFocus: Boolean,
    expandProgress: Float,
    onQueryChange: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val cs = MaterialTheme.colorScheme
    val clearLabel = stringResource(R.string.common_clear)
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(autoFocus) {
        if (autoFocus) {
            delay(Motion.SHORT.toLong())
            focusRequester.requestFocus()
        }
    }
    val pillAlpha = (expandProgress * 4f).coerceIn(0f, 1f)
    val contentAlpha = ((expandProgress - 0.35f) / 0.65f).coerceIn(0f, 1f)

    BoxWithConstraints(
        modifier = modifier.height(34.dp),
        contentAlignment = Alignment.CenterEnd
    ) {
        val fullWidth = maxWidth
        val currentWidth = lerp(34.dp, fullWidth, expandProgress).coerceAtMost(fullWidth)
        Box(
            modifier = Modifier
                .width(currentWidth)
                .height(34.dp)
                .graphicsLayer { alpha = pillAlpha }
                .clip(CircleShape)
                .background(cs.surfaceContainerLow)
                .border(0.8.dp, cs.outlineVariant, CircleShape),
            contentAlignment = Alignment.CenterStart
        ) {
            Row(
                modifier = Modifier
                    .requiredWidth(fullWidth)
                    .fillMaxHeight()
                    .graphicsLayer { alpha = contentAlpha }
                    .padding(start = 12.dp, end = if (query.isNotEmpty()) 2.dp else 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    imageVector = Icons.Outlined.Search,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                    modifier = Modifier.size(16.dp)
                )
                Spacer(Modifier.width(8.dp))
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = cs.onSurface,
                        fontSize = AppText.bodySmall.fontSize,
                        lineHeight = AppText.bodySmall.lineHeight
                    ),
                    cursorBrush = SolidColor(cs.primary),
                    decorationBox = { inner ->
                        Box(contentAlignment = Alignment.CenterStart) {
                            if (query.isEmpty()) {
                                Text(
                                    text = hint,
                                    style = AppText.bodySmall,
                                    color = cs.onSurfaceVariant
                                )
                            }
                            inner()
                        }
                    },
                    modifier = Modifier
                        .weight(1f)
                        .focusRequester(focusRequester)
                )
                if (query.isNotEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxHeight()
                            .aspectRatio(1f)
                            .clip(CircleShape)
                            .semantics {
                                contentDescription = clearLabel
                                role = Role.Button
                            }
                            .clickable(
                                interactionSource = remember { MutableInteractionSource() },
                                indication = ripple(),
                                onClick = { onQueryChange("") }
                            ),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = "×",
                            style = AppText.body,
                            color = cs.onSurfaceVariant
                        )
                    }
                }
            }
        }
    }
}
