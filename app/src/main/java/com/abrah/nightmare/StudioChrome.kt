package com.abrah.nightmare

import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

internal object StudioChrome {
    val background = Color(0xff16191f)
    val panel = Color(0xff191c23)
    val well = Color(0xff22262f)
    val button = Color(0xff2a2f39)
    val divider = Color(0xff343944)
    val secondary = Color(0xffb6c1d1)
    val mint = Color(0xff86e4c8)
}

internal enum class StudioIcon(val path: String) {
    MENU("M3 6h18M3 12h13M3 18h18"),
    GRAPH("M3 3h7v7H3zM14 14h7v7h-7zM10 6h5q3 0 3 3v5M6 10v5q0 3 3 3h5"),
    NEXT("M9 6l6 6-6 6"), DOWN("M6 9l6 6 6-6"), BACK("M15 6l-6 6 6 6"),
    CLOSE(NodeAction.CLOSE.pathData), FIT(NodeAction.RESET.pathData),
    LOCK(NodeAction.LOCK.pathData), UNLOCK(NodeAction.UNLOCK.pathData),
    PLUS("M12 4v16M4 12h16"),
    PICTURE("M3 3h18v18H3zM3 16l6-6 5 5 3-3 4 4M16 7h1v1h-1z"),
    QUEUE("M3 6h2m4 0h12M3 12h2m4 0h12M3 18h2m4 0h12"),
    PLAY("M6 4v16l14-8z"),
    FOLDER("M2 5h7l3 3h10v12H2z"),
    MODELS("M2 7l10-5 10 5-10 5zM2 12l10 5 10-5M2 17l10 5 10-5"),
    PULSE("M2 12h5l3-9 4 18 3-9h5"),
    SETTINGS("M3 7h4m4 0h10M7 5h4v4H7zM3 17h10m4 0h4m-8-2h4v4h-4z"),
    GRID("M3 3h7v7H3zM14 3h7v7h-7zM3 14h7v7H3zM14 14h7v7h-7z")
}

@Composable internal fun StudioGlyph(icon: StudioIcon, dp: Int = 18, tint: Color = LocalContentColor.current) {
    val path = remember(icon) { PathParser().parsePathString(icon.path).toPath() }
    Canvas(Modifier.size(dp.dp)) {
        scale(size.width / 24f, pivot = Offset.Zero) {
            if (icon == StudioIcon.PLAY) drawPath(path, tint)
            else drawPath(path, tint, style = Stroke(1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable internal fun StudioSheet(
    title: String, close: () -> Unit, back: (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit
) {
    SafeDialog(back ?: close) {
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Surface(
                Modifier.widthIn(max = 540.dp).fillMaxWidth().padding(top = 12.dp),
                shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
                color = StudioChrome.panel, contentColor = Color.White
            ) {
                Column(Modifier.padding(horizontal = 16.dp)) {
                    Box(Modifier.align(Alignment.CenterHorizontally).padding(top = 10.dp)
                        .size(36.dp, 4.dp).background(StudioChrome.divider, RoundedCornerShape(2.dp)))
                    Row(Modifier.heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (back != null) IconButton(onClick = back, modifier = Modifier.semantics { contentDescription = "Back" }) {
                            StudioGlyph(StudioIcon.BACK)
                        } else StudioGlyph(StudioIcon.GRAPH, 21, MaterialTheme.colorScheme.primary)
                        Text(title, Modifier.weight(1f).padding(start = 10.dp), fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                        IconButton(onClick = close, modifier = Modifier.semantics { contentDescription = "Close" }) {
                            StudioGlyph(StudioIcon.CLOSE, 19, StudioChrome.secondary)
                        }
                    }
                    key(title) {
                        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(bottom = 16.dp),
                            content = content)
                    }
                }
            }
        }
    }
}

@Composable internal fun StudioSection(title: String, content: @Composable ColumnScope.() -> Unit) {
    Text(title.uppercase(), Modifier.padding(start = 3.dp, top = 12.dp, bottom = 8.dp),
        color = StudioChrome.secondary, fontSize = 11.sp, letterSpacing = 1.sp, fontWeight = FontWeight.SemiBold)
    Surface(shape = RoundedCornerShape(15.dp), color = StudioChrome.well, contentColor = Color.White) {
        Column(Modifier.fillMaxWidth(), content = content)
    }
}

@Composable internal fun StudioRow(
    title: String, icon: StudioIcon? = null, value: String = "", enabled: Boolean = true,
    action: () -> Unit
) {
    Row(Modifier.fillMaxWidth().clickable(enabled = enabled, role = Role.Button, onClick = action)
        .heightIn(min = 52.dp).padding(horizontal = 14.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (icon != null) StudioGlyph(icon, 18, StudioChrome.secondary)
        Text(title, Modifier.weight(1f), fontSize = 14.sp, lineHeight = 19.sp,
            color = if (enabled) Color.White else StudioChrome.secondary.copy(alpha = .5f))
        if (value.isNotEmpty()) Text(value, Modifier.widthIn(max = 110.dp), fontSize = 13.sp,
            color = StudioChrome.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        StudioGlyph(StudioIcon.NEXT, 14, StudioChrome.secondary)
    }
}
