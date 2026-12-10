package com.example.widget

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.util.LruCache
import com.example.domain.model.KYIV_ZONE
import com.example.domain.model.ScheduleStatus
import com.example.domain.model.WidgetConfig
import java.time.Instant
import java.time.LocalTime
import java.time.ZonedDateTime

data class TimelineSegment(
    val startMinute: Int,
    val endMinute: Int,
    val isOff: Boolean
)

object WidgetTimelineRenderer {

    private val bitmapCache = object : LruCache<String, Bitmap>(12) {
        override fun sizeOf(key: String, value: Bitmap): Int = 1
    }

    fun buildTimelineSegments(status: ScheduleStatus): List<TimelineSegment> {
        if (!status.hasData) return emptyList()

        val offMinutes = BooleanArray(1440)
        for (iv in status.todayIntervals) {
            val startMin = (iv.startTime.hour * 60 + iv.startTime.minute).coerceIn(0, 1440)
            val endMin = when {
                iv.isOpenEnded || iv.endTime == null -> 1440
                iv.endsAtMidnight -> 1440
                iv.crossesMidnight -> 1440
                else -> (iv.endTime.hour * 60 + iv.endTime.minute).coerceIn(0, 1440)
            }
            for (m in startMin until endMin) {
                offMinutes[m] = true
            }
        }

        val segments = mutableListOf<TimelineSegment>()
        var currentStart = 0
        var currentOff = offMinutes[0]
        for (m in 1 until 1440) {
            if (offMinutes[m] != currentOff) {
                segments.add(TimelineSegment(currentStart, m, currentOff))
                currentStart = m
                currentOff = offMinutes[m]
            }
        }
        segments.add(TimelineSegment(currentStart, 1440, currentOff))
        return segments
    }

    fun renderTimelineBitmap(
        status: ScheduleStatus,
        config: WidgetConfig,
        compact: Boolean,
        nowMillis: Long = System.currentTimeMillis()
    ): Bitmap {
        val nowKyiv: ZonedDateTime = Instant.ofEpochMilli(nowMillis).atZone(KYIV_ZONE)
        val currentMinute = (nowKyiv.hour * 60 + nowKyiv.minute).coerceIn(0, 1439)
        val segments = buildTimelineSegments(status)

        val segSig = segments.joinToString(",") { "${it.startMinute}-${it.endMinute}:${if (it.isOff) 1 else 0}" }
        val key = buildString {
            append(compact).append('|')
            append(currentMinute).append('|')
            append(status.hasData).append('|')
            append(config.onStatusColorHex).append('|')
            append(config.offStatusColorHex).append('|')
            append(config.currentTimeColorHex).append('|')
            append(config.textColorHex).append('|')
            append(config.scheduleBgColorHex).append('|')
            append(segSig)
        }

        bitmapCache.get(key)?.let { if (!it.isRecycled) return it }

        val width = if (compact) 360 else 480
        val height = if (compact) 42 else 74
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bitmap)

        val bgColor = config.scheduleBgColorHex.toInt()
        val onColor = config.onStatusColorHex.toInt()
        val offColor = config.offStatusColorHex.toInt()
        val timeColor = config.currentTimeColorHex.toInt()
        val labelColor = config.textColorHex.toInt()

        // Card / Schedule Background
        val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = bgColor
            style = Paint.Style.FILL
        }
        val bgRadius = if (compact) 10f else 14f
        canvas.drawRoundRect(RectF(0f, 0f, width.toFloat(), height.toFloat()), bgRadius, bgRadius, bgPaint)

        val padX = if (compact) 12f else 16f
        val barTop = if (compact) 13f else 18f
        val barBottom = if (compact) 29f else 40f
        val trackLeft = padX
        val trackRight = width - padX
        val trackWidth = (trackRight - trackLeft).coerceAtLeast(1f)
        val trackRadius = (barBottom - barTop) / 2f

        val barClipPath = android.graphics.Path().apply {
            addRoundRect(
                RectF(trackLeft, barTop, trackRight, barBottom),
                trackRadius,
                trackRadius,
                android.graphics.Path.Direction.CW
            )
        }

        canvas.save()
        canvas.clipPath(barClipPath)

        if (!status.hasData || segments.isEmpty()) {
            val emptyPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = applyAlpha(labelColor, 0.22f)
                style = Paint.Style.FILL
            }
            canvas.drawRect(trackLeft, barTop, trackRight, barBottom, emptyPaint)
        } else {
            val segPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
            for (seg in segments) {
                val left = trackLeft + (seg.startMinute / 1440f) * trackWidth
                val right = trackLeft + (seg.endMinute / 1440f) * trackWidth
                segPaint.color = if (seg.isOff) offColor else onColor
                canvas.drawRect(left, barTop, right, barBottom, segPaint)
            }
        }

        // Subtle 6-hour separator ticks inside track
        val tickPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = applyAlpha(bgColor, 0.55f)
            strokeWidth = 2f
        }
        for (hour in listOf(6, 12, 18)) {
            val x = trackLeft + (hour / 24f) * trackWidth
            canvas.drawLine(x, barTop, x, barBottom, tickPaint)
        }
        canvas.restore()

        // Current Time Marker Line + Dot
        val nowX = trackLeft + (currentMinute / 1440f) * trackWidth
        val markerPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = timeColor
            strokeWidth = if (compact) 3.5f else 4f
            style = Paint.Style.FILL_AND_STROKE
        }
        canvas.drawLine(nowX, barTop - 4f, nowX, barBottom + 4f, markerPaint)
        canvas.drawCircle(nowX, barTop - 4f, if (compact) 4f else 4.5f, markerPaint)

        // Hour Labels (00, 06, 12, 18, 24) + Current Time text in non-compact mode
        if (!compact) {
            val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = applyAlpha(labelColor, 0.85f)
                textSize = 17f
                typeface = Typeface.MONOSPACE
            }
            val hours = listOf(0 to "00", 6 to "06", 12 to "12", 18 to "18", 24 to "24")
            for ((h, label) in hours) {
                val x = trackLeft + (h / 24f) * trackWidth
                val alignedX = when (h) {
                    0 -> x
                    24 -> x - textPaint.measureText(label)
                    else -> x - textPaint.measureText(label) / 2f
                }
                canvas.drawText(label, alignedX, height - 10f, textPaint)
            }

            // Current time badge above marker if room
            val timeStr = "%02d:%02d".format(LocalTime.of(nowKyiv.hour, nowKyiv.minute).hour, nowKyiv.minute)
            val timeTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = timeColor
                textSize = 14f
                typeface = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD)
            }
            val labelW = timeTextPaint.measureText(timeStr)
            val tx = (nowX - labelW / 2f).coerceIn(trackLeft, trackRight - labelW)
            canvas.drawText(timeStr, tx, barTop - 5f, timeTextPaint)
        }

        bitmapCache.put(key, bitmap)
        return bitmap
    }

    private fun applyAlpha(argb: Int, factor: Float): Int {
        val alpha = (((argb ushr 24) and 0xFF) * factor).toInt().coerceIn(0, 255)
        return (alpha shl 24) or (argb and 0x00FFFFFF)
    }
}
