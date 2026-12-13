package app.portfolioengine.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.*
import androidx.compose.ui.unit.dp
import app.portfolioengine.model.Sector
import kotlin.math.cos
import kotlin.math.sin

val OrbitInk = Color(0xFF11152F)
val StarGold = Color(0xFFFFD677)
val Ice = Color(0xFF87F5E1)
val Suits = listOf(
    "Sunrise" to Color(0xFFFFAA66), "Glacier" to Ice, "Iris" to Color(0xFFB6A1FF),
    "Coral" to Color(0xFFFF839D), "Lagoon" to Color(0xFF7FCCFF),
    "Lime" to Color(0xFFCBF785), "Starlight" to StarGold,
)
val Sector.tint get() = Suits[ordinal + 1].second

private fun DrawScope.spark(p: Offset, r: Float, tint: Color) {
    drawPath(Path().apply {
        moveTo(p.x, p.y - r)
        for (i in 1..7) {
            val a = Math.PI * (i - 2) / 4
            val length = if (i % 2 == 0) r else r * .32f
            lineTo(p.x + length * cos(a).toFloat(), p.y + length * sin(a).toFloat())
        }
        close()
    }, tint)
}

/** Indigo night side of the sunrise landscape. Decoration stays behind the content. */
@Composable
fun NightSky(
    modifier: Modifier = Modifier,
    tint: Color = Ice,
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(modifier.fillMaxWidth(), RoundedCornerShape(26.dp), color = OrbitInk, contentColor = Color.White) {
        Box(Modifier.background(Brush.linearGradient(listOf(OrbitInk, Color(0xFF312966), Color(0xFF212052))))) {
            Canvas(Modifier.matchParentSize()) {
                val w = size.width
                val h = size.height
                val sun = Offset(w * .88f, h * .2f)
                drawCircle(Brush.radialGradient(listOf(tint.copy(.21f), Color.Transparent), sun, w * .5f), w * .5f, sun)
                repeat(48) { i ->
                    val p = Offset((i * 71 + 3) % 101 * w / 101f, (i * i * 19 + 7) % 97 * h / 97f)
                    if (i % 7 == 0) spark(p, 3.dp.toPx(), tint.copy(.55f))
                    else drawCircle(Color.White.copy(.32f), (.4f + i % 3 * .25f).dp.toPx(), p)
                }
                val r = w * 1.15f
                val planet = Offset(w * .72f, h + r - 17.dp.toPx())
                for (i in 3 downTo 1) drawCircle(tint.copy(.045f), r + i * 4.dp.toPx(), planet)
                drawCircle(tint.copy(.17f), r, planet)
                drawCircle(tint.copy(.44f), r, planet, style = Stroke(1.dp.toPx()))
            }
            Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

private fun DrawScope.block(x: Float, y: Float, w: Float, h: Float, radius: Float, c: Color) =
    drawRoundRect(c, Offset(x, y), Size(w, h), CornerRadius(radius))

/** A tiny, jointed space suit. The visor, boots, helmet and jet are painted independently. */
@Composable
fun Pilot(modifier: Modifier, paint: Color, celebrate: Boolean = false) {
    val arrival = remember { Animatable(0f) }
    val blink = remember { Animatable(1f) }
    LaunchedEffect(paint, celebrate) {
        arrival.snapTo(0f)
        arrival.animateTo(1f, tween(if (celebrate) 460 else 320))
        blink.animateTo(.08f, tween(75))
        blink.animateTo(1f, tween(105))
    }
    Canvas(modifier) {
        val s = size.minDimension / 120f
        val blue = Color(0xFF626497)
        val shell = Color(0xFFF8F6FF)
        val shade = Color(0xFFC0C9EB)
        scale(s, s, Offset.Zero) {
            val t = arrival.value
            if (celebrate) repeat(12) { i ->
                rotate(i * 30f, Offset(60f, 60f)) {
                    spark(Offset(60f, 32f - 30f * t), 4f * t, if (i % 2 == 0) StarGold else Ice)
                }
            }
            rotate(9f + (1 - t) * 18, Offset(60f, 60f)) {
                translate(0f, (1 - t) * 9) {
                    for (x in listOf(44f, 70f)) {
                        drawOval(paint.copy(.28f), Offset(x - 3, 86f), Size(18f, 30f))
                        drawOval(StarGold, Offset(x + 1, 89f), Size(10f, 21f))
                        drawOval(shell, Offset(x + 4, 89f), Size(4f, 14f))
                        block(x - 3, 73f, 18f, 22f, 6f, blue)
                        block(x - 4, 79f, 20f, 12f, 5f, shade)
                    }
                    for (side in listOf(-1f, 1f)) {
                        val x = 60f + 22f * side
                        rotate(side * if (celebrate || side > 0) -126f + 26f * t else -36f, Offset(x, 59f)) {
                            block(x - 8, 56f, 16f, 27f, 8f, shade)
                            block(x - 8, 68f, 16f, 6f, 1f, blue)
                            drawCircle(paint, 8f, Offset(x, 79f))
                        }
                    }
                    block(36f, 48f, 48f, 37f, 15f, shade)
                    block(38f, 49f, 44f, 30f, 13f, shell)
                    block(48f, 61f, 24f, 15f, 4f, blue)
                    block(50f, 63f, 20f, 10f, 3f, OrbitInk)
                    drawCircle(Ice, 2.6f, Offset(55f, 68f))
                    block(61f, 66f, 6f, 4f, 1f, paint)
                    drawLine(shade, Offset(33f, 35f), Offset(27f, 13f), 3f)
                    drawCircle(paint, 5f, Offset(27f, 12f))
                    block(17f, 28f, 86f, 22f, 9f, paint)
                    block(23f, 9f, 74f, 53f, 26f, shade)
                    block(23f, 6f, 74f, 52f, 26f, shell)
                    block(30f, 14f, 60f, 39f, 19f, paint)
                    block(32f, 16f, 56f, 35f, 18f, OrbitInk)
                    block(40f, 20f, 19f, 4f, 2f, blue.copy(.55f))
                    for (x in listOf(51f, 72f)) {
                        scale(1f, blink.value, pivot = Offset(x, 34f)) {
                            block(x - 3, 28f, 6f, 12f, 3f, Ice)
                        }
                    }
                    drawArc(Ice, 25f, 130f, false, Offset(56f, 36f), Size(11f, 8f), style = Stroke(2f, cap = StrokeCap.Round))
                    spark(Offset(92f, 14f), 7f, StarGold)
                }
            }
        }
    }
}

/** One hand-drawn patch per sector. Reused for the quest trail, inventory and rewards. */
@Composable
fun Patch(sector: Sector, modifier: Modifier, earned: Boolean = true) {
    Canvas(modifier) {
        val c = if (earned) sector.tint else Color(0xFF9C9CB9)
        val r = size.minDimension * .5f
        val line = Stroke(r * .09f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        drawCircle(OrbitInk, r)
        drawCircle(c.copy(.16f), r * .93f)
        drawCircle(c.copy(.68f), r * .91f, style = Stroke(r * .035f))
        fun p(x: Float, y: Float) = center + Offset(x * r, y * r)
        fun polygon(points: List<Offset>) = Path().apply {
            moveTo(points[0].x, points[0].y)
            for (pt in points.drop(1)) lineTo(pt.x, pt.y)
            close()
        }
        when (sector) {
            Sector.SUIT -> {
                val shield = polygon(listOf(p(0f,-.63f), p(.51f,-.42f), p(.42f,.26f), p(0f,.62f), p(-.42f,.26f), p(-.51f,-.42f)))
                drawPath(shield, c.copy(.33f))
                drawPath(shield, c, style = line)
                drawLine(c, p(0f,-.27f), p(0f,.21f), r * .14f)
                drawLine(c, p(-.24f,-.03f), p(.24f,-.03f), r * .14f)
            }
            Sector.TIME -> {
                repeat(3) { i ->
                    val a = .6f - .17f * i
                    drawArc(c, 100f + i * 80, 255f, false, p(-a,-a), Size(2*r*a,2*r*a), style = line)
                }
                spark(center, r * .18f, Color.White)
            }
            Sector.CHART -> rotate(-22f) {
                drawCircle(c, r * .41f)
                drawOval(c, p(-.72f,-.2f), Size(r * 1.44f, r * .4f), style = line)
                drawArc(OrbitInk, 54f, 72f, false, p(-.72f,-.2f), Size(r * 1.44f,r * .4f), style = line)
                spark(p(.45f,-.45f), .2f*r, Color.White)
            }
            Sector.COURSE -> rotate(33f) {
                drawPath(polygon(listOf(p(0f,-.68f), p(.35f,.45f), p(0f,.21f), p(-.35f,.45f))), c)
                drawPath(polygon(listOf(p(0f,-.68f), p(0f,.21f), p(-.35f,.45f))), Color.White.copy(.5f))
                drawLine(c,p(0f,.42f),p(0f,.59f),r * .09f,StrokeCap.Round)
            }
            Sector.VAULT -> {
                for (i in -1..1) {
                    val y = i * .27f
                    val d = polygon(listOf(p(0f,y-.26f),p(.56f,y),p(0f,y+.26f),p(-.56f,y)))
                    drawPath(d, c.copy(.28f))
                    drawPath(d, c, style = line)
                }
            }
            Sector.SIGNAL -> {
                drawCircle(c, r * .22f)
                for (i in 0..1) for (a in listOf(-48f,132f)) {
                    val d = .43f + i * .22f
                    drawArc(c,a,96f,false,p(-d,-d),Size(2*d*r,2*d*r),style = line)
                }
            }
        }
    }
}
