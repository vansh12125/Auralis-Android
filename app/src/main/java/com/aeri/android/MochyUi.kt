package com.aeri.android

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.LibraryMusic
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Shared Mochy Music visual design system:
 * Pure AMOLED black canvas, soft #141416 rounded-pill cards, #26262A active pill
 * highlights, subtle 1dp hairline strokes, floating 4-tab pill bottom dock, and
 * edge-to-edge editorial typography.
 */
object MochyColors {
    val Bg = Color(0xFF000000)
    val Card = Color(0xFF141416)
    val CardElevated = Color(0xFF1C1C20)
    val PillActive = Color(0xFF28282D)
    val IconBadge = Color(0xFF252529)
    val DockBg = Color(0xEB0E0E10)
    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFA0A0A8)
    val TextMuted = Color(0xFF71717A)
    val Hairline = Color(0x14FFFFFF)
    val LightPillBg = Color(0xFFBDBDC2)
    val LightPillText = Color(0xFF0E0E10)
    val Danger = Color(0xFFFF6B6B)
}

/**
 * Circular 36dp header utility button matching Mochy's top-right profile/settings button.
 */
@Composable
fun MochyCircleIconButton(
    icon: ImageVector = Icons.Default.Person,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Dp = 36.dp,
    containerColor: Color = Color(0xCC222226),
    iconTint: Color = MochyColors.TextPrimary
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(CircleShape)
            .background(containerColor)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = contentDescription,
            tint = iconTint,
            modifier = Modifier.size(19.dp)
        )
    }
}

/**
 * Compact geometric brand play-triangle glyph for Mochy-style headers & active dock chrome.
 */
@Composable
fun MochyBrandMark(
    modifier: Modifier = Modifier,
    tint: Color = Color.White,
    size: Dp = 28.dp
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(9.dp))
            .border(BorderStroke(2.2.dp, tint), RoundedCornerShape(9.dp)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = Icons.Default.PlayArrow,
            contentDescription = "Auralis",
            tint = tint,
            modifier = Modifier.size(size * 0.62f)
        )
    }
}

/**
 * Borderless rounded-pill search input (`height = 48.dp`, `#161618` fill) shared across
 * Search, Library, and Settings screens.
 */
@Composable
fun MochyPillSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    imeAction: ImeAction = ImeAction.Search,
    onSubmit: (() -> Unit)? = null,
    trailing: @Composable (() -> Unit)? = null
) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(48.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(MochyColors.Card)
            .border(BorderStroke(1.dp, Color(0x0DFFFFFF)), RoundedCornerShape(24.dp))
            .padding(horizontal = 18.dp),
        contentAlignment = Alignment.CenterStart
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty()) {
                    Text(
                        text = placeholder,
                        color = MochyColors.TextMuted,
                        fontSize = 15.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                BasicTextField(
                    value = value,
                    onValueChange = onValueChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = MochyColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Normal
                    ),
                    cursorBrush = SolidColor(Color.White),
                    keyboardOptions = KeyboardOptions(imeAction = imeAction),
                    keyboardActions = KeyboardActions(
                        onSearch = { onSubmit?.invoke() },
                        onDone = { onSubmit?.invoke() }
                    ),
                    modifier = Modifier.fillMaxWidth()
                )
            }
            if (value.isNotEmpty()) {
                IconButton(
                    onClick = { onValueChange("") },
                    modifier = Modifier.size(30.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "Clear",
                        tint = MochyColors.TextSecondary,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
            if (trailing != null) {
                trailing()
            }
        }
    }
}

/**
 * Floating rounded pill bottom navigation dock (icon-only, 4 tabs: Home, Search, Library, Settings).
 * Supports both instant tap AND Mochy-style horizontal drag/swipe across the pill with
 * spring-stretched indicator edges rendered purely in `drawBehind` (zero drag recompositions).
 */
