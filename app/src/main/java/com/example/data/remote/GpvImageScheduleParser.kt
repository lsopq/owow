package com.example.data.remote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import com.example.domain.model.OutageInterval
import com.example.domain.model.OutageType
import com.example.domain.model.SUPPORTED_QUEUES
import java.io.File
import java.time.LocalTime

object GpvImageScheduleParser {

    fun parseFile(file: File): Map<String, List<OutageInterval>> {
        if (!file.exists()) return emptyMap()
        val bitmap = BitmapFactory.decodeFile(file.absolutePath) ?: return emptyMap()
        return try {
            parseBitmap(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    fun parseBytes(bytes: ByteArray): Map<String, List<OutageInterval>> {
        if (bytes.isEmpty()) return emptyMap()
        val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return emptyMap()
        return try {
            parseBitmap(bitmap)
        } finally {
            bitmap.recycle()
        }
    }

    fun parseBitmap(bitmap: Bitmap): Map<String, List<OutageInterval>> {
        val w = bitmap.width
        val h = bitmap.height
        if (w < 400 || h < 200) return emptyMap()

        val pixels = IntArray(w * h)
        bitmap.getPixels(pixels, 0, w, 0, 0, w, h)

        // 1. Detect horizontal grid lines (rows with >40% dark pixels)
        val hBands = mutableListOf<IntRange>()
        var inBand = false
        var startY = 0
        val minDarkX = (w * 0.40f).toInt()

        for (y in 0 until h) {
            var darkCount = 0
            val rowOffset = y * w
            for (x in 0 until w) {
                if (isBlack(pixels[rowOffset + x])) darkCount++
            }
            val isLine = darkCount > minDarkX
            if (isLine && !inBand) {
                inBand = true
                startY = y
            } else if (!isLine && inBand) {
                inBand = false
                hBands.add(startY until y)
            }
        }
        if (inBand) hBands.add(startY until h)

        // Extract the 12 queue row bands in the lower portion of the chart
        val rowYRanges = mutableListOf<IntRange>()
        val minRowY = (h * 0.18f).toInt()
        for (i in 0 until hBands.size - 1) {
            val yTop = hBands[i].last + 1
            val yBot = hBands[i + 1].first - 1
            val rowH = yBot - yTop + 1
            if (yTop >= minRowY && rowH in 14..80) {
                rowYRanges.add(yTop..yBot)
            }
        }
        if (rowYRanges.size < 12) return emptyMap()
        val queueRows = rowYRanges.takeLast(12)

        // 2. Detect vertical grid lines inside the queue table vertical span
        val yMin = queueRows.first().first
        val yMax = queueRows.last().last
        val tableH = (yMax - yMin + 1).coerceAtLeast(1)
        val minDarkY = (tableH * 0.60f).toInt()

        val vBands = mutableListOf<IntRange>()
        var inV = false
        var startX = 0
        for (x in 0 until w) {
            var darkCount = 0
            for (y in yMin..yMax) {
                if (isBlack(pixels[y * w + x])) darkCount++
            }
            val isLine = darkCount > minDarkY
            if (isLine && !inV) {
                inV = true
                startX = x
            } else if (!isLine && inV) {
                inV = false
                vBands.add(startX until x)
            }
        }
        if (inV) vBands.add(startX until w)

        val colXRanges = mutableListOf<IntRange>()
        for (i in 0 until vBands.size - 1) {
            val xL = vBands[i].last + 1
            val xR = vBands[i + 1].first - 1
            if (xR - xL >= 12) {
                colXRanges.add(xL..xR)
            }
        }
        if (colXRanges.size < 24) return emptyMap()
        val hourCols = colXRanges.takeLast(24)

        // 3. Sample 48 half-hour slots per queue row
        val result = LinkedHashMap<String, List<OutageInterval>>(12)
        for (qIdx in 0 until 12) {
            val queue = SUPPORTED_QUEUES[qIdx]
            val yRange = queueRows[qIdx]
            val yc = (yRange.first + yRange.last) / 2
            val dy = ((yRange.last - yRange.first) / 5).coerceAtLeast(1)

            val offSlots = BooleanArray(48)
            for (hr in 0 until 24) {
                val xRange = hourCols[hr]
                val cw = xRange.last - xRange.first + 1
                val xFirstHalf = (xRange.first + cw / 4).coerceIn(0, w - 1)
                val xSecondHalf = (xRange.first + (3 * cw) / 4).coerceIn(0, w - 1)

                offSlots[hr * 2] = isCellOff(pixels, w, h, xFirstHalf, yc, dy)
                offSlots[hr * 2 + 1] = isCellOff(pixels, w, h, xSecondHalf, yc, dy)
            }

            result[queue] = slotsToIntervals(offSlots)
        }
        return result
    }

    private fun isCellOff(
        pixels: IntArray,
        w: Int,
        h: Int,
        x: Int,
        yc: Int,
        dy: Int
    ): Boolean {
        var coloredSamples = 0
        for (offset in intArrayOf(-dy, 0, dy)) {
            val y = (yc + offset).coerceIn(0, h - 1)
            val px = pixels[y * w + x]
            if (!isWhiteOrGray(px) && !isBlack(px)) {
                coloredSamples++
            }
        }
        return coloredSamples >= 2
    }

    private fun slotsToIntervals(offSlots: BooleanArray): List<OutageInterval> {
        val intervals = mutableListOf<OutageInterval>()
        var i = 0
        while (i < 48) {
            if (!offSlots[i]) {
                i++
                continue
            }
            val startSlot = i
            while (i < 48 && offSlots[i]) {
                i++
            }
            val endSlot = i
            val startMin = startSlot * 30
            val endMin = endSlot * 30
            val startTime = LocalTime.of(startMin / 60, startMin % 60)
            val endsAtMidnight = endMin >= 1440
            val endTime = if (endsAtMidnight) LocalTime.MIDNIGHT else LocalTime.of(endMin / 60, endMin % 60)

            intervals.add(
                OutageInterval(
                    startTime = startTime,
                    endTime = endTime,
                    isOpenEnded = false,
                    outageType = OutageType.PLANNED_GPV,
                    crossesMidnight = false,
                    endsAtMidnight = endsAtMidnight
                )
            )
        }
        return intervals
    }

    private fun isBlack(color: Int): Boolean {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        return r < 65 && g < 65 && b < 65
    }

    private fun isWhiteOrGray(color: Int): Boolean {
        val r = Color.red(color)
        val g = Color.green(color)
        val b = Color.blue(color)
        val max = maxOf(r, g, b)
        val min = minOf(r, g, b)
        // White background or neutral gray text/grid antialiasing
        return (r > 220 && g > 220 && b > 220) || (max - min < 18 && r > 120)
    }
}
