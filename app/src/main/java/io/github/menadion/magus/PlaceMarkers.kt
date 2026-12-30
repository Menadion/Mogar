package io.github.menadion.magus

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.os.Build
import android.util.TypedValue
import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.core.content.res.ResourcesCompat
import kotlin.math.max

// Draws the 12 approved solid-white silhouettes (M's pick 1A, 2026-12-30) on a 24x24 design grid,
// shared between MapLibre place-pin bitmaps and Compose buttons/cards so both render identically.
fun drawPlaceIconOnCanvas(
    canvas: Canvas,
    icon: PlaceIcon,
    left: Float,
    top: Float,
    sizePx: Float,
    color: Int,
) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        this.color = color
        style = Paint.Style.FILL
    }
    canvas.save()
    canvas.translate(left, top)
    val s = sizePx / 24f
    canvas.scale(s, s)

    when (icon) {
        PlaceIcon.HOME -> {
            val p = Path().apply {
                moveTo(12f, 3.2f)
                lineTo(3f, 10.5f)
                lineTo(3f, 11.8f)
                lineTo(5.2f, 11.8f)
                lineTo(5.2f, 20f)
                lineTo(10.4f, 20f)
                lineTo(10.4f, 14.8f)
                lineTo(13.6f, 14.8f)
                lineTo(13.6f, 20f)
                lineTo(18.8f, 20f)
                lineTo(18.8f, 11.8f)
                lineTo(21f, 11.8f)
                lineTo(21f, 10.5f)
                close()
            }
            canvas.drawPath(p, paint)
        }

        PlaceIcon.WORK -> {
            val topPath = Path().apply {
                fillType = Path.FillType.EVEN_ODD
                addRoundRect(RectF(2f, 7f, 22f, 12f), 2f, 2f, Path.Direction.CW)
                addRoundRect(RectF(8f, 3.5f, 16f, 8f), 1.5f, 1.5f, Path.Direction.CW)
                addRect(RectF(10f, 5.3f, 14f, 7f), Path.Direction.CW)
            }
            canvas.drawPath(topPath, paint)
            val body = Path().apply {
                addRoundRect(RectF(2f, 13f, 22f, 20.5f), 2f, 2f, Path.Direction.CW)
            }
            canvas.drawPath(body, paint)
            // Briefcase clasp notch
            canvas.drawRect(RectF(10f, 11.2f, 14f, 14.2f), paint)
        }

        PlaceIcon.SCHOOL -> {
            val cap = Path().apply {
                moveTo(12f, 3.5f)
                lineTo(1.5f, 9f)
                lineTo(12f, 14.5f)
                lineTo(22.5f, 9f)
                close()
            }
            canvas.drawPath(cap, paint)
            canvas.drawRect(RectF(20.5f, 9.5f, 22.3f, 16.2f), paint)
            val band = Path().apply {
                moveTo(5.5f, 12.6f)
                lineTo(5.5f, 16.8f)
                cubicTo(5.5f, 18.8f, 8.5f, 20.5f, 12f, 20.5f)
                cubicTo(15.5f, 20.5f, 18.5f, 18.8f, 18.5f, 16.8f)
                lineTo(18.5f, 12.6f)
                lineTo(12f, 16f)
                close()
            }
            canvas.drawPath(band, paint)
        }

        PlaceIcon.SHOP -> {
            val bag = Path().apply {
                fillType = Path.FillType.EVEN_ODD
                moveTo(4.2f, 7f)
                lineTo(19.8f, 7f)
                lineTo(21.6f, 19.2f)
                quadTo(21.7f, 21f, 19.8f, 21f)
                lineTo(4.2f, 21f)
                quadTo(2.3f, 21f, 2.4f, 19.2f)
                close()
            }
            canvas.drawPath(bag, paint)
            val handle = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = color
                style = Paint.Style.STROKE
                strokeWidth = 2f
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawArc(RectF(8.3f, 3.2f, 15.7f, 10.6f), 180f, 180f, false, handle)
        }

        PlaceIcon.TRANSIT -> {
            val bus = Path().apply {
                fillType = Path.FillType.EVEN_ODD
                addRoundRect(RectF(4f, 3f, 20f, 19f), 3f, 3f, Path.Direction.CW)
                // Windshield cutout
                addRoundRect(RectF(6f, 6.5f, 18f, 11.8f), 1f, 1f, Path.Direction.CW)
                // Headlights cutouts
                addCircle(7.8f, 15.4f, 1.5f, Path.Direction.CW)
                addCircle(16.2f, 15.4f, 1.5f, Path.Direction.CW)
            }
            canvas.drawPath(bus, paint)
            canvas.drawRoundRect(RectF(5.6f, 18.5f, 8.6f, 21.5f), 1f, 1f, paint)
            canvas.drawRoundRect(RectF(15.4f, 18.5f, 18.4f, 21.5f), 1f, 1f, paint)
        }

        PlaceIcon.FOOD -> {
            // Fork (left)
            canvas.drawRoundRect(RectF(5f, 3f, 6.4f, 9.2f), 0.7f, 0.7f, paint)
            canvas.drawRoundRect(RectF(7.3f, 3f, 8.7f, 9.2f), 0.7f, 0.7f, paint)
            canvas.drawRoundRect(RectF(9.6f, 3f, 11f, 9.2f), 0.7f, 0.7f, paint)
            val forkBowl = Path().apply {
                moveTo(5f, 8.4f)
                lineTo(11f, 8.4f)
                lineTo(11f, 9.8f)
                quadTo(11f, 12.2f, 8f, 12.2f)
                quadTo(5f, 12.2f, 5f, 9.8f)
                close()
            }
            canvas.drawPath(forkBowl, paint)
            canvas.drawRoundRect(RectF(7.1f, 11.2f, 8.9f, 21f), 0.9f, 0.9f, paint)
            // Spoon (right)
            canvas.drawOval(RectF(13.5f, 3f, 19.1f, 11.8f), paint)
            canvas.drawRoundRect(RectF(15.4f, 11f, 17.2f, 21f), 0.9f, 0.9f, paint)
        }

        PlaceIcon.CHURCH -> {
            canvas.drawRoundRect(RectF(11.1f, 2f, 12.9f, 8.5f), 0.6f, 0.6f, paint)
            canvas.drawRoundRect(RectF(9.2f, 3.8f, 14.8f, 5.5f), 0.6f, 0.6f, paint)
            val p = Path().apply {
                fillType = Path.FillType.EVEN_ODD
                moveTo(12f, 7.5f)
                lineTo(4f, 13.5f)
                lineTo(4f, 21f)
                lineTo(20f, 21f)
                lineTo(20f, 13.5f)
                close()
                // Doorway arch cutout
                moveTo(10.2f, 21f)
                lineTo(10.2f, 16.8f)
                cubicTo(10.2f, 14.5f, 13.8f, 14.5f, 13.8f, 16.8f)
                lineTo(13.8f, 21f)
                close()
            }
            canvas.drawPath(p, paint)
        }

        PlaceIcon.STAR -> {
            val p = Path().apply {
                moveTo(12f, 2.8f)
                lineTo(14.4f, 8.7f)
                lineTo(20.7f, 9.2f)
                lineTo(15.9f, 13.3f)
                lineTo(17.4f, 19.4f)
                lineTo(12f, 16.1f)
                lineTo(6.6f, 19.4f)
                lineTo(8.1f, 13.3f)
                lineTo(3.3f, 9.2f)
                lineTo(9.6f, 8.7f)
                close()
            }
            canvas.drawPath(p, paint)
        }

        PlaceIcon.MEDICAL -> {
            canvas.drawRoundRect(RectF(8.5f, 3.5f, 15.5f, 20.5f), 1.4f, 1.4f, paint)
            canvas.drawRoundRect(RectF(3.5f, 8.5f, 20.5f, 15.5f), 1.4f, 1.4f, paint)
        }

        PlaceIcon.FLIGHT -> {
            val p = Path().apply {
                moveTo(21f, 15.8f)
                lineTo(21f, 13.8f)
                lineTo(13.5f, 9.1f)
                lineTo(13.5f, 4.3f)
                cubicTo(13.5f, 2.3f, 10.5f, 2.3f, 10.5f, 4.3f)
                lineTo(10.5f, 9.1f)
                lineTo(3f, 13.8f)
                lineTo(3f, 15.8f)
                lineTo(10.5f, 13.5f)
                lineTo(10.5f, 18.3f)
                lineTo(8.2f, 19.8f)
                lineTo(8.2f, 21.2f)
                lineTo(12f, 20f)
                lineTo(15.8f, 21.2f)
                lineTo(15.8f, 19.8f)
                lineTo(13.5f, 18.3f)
                lineTo(13.5f, 13.5f)
                close()
            }
            canvas.drawPath(p, paint)
        }

        PlaceIcon.PARK -> {
            val p = Path().apply {
                moveTo(12f, 2.8f)
                lineTo(6.2f, 10.5f)
                lineTo(9.3f, 10.5f)
                lineTo(5f, 16.2f)
                lineTo(10.6f, 16.2f)
                lineTo(10.6f, 21f)
                lineTo(13.4f, 21f)
                lineTo(13.4f, 16.2f)
                lineTo(19f, 16.2f)
                lineTo(14.7f, 10.5f)
                lineTo(17.8f, 10.5f)
                close()
            }
            canvas.drawPath(p, paint)
        }

        PlaceIcon.HEART -> {
            val p = Path().apply {
                moveTo(12f, 20.4f)
                lineTo(10.6f, 19.1f)
                cubicTo(5.6f, 14.6f, 2.5f, 11.8f, 2.5f, 8.3f)
                cubicTo(2.5f, 5.4f, 4.8f, 3.2f, 7.7f, 3.2f)
                cubicTo(9.4f, 3.2f, 11.0f, 4.0f, 12f, 5.3f)
                cubicTo(13.0f, 4.0f, 14.6f, 3.2f, 16.3f, 3.2f)
                cubicTo(19.2f, 3.2f, 21.5f, 5.4f, 21.5f, 8.3f)
                cubicTo(21.5f, 11.8f, 18.4f, 14.6f, 13.4f, 19.1f)
                close()
            }
            canvas.drawPath(p, paint)
        }
    }
    canvas.restore()
}

