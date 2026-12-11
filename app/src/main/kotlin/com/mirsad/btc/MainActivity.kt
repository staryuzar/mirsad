package com.mirsad.btc

import android.os.Bundle
import android.content.Intent
import android.net.Uri
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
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
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mirsad.btc.data.repository.MirsadRepository
import com.mirsad.btc.data.market.MarketDataSource
import com.mirsad.btc.data.market.MarketFetchResult
import com.mirsad.btc.data.local.TradeRecordEntity
import com.mirsad.btc.data.local.ExternalEvidenceEntity
import com.mirsad.btc.data.market.E1MarketIntelligenceSource
import com.mirsad.btc.engine.E2CandleQualityReport
import kotlinx.coroutines.launch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

private data class EngineCard(val id: String, val title: String, val purpose: String, val status: String)
private val informationEngines = listOf(
    EngineCard("E1", "استخبارات السوق الخارجية", "المشتقات والأخبار ومؤشر الخوف والطمع", "جمع أولي جزئي؛ لا يصدر تصويتاً"),
    EngineCard("E2", "الشموع والبنية السعرية", "Trend وSwing وBOS/CHOCH والسيولة وأنماط الشموع", "بانتظار مصدر شموع وسيط موثق وتنفيذ التحليل"),
    EngineCard("E3", "المؤشرات الفنية", "Trend والزخم والقوة الاتجاهية والمذبذبات وتدفق الحجم", "بانتظار تنفيذ المؤشرات ومطابقة MT5")
)

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val repository = (application as MirsadApplication).repository
        setContent {
            MaterialTheme {
                Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    MirsadDashboard(repository, (application as MirsadApplication).marketDataSource, (application as MirsadApplication).e1MarketIntelligenceSource)
                }
            }
        }
    }
}

