package com.personal.invoicekeeper

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathBuilder
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// ============================================================================
// Theme
// ============================================================================

// Orange + cream, taken from the mascot icon. Category chips use teal (tertiary) so they stand out.
private val LightColors = lightColorScheme(
    primary = Color(0xFFE2660C),            // mascot orange, a touch darker so white text stays readable
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFFE2CC),
    onPrimaryContainer = Color(0xFF4A1F00),
    secondaryContainer = Color(0xFFF3E9DC),
    onSecondaryContainer = Color(0xFF2B2118),
    tertiaryContainer = Color(0xFFD5EFEA),
    onTertiaryContainer = Color(0xFF0F4A42),
    background = Color(0xFFFAF6EF),         // mascot cream
    surface = Color(0xFFFFFFFF),
    surfaceVariant = Color(0xFFF2ECE3),
    onSurfaceVariant = Color(0xFF6E6458),
    outlineVariant = Color(0xFFE6DDD0),
    errorContainer = Color(0xFFFFE3E0),
    onErrorContainer = Color(0xFF7A1410),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFFFFB68A),
    onPrimary = Color(0xFF4F2500),
    primaryContainer = Color(0xFF7A3A0B),
    onPrimaryContainer = Color(0xFFFFDCC6),
    tertiaryContainer = Color(0xFF1F4D46),
    onTertiaryContainer = Color(0xFFB8EDE3),
)

@Composable
fun AppTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors, content = content)
}

// ============================================================================
// Icons (simple geometric shapes; the core icon set has no QR/receipt/folder)
// ============================================================================

private fun icon(name: String, evenOdd: Boolean = false, block: PathBuilder.() -> Unit): ImageVector =
    ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        .path(fill = SolidColor(Color.Black), pathFillType = if (evenOdd) PathFillType.EvenOdd else PathFillType.NonZero, pathBuilder = block)
        .build()

private fun PathBuilder.rect(x: Float, y: Float, w: Float, h: Float) {
    moveTo(x, y); horizontalLineTo(x + w); verticalLineTo(y + h); horizontalLineTo(x); close()
}

object AppIcons {
    val Qr: ImageVector = icon("qr", evenOdd = true) {
        for ((x, y) in listOf(3f to 3f, 14f to 3f, 3f to 14f)) {
            rect(x, y, 7f, 7f); rect(x + 1.6f, y + 1.6f, 3.8f, 3.8f); rect(x + 2.6f, y + 2.6f, 1.8f, 1.8f)
        }
        rect(14f, 14f, 2.5f, 2.5f); rect(18.5f, 14f, 2.5f, 2.5f); rect(16.2f, 16.3f, 2.5f, 2.5f)
        rect(14f, 18.5f, 2.5f, 2.5f); rect(18.5f, 18.5f, 2.5f, 2.5f)
    }

    val Receipt: ImageVector = icon("receipt", evenOdd = true) {
        // zig-zag bottom slip
        moveTo(5f, 2f); lineTo(19f, 2f); lineTo(19f, 22f); lineTo(16.7f, 20.5f); lineTo(14.3f, 22f)
        lineTo(12f, 20.5f); lineTo(9.7f, 22f); lineTo(7.3f, 20.5f); lineTo(5f, 22f); close()
        rect(8f, 6f, 8f, 1.6f); rect(8f, 9.5f, 8f, 1.6f); rect(8f, 13f, 5f, 1.6f)
    }

    val Folder: ImageVector = icon("folder") {
        moveTo(2f, 5f); lineTo(9f, 5f); lineTo(11f, 7f); lineTo(22f, 7f); lineTo(22f, 19f); lineTo(2f, 19f); close()
    }

    val Image: ImageVector = icon("image", evenOdd = true) {
        rect(3f, 4f, 18f, 16f); rect(4.8f, 5.8f, 14.4f, 12.4f)
        moveTo(6f, 17f); lineTo(10f, 11.5f); lineTo(13f, 15f); lineTo(15f, 12.5f); lineTo(18f, 17f); close()
    }

    val Bolt: ImageVector = icon("bolt") {
        moveTo(13f, 2f); lineTo(5f, 13.5f); lineTo(11f, 13.5f); lineTo(10f, 22f); lineTo(19f, 9.5f); lineTo(13f, 9.5f); close()
    }

    val Download: ImageVector = icon("download") {
        rect(11f, 3f, 2f, 10f)
        moveTo(6.5f, 10f); lineTo(12f, 16f); lineTo(17.5f, 10f); close()
        rect(4f, 18f, 16f, 2f)
    }
}

// ============================================================================
// Small building blocks
// ============================================================================

/** Rounded label, as used for categories and states. */
@Composable
fun Tag(text: String, container: Color, content: Color, modifier: Modifier = Modifier) {
    Surface(color = container, contentColor = content, shape = RoundedCornerShape(6.dp), modifier = modifier) {
        Text(
            text, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
        )
    }
}

private val avatarColors = listOf(
    Color(0xFFE8DEFF) to Color(0xFF4A2A9C), Color(0xFFD8F0E4) to Color(0xFF1C6B45),
    Color(0xFFFFE6D1) to Color(0xFF8A4B12), Color(0xFFDDEBFF) to Color(0xFF1D4F91),
    Color(0xFFFFDDE6) to Color(0xFF8F2145), Color(0xFFE9F0C8) to Color(0xFF4F5E12),
)

/** Store initial in a tinted circle (no logos); the colour is stable per name. */
@Composable
fun Avatar(name: String, size: Dp = 44.dp) {
    val (bg, fg) = avatarColors[(name.hashCode() and 0x7fffffff) % avatarColors.size]
    Surface(color = bg, contentColor = fg, shape = CircleShape, modifier = Modifier.size(size)) {
        Box(contentAlignment = Alignment.Center) {
            Text(name.firstOrNull { it.isLetterOrDigit() }?.uppercase() ?: "?", fontWeight = FontWeight.SemiBold, fontSize = 18.sp)
        }
    }
}
