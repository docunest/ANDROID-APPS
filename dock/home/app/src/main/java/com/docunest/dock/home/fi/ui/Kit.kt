package com.docunest.dock.home.fi.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil.compose.AsyncImage
import com.docunest.dock.home.fi.domain.Title

object Ink {
    val bg = Color(0xFF101114); val card = Color(0xFF1C1E23); val line = Color(0xFF34373F)
    val text = Color(0xFFF0F1F3); val dim = Color(0xFFA5AAB4); val accent = Color(0xFFF2B544); val bad = Color(0xFFFF9A8C); val good = Color(0xFF9FD8A4)
}

/** Tap or remote's OK, with a frame that shows where the remote is. */
fun Modifier.press(on: Boolean = true, radius: Dp = 10.dp, f: () -> Unit) = composed {
    val s = remember { MutableInteractionSource() }; val focus by s.collectIsFocusedAsState()
    clip(RoundedCornerShape(radius)).clickable(s, androidx.compose.material3.ripple(), on, role = Role.Button, onClick = f).then(if (focus) Modifier.border(3.dp, Color.White, RoundedCornerShape(radius)) else Modifier)
}

@Composable fun T(s: String, m: Modifier = Modifier, size: TextUnit = 16.sp, color: Color = Ink.text, bold: Boolean = false, lines: Int = Int.MAX_VALUE) =
    Text(s, m, color, size, fontWeight = if (bold) FontWeight.SemiBold else null, maxLines = lines, overflow = TextOverflow.Ellipsis, lineHeight = size * 1.35f)
@Composable fun H1(s: String) = T(s, Modifier.padding(top = 12.dp, bottom = 8.dp), 28.sp, bold = true)
@Composable fun H2(s: String) = T(s, Modifier.padding(top = 18.dp, bottom = 8.dp), 20.sp, bold = true)
@Composable fun Hint(s: String, color: Color = Ink.dim) = T(s, Modifier.padding(vertical = 6.dp), 15.sp, color)

@Composable fun Btn(s: String, m: Modifier = Modifier, on: Boolean = true, main: Boolean = false, sel: Boolean = false, f: () -> Unit) = Box(
    m.heightIn(min = 48.dp).background(if (main) Ink.accent.copy(alpha = if (on) 1f else 0.4f) else Ink.card, RoundedCornerShape(10.dp)).border(1.dp, if (sel) Ink.accent else Ink.line, RoundedCornerShape(10.dp)).press(on, f = f).padding(horizontal = 16.dp, vertical = 10.dp), Alignment.Center,
) { T(s, bold = true, color = if (main) Ink.bg else if (!on) Ink.dim else if (sel) Ink.accent else Ink.text) }

@Composable fun Chip(s: String, sel: Boolean, f: () -> Unit) = Box(
    Modifier.height(44.dp).background(if (sel) Ink.accent else Ink.card, RoundedCornerShape(22.dp)).press(radius = 22.dp, f = f).padding(horizontal = 16.dp), Alignment.Center,
) { T(s, size = 15.sp, color = if (sel) Ink.bg else Ink.text, bold = sel) }

@Composable fun Picture(url: String, m: Modifier) = Box(m.clip(RoundedCornerShape(8.dp)).background(Ink.card)) { if (url.isNotEmpty()) AsyncImage(url, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop) }

@Composable fun Poster(t: Title, sub: String? = null, part: Float = 0f, tag: String? = null, m: Modifier = Modifier, f: () -> Unit) = Column(m.press(radius = 8.dp, f = f)) {
    Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f)) {
        Picture(t.poster, Modifier.fillMaxSize())
        if (tag != null) T(tag, Modifier.align(Alignment.BottomStart).fillMaxWidth().background(Color(0xD9101114)).padding(6.dp, 3.dp), 12.sp, Ink.accent, true)
        if (part > 0) Box(Modifier.align(Alignment.BottomStart).fillMaxWidth(part.coerceIn(0f, 1f)).height(4.dp).background(Ink.accent))
    }
    T(t.name, Modifier.padding(4.dp, 6.dp, 4.dp, 0.dp), 15.sp, bold = true, lines = 2)
    T(sub ?: listOfNotNull(t.year?.toString(), if (t.series) "series" else null, t.rating?.let { "%.1f".format(java.util.Locale.US, it) }).joinToString(" · "), Modifier.padding(4.dp, 0.dp, 4.dp, 6.dp), 13.sp, Ink.dim, lines = 2)
}
