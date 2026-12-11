package com.mirsad.btc.data.market

import com.mirsad.btc.data.local.MarketCandleEntity
import java.math.BigDecimal

data class CandleCsvImportResult(
    val candles: List<MarketCandleEntity>,
    val rejectedRows: List<String>
)

object MarketCandleCsvImporter {
    private val requiredHeaders = listOf(
        "symbol", "interval", "open_time_epoch_ms", "close_time_epoch_ms",
        "open", "high", "low", "close", "base_volume", "is_closed"
    )

    fun parse(csv: String, receivedAtEpochMs: Long = System.currentTimeMillis()): CandleCsvImportResult {
        val lines = csv.lineSequence().filter { it.isNotBlank() }.toList()
        if (lines.size < 2) return CandleCsvImportResult(emptyList(), listOf("الملف لا يحتوي على صفوف بيانات."))
        val headers = parseRow(lines.first()).map { it.trim().removePrefix("\uFEFF").lowercase() }
        val missing = requiredHeaders.filter { it !in headers }
        if (missing.isNotEmpty()) {
            return CandleCsvImportResult(emptyList(), listOf("أعمدة مطلوبة غير موجودة: " + missing.joinToString(", ")))
        }
        val positions = requiredHeaders.associateWith { headers.indexOf(it) }
        val candles = mutableListOf<MarketCandleEntity>()
        val rejected = mutableListOf<String>()
        val seenKeys = mutableSetOf<String>()

        for ((lineIndex, line) in lines.drop(1).withIndex()) {
            try {
                val cells = parseRow(line)
                fun cell(name: String) = cells.getOrNull(positions.getValue(name))
                    ?.trim()?.trim('"')
                    ?: throw IllegalArgumentException("حقل $name مفقود")
                val symbol = cell("symbol").uppercase()
                val interval = cell("interval")
                val openTime = cell("open_time_epoch_ms").toLong()
                val closeTime = cell("close_time_epoch_ms").toLong()
                val open = cell("open")
                val high = cell("high")
                val low = cell("low")
                val close = cell("close")
                val volume = cell("base_volume")
                val closed = when (cell("is_closed").lowercase()) {
                    "true", "1" -> true
                    "false", "0" -> false
                    else -> throw IllegalArgumentException("is_closed يجب أن يكون true/false أو 1/0")
                }
                if (!symbol.matches(Regex("[A-Z0-9]{5,20}"))) throw IllegalArgumentException("رمز الأصل غير صالح")
                if (interval !in SUPPORTED_INTERVALS) throw IllegalArgumentException("الإطار الزمني غير مدعوم")
                if (openTime <= 0L || closeTime < openTime) throw IllegalArgumentException("الطابع الزمني غير صالح")
                if (!validOhlcv(open, high, low, close, volume)) throw IllegalArgumentException("قيم OHLCV غير متسقة")
                val key = "$symbol|$interval|$openTime"
                if (!seenKeys.add(key)) throw IllegalArgumentException("مفتاح الشمعة مكرر داخل الملف")
                candles += MarketCandleEntity(
                    symbol = symbol,
                    interval = interval,
                    openTimeEpochMs = openTime,
                    closeTimeEpochMs = closeTime,
                    open = open,
                    high = high,
                    low = low,
                    close = close,
                    baseVolume = volume,
                    quoteVolume = null,
                    tradeCount = null,
                    sourceId = USER_IMPORT_SOURCE,
                    receivedAtEpochMs = receivedAtEpochMs,
                    isClosed = closed
                )
            } catch (error: Exception) {
                rejected += "السطر ${lineIndex + 2}: " + (error.message ?: "بيانات غير صالحة")
            }
        }
        return CandleCsvImportResult(
            candles,
            rejected
        )
    }

    private fun validOhlcv(
        open: String, high: String, low: String, close: String, volume: String
    ): Boolean = try {
        val o = open.toBigDecimal()
        val h = high.toBigDecimal()
        val l = low.toBigDecimal()
        val c = close.toBigDecimal()
        val v = volume.toBigDecimal()
        o > BigDecimal.ZERO && h >= o && h >= c && h >= l && l > BigDecimal.ZERO &&
            l <= o && l <= c && v >= BigDecimal.ZERO
    } catch (_: Exception) {
        false
    }

    private fun parseRow(line: String): List<String> {
        val result = mutableListOf<String>()
        val current = StringBuilder()
        var quoted = false
        var index = 0
        while (index < line.length) {
            val char = line[index]
            when {
                char == '"' && quoted && index + 1 < line.length && line[index + 1] == '"' -> {
                    current.append('"')
                    index++
                }
                char == '"' -> quoted = !quoted
                char == ',' && !quoted -> {
                    result += current.toString()
                    current.setLength(0)
                }
                else -> current.append(char)
            }
            index++
        }
        result += current.toString()
        return result
    }

    private const val USER_IMPORT_SOURCE = "USER_CSV_IMPORT"
    private val SUPPORTED_INTERVALS = setOf(
        "1m", "3m", "5m", "15m", "30m", "1h", "2h", "4h",
        "6h", "8h", "12h", "1d", "3d", "1w", "1M"
    )
}
