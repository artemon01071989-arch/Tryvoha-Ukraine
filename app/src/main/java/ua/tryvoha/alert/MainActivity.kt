package ua.tryvoha.alert

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.speech.tts.TextToSpeech
import android.speech.tts.Voice
import android.widget.Toast
import android.os.Build
import android.os.Bundle
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Map
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

private val Navy = Color(0xFF071426)
private val Panel = Color(0xFF102744)
private val Gold = Color(0xFFFFD43B)
private val White = Color(0xFFF5F7FB)
private val Muted = Color(0xFFB8C7D9)
private val Red = Color(0xFFFF5364)
private val Green = Color(0xFF38C98A)
private const val ALERTS_PROXY_URL = "https://udwbrzpezggyhtapihvq.supabase.co/functions/v1/ukraine-alerts-shared"
private const val SUPABASE_PUBLISHABLE_KEY = "sb_publishable__bDuCvZn1mwhhgCGxvO59A_s8lc7-i4"

data class Region(val name: String, val active: Boolean = false, val threats: List<String> = emptyList(), val sources: List<String> = emptyList(), val known: Boolean = false, val sourceCount: Int = 0, val agreement: String = "unknown")
data class SourceState(val name: String, val ok: Boolean, val error: String, val count: Int, val stale: Boolean = false, val httpStatus: Int = 0, val responseMs: Int = 0, val official: Boolean = false)

private val regionNames = listOf(
"Вінницька область","Волинська область","Дніпропетровська область","Донецька область","Житомирська область",
"Закарпатська область","Запорізька область","Івано-Франківська область","Київська область","Кіровоградська область",
"Луганська область","Львівська область","Миколаївська область","Одеська область","Полтавська область","Рівненська область",
"Сумська область","Тернопільська область","Харківська область","Херсонська область","Хмельницька область",
"Черкаська область","Чернівецька область","Чернігівська область","м. Київ","АР Крим","м. Севастополь"
)

class MainActivity : ComponentActivity() {
    private var speech: TextToSpeech? = null
    private var speechReady = false
    private var selectedSpeechVoice = "female"
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val channel = NotificationChannel("air_alerts", "Повітряні тривоги", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Регіональні офіційні попередження"
            enableVibration(true)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        selectedSpeechVoice = getSharedPreferences("tryvoha", Context.MODE_PRIVATE).getString("speech_voice", "female") ?: "female"
        speech = TextToSpeech(this) { result ->
            speechReady = result == TextToSpeech.SUCCESS
            if (speechReady) {
                speech?.language = Locale("uk", "UA")
                applySpeechVoice(selectedSpeechVoice)
            }
        }
        setContent { TryvohaApp(this) }
    }
    private fun applySpeechVoice(kind: String): Boolean {
        val engine = speech ?: return false
        val voices = engine.voices ?: return false
        val ukrainian = voices.filter { it.locale.language.equals("uk", true) }
        val preferred = ukrainian.firstOrNull { voice ->
            val description = (voice.name + " " + voice.features.joinToString(" ")).lowercase(Locale.ROOT)
            if (kind == "female") listOf("female", "woman", "uk-f", "uk_f", "жін").any { it in description }
            else listOf("male", "man", "uk-m", "uk_m", "чол").any { it in description }
        }
        if (preferred != null) return engine.setVoice(preferred) == TextToSpeech.SUCCESS
        val defaultUkrainian = ukrainian.firstOrNull()
        if (defaultUkrainian != null) engine.setVoice(defaultUkrainian)
        return false
    }
    fun chooseSpeechVoice(kind: String) {
        selectedSpeechVoice = kind
        getSharedPreferences("tryvoha", Context.MODE_PRIVATE).edit().putString("speech_voice", kind).apply()
        if (speechReady) {
            val matched = applySpeechVoice(kind)
            if (!matched) Toast.makeText(this, "У системному синтезаторі не знайдено окремий ${if (kind == "female") "жіночий" else "чоловічий"} український голос. Перевірте встановлені голоси в налаштуваннях Android.", Toast.LENGTH_LONG).show()
        }
    }
    fun previewSpeech() {
        if (!speechReady) { Toast.makeText(this, "Голосовий модуль ще завантажується", Toast.LENGTH_SHORT).show(); return }
        applySpeechVoice(selectedSpeechVoice)
        speech?.speak("Увага. Повітряна тривога. Перейдіть в укриття та стежте за офіційними повідомленнями.", TextToSpeech.QUEUE_FLUSH, null, "alert_voice_preview")
    }
    fun notifyAlert(count: Int) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val n = NotificationCompat.Builder(this, "air_alerts")
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("ТРИВОГА ДЛЯ УКРАЇНИ")
            .setContentText("Нові регіональні попередження: $count областей")
            .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).build()
        getSystemService(NotificationManager::class.java).notify(1001, n)
        if (speechReady) {
            applySpeechVoice(selectedSpeechVoice)
            speech?.speak("Увага. Нові регіональні попередження. Активних регіонів: $count. Стежте за офіційними повідомленнями та прямуйте в укриття за потреби.", TextToSpeech.QUEUE_ADD, null, "air_alert_$count")
        }
    }
    override fun onDestroy() {
        speech?.stop()
        speech?.shutdown()
        speech = null
        super.onDestroy()
    }
}

