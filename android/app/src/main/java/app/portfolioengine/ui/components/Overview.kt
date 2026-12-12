package app.portfolioengine.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

val FeatureSun = Color(0xFFFFCB91)
val FeatureMuted = Color(0xFFE1DDF9)
val FeatureInk = Color(0xFF201938)

/** Keeps reading widths comfortable on larger displays while making the full column scrollable. */
@Composable
fun OverviewColumn(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Box(modifier.fillMaxWidth(), contentAlignment = Alignment.TopCenter) {
        Column(
            Modifier.widthIn(max = 640.dp).fillMaxWidth().padding(horizontal = 16.dp),
            content = content,
        )
    }
}

@Composable
fun OverviewHeader(
    title: String,
    detail: String? = null,
    action: @Composable (() -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().padding(top = 14.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(title, style = MaterialTheme.typography.headlineMedium, modifier = Modifier.semantics { heading() })
            if (detail != null) Muted(detail)
        }
        action?.invoke()
    }
}

@Composable
fun IconTile(icon: ImageVector, modifier: Modifier = Modifier) {
    Surface(
        modifier = modifier.size(40.dp),
        shape = RoundedCornerShape(13.dp),
        color = MaterialTheme.colorScheme.primaryContainer,
        contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(20.dp))
        }
    }
}

@Composable
fun FeaturePanel(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(28.dp),
        color = FeatureInk,
        contentColor = Color.White,
    ) {
        Box(Modifier.background(Brush.linearGradient(listOf(FeatureInk, Color(0xFF40336E))))) {
            Canvas(Modifier.matchParentSize()) {
                val center = Offset(size.width, 0f)
                repeat(13) { i ->
                    drawCircle(FeatureSun.copy(alpha = 0.12f - i * 0.008f),
                        (36 + 9 * i).dp.toPx(), center, style = Stroke(1.dp.toPx()))
                }
            }
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp), content = content)
        }
    }
}

@Composable
fun FeatureLabel(text: String, icon: ImageVector, color: Color = FeatureSun) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(32.dp).background(color.copy(alpha = 0.15f), CircleShape), contentAlignment = Alignment.Center) {
            Icon(icon, contentDescription = null, tint = color, modifier = Modifier.size(18.dp))
        }
        Text(text, color = color, style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
    }
}

/** A decorative landscape, always below the text. Its silhouette is independent of returns. */
@Composable
fun Horizon(content: @Composable ColumnScope.() -> Unit) {
    Surface(
        Modifier.fillMaxWidth(), shape = RoundedCornerShape(26.dp),
        color = FeatureInk, contentColor = Color.White,
    ) {
        Column(Modifier.background(Brush.verticalGradient(listOf(FeatureInk, Color(0xFF413670))))) {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 18.dp), content = content)
            Canvas(Modifier.fillMaxWidth().height(84.dp)) {
                val w = size.width
                val h = size.height
                val sun = Offset(w * .73f, h * .48f)
                drawRect(Brush.verticalGradient(
                    0f to Color.Transparent, .42f to Color(0xFF8E69A8),
                    .72f to Color(0xFFFFAE8D), 1f to Color(0xFFFFCC96),
                ))
                drawCircle(Brush.radialGradient(listOf(Color(0xFFFFA55D), Color.Transparent),
                    center = sun, radius = h * .96f), h * .96f, sun)
                for (r in listOf(.36f, .46f)) {
                    drawCircle(FeatureSun.copy(alpha = .38f), h * r, sun, style = Stroke(.7.dp.toPx()))
                }
                drawCircle(Color(0xFFFFE6A8), h * .285f, sun)
                // Scattered stars, then three ridgelines framing a narrow lake.
                repeat(22) { i ->
                    val pt = Offset(w * ((i * 37 + 4) % 100) / 100, h * ((i * 13 + 3) % 36) / 100)
                    drawCircle(Color.White.copy(alpha = .65f), (if (i % 5 == 0) 1f else .55f).dp.toPx(), pt)
                }
                fun ridge(color: Long, vararg points: Pair<Float, Float>) {
                    val path = Path().apply {
                        moveTo(0f, h)
                        points.forEach { (x, y) -> lineTo(x * w, y * h) }
                        lineTo(w, h)
                        close()
                    }
                    drawPath(path, Color(color))
                }
                ridge(0xFF946B99, 0f to .42f, .15f to .54f, .27f to .32f, .36f to .52f,
                    .42f to .46f, .54f to .61f, .60f to .52f, .73f to .72f, .86f to .50f, 1f to .40f)
                ridge(0xFF5D4B85, 0f to .25f, .08f to .32f, .18f to .51f, .23f to .48f,
                    .34f to .66f, .47f to .55f, .64f to .73f, .78f to .73f, .93f to .39f, 1f to .44f)
                drawRect(Brush.horizontalGradient(listOf(Color(0xFF6E5796), Color(0xFFFFB998), Color(0xFF8A699D)),
                    startX = w * .47f, endX = w * .99f), Offset(0f, .73f * h), Size(w, .27f * h))
                repeat(8) { i ->
                    val x = sun.x + ((i * 7 % 5) - 2) * 2.dp.toPx()
                    val y = (.75f + i * .032f) * h
                    val dx = (13 - i).dp.toPx()
                    drawLine(Color(0xFFFFE6A8), Offset(x - dx, y), Offset(x + dx, y), 1.dp.toPx())
                }
                ridge(0xFF302753, 0f to .47f, .13f to .59f, .23f to .73f, .39f to .75f,
                    .58f to .9f, .7f to 1f, .75f to 1f, .9f to .73f, 1f to .58f)
                ridge(0xFF1C1836, 0f to .73f, .19f to .85f, .32f to .87f, .49f to 1f,
                    .81f to 1f, .96f to .80f, 1f to .78f)
            }
        }
    }
}
