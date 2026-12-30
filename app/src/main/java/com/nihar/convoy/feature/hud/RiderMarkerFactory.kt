package com.nihar.convoy.feature.hud

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import androidx.compose.ui.graphics.toArgb
import com.google.android.gms.maps.model.BitmapDescriptor
import com.google.android.gms.maps.model.BitmapDescriptorFactory
import com.nihar.convoy.core.model.PresenceStatus
import com.nihar.convoy.ui.theme.DarkConvoyColors
import com.nihar.convoy.ui.theme.LightConvoyColors

/**
 * Generates and caches theme-adaptive high-contrast [BitmapDescriptor] self navigation pucks,
 * teammate directional chevrons, and upright callsign badges.
 *
 * Every cache key includes `isDarkTheme` so toggling Light/Dark redraws all map markers
 * immediately without requiring a room rejoin.
 */
class RiderMarkerFactory(context: Context) {
    private val density: Float = context.resources.displayMetrics.density

    private val chevronCache = mutableMapOf<ChevronKey, BitmapDescriptor>()
    private val labelCache = mutableMapOf<LabelKey, BitmapDescriptor>()

    private data class ChevronKey(
        val isSelf: Boolean,
        val presence: PresenceStatus,
        val isLeader: Boolean,
        val isDarkTheme: Boolean,
    )

    private data class LabelKey(
        val callsign: String,
        val presence: PresenceStatus,
        val isLeader: Boolean,
        val isDarkTheme: Boolean,
    )

    fun chevronFor(
        isSelf: Boolean,
        presence: PresenceStatus,
        isLeader: Boolean,
        isDarkTheme: Boolean,
    ): BitmapDescriptor {
        val key = ChevronKey(
            isSelf = isSelf,
            presence = presence,
            isLeader = isLeader,
            isDarkTheme = isDarkTheme,
        )
        return chevronCache.getOrPut(key) {
            if (isSelf) {
                renderSelfPuck(isDarkTheme = isDarkTheme)
            } else {
                renderTeammateChevron(
                    presence = presence,
                    isLeader = isLeader,
                    isDarkTheme = isDarkTheme,
                )
            }
        }
    }

    fun labelFor(
        callsign: String,
        presence: PresenceStatus,
        isLeader: Boolean,
        isDarkTheme: Boolean,
    ): BitmapDescriptor {
        val normalized = callsign.uppercase()
        val key = LabelKey(
            callsign = normalized,
            presence = presence,
            isLeader = isLeader,
            isDarkTheme = isDarkTheme,
        )
        return labelCache.getOrPut(key) {
            renderCallsignPill(
                callsign = normalized,
                presence = presence,
                isLeader = isLeader,
                isDarkTheme = isDarkTheme,
            )
        }
    }

    /**
     * Google Maps-style self navigation puck:
     * - Soft directional heading cone pointing straight up (0° unrotated)
     * - Soft outer drop shadow for daylight separation
     * - Crisp 3dp solid #FFFFFF outer ring
     * - `accentPrimary` inner fill (#1A73E8 Light / #4DA3FF Dark)
     */
    private fun renderSelfPuck(isDarkTheme: Boolean): BitmapDescriptor {
        val sizePx = dp(56f).toInt().coerceAtLeast(48)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = sizePx / 2f
        val cy = sizePx / 2f

        val accentColor = (if (isDarkTheme) DarkConvoyColors.accentPrimary else LightConvoyColors.accentPrimary).toArgb()

        // 1. Directional heading cone (centered at puck, fading outward upward)
        val coneRadius = dp(26f)
        val coneBaseColor = Color.argb(
            if (isDarkTheme) 120 else 105,
            Color.red(accentColor),
            Color.green(accentColor),
            Color.blue(accentColor),
        )
        val conePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = RadialGradient(
                cx,
                cy,
                coneRadius,
                intArrayOf(coneBaseColor, Color.TRANSPARENT),
                floatArrayOf(0.18f, 1.0f),
                Shader.TileMode.CLAMP,
            )
        }
        val coneRect = RectF(cx - coneRadius, cy - coneRadius, cx + coneRadius, cy + coneRadius)
        // Sweep centered at -90° (straight up / North)
        canvas.drawArc(coneRect, -120f, 60f, true, conePaint)