@Composable
private fun TryvohaApp(context: MainActivity) {
    val prefs = remember { context.getSharedPreferences("tryvoha", Context.MODE_PRIVATE) }
    var regions by remember { mutableStateOf(regionNames.map { Region(it) }) }
    var sources by remember { mutableStateOf(emptyList<SourceState>()) }
    var status by remember { mutableStateOf("ОЧІКУВАННЯ ДАНИХ") }
    var updated by remember { mutableStateOf("Підключення до сервера…") }
    var busy by remember { mutableStateOf(false) }
    var selected by remember { mutableIntStateOf(0) }
    var notifications by remember { mutableStateOf(prefs.getBoolean("notifications", true)) }
    var speechVoice by remember { mutableStateOf(prefs.getString("speech_voice", "female") ?: "female") }
    var history by remember { mutableStateOf(prefs.getString("history", "")!!.split("\\n").filter { it.isNotBlank() }.take(30)) }
    var lastCount by remember { mutableIntStateOf(-1) }
    val scope = rememberCoroutineScope()

    suspend fun refresh() {
        if (busy) return
        busy = true
        try {
            val result = withContext(Dispatchers.IO) {
                val conn = URL(ALERTS_PROXY_URL).openConnection() as HttpURLConnection
                conn.connectTimeout = 12000; conn.readTimeout = 12000
                conn.setRequestProperty("apikey", SUPABASE_PUBLISHABLE_KEY)
                conn.setRequestProperty("Accept", "application/json")
                conn.setRequestProperty("X-Client-App", "tryvoha-ukraine")
                try {
                    val code = conn.responseCode
                    val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                    val body = stream?.bufferedReader()?.use { it.readText() }.orEmpty()
                    val json = JSONObject(body.ifBlank { "{}" })
                    if (code !in 200..299) throw Exception(json.optString("message", "Немає відповіді від сервісів (HTTP $code)"))
                    json
                } finally { conn.disconnect() }
            }
            val active = linkedMapOf<String, MutableSet<String>>()
            val sourceMap = linkedMapOf<String, MutableSet<String>>()
            val arr = result.optJSONArray("alerts") ?: org.json.JSONArray()
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                val name = a.optString("location_oblast").ifBlank { a.optString("location_title") }
                if (name.isBlank()) continue
                val threatList = a.optJSONArray("threat_categories")
                if (threatList != null && threatList.length() > 0) {
                    for (j in 0 until threatList.length()) active.getOrPut(name) { linkedSetOf() }.add(threatList.optString(j))
                } else active.getOrPut(name) { linkedSetOf() }.add(a.optString("alert_type", "Повітряна тривога"))
                val src = a.optJSONArray("sources")
                if (src != null) for (j in 0 until src.length()) sourceMap.getOrPut(name) { linkedSetOf() }.add(src.optString(j))
            }
            val partialData = result.optBoolean("partial", false)
            regions = regionNames.map { base ->
                val match = active.keys.firstOrNull { it.contains(base, true) || base.contains(it, true) }
                // In a partial response, absence of an alert is not proof of all-clear.
                Region(base, match != null, match?.let { active[it]?.toList() } ?: emptyList(), match?.let { sourceMap[it]?.toList() } ?: emptyList(), !partialData || match != null, match?.let { key -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.firstOrNull { it.optString("location_oblast").ifBlank { it.optString("location_title") } == key }?.optInt("source_count", sourceMap[key]?.size ?: 0) } ?: 0, match?.let { key -> (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.firstOrNull { it.optString("location_oblast").ifBlank { it.optString("location_title") } == key }?.optString("agreement", "unknown") } ?: "unknown")
            }
            val sourceArray = result.optJSONArray("source_status") ?: org.json.JSONArray()
            sources = (0 until sourceArray.length()).mapNotNull { i ->
                val s = sourceArray.optJSONObject(i) ?: return@mapNotNull null
                SourceState(s.optString("name"), s.optBoolean("ok"), s.optString("error"), s.optInt("active_regions"), s.optBoolean("stale"), s.optInt("http_status"), s.optInt("response_ms"), s.optBoolean("official"))
            }
            val count = regions.count { it.active }
            status = when {
                result.optBoolean("partial") -> "ЧАСТКОВІ ДАНІ • АКТИВНО: $count РЕГІОНІВ"
                count > 0 -> "АКТИВНІ ПОПЕРЕДЖЕННЯ: $count"
                else -> "АКТИВНИХ ПОПЕРЕДЖЕНЬ НЕ ОТРИМАНО"
            }
            updated = "Оновлено: " + (result.optString("updated_at").takeIf { it.isNotBlank() } ?: "час невідомий")
            if (count > lastCount && lastCount >= 0 && notifications) context.notifyAlert(count)
            if (count != lastCount) {
                val line = java.text.SimpleDateFormat("dd.MM HH:mm", java.util.Locale("uk","UA")).format(java.util.Date()) + " • активних регіонів: $count"
                history = (listOf(line) + history).take(30)
                prefs.edit().putString("history", history.joinToString("\\n")).apply()
            }
            lastCount = count
        } catch (e: Exception) {
            status = "СТАН ТРИВОГ НЕВІДОМИЙ"
            regions = regions.map { it.copy(known = false) }
            updated = "Оновлення не вдалося: ${e.message ?: "помилка мережі"}. Старі дані не є підтвердженням поточного стану."
        } finally { busy = false }
    }

    LaunchedEffect(Unit) { while (true) { refresh(); delay(60_000) } }

    MaterialTheme(colorScheme = darkColorScheme(background = Navy, surface = Panel, primary = Gold, onPrimary = Navy, onBackground = White, onSurface = White, error = Red)) {
        Scaffold(
            containerColor = Navy,
            bottomBar = {
                NavigationBar(containerColor = Panel, contentColor = Gold) {
                    val labels = listOf("Огляд","Мапа","Області","Історія","Налаштування")
                    val icons = listOf(Icons.Filled.Home, Icons.Filled.Map, Icons.Filled.Map, Icons.Filled.History, Icons.Filled.Settings)
                    labels.forEachIndexed { index, label ->
                        NavigationBarItem(selected = selected == index, onClick = { selected = index }, icon = { Icon(icons[index], label) }, label = { Text(label, fontSize = 9.sp) }, colors = NavigationBarItemDefaults.colors(selectedIconColor = Gold, selectedTextColor = Gold, indicatorColor = Navy, unselectedIconColor = Muted, unselectedTextColor = Muted))
                    }
                }
            }
        ) { padding ->
            Column(Modifier.fillMaxSize().padding(padding).padding(horizontal = 14.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 12.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("ТРИВОГА ДЛЯ УКРАЇНИ", color = Gold, fontSize = 21.sp, fontWeight = FontWeight.Black)
                        Text("РЕГІОНАЛЬНІ ПОПЕРЕДЖЕННЯ • УКРАЇНА", color = Muted, fontSize = 9.sp)
                    }
                    IconButton(onClick = { scope.launch { refresh() } }, enabled = !busy) { Icon(Icons.Default.Refresh, "Оновити", tint = Gold) }
                }
                when (selected) {
                    0 -> OverviewScreen(status, updated, regions, sources, busy) { selected = 1 }
                    1 -> MapScreen(regions)
                    2 -> RegionScreen(regions)
                    3 -> HistoryScreen(history)
                    else -> SettingsScreen(notifications, { notifications = it; prefs.edit().putBoolean("notifications", it).apply() }, sources, speechVoice, { speechVoice = it; context.chooseSpeechVoice(it) }, { context.previewSpeech() })
                }
            }
        }
    }
}

