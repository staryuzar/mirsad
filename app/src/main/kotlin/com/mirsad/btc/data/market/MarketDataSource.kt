package com.mirsad.btc.data.market

import com.mirsad.btc.data.local.MarketCandleEntity

sealed interface MarketFetchResult {
    data class Success(val sourceId: String, val candles: List<MarketCandleEntity>, val receivedAtEpochMs: Long) : MarketFetchResult
    data class Failure(val sourceId: String, val category: String, val detail: String) : MarketFetchResult
}

interface MarketDataSource {
    val sourceId: String
    suspend fun fetchCandles(symbol: String, interval: String, limit: Int = 300): MarketFetchResult
}
