package app.plowmap.driver.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.plowmap.core.ManeuverIcon
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Draws a maneuver arrow or symbol, sized for a glance from the driver's seat. */
@Composable
fun ManeuverGlyph(
    icon: ManeuverIcon,
    color: Color,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 72.dp,
) {
    val semanticsModifier = if (contentDescription != null) {
        Modifier.semantics { this.contentDescription = contentDescription }
    } else {
        Modifier
    }
    Canvas(modifier = modifier.size(size).then(semanticsModifier)) {
        val stroke = this.size.minDimension * 0.12f
        when (icon) {
            ManeuverIcon.STRAIGHT -> turnArrow(0f, color, stroke)
            ManeuverIcon.SLIGHT_RIGHT -> turnArrow(45f, color, stroke)
            ManeuverIcon.RIGHT -> turnArrow(90f, color, stroke)
            ManeuverIcon.SHARP_RIGHT -> turnArrow(135f, color, stroke)
            ManeuverIcon.SLIGHT_LEFT -> mirrored { turnArrow(45f, color, stroke) }
            ManeuverIcon.LEFT -> mirrored { turnArrow(90f, color, stroke) }
            ManeuverIcon.SHARP_LEFT -> mirrored { turnArrow(135f, color, stroke) }
            ManeuverIcon.UTURN -> uTurn(color, stroke)
            ManeuverIcon.DEPART -> depart(color, stroke)
            ManeuverIcon.ARRIVE -> arrive(color, stroke)
            ManeuverIcon.BLADE_DOWN -> blade(color, stroke, down = true)
            ManeuverIcon.BLADE_UP -> blade(color, stroke, down = false)
            ManeuverIcon.REFILL -> refill(color, stroke)
        }
    }
}

private inline fun DrawScope.mirrored(block: DrawScope.() -> Unit) {
    scale(scaleX = -1f, scaleY = 1f, pivot = center) { block() }
}

/** Unit vector for an angle measured clockwise from straight up. */
private fun direction(angleDeg: Float): Offset {
    val rad = angleDeg * PI.toFloat() / 180f
    return Offset(sin(rad), -cos(rad))
}

/** A line from [from] to [tip] ending in a solid arrowhead. */
private fun DrawScope.arrow(from: Offset, tip: Offset, color: Color, stroke: Float) {
    val delta = tip - from
    val length = delta.getDistance()
    if (length == 0f) return
    val dir = delta / length
    val normal = Offset(-dir.y, dir.x)
    val headLength = stroke * 2.2f
    val headHalfWidth = stroke * 1.6f
    val base = tip - dir * headLength
    drawLine(color, from, base, strokeWidth = stroke, cap = StrokeCap.Round)
    val head = Path().apply {
        moveTo(tip.x, tip.y)
        lineTo(base.x + normal.x * headHalfWidth, base.y + normal.y * headHalfWidth)
        lineTo(base.x - normal.x * headHalfWidth, base.y - normal.y * headHalfWidth)
        close()
    }
    drawPath(head, color)
}

/** Stem up from the bottom to the centre, then out at [angleDeg] (0 = straight, 90 = right). */
private fun DrawScope.turnArrow(angleDeg: Float, color: Color, stroke: Float) {
    val w = size.width
    val h = size.height
    val start = Offset(w * 0.5f, h * 0.94f)
    val turn = Offset(w * 0.5f, if (angleDeg == 0f) h * 0.5f else h * 0.55f)
    if (angleDeg == 0f) {
        arrow(start, Offset(w * 0.5f, h * 0.06f), color, stroke)
        return
    }
    drawLine(color, start, turn, strokeWidth = stroke, cap = StrokeCap.Round)
    val reach = if (angleDeg > 100f) w * 0.36f else w * 0.42f
    arrow(turn, turn + direction(angleDeg) * reach, color, stroke)
}

/** Up the right side, over the top and down the left: a turn-around. */
private fun DrawScope.uTurn(color: Color, stroke: Float) {
    val w = size.width
    val h = size.height
    val radius = w * 0.2f
    val centre = Offset(w * 0.5f, h * 0.38f)
    drawLine(color, Offset(centre.x + radius, h * 0.94f), Offset(centre.x + radius, centre.y), strokeWidth = stroke, cap = StrokeCap.Round)
    drawArc(
        color = color,
        startAngle = 180f,
        sweepAngle = 180f,
        useCenter = false,
        topLeft = Offset(centre.x - radius, centre.y - radius),
        size = Size(radius * 2, radius * 2),
        style = Stroke(width = stroke, cap = StrokeCap.Butt),
    )
    arrow(Offset(centre.x - radius, centre.y), Offset(centre.x - radius, h * 0.8f), color, stroke)
}

/** A start dot with an arrow leaving it. */
private fun DrawScope.depart(color: Color, stroke: Float) {
    val w = size.width
    val h = size.height
    drawCircle(color, radius = stroke * 1.3f, center = Offset(w * 0.5f, h * 0.86f))
    arrow(Offset(w * 0.5f, h * 0.74f), Offset(w * 0.5f, h * 0.08f), color, stroke)
}

/** A finish flag. */
private fun DrawScope.arrive(color: Color, stroke: Float) {
    val w = size.width
    val h = size.height
    drawLine(color, Offset(w * 0.3f, h * 0.94f), Offset(w * 0.3f, h * 0.08f), strokeWidth = stroke, cap = StrokeCap.Round)
    val flag = Path().apply {
        moveTo(w * 0.3f, h * 0.1f)
        lineTo(w * 0.82f, h * 0.27f)
        lineTo(w * 0.3f, h * 0.46f)
        close()
    }
    drawPath(flag, color)
}

/** A curved plow blade with an arrow lowering or raising it. */
private fun DrawScope.blade(color: Color, stroke: Float, down: Boolean) {
    val w = size.width
    val h = size.height
    val bladePath = Path().apply {
        moveTo(w * 0.08f, h * 0.7f)
        cubicTo(w * 0.35f, h * 0.6f, w * 0.65f, h * 0.6f, w * 0.92f, h * 0.7f)
        lineTo(w * 0.88f, h * 0.9f)
        cubicTo(w * 0.62f, h * 0.8f, w * 0.38f, h * 0.8f, w * 0.12f, h * 0.9f)
        close()
    }
    drawPath(bladePath, color)
    if (down) {
        arrow(Offset(w * 0.5f, h * 0.04f), Offset(w * 0.5f, h * 0.52f), color, stroke)
    } else {
        arrow(Offset(w * 0.5f, h * 0.52f), Offset(w * 0.5f, h * 0.04f), color, stroke)
    }
}

/** A salt shed with a load arrow. */
private fun DrawScope.refill(color: Color, stroke: Float) {
    val w = size.width
    val h = size.height
    val shed = Path().apply {
        moveTo(w * 0.1f, h * 0.48f)
        lineTo(w * 0.5f, h * 0.12f)
        lineTo(w * 0.9f, h * 0.48f)
        lineTo(w * 0.9f, h * 0.92f)
        lineTo(w * 0.1f, h * 0.92f)
        close()
    }
    drawPath(shed, color, style = Stroke(width = stroke * 0.8f, join = StrokeJoin.Round))
    arrow(Offset(w * 0.5f, h * 0.42f), Offset(w * 0.5f, h * 0.84f), color, stroke * 0.8f)
}
