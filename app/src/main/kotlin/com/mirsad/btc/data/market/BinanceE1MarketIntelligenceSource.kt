package com.mirsad.btc.data.market

import com.mirsad.btc.data.local.ExternalEvidenceEntity
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.math.BigDecimal
import java.math.MathContext
import java.net.HttpURLConnection
import java.net.URL
import java.io.StringReader
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import org.xmlpull.v1.XmlPullParser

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
            raw: String,
            articleUrl: String? = null,
            publisher: String? = null,
            publishedAtEpochMs: Long? = null,
            storyFingerprint: String? = null,
            evidenceSymbol: String? = symbol,
            qualityStatus: String = "STRUCTURE_VALIDATED"
        ) {
            evidence += ExternalEvidenceEntity(
                id = "$sourceId|$category|${storyFingerprint ?: timestamp}",
                engineId = "E1",
                category = category,
                symbol = evidenceSymbol,
                venue = venue,
                sourceId = sourceId,
                valueText = value,
                secondaryValueText = secondary,
                unit = unit,
                sourceTimestampEpochMs = timestamp,
                receivedAtEpochMs = System.currentTimeMillis(),
                sourceEndpoint = endpoint,
                qualityStatus = qualityStatus,
                rawPayloadJson = raw,
                articleUrl = articleUrl,
                publisher = publisher,
                publishedAtEpochMs = publishedAtEpochMs,
                storyFingerprint = storyFingerprint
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

        // RSS headlines are stored as source-attributed events only; no sentiment or impact vote is inferred.
        val newsFeeds = listOf(
            NewsFeed("COINDESK_RSS", "CoinDesk", "https://www.coindesk.com/arc/outboundfeeds/rss/"),
            NewsFeed("COINTELEGRAPH_RSS", "Cointelegraph", "https://cointelegraph.com/rss")
        )
        for (feed in newsFeeds) {
            try {
                val xml = fetchJson(feed.url)
                val articles = parseRssItems(xml)
                if (articles.isEmpty()) {
                    failures += "${feed.publisher}: no RSS items"
                    continue
                }
                for (article in articles.take(25)) {
                    if (article.title.isBlank() || article.link.isBlank()) continue
                    val publishedAt = parsePublishedAt(article.publishedAt)
                    val fingerprint = sha256(article.title)
                    val rawArticle = JSONObject()
                        .put("title", article.title)
                        .put("link", article.link)
                        .put("publishedAt", article.publishedAt)
                        .put("description", article.description)
                        .toString()
                    val isBitcoinRelated = (article.title + " " + article.description)
                        .contains(Regex("\\b(bitcoin|btc)\\b", RegexOption.IGNORE_CASE))
                    record(
                        "NEWS_HEADLINE", "NEWS_RSS", feed.id,
                        article.title, article.description.take(800).ifBlank { null },
                        "headline_text", publishedAt ?: 0L, feed.url, rawArticle,
                        articleUrl = article.link,
                        publisher = feed.publisher,
                        publishedAtEpochMs = publishedAt,
                        storyFingerprint = fingerprint,
                        evidenceSymbol = if (isBitcoinRelated) "BTC" else null,
                        qualityStatus = if (publishedAt == null) "MISSING_PUBLISH_TIME" else "STRUCTURE_VALIDATED"
                    )
                }
            } catch (error: Exception) {
                failures += "${feed.publisher}: " + (error.message ?: error.javaClass.simpleName)
            }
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


    private data class NewsFeed(val id: String, val publisher: String, val url: String)
    private data class RssItem(
        val title: String,
        val link: String,
        val publishedAt: String,
        val description: String
    )

    private fun parseRssItems(xml: String): List<RssItem> {
        val parser = Xml.newPullParser()
        parser.setInput(StringReader(xml))
        val items = mutableListOf<RssItem>()
        var insideItem = false
        var title = ""
        var link = ""
        var publishedAt = ""
        var description = ""
        var event = parser.eventType
        while (event != XmlPullParser.END_DOCUMENT) {
            when (event) {
                XmlPullParser.START_TAG -> {
                    val tag = parser.name.lowercase(Locale.ROOT)
                    if (tag == "item") {
                        insideItem = true
                        title = ""
                        link = ""
                        publishedAt = ""
                        description = ""
                    } else if (insideItem && tag in setOf("title", "link", "pubdate", "description")) {
                        val value = parser.nextText().trim()
                        when (tag) {
                            "title" -> title = value
                            "link" -> link = value
                            "pubdate" -> publishedAt = value
                            "description" -> description = value
                        }
                    }
                }
                XmlPullParser.END_TAG -> if (parser.name.equals("item", ignoreCase = true) && insideItem) {
                    items += RssItem(title, link, publishedAt, description)
                    insideItem = false
                }
            }
            event = parser.next()
        }
        return items
    }

    private fun parsePublishedAt(value: String): Long? {
        if (value.isBlank()) return null
        val patterns = listOf(
            "EEE, dd MMM yyyy HH:mm:ss Z",
            "EEE, dd MMM yyyy HH:mm:ss z",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss'Z'"
        )
        for (pattern in patterns) {
            try {
                val format = SimpleDateFormat(pattern, Locale.US).apply {
                    isLenient = false
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                return format.parse(value)?.time
            } catch (_: Exception) {
                // Try the next common RSS date representation.
            }
        }
        return null
    }

    private fun sha256(value: String): String {
        val normalized = value.lowercase(Locale.ROOT)
            .replace(Regex("[^\\\\p{L}\\\\p{N}]"), "")
        val digest = MessageDigest.getInstance("SHA-256").digest(normalized.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { byte -> "%02x".format(byte) }
    }

    private companion object {
        const val BINANCE_FUTURES = "https://fapi.binance.com"
        const val BYBIT = "https://api.bybit.com"
        const val FEAR_GREED = "https://api.alternative.me"
        const val TIMEOUT_MS = 10_000
    }
}
