package com.vesper.tv.ui

import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import androidx.tv.material3.MaterialTheme
import androidx.tv.material3.darkColorScheme

/** Oscuro with Menta, from kodyfin.palette: the spike draws in one look; the themes come later. */
object Palette {
    val ground = Color(0xFF0A0B0E)
    val surface = Color(0xFF15171C)
    val text = Color(0xFFF4F5F7)
    val body = Color(0xFFC9CCD3)
    val meta = Color(0xFFA3A7B0)
    val accent = Color(0xFF5EE6B8)
    val glassTint = Color(0x59101318)
    val glassEdge = Color(0x1FF4F5F7)
    val track = Color(0x33F4F5F7)
}

object Type {
    val heroTitle = TextStyle(fontSize = 34.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
    val heroMeta = TextStyle(fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Palette.meta)
    val heroBody = TextStyle(fontSize = 16.sp, lineHeight = 22.sp, color = Palette.body)
    val rowTitle = TextStyle(fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
    val cardTitle = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = Palette.text)
    val cardMeta = TextStyle(fontSize = 12.sp, color = Palette.body)
}

@Composable
fun VesperTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            background = Palette.ground,
            surface = Palette.surface,
            onSurface = Palette.text,
            primary = Palette.accent,
            border = Palette.text,
        ),
        content = content,
    )
}