@Composable
fun MochyBottomNavBar(
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    val tabCount = 4
    val safeSelected = selectedIndex.coerceIn(0, tabCount - 1)
    val latestOnSelect = rememberUpdatedState(onSelect)
    val latestSelected = rememberUpdatedState(safeSelected)
    val haptics = LocalHapticFeedback.current
    val scope = rememberCoroutineScope()

    val leadPos = remember { Animatable(safeSelected.toFloat()) }
    val trailPos = remember { Animatable(safeSelected.toFloat()) }
    val lift = remember { Animatable(0f) }
    // Read strictly inside drawBehind during drags for zero recomposition & zero coroutine spam.
    val dragFrac = remember { mutableFloatStateOf(safeSelected.toFloat()) }
    var isCurrentlyDragging by remember { mutableIntStateOf(0) }
    var lastHapticTab by remember { mutableIntStateOf(safeSelected) }
    var draggingTab by remember { mutableIntStateOf(-1) }

    val leadSpring = remember { spring<Float>(dampingRatio = 0.78f, stiffness = 540f) }
    val trailSpring = remember { spring<Float>(dampingRatio = 0.86f, stiffness = 320f) }

    LaunchedEffect(safeSelected) {
        if (isCurrentlyDragging == 1) return@LaunchedEffect
        val target = safeSelected.toFloat()
        val mid = (leadPos.value + trailPos.value) / 2f
        val movingRight = target >= mid
        coroutineScope {
            if (movingRight) {
                launch { leadPos.animateTo(target, leadSpring) }
                launch { trailPos.animateTo(target, trailSpring) }
            } else {
                launch { trailPos.animateTo(target, leadSpring) }
                launch { leadPos.animateTo(target, trailSpring) }
            }
        }
    }

    Surface(
        color = MochyColors.DockBg,
        shape = RoundedCornerShape(32.dp),
        border = BorderStroke(1.dp, MochyColors.Hairline),
        shadowElevation = 10.dp,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp)
            .height(60.dp)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 6.dp, vertical = 6.dp)
                .pointerInput(tabCount) {
                    val slop = viewConfiguration.touchSlop
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        val width = size.width.toFloat().coerceAtLeast(1f)
                        val slotW = width / tabCount.toFloat()
                        fun indexAt(x: Float): Int = (x / slotW).toInt().coerceIn(0, tabCount - 1)
                        fun fracAt(x: Float): Float = ((x - slotW / 2f) / slotW).coerceIn(0f, (tabCount - 1).toFloat())

                        var totalDx = 0f
                        var isDragging = false
                        var targetTab = indexAt(down.position.x)
                        lastHapticTab = latestSelected.value
                        dragFrac.floatValue = latestSelected.value.toFloat()

                        scope.launch { lift.animateTo(0.45f, spring(stiffness = 620f)) }

                        try {
                            while (true) {
                                val event = awaitPointerEvent()
                                val change = event.changes.firstOrNull { it.id == down.id } ?: break
                                if (!change.pressed) {
                                    // Commit screen change strictly ONCE when the user releases finger.
                                    val finalTab = if (isDragging) targetTab else indexAt(change.position.x)
                                    val startFrac = if (isDragging) dragFrac.floatValue else leadPos.value
                                    isCurrentlyDragging = 0
                                    draggingTab = -1
                                    val target = finalTab.toFloat()
                                    scope.launch {
                                        leadPos.snapTo(startFrac)
                                        trailPos.snapTo(startFrac)
                                        launch { lift.animateTo(0f, spring(stiffness = 500f)) }
                                        val movingRight = target >= startFrac
                                        if (movingRight) {
                                            launch { leadPos.animateTo(target, leadSpring) }
                                            launch { trailPos.animateTo(target, trailSpring) }
                                        } else {
                                            launch { trailPos.animateTo(target, leadSpring) }
                                            launch { leadPos.animateTo(target, trailSpring) }
                                        }
                                    }
                                    if (finalTab != latestSelected.value) {
                                        latestOnSelect.value(finalTab)
                                    }
                                    break
                                }
                                val delta = change.positionChange()
                                totalDx += delta.x
                                if (!isDragging && abs(totalDx) > slop) {
                                    isDragging = true
                                    isCurrentlyDragging = 1
                                    scope.launch { lift.animateTo(1f, spring(stiffness = 520f)) }
                                }
                                if (isDragging) {
                                    change.consume()
                                    val frac = fracAt(change.position.x)
                                    dragFrac.floatValue = frac
                                    targetTab = frac.roundToInt().coerceIn(0, tabCount - 1)
                                    if (targetTab != draggingTab) {
                                        draggingTab = targetTab
                                    }
                                    if (targetTab != lastHapticTab) {
                                        lastHapticTab = targetTab
                                        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                    }
                                }
                            }
                        } finally {
                            isCurrentlyDragging = 0
                            draggingTab = -1
                            scope.launch { lift.animateTo(0f, spring(stiffness = 500f)) }
                        }
                    }
                }
                .drawBehind {
                    val slotW = size.width / tabCount.toFloat()
                    val leftEdge: Float
                    val rightEdge: Float
                    if (isCurrentlyDragging == 1) {
                        val f = dragFrac.floatValue
                        leftEdge = f
                        rightEdge = f
                    } else {
                        leftEdge = minOf(leadPos.value, trailPos.value)
                        rightEdge = maxOf(leadPos.value, trailPos.value)
                    }
                    val grow = lift.value * 2.5.dp.toPx()
                    val rectLeft = (leftEdge * slotW - grow).coerceAtLeast(0f)
                    val rectRight = ((rightEdge + 1f) * slotW + grow).coerceAtMost(size.width)
                    val rectW = (rectRight - rectLeft).coerceAtLeast(slotW * 0.6f)
                    val pillColor = MochyColors.PillActive.copy(alpha = (0.94f + 0.06f * lift.value).coerceAtMost(1f))
                    drawRoundRect(
                        color = pillColor,
                        topLeft = Offset(rectLeft, -grow * 0.35f),
                        size = Size(rectW, size.height + grow * 0.7f),
                        cornerRadius = CornerRadius(size.height / 2f + grow)
                    )
                }
        ) {
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                val items = listOf(
                    Triple(Icons.Filled.Home, Icons.Outlined.Home, "Home"),
                    Triple(Icons.Filled.Search, Icons.Filled.Search, "Search"),
                    Triple(Icons.Filled.LibraryMusic, Icons.Outlined.LibraryMusic, "Library"),
                    Triple(Icons.Filled.Settings, Icons.Outlined.Settings, "Settings")
                )
                val visualActive = if (draggingTab >= 0) draggingTab else safeSelected
                items.forEachIndexed { index, (activeIcon, inactiveIcon, desc) ->
                    val selected = visualActive == index
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = if (selected) activeIcon else inactiveIcon,
                            contentDescription = desc,
                            tint = if (selected) Color.White else MochyColors.TextSecondary,
                            modifier = Modifier.size(24.dp)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Segmented dark pill tab bar matching Mochy's Library filter (`All | Local | Cached | Imported`).
 */
@Composable
fun MochySegmentedPillTabs(
    labels: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .horizontalScroll(rememberScrollState())
            .clip(RoundedCornerShape(50))
            .background(MochyColors.Card)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        labels.forEachIndexed { index, label ->
            val selected = index == selectedIndex
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(if (selected) MochyColors.PillActive else Color.Transparent)
                    .clickable { onSelect(index) }
                    .padding(horizontal = 16.dp, vertical = 8.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = label,
                    color = if (selected) Color.White else MochyColors.TextSecondary,
                    fontSize = 13.sp,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    maxLines = 1
                )
            }
        }
    }
}