@Composable
fun PlaceIconGlyph(icon: PlaceIcon, tint: Color, modifier: Modifier = Modifier) {
    Canvas(modifier = modifier) {
        drawIntoCanvas { canvas ->
            drawPlaceIconOnCanvas(
                canvas = canvas.nativeCanvas,
                icon = icon,
                left = 0f,
                top = 0f,
                sizePx = size.minDimension,
                color = tint.toArgb(),
            )
        }
    }
}

// Teardrop place pin bitmap with its sharp tip at the exact centre (cx, cy), so MapLibre's
// ICON_ANCHOR_CENTER lands the tip directly on (place.lat, place.lng) and the reach ring's center.
object PlaceMarkers {
    private const val PRIMARY = 0xFF2F55C4.toInt()
    private const val ON_SURFACE = 0xFF1A1B20.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()
    private const val SHADOW = 0x33000000

    fun id(place: FamilyPlace, selected: Boolean, count: Int = 0): String =
        "place:${place.icon.key}:${place.swatch.hex}:${if (selected) "sel:" else ""}${if (count > 0) "x$count:" else ""}${place.name}"

    fun draw(context: Context, place: FamilyPlace, selected: Boolean, count: Int = 0): Bitmap {
        val metrics = context.resources.displayMetrics
        val density = metrics.density
        fun dp(v: Float) = v * density
        fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, metrics)