@Composable
private fun MirsadDashboard(repository: MirsadRepository, marketDataSource: MarketDataSource, e1Source: E1MarketIntelligenceSource) {
    var storedCycleCount by remember { mutableStateOf<Int?>(null) }
    var storageReadFailed by remember { mutableStateOf(false) }
    var marketLoading by remember { mutableStateOf(false) }
    var csvImporting by remember { mutableStateOf(false) }
    var csvImportMessage by remember { mutableStateOf("لا يوجد ملف مستورد.") }
    var marketMessage by remember { mutableStateOf("لم يتم جلب بيانات السوق بعد.") }
    var latestPrice by remember { mutableStateOf<String?>(null) }
    var candleCount by remember { mutableStateOf(0) }
    var lastSuccessText by remember { mutableStateOf("لا يوجد تحديث ناجح محفوظ.") }
    var newestCandleText by remember { mutableStateOf("لا توجد شموع محفوظة.") }
    var timeframeSummary by remember { mutableStateOf(listOf<String>()) }
    var importedTimeframeSummary by remember { mutableStateOf(listOf<String>()) }
    var e2SpotQualitySummary by remember { mutableStateOf(listOf<String>()) }
    var e2ImportedQualitySummary by remember { mutableStateOf(listOf<String>()) }
    var e1Loading by remember { mutableStateOf(false) }
    var e1Message by remember { mutableStateOf("لم تُجمع أدلة E1 بعد.") }
    var e1Evidence by remember { mutableStateOf(listOf<ExternalEvidenceEntity>()) }
    var e1News by remember { mutableStateOf(listOf<ExternalEvidenceEntity>()) }
    val context = LocalContext.current
    var tradeSymbol by remember { mutableStateOf("BTCUSDT") }
    var tradeSide by remember { mutableStateOf("BUY") }
    var tradeQuantity by remember { mutableStateOf("") }
    var tradeEntryPrice by remember { mutableStateOf("") }
    var tradeNotes by remember { mutableStateOf("") }
    var tradeMessage by remember { mutableStateOf("السجل محلي؛ لا يرسل أوامر إلى الوسيط.") }
    var openTradeCount by remember { mutableStateOf(0) }
    var recentTrades by remember { mutableStateOf(listOf<TradeRecordEntity>()) }
    var closingTradeId by remember { mutableStateOf<String?>(null) }
    var tradeExitPrice by remember { mutableStateOf("") }
    val scope = rememberCoroutineScope()
    val csvLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri != null) {
            scope.launch {
                csvImporting = true
                try {
                    val csv = withContext(Dispatchers.IO) {
                        context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
                            ?: throw IllegalStateException("تعذر قراءة الملف المحدد.")
                    }
                    val result = withContext(Dispatchers.IO) { repository.importMarketCandles(csv) }
                    timeframeSummary = withContext(Dispatchers.IO) {
                        listOf("1m", "5m", "15m", "1h").map { frame ->
                            "$frame: " + repository.recentMarketCandles("BTCUSDT", frame, 300).size +
                                " شمعة محفوظة"
                        }
                    }
                    importedTimeframeSummary = withContext(Dispatchers.IO) {
                        listOf("1m", "5m", "15m", "1h").map { frame ->
                            "$frame: " + repository.recentMarketCandles("BTCUSDT", frame, 300, "USER_CSV_IMPORT").size +
                                " شمعة مستوردة"
                        }
                    }
                    e2ImportedQualitySummary = withContext(Dispatchers.IO) {
                        listOf("1m", "5m", "15m", "1h").map { frame ->
                            formatE2Quality(repository.e2CandleQuality("BTCUSDT", frame, "USER_CSV_IMPORT"))
                        }
                    }
                    val oneMinute = withContext(Dispatchers.IO) {
                        repository.recentMarketCandles("BTCUSDT", "1m", 300)
                    }
                    candleCount = oneMinute.size
                    latestPrice = oneMinute.firstOrNull()?.close
                    csvImportMessage = "استوردت " + result.candles.size + " شمعة. " +
                        (if (result.rejectedRows.isEmpty()) "لم تُرفض صفوف." else
                            "صفوف مرفوضة: " + result.rejectedRows.size + " — " +
                                result.rejectedRows.take(3).joinToString(" • "))
                } catch (error: Exception) {
                    csvImportMessage = "تعذر استيراد الملف: " + (error.message ?: "خطأ غير معروف")
                } finally {
                    csvImporting = false
                }
            }
        }
    }

    LaunchedEffect(repository) {
        try {
            val snapshot = withContext(Dispatchers.IO) {
                Triple(
                    repository.recentCycles(limit = 50).size,
                    repository.recentMarketCandles("BTCUSDT", "1m", 300),
                    repository.marketSourceStatus(marketDataSource.sourceId, "BTCUSDT", "1m")
                )
            }
            storedCycleCount = snapshot.first
            e1Evidence = withContext(Dispatchers.IO) { repository.recentExternalEvidence(12) }
            e1News = withContext(Dispatchers.IO) { repository.recentNewsEvidence(20) }
            timeframeSummary = withContext(Dispatchers.IO) {
                listOf("1m", "5m", "15m", "1h").map { frame ->
                    "$frame: " + repository.recentMarketCandles("BTCUSDT", frame, 300).size + " شمعة محفوظة"
                }
            }
            importedTimeframeSummary = withContext(Dispatchers.IO) {
                listOf("1m", "5m", "15m", "1h").map { frame ->
                    "$frame: " + repository.recentMarketCandles("BTCUSDT", frame, 300, "USER_CSV_IMPORT").size +
                        " شمعة مستوردة"
                }
            }
            e2SpotQualitySummary = withContext(Dispatchers.IO) {
                listOf("1m", "5m", "15m", "1h").map { frame ->
                    formatE2Quality(repository.e2CandleQuality("BTCUSDT", frame))
                }
            }
            e2ImportedQualitySummary = withContext(Dispatchers.IO) {
                listOf("1m", "5m", "15m", "1h").map { frame ->
                    formatE2Quality(repository.e2CandleQuality("BTCUSDT", frame, "USER_CSV_IMPORT"))
                }
            }
            val trades = withContext(Dispatchers.IO) {
                Pair(repository.openTradeRecords(), repository.recentTradeRecords(5))
            }
            openTradeCount = trades.first.size
            recentTrades = trades.second
            candleCount = snapshot.second.size
            latestPrice = snapshot.second.firstOrNull()?.close
            newestCandleText = snapshot.second.firstOrNull()?.let {
                "آخر شمعة محفوظة: " + (if (it.isClosed) "مغلقة" else "مفتوحة") +
                    " • " + formatTimestamp(it.openTimeEpochMs)
            } ?: "لا توجد شموع محفوظة."
            lastSuccessText = snapshot.third?.let { status ->
                status.lastSuccessAtEpochMs?.let {
                    "آخر نجاح محفوظ: " + formatTimestamp(it) + " • الحالة: " + status.status
                }
            } ?: "لا يوجد تحديث ناجح محفوظ."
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
                    Text("E1 — استخبارات السوق الخارجية", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("المصادر: Binance USD-M Futures وAlternative.me. بيانات كل منصة مستقلة ولا تمثل سوق BTC بالكامل.")
                    Text(e1Message, style = MaterialTheme.typography.bodySmall)
                    if (e1Evidence.isEmpty()) {
                        Text("لا توجد أدلة خارجية محفوظة.")
                    } else {
                        e1Evidence.take(8).forEach { item ->
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(e1EvidenceLabel(item), fontWeight = FontWeight.Medium)
                                Text("المصدر: " + item.venue + " • " + item.unit,
                                    style = MaterialTheme.typography.bodySmall)
                                Text("وقت المصدر: " + formatTimestamp(item.sourceTimestampEpochMs) +
                                    " • الاستلام: " + formatTimestamp(item.receivedAtEpochMs),
                                    style = MaterialTheme.typography.bodySmall)
                                if (item.category == "FEAR_GREED") {
                                    Text("المصدر: Alternative.me — مؤشر يومي؛ لا يمثل إشارة توقيت.",
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    Button(
                        enabled = !e1Loading,
                        onClick = {
                            scope.launch {
                                e1Loading = true
                                e1Message = "جارٍ جمع الأدلة الخارجية..."
                                try {
                                    val result = withContext(Dispatchers.IO) {
                                        repository.refreshE1Evidence(e1Source, "BTCUSDT")
                                    }
                                    e1Evidence = withContext(Dispatchers.IO) {
                                        repository.recentExternalEvidence(12)
                                    }
                                    e1News = withContext(Dispatchers.IO) { repository.recentNewsEvidence(20) }
                                    e1Message = "حُفظ " + result.evidence.size + " دليل؛ " +
                                        (if (result.failures.isEmpty()) "اكتمل الجمع." else result.failures.joinToString(" • "))
                                } catch (error: Exception) {
                                    e1Message = "تعذر جمع أدلة E1: " + (error.message ?: "خطأ غير معروف")
                                } finally {
                                    e1Loading = false
                                }
                            }
                        }
                    ) {
                        Text(if (e1Loading) "جارٍ الجمع..." else "تحديث استخبارات السوق")
                    }
                    Text("الأخبار الخام", fontWeight = FontWeight.SemiBold)
                    Text("العناوين محفوظة كما وردت من الناشر؛ لا يوجد تصنيف آلي للمشاعر أو الأثر، ولا تُحسب إعادة النشر كقصة مستقلة عند العرض.",
                        style = MaterialTheme.typography.bodySmall)
                    val newsGroups = e1News.groupBy { it.storyFingerprint ?: it.id }.values.take(6)
                    if (newsGroups.isEmpty()) {
                        Text("لا توجد عناوين محفوظة.")
                    } else {
                        newsGroups.forEach { copies ->
                            val story = copies.first()
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(story.valueText, fontWeight = FontWeight.Medium)
                                Text(
                                    "الناشرون: " + copies.mapNotNull { it.publisher }.distinct().joinToString("، ") +
                                        (story.publishedAtEpochMs?.let { " • " + formatTimestamp(it) } ?: " • وقت النشر غير متوفر"),
                                    style = MaterialTheme.typography.bodySmall
                                )
                                story.articleUrl?.let { url ->
                                    TextButton(onClick = {
                                        try {
                                            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
                                        } catch (_: Exception) {
                                            e1Message = "تعذر فتح رابط الخبر على هذا الجهاز."
                                        }
                                    }) {
                                        Text("فتح الخبر لدى الناشر")
                                    }
                                }
                            }
                        }
                    }
                    Text("تُنسب قراءة الخوف والطمع إلى Alternative.me. لا يحول E1 هذه البيانات إلى تصويت بعد.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("بيانات BTC العامة", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("المصدر: Binance Spot Public • BTCUSDT • إطار 1m",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(latestPrice?.let { "قيمة close لآخر شمعة محفوظة: $it USDT" } ?: "لا يوجد سعر محفوظ.")
                    Text("عدد شموع الدقيقة: $candleCount")
                    Text("تغطية الأطر الزمنية:")
                    timeframeSummary.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text("شموع ملف المستخدم (مصدر منفصل):")
                    importedTimeframeSummary.forEach { Text(it, style = MaterialTheme.typography.bodySmall) }
                    Text("E2 — جودة مدخلات الشموع (تشخيص فقط، لا تصويت):", fontWeight = FontWeight.SemiBold)
                    e2SpotQualitySummary.forEach { Text("Spot • " + it, style = MaterialTheme.typography.bodySmall) }
                    e2ImportedQualitySummary.forEach { Text("CSV • " + it, style = MaterialTheme.typography.bodySmall) }
                    Text(newestCandleText, style = MaterialTheme.typography.bodySmall)
                    Text(lastSuccessText, style = MaterialTheme.typography.bodySmall)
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
                                            val saved = withContext(Dispatchers.IO) {
                                                Pair(
                                                    repository.recentMarketCandles("BTCUSDT", "1m", 300),
                                                    repository.marketSourceStatus(marketDataSource.sourceId, "BTCUSDT", "1m")
                                                )
                                            }
                                            candleCount = saved.first.size
                                            latestPrice = saved.first.firstOrNull()?.close
                                            newestCandleText = saved.first.firstOrNull()?.let {
                                                "آخر شمعة محفوظة: " + (if (it.isClosed) "مغلقة" else "مفتوحة") +
                                                    " • " + formatTimestamp(it.openTimeEpochMs)
                                            } ?: "لا توجد شموع محفوظة."
                                            lastSuccessText = saved.second?.let { status ->
                                                status.lastSuccessAtEpochMs?.let {
                                                    "آخر نجاح محفوظ: " + formatTimestamp(it) + " • الحالة: " + status.status
                                                }
                                            } ?: "لا يوجد تحديث ناجح محفوظ."
                                            val newest = result.candles.maxByOrNull { it.openTimeEpochMs }
                                            marketMessage = "تم استلام ${result.candles.size} شمعة وحفظها محلياً. " +
                                                (if (newest?.isClosed == true) "الشمعة الأحدث مغلقة." else "الشمعة الأحدث مفتوحة أو غير مؤكدة الإغلاق.")
                                        }
                                        is MarketFetchResult.Failure -> {
                                            val status = withContext(Dispatchers.IO) {
                                                repository.marketSourceStatus(marketDataSource.sourceId, "BTCUSDT", "1m")
                                            }
                                            lastSuccessText = status?.lastSuccessAtEpochMs?.let {
                                                "آخر نجاح محفوظ: " + formatTimestamp(it) + " • الحالة الحالية: " + status.status
                                            } ?: "لا يوجد تحديث ناجح محفوظ."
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
                    Button(
                        enabled = !marketLoading,
                        onClick = {
                            scope.launch {
                                marketLoading = true
                                marketMessage = "جارٍ تحديث الأطر الزمنية بالتتابع..."
                                val summaries = mutableListOf<String>()
                                try {
                                    for (frame in listOf("1m", "5m", "15m", "1h")) {
                                        when (val result = repository.refreshMarketCandles(
                                            marketDataSource, "BTCUSDT", frame, 300
                                        )) {
                                            is MarketFetchResult.Success -> summaries +=
                                                "$frame: تم حفظ ${result.candles.size} شمعة"
                                            is MarketFetchResult.Failure -> summaries +=
                                                "$frame: تعذر التحديث (${result.category})"
                                        }
                                    }
                                    timeframeSummary = withContext(Dispatchers.IO) {
                                        listOf("1m", "5m", "15m", "1h").map { frame ->
                                            "$frame: " + repository.recentMarketCandles("BTCUSDT", frame, 300).size +
                                                " شمعة محفوظة"
                                        }
                                    }
                                    e2SpotQualitySummary = withContext(Dispatchers.IO) {
                                        listOf("1m", "5m", "15m", "1h").map { frame ->
                                            formatE2Quality(repository.e2CandleQuality("BTCUSDT", frame))
                                        }
                                    }
                                    val oneMinute = withContext(Dispatchers.IO) {
                                        Pair(
                                            repository.recentMarketCandles("BTCUSDT", "1m", 300),
                                            repository.marketSourceStatus(marketDataSource.sourceId, "BTCUSDT", "1m")
                                        )
                                    }
                                    candleCount = oneMinute.first.size
                                    latestPrice = oneMinute.first.firstOrNull()?.close
                                    newestCandleText = oneMinute.first.firstOrNull()?.let {
                                        "آخر شمعة محفوظة: " + (if (it.isClosed) "مغلقة" else "مفتوحة") +
                                            " • " + formatTimestamp(it.openTimeEpochMs)
                                    } ?: "لا توجد شموع محفوظة."
                                    lastSuccessText = oneMinute.second?.let { status ->
                                        status.lastSuccessAtEpochMs?.let {
                                            "آخر نجاح محفوظ: " + formatTimestamp(it) + " • الحالة: " + status.status
                                        }
                                    } ?: "لا يوجد تحديث ناجح محفوظ."
                                    marketMessage = summaries.joinToString(" • ")
                                } catch (error: Exception) {
                                    marketMessage = "تعذر إكمال تحديث الأطر: " + (error.message ?: "خطأ غير معروف")
                                } finally {
                                    marketLoading = false
                                }
                            }
                        }
                    ) {
                        Text(if (marketLoading) "جارٍ تحديث الأطر..." else "تحديث جميع الأطر الزمنية")
                    }
                    Button(
                        enabled = !csvImporting && !marketLoading,
                        onClick = { csvLauncher.launch(arrayOf("*/*")) }
                    ) {
                        Text(if (csvImporting) "جارٍ استيراد الملف..." else "استيراد شموع من ملف CSV")
                    }
                    Text(csvImportMessage, style = MaterialTheme.typography.bodySmall)
                    Text("الملف المستورد يُوسم USER_CSV_IMPORT؛ لا يُعد مصدر Headway موثقاً تلقائياً. الصيغة المطلوبة موضحة في docs/CSV_IMPORT_FORMAT.md.",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text("بيانات تحليلية فقط؛ لا تصدر إشارة ولا تنفذ صفقة.",
                        style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("منصة Headway MT5 WebTerminal", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("تفتح صفحة Headway الرسمية التي تعرض الدخول إلى WebTerminal من المتصفح. تسجيل الدخول وإرسال أي أمر يتمان يدوياً داخل منصة الوسيط، وليس من مرصاد.")
                    Button(
                        onClick = {
                            try {
                                context.startActivity(
                                    Intent(Intent.ACTION_VIEW, Uri.parse("https://hw-fxtrade.com/trade/platforms"))
                                )
                            } catch (_: Exception) {
                                marketMessage = "تعذر فتح صفحة Headway؛ افتحها من متصفح الجهاز."
                            }
                        }
                    ) {
                        Text("فتح صفحة Headway الرسمية")
                    }
                    Text("لا يطلب مرصاد كلمة مرور الوسيط ولا يخزن جلسة MT5 ولا يرسل أوامر تداول.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
        item {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("سجل الصفقات اليدوي", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("إدخال توثيقي محلي فقط. لا يفتح التطبيق صفقات ولا يحسب ربحاً أو خسارة.")
                    Text("الصفقات المفتوحة المسجلة: $openTradeCount")
                    OutlinedTextField(
                        value = tradeSymbol,
                        onValueChange = { tradeSymbol = it.uppercase(Locale.ROOT) },
                        label = { Text("الرمز") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = tradeSide,
                        onValueChange = { tradeSide = it.uppercase(Locale.ROOT) },
                        label = { Text("الاتجاه: BUY أو SELL") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = tradeQuantity,
                        onValueChange = { tradeQuantity = it },
                        label = { Text("الكمية") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = tradeEntryPrice,
                        onValueChange = { tradeEntryPrice = it },
                        label = { Text("سعر الدخول") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                    OutlinedTextField(
                        value = tradeNotes,
                        onValueChange = { tradeNotes = it },
                        label = { Text("ملاحظات اختيارية") },
                        modifier = Modifier.fillMaxWidth()
                    )
                    Button(
                        onClick = {
                            val quantity = tradeQuantity.toBigDecimalOrNull()
                            val entry = tradeEntryPrice.toBigDecimalOrNull()
                            when {
                                !tradeSymbol.matches(Regex("[A-Z0-9]{5,20}")) ->
                                    tradeMessage = "تحقق من رمز الأصل."
                                tradeSide !in setOf("BUY", "SELL") ->
                                    tradeMessage = "اكتب BUY أو SELL في خانة الاتجاه."
                                quantity == null || quantity <= java.math.BigDecimal.ZERO ->
                                    tradeMessage = "أدخل كمية رقمية أكبر من صفر."
                                entry == null || entry <= java.math.BigDecimal.ZERO ->
                                    tradeMessage = "أدخل سعر دخول رقمي أكبر من صفر."
                                else -> scope.launch {
                                    val now = System.currentTimeMillis()
                                    try {
                                        withContext(Dispatchers.IO) {
                                            repository.saveTradeRecord(
                                                TradeRecordEntity(
                                                    id = UUID.randomUUID().toString(),
                                                    symbol = tradeSymbol,
                                                    side = tradeSide,
                                                    quantityText = quantity.toPlainString(),
                                                    entryPriceText = entry.toPlainString(),
                                                    exitPriceText = null,
                                                    openedAtEpochMs = now,
                                                    closedAtEpochMs = null,
                                                    status = "OPEN",
                                                    brokerLabel = null,
                                                    notes = tradeNotes.ifBlank { null },
                                                    createdAtEpochMs = now,
                                                    updatedAtEpochMs = now
                                                )
                                            )
                                        }
                                        val trades = withContext(Dispatchers.IO) {
                                            Pair(repository.openTradeRecords(), repository.recentTradeRecords(5))
                                        }
                                        openTradeCount = trades.first.size
                                        recentTrades = trades.second
                                        tradeQuantity = ""
                                        tradeEntryPrice = ""
                                        tradeNotes = ""
                                        tradeMessage = "تم حفظ السجل محلياً."
                                    } catch (error: Exception) {
                                        tradeMessage = "تعذر حفظ السجل: " + (error.message ?: "خطأ غير معروف")
                                    }
                                }
                            }
                        },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("حفظ الصفقة في السجل المحلي")
                    }
                    Text(tradeMessage, style = MaterialTheme.typography.bodySmall)
                    Text("آخر السجلات:", fontWeight = FontWeight.Medium)
                    if (recentTrades.isEmpty()) {
                        Text("لا توجد صفقات مسجلة بعد.", style = MaterialTheme.typography.bodySmall)
                    } else {
                        recentTrades.forEach { trade ->
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(trade.symbol + " • " + trade.side + " • " + trade.status,
                                    fontWeight = FontWeight.Medium)
                                Text("الكمية: " + trade.quantityText + " • الدخول: " + trade.entryPriceText,
                                    style = MaterialTheme.typography.bodySmall)
                                Text("وقت الفتح: " + formatTimestamp(trade.openedAtEpochMs),
                                    style = MaterialTheme.typography.bodySmall)
                                if (trade.status == "OPEN") {
                                    Button(onClick = {
                                        closingTradeId = trade.id
                                        tradeExitPrice = ""
                                        tradeMessage = "أدخل سعر الخروج لتوثيق إغلاق السجل."
                                    }) {
                                        Text("تسجيل إغلاق هذه الصفقة")
                                    }
                                } else {
                                    Text("سعر الخروج: " + (trade.exitPriceText ?: "غير متوفر"),
                                        style = MaterialTheme.typography.bodySmall)
                                }
                            }
                        }
                    }
                    if (closingTradeId != null) {
                        OutlinedTextField(
                            value = tradeExitPrice,
                            onValueChange = { tradeExitPrice = it },
                            label = { Text("سعر الخروج") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )
                        Button(
                            onClick = {
                                val exit = tradeExitPrice.toBigDecimalOrNull()
                                if (exit == null || exit <= java.math.BigDecimal.ZERO) {
                                    tradeMessage = "أدخل سعر خروج رقمي أكبر من صفر."
                                } else {
                                    scope.launch {
                                        try {
                                            val changed = withContext(Dispatchers.IO) {
                                                repository.closeTradeRecord(
                                                    closingTradeId!!, exit.toPlainString(), System.currentTimeMillis()
                                                )
                                            }
                                            val trades = withContext(Dispatchers.IO) {
                                                Pair(repository.openTradeRecords(), repository.recentTradeRecords(5))
                                            }
                                            openTradeCount = trades.first.size
                                            recentTrades = trades.second
                                            tradeMessage = if (changed == 1) {
                                                "تم حفظ إغلاق السجل محلياً؛ لم يُحسب ربح أو خسارة."
                                            } else {
                                                "لم يتغير السجل؛ ربما أُغلق سابقاً."
                                            }
                                            closingTradeId = null
                                            tradeExitPrice = ""
                                        } catch (error: Exception) {
                                            tradeMessage = "تعذر تحديث السجل: " + (error.message ?: "خطأ غير معروف")
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("حفظ سعر الخروج وإغلاق السجل")
                        }
                    }
                }
            }
        }
        item {
            Text("محركات المعلومات", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(2.dp))
            Text("وفق خارطة مرصاد، محركات المعلومات هي E1 وE2 وE3 فقط. لا تصدر الشاشة أصواتاً أو توصيات بعد.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        items(informationEngines) { engine ->
            Card(Modifier.fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(engine.id, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                    Column(Modifier.weight(1f)) {
                        Text(engine.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        Text(engine.purpose, style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(engine.status, style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.tertiary)
                    }
                }
            }
        }
        item {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Decision Coordinator", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("طبقة تجميع وتحقق ونشر لمخرجات E1/E2/E3، وليست محرك معلومات رابعاً. لم تُنفذ بعد.")
                    Text("ستبقى BUY وSELL وNEUTRAL وABSTENTION وUNALLOCATED فئات منفصلة، دون إعادة توزيع.")
                }
            }
        }
        item {
            Card {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("المستهلكون اللاحقون E4–E7", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("تستقبل السياق المنشور من المنسق. لا يعيد أي مستهلك بناء الأدلة الخام من مصادر موازية.")
                    Text("هذه الوحدات خارج نطاق تطوير محركات المعلومات، وتبقى غير مفعلة في النسخة الحالية.")
                }
            }
        }
        item {
            Text("نسخة تأسيسية 0.1.0 • لا تتصل بحساب وسيط ولا تنفّذ تداولاً.",
                style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

private fun formatE2Quality(report: E2CandleQualityReport): String {
    val age = report.ageSinceLatestCloseMs?.let { (it / 1000L).toString() + "s" } ?: "غير متاح"
    return "${report.interval}: ${report.candleCount} شمعة، مغلقة ${report.closedCount}، مفتوحة ${report.openCount}، " +
        "فجوات ${report.gapCount}، OHLC غير صالح ${report.invalidOhlcCount}، حجم غير صالح ${report.invalidVolumeCount}، " +
        "عمر آخر إغلاق ${age}"
}

private fun e1EvidenceLabel(item: ExternalEvidenceEntity): String = when (item.category) {
    "FUNDING_RATE" -> "Funding rate: ${item.valueText}" +
        (item.secondaryValueText?.let { " • mark price: $it" } ?: "")
    "OPEN_INTEREST" -> "Open interest: ${item.valueText}"
    "MARK_PRICE" -> "Mark price: ${item.valueText} USDT"
    "INDEX_PRICE" -> "Index price: ${item.valueText} USDT"
    "MARK_INDEX_PREMIUM" -> "Mark/index premium: ${item.valueText}"
    "FEAR_GREED" -> "Fear & Greed: ${item.valueText}/100 • ${item.secondaryValueText ?: "غير مصنف"}"
    else -> item.category + ": " + item.valueText
}

private fun formatTimestamp(epochMs: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.getDefault()).format(Date(epochMs))

@Composable
private fun StatusRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
        Text(value, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}