/**
 * Mood card data for Mochy's 2-column "Moods & moments" discovery grid on the Search screen.
 */
data class MochyMoodCategory(
    val title: String,
    val query: String,
    val startColor: Color,
    val endColor: Color,
    val tileAColor: Color,
    val tileBColor: Color
)

val defaultMochyMoods = listOf(
    MochyMoodCategory("Chill", "chill lo-fi music", Color(0xFF434C5C), Color(0xFF282D36), Color(0xFF6B8EA6), Color(0xFF9E5A3C)),
    MochyMoodCategory("Commute", "feel good drive music", Color(0xFF635A2C), Color(0xFF332E19), Color(0xFFD99AA5), Color(0xFF8C8C8C)),
    MochyMoodCategory("Energize", "workout hype songs", Color(0xFF635E38), Color(0xFF32301E), Color(0xFF5D3A8C), Color(0xFFF28F3B)),
    MochyMoodCategory("Feel good", "happy upbeat pop hits", Color(0xFF43634B), Color(0xFF233328), Color(0xFFD9A6A6), Color(0xFFB3864E)),
    MochyMoodCategory("Focus", "deep focus instrumental", Color(0xFF424247), Color(0xFF232326), Color(0xFF3E6F78), Color(0xFFB56E2E)),
    MochyMoodCategory("Gaming", "gaming electronic bass", Color(0xFF333338), Color(0xFF1D1D21), Color(0xFF7B3FA0), Color(0xFF3B7DD8)),
    MochyMoodCategory("Party", "party dance club hits", Color(0xFF544675), Color(0xFF2D253E), Color(0xFFC25B3A), Color(0xFFE5C428)),
    MochyMoodCategory("Romance", "romantic love songs", Color(0xFF613030), Color(0xFF341A1A), Color(0xFFB98E9E), Color(0xFF4A6FA5)),
    MochyMoodCategory("Sad", "sad emotional acoustic", Color(0xFF424040), Color(0xFF242222), Color(0xFF8A4B3A), Color(0xFFA6988D)),
    MochyMoodCategory("Sleep", "calm ambient sleep music", Color(0xFF43365C), Color(0xFF231C30), Color(0xFF6B6B73), Color(0xFF2F323B))
)

