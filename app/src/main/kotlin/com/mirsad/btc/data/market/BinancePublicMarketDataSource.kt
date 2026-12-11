package com.mirsad.btc.data.market

import com.mirsad.btc.data.local.MarketCandleEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.math.BigDecimal
import java.net.HttpURLConnection
import java.net.URL

/** Public unauthenticated spot-candle reader. It contains no account or trading endpoints. */
class BinancePublicMarketDataSource : MarketDataSource {
    override val sourceId = "BINANCE_SPOT_PUBLIC"

    override suspend fun fetchCandles(symbol: String, interval: String, limit: Int): MarketFetchResult =
        withContext(Dispatchers.IO) {
            if (!symbol.matches(Regex("[A-Z0-9]{5,20}"))) {
                return@withContext MarketFetchResult.Failure(sourceId, "INVALID_REQUEST", "رمز السوق غير صالح.")
            }
            if (interval !in SUPPORTED_INTERVALS) {
                return@withContext MarketFetchResult.Failure(sourceId, "INVALID_REQUEST", "الإطار الزمني غير مدعوم.")
            }

            val safeLimit = limit.coerceIn(1, MAX_LIMIT)
            var connection: HttpURLConnection? = null
            try {
                val url = URL("$BASE_URL/api/v3/klines?symbol=$symbol&interval=$interval&limit=$safeLimit")
                connection = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = TIMEOUT_MS
                    readTimeout = TIMEOUT_MS
                    setRequestProperty("Accept", "application/json")
                    setRequestProperty("User-Agent", "MirsadBTC-Android/0.1")
                }

                val status = connection.responseCode
                if (status !in 200..299) {
                    val category = when (status) {
                        429 -> "RATE_LIMITED"
                        418 -> "TEMPORARILY_BLOCKED"
                        in 500..599 -> "SOURCE_SERVER_ERROR"
                        else -> "HTTP_ERROR"
                    }
                    val detail = connection.errorStream?.bufferedReader()?.use {
                        it.readText().take(MAX_ERROR_CHARS)
                    }.orEmpty()
                    return@withContext MarketFetchResult.Failure(
                        sourceId, category, "HTTP $status ${detail.take(MAX_DETAIL_CHARS)}"
                    )
                }

                val responseBody = connection.inputStream.bufferedReader().use { it.readText() }
                val receivedAt = System.currentTimeMillis()
                val rows = JSONArray(responseBody)
                if (rows.length() == 0) {
                    return@withContext MarketFetchResult.Failure(
                        sourceId, "EMPTY_RESPONSE", "أعاد المصدر قائمة شموع فارغة."
                    )
                }
                val candles = ArrayList<MarketCandleEntity>(rows.length())
                for (index in 0 until rows.length()) {
                    val row = rows.getJSONArray(index)
                    if (row.length() < 11) {
                        return@withContext MarketFetchResult.Failure(
                            sourceId, "MALFORMED_RESPONSE", "بيانات شمعة ناقصة عند الموضع $index."
                        )
                    }
                    val openTime = row.getLong(0)
                    val open = row.getString(1)
                    val high = row.getString(2)
                    val low = row.getString(3)
                    val close = row.getString(4)
                    val volume = row.getString(5)
                    val closeTime = row.getLong(6)
                    val quoteVolume = row.getString(7)
                    val tradeCount = row.getLong(8)

                    if (closeTime < openTime || openTime <= 0L || tradeCount < 0L ||
                        !validOhlcv(open, high, low, close, volume, quoteVolume)) {
                        return@withContext MarketFetchResult.Failure(
                            sourceId, "INVALID_CANDLE", "شمعة غير متسقة عند الموضع $index."
                        )
                    }
                    candles += MarketCandleEntity(
                        symbol, interval, openTime, closeTime, open, high, low, close, volume,
                        quoteVolume, tradeCount, sourceId, receivedAt, closeTime < receivedAt
                    )
                }
                MarketFetchResult.Success(sourceId, candles, receivedAt)
            } catch (error: Exception) {
                MarketFetchResult.Failure(
                    sourceId, "NETWORK_OR_PARSE_ERROR",
                    (error.message ?: error.javaClass.simpleName).take(MAX_DETAIL_CHARS)
                )
            } finally {
                connection?.disconnect()
            }
        }

    private fun validOhlcv(
        open: String, high: String, low: String, close: String, volume: String, quoteVolume: String
    ): Boolean = try {
        val o = open.toBigDecimal()
        val h = high.toBigDecimal()
        val l = low.toBigDecimal()
        val c = close.toBigDecimal()
        val v = volume.toBigDecimal()
        val qv = quoteVolume.toBigDecimal()
        o > BigDecimal.ZERO && h >= o && h >= c && l > BigDecimal.ZERO &&
            l <= o && l <= c && v >= BigDecimal.ZERO && qv >= BigDecimal.ZERO
    } catch (_: NumberFormatException) {
        false
    }

    private companion object {
        const val BASE_URL = "https://data-api.binance.vision"
        const val TIMEOUT_MS = 10_000
        const val MAX_LIMIT = 1000
        const val MAX_ERROR_CHARS = 512
        const val MAX_DETAIL_CHARS = 240
        val SUPPORTED_INTERVALS = setOf(
            "1m", "3m", "5m", "15m", "30m", "1h", "2h", "4h", "6h", "8h",
            "12h", "1d", "3d", "1w", "1M"
        )
    }
}
