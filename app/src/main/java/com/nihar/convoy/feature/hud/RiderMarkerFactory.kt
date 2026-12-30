package com.nihar.convoy.feature.hud

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.nihar.convoy.core.model.PresenceStatus

/**
 * Generates and caches monochrome high-contrast [BitmapDescriptor] chevrons and upright
 * callsign pills once per `(callsign, presence, isLeader)`, avoiding Compose View churn
 * during 60fps 1000ms interpolation frames.
 */
class RiderMarkerFactory(context: Context) {
    private val density: Float = context.resources.displayMetrics.density

    private val chevronCache = mutableMapOf<ChevronKey, BitmapDescriptor>()
    private val labelCache = mutableMapOf<LabelKey, BitmapDescriptor>()

    private data class ChevronKey(
        val isSelf: Boolean,
        val presence: PresenceStatus,
    )

    private data class LabelKey(
        val callsign: String,
        val presence: PresenceStatus,
        val isLeader: Boolean,
    )

    fun chevronFor(isSelf: Boolean, presence: PresenceStatus): BitmapDescriptor {
        val key = ChevronKey(isSelf = isSelf, presence = presence)
        return chevronCache.getOrPut(key) { renderChevron(isSelf, presence) }
    }

    fun labelFor(
        callsign: String,
        presence: PresenceStatus,
        isLeader: Boolean,
    ): BitmapDescriptor {
        val normalized = callsign.uppercase()
        val key = LabelKey(callsign = normalized, presence = presence, isLeader = isLeader)
        return labelCache.getOrPut(key) { renderCallsignPill(normalized, presence, isLeader) }
    }

    private fun renderChevron(isSelf: Boolean, presence: PresenceStatus): BitmapDescriptor {
        val sizePx = dp(if (isSelf) 38f else 34f).toInt().coerceAtLeast(32)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = sizePx / 2f
        val cy = sizePx / 2f

        val fillColor = when {
            isSelf -> COLOR_WHITE
            presence == PresenceStatus.LIVE -> COLOR_WHITE
            presence == PresenceStatus.STALE -> COLOR_STALE
            else -> COLOR_LOST_DIM
        }

        if (isSelf) {
            val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = 0x55FFFFFF
                style = Paint.Style.FILL
            }
            canvas.drawCircle(cx, cy, dp(16f), haloPaint)

            val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = COLOR_BLACK
                style = Paint.Style.STROKE
                strokeWidth = dp(2f)
            }
            canvas.drawCircle(cx, cy, dp(13f), ringPaint)
        }

        val arrowHeight = dp(if (isSelf) 20f else 22f)
        val arrowHalfW = dp(if (isSelf) 8.5f else 9.5f)
        val notchDepth = dp(5.5f)

        val path = Path().apply {
            moveTo(cx, cy - arrowHeight * 0.56f)
            lineTo(cx + arrowHalfW, cy + arrowHeight * 0.44f)
            lineTo(cx, cy + arrowHeight * 0.44f - notchDepth)
            lineTo(cx - arrowHalfW, cy + arrowHeight * 0.44f)
            close()
        }

        val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_BLACK
            style = Paint.Style.STROKE
            strokeWidth = dp(3.2f)
            strokeJoin = Paint.Join.ROUND
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fillColor
            style = Paint.Style.FILL
        }

        canvas.drawPath(path, strokePaint)
        canvas.drawPath(path, fillPaint)

        return BitmapDescriptorFactory.fromBitmap(bitmap)
    }

    /**
     * Renders an upright pill with transparent bottom clearance so Google Maps
     * `anchor = Offset(0.5f, 1.0f)` floats the label cleanly above the chevron without
     * ever flipping upside-down as the rider rotates.
     */
    private fun renderCallsignPill(
        callsign: String,
        presence: PresenceStatus,
        isLeader: Boolean,
    ): BitmapDescriptor {
        val display = if (isLeader) "$callsign • L" else callsign
        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when (presence) {
                PresenceStatus.LIVE -> COLOR_WHITE
                PresenceStatus.STALE -> COLOR_STALE
                PresenceStatus.LOST -> COLOR_LOST_TEXT
            }
            textSize = dp(10.5f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.08f
        }

        val dotRadius = dp(3.2f)
        val dotGap = dp(5f)
        val padH = dp(8f)
        val pillHeight = dp(20f)
        val clearanceBottom = dp(22f) // lifts pill neatly above centered 34dp chevron
        val borderInset = dp(1f)

        val textWidth = textPaint.measureText(display)
        val pillWidth = padH + dotRadius * 2f + dotGap + textWidth + padH
        val bitmapW = (pillWidth + borderInset * 2f).toInt().coerceAtLeast(32)
        val bitmapH = (pillHeight + borderInset * 2f + clearanceBottom).toInt().coerceAtLeast(32)

        val bitmap = Bitmap.createBitmap(bitmapW, bitmapH, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val rect = RectF(
            borderInset,
            borderInset,
            bitmapW - borderInset,
            pillHeight + borderInset,
        )
        val radius = dp(6f)

        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = COLOR_PILL_BG
            style = Paint.Style.FILL
        }
        val borderColor = when (presence) {
            PresenceStatus.LIVE -> COLOR_BORDER_HAIRLINE
            PresenceStatus.STALE -> COLOR_STALE
            PresenceStatus.LOST -> COLOR_LOST
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = borderColor
            style = Paint.Style.STROKE
            strokeWidth = dp(1f)
        }
        canvas.drawRoundRect(rect, radius, radius, bgPaint)
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = when (presence) {
                PresenceStatus.LIVE -> COLOR_LIVE
                PresenceStatus.STALE -> COLOR_STALE
                PresenceStatus.LOST -> COLOR_LOST
            }
            style = Paint.Style.FILL
        }
        val dotCx = rect.left + padH + dotRadius
        val dotCy = rect.centerY()
        canvas.drawCircle(dotCx, dotCy, dotRadius, dotPaint)

        val fm = textPaint.fontMetrics
        val baseline = rect.centerY() - (fm.ascent + fm.descent) / 2f
        canvas.drawText(display, dotCx + dotRadius + dotGap, baseline, textPaint)

        return BitmapDescriptorFactory.fromBitmap(bitmap)
    }

    private fun dp(value: Float): Float = value * density

    companion object {
        private const val COLOR_BLACK = 0xFF000000.toInt()
        private const val COLOR_PILL_BG = 0xEB111111.toInt()
        private const val COLOR_BORDER_HAIRLINE = 0xFF262626.toInt()
        private const val COLOR_WHITE = 0xFFFFFFFF.toInt()
        private const val COLOR_LIVE = 0xFF30D158.toInt()
        private const val COLOR_STALE = 0xFFFFB020.toInt()
        private const val COLOR_LOST = 0xFFFF3B30.toInt()
        private const val COLOR_LOST_DIM = 0xB3FF3B30.toInt()
        private const val COLOR_LOST_TEXT = 0xFFFF6961.toInt()
    }
}
