package com.mirsad.btc.data.market

import com.mirsad.btc.data.local.ExternalEvidenceEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.MathContext
import java.net.HttpURLConnection
import java.net.URL

/**
 * E1 public context collector. Binance USD-M Futures is one venue, not a
 * representation of the entire BTC derivatives market. Alternative.me is
 * separately attributed for its daily Fear & Greed series.
 */
class BinanceE1MarketIntelligenceSource : E1MarketIntelligenceSource {
    override val sourceId = "E1_PUBLIC_CONTEXT"

    override suspend fun fetch(symbol: String): E1FetchResult = withContext(Dispatchers.IO) {
        val evidence = mutableListOf<ExternalEvidenceEntity>()
        val failures = mutableListOf<String>()

        if (!symbol.matches(Regex("[A-Z0-9]{5,20}"))) {
            return@withContext E1FetchResult(emptyList(), listOf("رمز الأصل غير صالح."), System.currentTimeMillis())
        }

        fun record(
            category: String,
            venue: String,
            sourceId: String,
            value: String,
            secondary: String?,
            unit: String,
            timestamp: Long,
            endpoint: String,
            raw: String
        ) {
            evidence += ExternalEvidenceEntity(
                id = "$sourceId|$category|$timestamp",
                engineId = "E1",
                category = category,
                symbol = symbol,
                venue = venue,
                sourceId = sourceId,
                valueText = value,
                secondaryValueText = secondary,
                unit = unit,
                sourceTimestampEpochMs = timestamp,
                receivedAtEpochMs = System.currentTimeMillis(),
                sourceEndpoint = endpoint,
                qualityStatus = "VALIDATED_STRUCTURE",
                rawPayloadJson = raw
            )
        }

        suspend fun fetchJson(endpoint: String): String {
            val connection = (URL(endpoint).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = TIMEOUT_MS
                readTimeout = TIMEOUT_MS
                setRequestProperty("Accept", "application/json")
                setRequestProperty("User-Agent", "MirsadBTC-Android/0.1")
            }
            try {
                val status = connection.responseCode
                if (status !in 200..299) {
                    throw IllegalStateException("HTTP $status")
                }
                return connection.inputStream.bufferedReader().use { it.readText() }
            } finally {
                connection.disconnect()
            }
        }

        // Funding history: every returned observation retains its own venue and event time.
        val fundingEndpoint = "$BINANCE_FUTURES/fapi/v1/fundingRate?symbol=$symbol&limit=5"
        try {
            val raw = fetchJson(fundingEndpoint)
            val rows = JSONArray(raw)
            for (index in 0 until rows.length()) {
                val row = rows.getJSONObject(index)
                val rate = row.getString("fundingRate").toBigDecimal()
                val timestamp = row.getLong("fundingTime")
                if (timestamp <= 0L) throw IllegalArgumentException("Funding timestamp is invalid")
                record(
                    "FUNDING_RATE", "BINANCE_USD_M_FUTURES", "BINANCE_USDM_FUNDING",
                    rate.toPlainString(), row.optString("markPrice").takeIf { it.isNotBlank() },
                    "decimal_rate", timestamp, fundingEndpoint, row.toString()
                )
            }
            if (rows.length() == 0) failures += "Funding: empty response"
        } catch (error: Exception) {
            failures += "Funding: " + (error.message ?: error.javaClass.simpleName)
        }

        // Current open interest is a venue-specific snapshot, not a market-wide total.
        val oiEndpoint = "$BINANCE_FUTURES/fapi/v1/openInterest?symbol=$symbol"
        try {
            val raw = fetchJson(oiEndpoint)
            val obj = JSONObject(raw)
            val value = obj.getString("openInterest").toBigDecimal()
            val timestamp = obj.getLong("time")
            if (value < BigDecimal.ZERO || timestamp <= 0L) throw IllegalArgumentException("Open interest is invalid")
            record(
                "OPEN_INTEREST", "BINANCE_USD_M_FUTURES", "BINANCE_USDM_OPEN_INTEREST",
                value.toPlainString(), null, "provider_reported_open_interest_quantity", timestamp, oiEndpoint, obj.toString()
            )
        } catch (error: Exception) {
            failures += "Open interest: " + (error.message ?: error.javaClass.simpleName)
        }

        // Mark/index snapshot: retain both prices and the derived premium separately.
        val premiumEndpoint = "$BINANCE_FUTURES/fapi/v1/premiumIndex?symbol=$symbol"
        try {
            val raw = fetchJson(premiumEndpoint)
            val obj = JSONObject(raw)
            val mark = obj.getString("markPrice").toBigDecimal()
            val index = obj.getString("indexPrice").toBigDecimal()
            val funding = obj.getString("lastFundingRate").toBigDecimal()
            val timestamp = obj.getLong("time")
            if (mark <= BigDecimal.ZERO || index <= BigDecimal.ZERO || timestamp <= 0L) {
                throw IllegalArgumentException("Mark/index snapshot is invalid")
            }
            record(
                "MARK_PRICE", "BINANCE_USD_M_FUTURES", "BINANCE_USDM_MARK_PRICE",
                mark.toPlainString(), null, "USDT_per_BTC", timestamp, premiumEndpoint, obj.toString()
            )
            record(
                "INDEX_PRICE", "BINANCE_USD_M_FUTURES", "BINANCE_USDM_INDEX_PRICE",
                index.toPlainString(), null, "USDT_per_BTC", timestamp, premiumEndpoint, obj.toString()
            )
            val premium = mark.subtract(index).divide(index, MathContext.DECIMAL128)
            record(
                "MARK_INDEX_PREMIUM", "BINANCE_USD_M_FUTURES", "BINANCE_USDM_PREMIUM",
                premium.toPlainString(), funding.toPlainString(), "relative_premium_decimal",
                timestamp, premiumEndpoint, obj.toString()
            )
        } catch (error: Exception) {
            failures += "Mark/index: " + (error.message ?: error.javaClass.simpleName)
        }

        // Second independent derivatives venue: Bybit linear perpetual public endpoints.
        val bybitFundingEndpoint = "$BYBIT/v5/market/funding/history?category=linear&symbol=$symbol&limit=5"
        try {
            val raw = fetchJson(bybitFundingEndpoint)
            val root = JSONObject(raw)
            if (root.optInt("retCode", -1) != 0) {
                throw IllegalStateException("Bybit retCode=" + root.optInt("retCode"))
            }
            val rows = root.getJSONObject("result").getJSONArray("list")
            for (index in 0 until rows.length()) {
                val row = rows.getJSONObject(index)
                val rate = row.getString("fundingRate").toBigDecimal()
                val timestamp = row.getString("fundingRateTimestamp").toLong()
                if (timestamp <= 0L) throw IllegalArgumentException("Bybit funding timestamp is invalid")
                record(
                    "FUNDING_RATE", "BYBIT_LINEAR_PERPETUAL", "BYBIT_LINEAR_FUNDING",
                    rate.toPlainString(), null, "decimal_rate", timestamp,
                    bybitFundingEndpoint, row.toString()
                )
            }
            if (rows.length() == 0) failures += "Bybit funding: empty response"
        } catch (error: Exception) {
            failures += "Bybit funding: " + (error.message ?: error.javaClass.simpleName)
        }

        val bybitTickerEndpoint = "$BYBIT/v5/market/tickers?category=linear&symbol=$symbol"
        try {
            val raw = fetchJson(bybitTickerEndpoint)
            val root = JSONObject(raw)
            if (root.optInt("retCode", -1) != 0) {
                throw IllegalStateException("Bybit retCode=" + root.optInt("retCode"))
            }
            val tickerRows = root.getJSONObject("result").getJSONArray("list")
            if (tickerRows.length() == 0) throw IllegalArgumentException("Bybit ticker is empty")
            val ticker = tickerRows.getJSONObject(0)
            val timestamp = root.getLong("time")
            val openInterest = ticker.getString("openInterest").toBigDecimal()
            val mark = ticker.getString("markPrice").toBigDecimal()
            val index = ticker.getString("indexPrice").toBigDecimal()
            if (timestamp <= 0L || openInterest < BigDecimal.ZERO ||
                mark <= BigDecimal.ZERO || index <= BigDecimal.ZERO) {
                throw IllegalArgumentException("Bybit ticker contains invalid values")
            }
            record(
                "OPEN_INTEREST", "BYBIT_LINEAR_PERPETUAL", "BYBIT_LINEAR_OPEN_INTEREST",
                openInterest.toPlainString(), null, "BTC", timestamp,
                bybitTickerEndpoint, ticker.toString()
            )
            record(
                "MARK_PRICE", "BYBIT_LINEAR_PERPETUAL", "BYBIT_LINEAR_MARK_PRICE",
                mark.toPlainString(), null, "USDT_per_BTC", timestamp,
                bybitTickerEndpoint, ticker.toString()
            )
            record(
                "INDEX_PRICE", "BYBIT_LINEAR_PERPETUAL", "BYBIT_LINEAR_INDEX_PRICE",
                index.toPlainString(), null, "USDT_per_BTC", timestamp,
                bybitTickerEndpoint, ticker.toString()
            )
            val premium = mark.subtract(index).divide(index, MathContext.DECIMAL128)
            record(
                "MARK_INDEX_PREMIUM", "BYBIT_LINEAR_PERPETUAL", "BYBIT_LINEAR_PREMIUM",
                premium.toPlainString(), ticker.optString("fundingRate").takeIf { it.isNotBlank() },
                "relative_premium_decimal", timestamp, bybitTickerEndpoint, ticker.toString()
            )
        } catch (error: Exception) {
            failures += "Bybit ticker: " + (error.message ?: error.javaClass.simpleName)
        }

        // Alternative.me is a separate daily sentiment provider; attribution is shown in the UI.
        val sentimentEndpoint = "$FEAR_GREED/fng/?limit=1"
        try {
            val raw = fetchJson(sentimentEndpoint)
            val root = JSONObject(raw)
            val rows = root.getJSONArray("data")
            if (rows.length() == 0) throw IllegalArgumentException("Fear & Greed response is empty")
            val row = rows.getJSONObject(0)
            val value = row.getString("value").toBigDecimal()
            val timestamp = row.getString("timestamp").toLong() * 1000L
            if (value < BigDecimal.ZERO || value > BigDecimal("100") || timestamp <= 0L) {
                throw IllegalArgumentException("Fear & Greed value or timestamp is invalid")
            }
            record(
                "FEAR_GREED", "ALTERNATIVE_ME", "ALTERNATIVE_ME_FNG",
                value.toPlainString(), row.optString("value_classification").takeIf { it.isNotBlank() },
                "index_0_to_100", timestamp, sentimentEndpoint, row.toString()
            )
        } catch (error: Exception) {
            failures += "Fear & Greed: " + (error.message ?: error.javaClass.simpleName)
        }

        E1FetchResult(evidence, failures, System.currentTimeMillis())
    }

    private companion object {
        const val BINANCE_FUTURES = "https://fapi.binance.com"
        const val BYBIT = "https://api.bybit.com"
        const val FEAR_GREED = "https://api.alternative.me"
        const val TIMEOUT_MS = 10_000
    }
}