        // 2. Soft outer drop shadow so the white ring separates cleanly from bright daylight roads
        val shadowRadius = dp(13.5f)
        val shadowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            style = Paint.Style.FILL
            shader = RadialGradient(
                cx,
                cy + dp(0.8f),
                shadowRadius,
                intArrayOf(
                    if (isDarkTheme) 0x80000000.toInt() else 0x4D000000,
                    Color.TRANSPARENT,
                ),
                floatArrayOf(0.55f, 1.0f),
                Shader.TileMode.CLAMP,
            )
        }
        canvas.drawCircle(cx, cy + dp(0.8f), shadowRadius, shadowPaint)

        // 3. Solid 3dp white outer ring + accentPrimary inner circle
        val outerRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = PURE_WHITE
            style = Paint.Style.FILL
        }
        val innerPuckPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = accentColor
            style = Paint.Style.FILL
        }
        canvas.drawCircle(cx, cy, dp(9.5f), outerRingPaint)
        canvas.drawCircle(cx, cy, dp(6.5f), innerPuckPaint)

        return BitmapDescriptorFactory.fromBitmap(bitmap)
    }

    /**
     * Crisp vector teammate chevron with mandatory 2.5dp high-contrast outer halo stroke.
     * - LIVE: #111318 fill + #FFFFFF halo (Light) / #FFFFFF fill + #000000 halo (Dark);
     *         Ride Leader receives an `accentPrimary` nose tip accent.
     * - STALE: #F29900 fill + #FFFFFF halo (Light) / #FFB020 fill + #000000 halo (Dark).
     * - LOST: #C5221F fill + #FFFFFF halo (Light) / #FF3B30 fill + #000000 halo (Dark),
     *         composited cleanly as a unified 65% alpha layer.
     */
    private fun renderTeammateChevron(
        presence: PresenceStatus,
        isLeader: Boolean,
        isDarkTheme: Boolean,
    ): BitmapDescriptor {
        val sizePx = dp(36f).toInt().coerceAtLeast(32)
        val bitmap = Bitmap.createBitmap(sizePx, sizePx, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)
        val cx = sizePx / 2f
        val cy = sizePx / 2f

        val haloColor = if (isDarkTheme) PURE_BLACK else PURE_WHITE
        val fillColor = when (presence) {
            PresenceStatus.LIVE -> if (isDarkTheme) PURE_WHITE else LIGHT_CHARCOAL
            PresenceStatus.STALE -> if (isDarkTheme) DARK_STALE_FILL else LIGHT_STALE_FILL
            PresenceStatus.LOST -> if (isDarkTheme) DARK_LOST_FILL else LIGHT_LOST_FILL
        }
        val leaderTipColor = (if (isDarkTheme) DarkConvoyColors.accentPrimary else LightConvoyColors.accentPrimary).toArgb()

        val arrowHeight = dp(22f)
        val arrowHalfW = dp(9.5f)
        val notchDepth = dp(5.5f)

        val topY = cy - arrowHeight * 0.54f
        val bottomY = cy + arrowHeight * 0.46f

        val chevronPath = Path().apply {
            moveTo(cx, topY)
            lineTo(cx + arrowHalfW, bottomY)
            lineTo(cx, bottomY - notchDepth)
            lineTo(cx - arrowHalfW, bottomY)
            close()
        }

        // Stroke width = 5dp centered on outline => crisp 2.5dp halo visible outside the filled chevron.
        val haloPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = haloColor
            style = Paint.Style.STROKE
            strokeWidth = dp(5.0f)
            strokeJoin = Paint.Join.ROUND
            strokeCap = Paint.Cap.ROUND
        }
        val fillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = fillColor
            style = Paint.Style.FILL
        }

        val layerToken = if (presence == PresenceStatus.LOST) {
            canvas.saveLayerAlpha(0f, 0f, sizePx.toFloat(), sizePx.toFloat(), LOST_ALPHA_INT)
        } else {
            null
        }

        canvas.drawPath(chevronPath, haloPaint)
        canvas.drawPath(chevronPath, fillPaint)

        // Compact accentPrimary tip distinguishes the Ride Leader without cluttering the chevron.
        if (isLeader && presence == PresenceStatus.LIVE) {
            val tipFraction = 0.44f
            val tipY = topY + (bottomY - topY) * tipFraction
            val tipHalfW = arrowHalfW * tipFraction
            val tipPath = Path().apply {
                moveTo(cx, topY)
                lineTo(cx + tipHalfW, tipY)
                lineTo(cx - tipHalfW, tipY)
                close()
            }
            val tipPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = leaderTipColor
                style = Paint.Style.FILL
            }
            canvas.drawPath(tipPath, tipPaint)
        }

        if (layerToken != null) {
            canvas.restoreToCount(layerToken)
        }

        return BitmapDescriptorFactory.fromBitmap(bitmap)
    }

    /**
     * Renders an upright callsign badge paired with `anchor = Offset(0.5f, 1.35f)` so it stays
     * readable regardless of rider heading and floats cleanly above the teammate chevron.
     */
    private fun renderCallsignPill(
        callsign: String,
        presence: PresenceStatus,
        isLeader: Boolean,
        isDarkTheme: Boolean,
    ): BitmapDescriptor {
        val display = if (isLeader) "$callsign • L" else callsign
        val colors = if (isDarkTheme) DarkConvoyColors else LightConvoyColors

        val textColor = when {
            isDarkTheme -> PURE_WHITE
            else -> LIGHT_CHARCOAL
        }
        val bgColor = if (isDarkTheme) DARK_PILL_BG else PURE_WHITE
        val borderColor = when (presence) {
            PresenceStatus.STALE -> colors.statusStaleFg.toArgb()
            PresenceStatus.LOST -> colors.statusHazardFg.toArgb()
            PresenceStatus.LIVE -> if (isDarkTheme) colors.borderHairline.toArgb() else LIGHT_PILL_BORDER
        }
        val dotColor = when (presence) {
            PresenceStatus.LIVE -> colors.statusLive.toArgb()
            PresenceStatus.STALE -> colors.statusStaleFg.toArgb()
            PresenceStatus.LOST -> colors.statusHazardFg.toArgb()
        }

        val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = dp(11f)
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            letterSpacing = 0.06f
        }

        val dotRadius = dp(3f) // 6dp diameter status dot
        val dotGap = dp(5f)
        val padH = dp(8f)
        val pillHeight = dp(21f)
        val borderInset = dp(1f)
        // Small bottom clearance works with anchor = Offset(0.5f, 1.35f) to clear the chevron tip cleanly.
        val clearanceBottom = dp(8f)

        val textWidth = textPaint.measureText(display)
        val pillWidth = padH + dotRadius * 2f + dotGap + textWidth + padH
        val bitmapW = (pillWidth + borderInset * 2f).toInt().coerceAtLeast(32)
        val bitmapH = (pillHeight + borderInset * 2f + clearanceBottom).toInt().coerceAtLeast(28)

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
            color = bgColor
            style = Paint.Style.FILL
        }
        val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = borderColor
            style = Paint.Style.STROKE
            strokeWidth = dp(1f)
        }
        canvas.drawRoundRect(rect, radius, radius, bgPaint)
        canvas.drawRoundRect(rect, radius, radius, borderPaint)

        val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = dotColor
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
        private const val PURE_WHITE = 0xFFFFFFFF.toInt()
        private const val PURE_BLACK = 0xFF000000.toInt()
        private const val LIGHT_CHARCOAL = 0xFF111318.toInt()
        private const val LIGHT_PILL_BORDER = 0x33111318 // #111318 @ 20% alpha
        private const val DARK_PILL_BG = 0xFF111111.toInt()
        private const val LIGHT_STALE_FILL = 0xFFF29900.toInt()
        private const val DARK_STALE_FILL = 0xFFFFB020.toInt()
        private const val LIGHT_LOST_FILL = 0xFFC5221F.toInt()
        private const val DARK_LOST_FILL = 0xFFFF3B30.toInt()
        private const val LOST_ALPHA_INT = 166 // ~65% alpha
    }
}
