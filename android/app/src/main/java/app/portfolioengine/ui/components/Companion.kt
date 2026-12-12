package app.portfolioengine.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.unit.dp

@Composable
fun GuideNote(title: String, detail: String, action: String, onClick: () -> Unit) {
    val blink = remember { Animatable(1f) }
    LaunchedEffect(title, detail) {
        blink.animateTo(.15f, tween(85))
        blink.animateTo(1f, tween(130))
    }
    AppCard(onClick = onClick) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Canvas(Modifier.size(56.dp)) {
                val r = size.minDimension / 2
                drawCircle(FeatureInk)
                rotate(-24f) {
                    val top = Offset(r * .1f, r * .72f)
                    val orbit = Size(r * 1.8f, r * .56f)
                    drawOval(FeatureSun, top, orbit, style = Stroke(1.dp.toPx()))
                    drawCircle(Color(0xFFFFAD6B), r * .55f)
                    drawCircle(FeatureSun, r * .48f, center - Offset(0f, r * .07f))
                    drawArc(Color.White, 0f, 180f, false, top, orbit, style = Stroke(1.dp.toPx()))
                }
                scale(1f, blink.value, pivot = Offset(r, r * .90f)) {
                    for (x in listOf(.92f, 1.17f)) {
                        drawLine(FeatureInk, Offset(r * x, r * .84f), Offset(r * x, r * .97f),
                            2.3.dp.toPx(), cap = StrokeCap.Round)
                    }
                }
                drawCircle(Color.White, 1.5.dp.toPx(), Offset(r * 1.48f, r * .39f))
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Muted(detail)
                Text("$action →", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}