@Composable
private fun StatusCard(status: String, updated: String, busy: Boolean) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(status, color = if (status.contains("АКТИВНІ") || status.contains("ТРИВОГА")) Red else Gold, fontSize = 17.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(6.dp)); Text(updated, color = Muted, fontSize = 10.sp)
            if (busy) { Spacer(Modifier.height(10.dp)); LinearProgressIndicator(Modifier.fillMaxWidth(), color = Gold) }
        }
    }
}
@Composable
private fun OverviewScreen(status: String, updated: String, regions: List<Region>, sources: List<SourceState>, busy: Boolean, openMap: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        StatusCard(status, updated, busy)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatCard("ТРИВОГА", regions.count { it.active }.toString(), Red, Modifier.weight(1f))
            StatCard("БЕЗ АКТИВНОЇ", regions.count { !it.active }.toString(), Green, Modifier.weight(1f))
            StatCard("ДЖЕРЕЛА", "${sources.count { it.ok }}/${sources.size}", Gold, Modifier.weight(1f))
        }
        Text("КАРТА УКРАЇНИ", color = Gold, fontWeight = FontWeight.Bold, fontSize = 16.sp)
        MapView(regions, Modifier.weight(1f, fill = false).heightIn(min = 230.dp, max = 340.dp))
        OutlinedButton(onClick = openMap, modifier = Modifier.fillMaxWidth()) { Text("ВІДКРИТИ МАПУ ОБЛАСТЕЙ") }
        SourceSummary(sources)
        Text("Важливо: застосунок не замінює сирени, офіційні повідомлення та вказівки служб. Перевіряйте стан укриття й реагуйте на офіційні сигнали.", color = Muted, fontSize = 10.sp)
    }
}
@Composable
private fun StatCard(title: String, value: String, color: Color, modifier: Modifier = Modifier) {
    Card(modifier, colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(12.dp)) {
        Column(Modifier.padding(10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(title, color = Muted, fontSize = 9.sp); Text(value, color = color, fontSize = 21.sp, fontWeight = FontWeight.Bold)
        }
    }
}
@Composable
private fun MapScreen(regions: List<Region>) {
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("КАРТА ПОВІТРЯНИХ ПОПЕРЕДЖЕНЬ", color = Gold, fontWeight = FontWeight.Bold, fontSize = 15.sp)
        Text("Області України • червоний — тривога • сірий — немає даних", color = Muted, fontSize = 11.sp)
        MapView(regions, Modifier.fillMaxWidth().weight(1f).padding(bottom = 8.dp))
        Text("Типи загроз показуються у списку областей після отримання підтверджених даних. Карта не відображає координати чи маршрути цілей.", color = Muted, fontSize = 10.sp)
    }
}
@Composable
private fun MapView(regions: List<Region>, modifier: Modifier = Modifier) {
    val mapState = remember { mutableStateOf<android.webkit.WebView?>(null) }
    val stateJson = remember(regions) {
        val obj = JSONObject()
        regions.forEach { r ->
            val item = JSONObject()
            item.put("status", if (!r.known) "unknown" else if (r.active) "alert" else "clear")
            val threats = org.json.JSONArray()
            r.threats.forEach { threats.put(it) }
            item.put("threats", threats)
            obj.put(r.name, item)
        }
        obj.toString()
    }
    AndroidView(modifier = modifier.fillMaxWidth(), factory = { ctx ->
        WebView(ctx).apply {
            setBackgroundColor(android.graphics.Color.TRANSPARENT)
            settings.javaScriptEnabled = true
            webViewClient = object : WebViewClient() {
                override fun onPageFinished(view: WebView, url: String) {
                    view.evaluateJavascript("setAlerts(" + JSONObject.quote(stateJson) + ")", null)
                }
            }
            loadUrl("file:///android_asset/map.html")
            mapState.value = this
        }
    }, update = { view -> view.evaluateJavascript("setAlerts(" + JSONObject.quote(stateJson) + ")", null) })
}
@Composable
private fun RegionScreen(regions: List<Region>) {
    LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(bottom = 16.dp)) {
        item { Text("СТАН ОБЛАСТЕЙ УКРАЇНИ", color = Gold, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(vertical = 8.dp)) }
        items(regions) { r ->
            Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(r.name, color = White, fontWeight = FontWeight.SemiBold, fontSize = 13.sp)
                        if (r.active) Text(r.threats.joinToString(), color = Muted, fontSize = 10.sp)
                        if (r.active && r.sourceCount > 0) Text("Підтвердження джерел: ${r.sourceCount} • ${r.agreement}", color = Muted, fontSize = 9.sp)
                        if (r.sources.isNotEmpty()) Text("Джерела: " + r.sources.joinToString(), color = Muted, fontSize = 9.sp)
                    }
                    Text(if (r.active) "ТРИВОГА" else if (r.known) "СПОКІЙ" else "НЕМАЄ ДАНИХ", color = if (r.active) Red else if (r.known) Green else Muted, fontWeight = FontWeight.Bold, fontSize = 9.sp)
                }
            }
        }
    }
}
@Composable
private fun HistoryScreen(history: List<String>) {
    Column {
        Text("ІСТОРІЯ ОНОВЛЕНЬ", color = Gold, fontWeight = FontWeight.Bold, fontSize = 16.sp, modifier = Modifier.padding(vertical = 10.dp))
        if (history.isEmpty()) Text("Історія з’явиться після першого отримання даних.", color = Muted, fontSize = 12.sp)
        LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp)) {
            items(history) { line -> Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) { Text(line, color = White, modifier = Modifier.padding(12.dp), fontSize = 12.sp) } }
        }
    }
}
@Composable
private fun SettingsScreen(notifications: Boolean, onNotifications: (Boolean) -> Unit, sources: List<SourceState>, speechVoice: String, onSpeechVoice: (String) -> Unit, onPreviewSpeech: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("НАЛАШТУВАННЯ", color = Gold, fontWeight = FontWeight.Bold, fontSize = 17.sp)
        Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
            Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) { Text("Сповіщення", color = White, fontWeight = FontWeight.SemiBold); Text("Повідомляти про зміну кількості активних регіонів", color = Muted, fontSize = 10.sp) }
                Switch(checked = notifications, onCheckedChange = onNotifications)
            }
        }
        Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ГОЛОСОВЕ ПОВІДОМЛЕННЯ ТРИВОГИ", color = Gold, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    RadioButton(selected = speechVoice == "female", onClick = { onSpeechVoice("female") })
                    Text("Жіночий голос", color = White, modifier = Modifier.weight(1f))
                    RadioButton(selected = speechVoice == "male", onClick = { onSpeechVoice("male") })
                    Text("Чоловічий голос", color = White)
                }
                OutlinedButton(onClick = onPreviewSpeech, modifier = Modifier.fillMaxWidth()) { Text("ПРОСЛУХАТИ ПРИКЛАД", color = Gold) }
                Text("Доступність жіночого й чоловічого українських голосів залежить від голосового рушія та встановлених голосових пакетів Android.", color = Muted, fontSize = 10.sp)
            }
        }
        Text("СТАН ПІДКЛЮЧЕНЬ", color = Gold, fontWeight = FontWeight.Bold)
        SourceSummary(sources)
        Text("Оновлення автоматично приблизно раз на хвилину. Дані можуть затримуватися через роботу зовнішніх сервісів або інтернет.", color = Muted, fontSize = 11.sp)
    }
}
@Composable
private fun SourceSummary(sources: List<SourceState>) {
    Card(colors = CardDefaults.cardColors(containerColor = Panel), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("ДЖЕРЕЛА ІНФОРМАЦІЇ", color = Gold, fontWeight = FontWeight.Bold, fontSize = 13.sp)
            if (sources.isEmpty()) Text("Статус джерел ще не отримано.", color = Muted, fontSize = 11.sp)
            sources.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(if (s.ok) "●" else "●", color = if (s.ok) Green else Red, fontSize = 14.sp)
                    Spacer(Modifier.width(8.dp))
                    Column(Modifier.weight(1f)) {
                        Text(s.name, color = White, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                        Text(buildString { append(if (s.official) "ОФІЦІЙНЕ" else "ДОДАТКОВЕ"); if (s.stale) append(" • ЗАСТАРІЛЕ"); if (s.responseMs > 0) append(" • ${s.responseMs} мс"); if (s.httpStatus > 0) append(" • HTTP ${s.httpStatus}"); if (s.error.isNotBlank()) append(" • ${s.error}") }, color = Muted, fontSize = 9.sp)
                    }
                    Text(if (!s.ok) "ПОМИЛКА" else if (s.stale) "ЗАСТАРІЛЕ" else "ДОСТУПНЕ", color = if (!s.ok || s.stale) Red else Green, fontSize = 8.sp, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