        val bold = boldFont(context)
        val bulbRadius = dp(15.5f)
        val pinHeight = dp(38f)
        val bulbCenterOffset = dp(22.5f) // distance above tip (cy)
        val haloExtra = if (selected) dp(2.8f) else 0f
        val borderWidth = dp(2.5f)

        val tagPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = bold
            textSize = sp(14f)
            color = WHITE
        }
        val tagTextWidth = tagPaint.measureText(place.name)
        val tagWidth = max(dp(46f), tagTextWidth + dp(18f))
        val tagHeight = dp(24f)
        val tagGap = dp(4f)
        val margin = dp(7f)

        val hasBadge = count > 0
        val countText = if (count > 99) "99+" else count.toString()
        val countPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = bold
            textSize = sp(12.5f)
            color = WHITE
        }
        val badgeRadius = if (hasBadge) max(dp(10.5f), countPaint.measureText(countText) / 2f + dp(4.5f)) else 0f
        val badgeOffsetX = dp(13f)
        val badgeOffsetUp = dp(33f)

        val topExtent = max(
            pinHeight + haloExtra,
            if (hasBadge) badgeOffsetUp + badgeRadius + dp(2.5f) else 0f,
        )
        val bottomExtent = tagGap + tagHeight
        val halfHeight = max(topExtent, bottomExtent) + margin
        val halfWidth = max(
            tagWidth / 2f,
            max(
                bulbRadius + borderWidth + haloExtra,
                if (hasBadge) badgeOffsetX + badgeRadius + dp(2.5f) else 0f,
            ),
        )
        val width = (halfWidth * 2f + margin * 2f).toInt() + 1
        val height = (halfHeight * 2f).toInt() + 1

        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        bitmap.density = metrics.densityDpi
        val canvas = Canvas(bitmap)
        val cx = width / 2f
        val cy = height / 2f

        fun teardropPath(tipY: Float, radius: Float, heightAboveTip: Float): Path {
            val bulbCy = tipY - heightAboveTip + radius
            return Path().apply {
                moveTo(cx, tipY)
                cubicTo(cx - radius * 0.25f, tipY - radius * 0.45f, cx - radius, bulbCy + radius * 0.65f, cx - radius, bulbCy)
                cubicTo(cx - radius, bulbCy - radius * 0.60f, cx - radius * 0.58f, bulbCy - radius, cx, bulbCy - radius)
                cubicTo(cx + radius * 0.58f, bulbCy - radius, cx + radius, bulbCy - radius * 0.60f, cx + radius, bulbCy)
                cubicTo(cx + radius, bulbCy + radius * 0.65f, cx + radius * 0.25f, tipY - radius * 0.45f, cx, tipY)
                close()
            }
        }

        val pinPath = teardropPath(cy, bulbRadius, pinHeight)

        if (selected) {
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = PRIMARY
                style = Paint.Style.STROKE
                strokeWidth = borderWidth * 2f + haloExtra * 2f
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
            }
            canvas.drawPath(pinPath, haloPaint)
        }

        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = WHITE
            style = Paint.Style.FILL_AND_STROKE
            strokeWidth = borderWidth * 2f
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
            setShadowLayer(dp(4f), 0f, dp(1.5f), SHADOW)
        }
        canvas.drawPath(pinPath, shadowPaint)

        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = place.swatch.argb
            style = Paint.Style.FILL
        }
        canvas.drawPath(pinPath, fillPaint)

        val iconSize = dp(16.5f)
        drawPlaceIconOnCanvas(
            canvas = canvas,
            icon = place.icon,
            left = cx - iconSize / 2f,
            top = cy - bulbCenterOffset - iconSize / 2f,
            sizePx = iconSize,
            color = WHITE,
        )

        // Occupant count badge on the teardrop's upper-right shoulder (2A).
        if (hasBadge) {
            val bx = cx + badgeOffsetX
            val by = cy - badgeOffsetUp
            val badgePaint = Paint(Paint.ANTI_ALIAS_FLAG)
            badgePaint.color = WHITE
            canvas.drawCircle(bx, by, badgeRadius + dp(2f), badgePaint)
            badgePaint.color = ON_SURFACE
            canvas.drawCircle(bx, by, badgeRadius, badgePaint)
            canvas.drawText(
                countText,
                bx - countPaint.measureText(countText) / 2f,
                by - (countPaint.ascent() + countPaint.descent()) / 2f,
                countPaint,
            )
        }

        // Bottom label pill anchored directly beneath the pin tip.
        val tagTop = cy + tagGap
        val tagRect = RectF(cx - tagWidth / 2f, tagTop, cx + tagWidth / 2f, tagTop + tagHeight)
        val pillBg = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = place.swatch.argb
            setShadowLayer(dp(4f), 0f, dp(1f), SHADOW)
        }
        canvas.drawRoundRect(tagRect, dp(8f), dp(8f), pillBg)
        val pillStroke = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = if (selected) PRIMARY else WHITE
            style = Paint.Style.STROKE
            strokeWidth = dp(if (selected) 2f else 1.5f)
        }
        canvas.drawRoundRect(tagRect, dp(8f), dp(8f), pillStroke)

        canvas.drawText(
            place.name,
            cx - tagTextWidth / 2f,
            tagRect.centerY() - (tagPaint.ascent() + tagPaint.descent()) / 2f,
            tagPaint,
        )
        return bitmap
    }

    private fun boldFont(context: Context): Typeface {
        val base = ResourcesCompat.getFont(context, R.font.figtree) ?: Typeface.DEFAULT
        return if (Build.VERSION.SDK_INT >= 28) {
            Typeface.create(base, 700, false)
        } else {
            Typeface.create(base, Typeface.BOLD)
        }
    }
}
