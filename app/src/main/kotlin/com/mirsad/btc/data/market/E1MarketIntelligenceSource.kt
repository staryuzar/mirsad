package com.mirsad.btc.data.market

import com.mirsad.btc.data.local.ExternalEvidenceEntity

data class E1FetchResult(
    val evidence: List<ExternalEvidenceEntity>,
    val failures: List<String>,
    val receivedAtEpochMs: Long
)

interface E1MarketIntelligenceSource {
    val sourceId: String
    suspend fun fetch(symbol: String = "BTCUSDT"): E1FetchResult
}
