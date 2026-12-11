package com.mirsad.btc

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mirsad.btc.data.repository.MirsadRepository
import com.mirsad.btc.data.market.MarketDataSource
import com.mirsad.btc.data.market.MarketFetchResult
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private data class EngineCard(val id: String, val title: String, val purpose: String)
private val engines = listOf(
    EngineCard("E1", "معلومات السوق", "السياق الخارجي ومصادر البيانات"),
    EngineCard("E2", "بنية السوق والسعر", "حركة السعر والسيولة"),
    EngineCard("E3", "التحليل الفني", "المؤشرات والزخم والتذبذب"),
    EngineCard("E4", "سلامة الأدلة", "جودة البيانات وحداثتها واتساقها"),
    EngineCard("E5", "الأطر الزمنية", "السياق متعدد الأطر"),
    EngineCard("E6", "متابعة التنفيذ", "متابعة الصفقات المسجلة محلياً")
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repository = (application as MirsadApplication).repository
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MirsadDashboard(repository, (application as MirsadApplication).marketDataSource)
                }
            }
        }
    }
}

@Composable
private fun MirsadDashboard(repository: MirsadRepository, marketDataSource: MarketDataSource) {
    var storedCycleCount by remember { mutableStateOf<Int?>(null) }
    var storageReadFailed by remember { mutableStateOf(false) }
    var marketLoading by remember { mutableStateOf(false) }
    var marketMessage by remember { mutableStateOf("لم يتم جلب بيانات السوق بعد.") }
    var latestPrice by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    LaunchedEffect(repository) {
        try {
            storedCycleCount = withContext(Dispatchers.IO) {
                repository.recentCycles(limit = 50).size
            }
        } catch (_: Exception) {
            storageReadFailed = true
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("مرصاد BTC", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                Text("منصة تحليل محلية على Android", style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        item {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.secondaryContainer)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("حالة النظام", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    StatusRow("التشغيل", "متوقف — لم تُفعّل دورة التحليل")
                    StatusRow("المعمارية", "محلية على الهاتف")
                    StatusRow("قاعدة البيانات", "Room / SQLite")
                    StatusRow(
                        "ضمن آخر 50 دورة",
                        when {
                            storageReadFailed -> "تعذرت قراءة السجل"
                            storedCycleCount == null -> "جارٍ تحميل السجل..."
                            else -> storedCycleCount.toString()
                        }
                    )
                    StatusRow("التداول", "غير مفعّل؛ لا توجد أوامر آلية")
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("بيانات BTC العامة", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("المصدر: Binance Spot Public • BTCUSDT • إطار 1m",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(latestPrice?.let { "آخر إغلاق مستلم: $it USDT" } ?: "لا يوجد سعر محفوظ في هذه الجلسة.")
                    Text(marketMessage, style = MaterialTheme.typography.bodySmall)
                    Button(
                        enabled = !marketLoading,
                        onClick = {
                            scope.launch {
                                marketLoading = true
                                marketMessage = "جارٍ الاتصال بمصدر البيانات..."
                                try {
                                    when (val result = repository.refreshMarketCandles(marketDataSource)) {
                                        is MarketFetchResult.Success -> {
                                            val newest = result.candles.maxByOrNull { it.openTimeEpochMs }
                                            latestPrice = newest?.close
                                            marketMessage = "تم استلام ${result.candles.size} شمعة. الشمعة الأحدث ${if (newest?.isClosed == true) "مغلقة" else "مفتوحة"}."
                                        }
                                        is MarketFetchResult.Failure -> {
                                            marketMessage = "تعذر التحديث: ${result.category} — ${result.detail}"
                                        }
                                    }
                                } catch (error: Exception) {
                                    marketMessage = "تعذر حفظ البيانات محلياً: ${error.message ?: "خطأ غير معروف"}"
                                } finally {
                                    marketLoading = false
                                }
                            }
                        }
                    ) {
                        Text(if (marketLoading) "جارٍ التحديث..." else "تحديث بيانات BTC")
                    }
                    Text("بيانات تحليلية فقط؛ لا تصدر إشارة ولا تنفذ صفقة.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Text("محركات التحليل", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text("هذه بطاقات تعريفية فقط. لن يصدر التطبيق توصيات أو إشارات قبل تنفيذ قواعد كل محرك واعتمادها.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(engines) { engine ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(engine.id, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Column(Modifier.weight(1f)) {
                        Text(engine.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(engine.purpose, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text("بانتظار التنفيذ والمواصفات", style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.tertiary)
                    }
                }
            }
        }
        item {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("منسّق القرار", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("غير مفعّل. لم تُحدد أوزان المحركات أو عتبات القرار أو حدود المخاطر في هذا الهيكل الأولي.")
                    Text("سيظل ABSTENTION منفصلاً عن UNALLOCATED عند تنفيذ المنسّق.")
                }
            }
        }
        item {
            Text("نسخة تأسيسية 0.1.0 • لا تتصل بحساب وسيط ولا تنفّذ تداولاً.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

@Composable
private fun StatusRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