@Composable
fun MochyMoodCard(
    mood: MochyMoodCategory,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Box(
        modifier = modifier
            .height(78.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(
                Brush.horizontalGradient(listOf(mood.startColor, mood.endColor))
            )
            .clickable(onClick = onClick)
    ) {
        // Two small overlapping tilted squares mimicking Mochy's stacked playlist collage
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .offset(x = (-30).dp, y = (-2).dp)
                .size(44.dp)
                .rotate(-14f)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    Brush.linearGradient(
                        listOf(mood.tileAColor, mood.tileAColor.copy(alpha = 0.65f))
                    )
                )
        )
        Box(
            modifier = Modifier
                .align(Alignment.CenterEnd)
                .offset(x = (-6).dp, y = 8.dp)
                .size(44.dp)
                .rotate(8f)
                .clip(RoundedCornerShape(10.dp))
                .background(
                    Brush.linearGradient(
                        listOf(mood.tileBColor, mood.tileBColor.copy(alpha = 0.72f))
                    )
                )
                .border(BorderStroke(1.dp, Color.White.copy(alpha = 0.16f)), RoundedCornerShape(10.dp))
        )
        Text(
            text = mood.title,
            color = Color.White,
            fontSize = 15.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .align(Alignment.CenterStart)
                .padding(start = 14.dp, end = 64.dp)
        )
    }
}

/**
 * Large rounded pill-card row matching Mochy's Settings screen entries (`Audio Lab`, `App behaviour`, etc.).
 */
@Composable
fun MochySettingsCardRow(
    icon: ImageVector,
    title: String,
    subtitle: String? = null,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MochyColors.Card,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, Color(0x0DFFFFFF)),
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .clickable(onClick = onClick)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(CircleShape)
                    .background(MochyColors.IconBadge),
                contentAlignment = Alignment.Center
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(22.dp)
                )
            }
            Spacer(Modifier.width(16.dp))
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = title,
                    color = Color.White,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (!subtitle.isNullOrBlank()) {
                    Text(
                        text = subtitle,
                        color = MochyColors.TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }
    }
}
