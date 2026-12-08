package ua.tryvoha.alert

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.*

private val Black = Color(0xFF0B0B0D)
private val Panel = Color(0xFF19191E)
private val Gold = Color(0xFFE9B949)
private val White = Color(0xFFF5F2EA)
private val Muted = Color(0xFFAAA69D)
private val Red = Color(0xFFD94B4B)
private val Green = Color(0xFF3A9D72)

data class Region(val name: String, val lat: Double, val lon: Double, val active: Boolean = false, val threats: List<String> = emptyList())

private val regionBase = listOf(
    Region("Вінницька область",49.23,28.47), Region("Волинська область",50.75,25.34),
    Region("Дніпропетровська область",48.46,35.05), Region("Донецька область",48.02,37.80),
    Region("Житомирська область",50.25,28.66), Region("Закарпатська область",48.62,22.30),
    Region("Запорізька область",47.84,35.14), Region("Івано-Франківська область",48.92,24.71),
    Region("Київська область",50.45,30.52), Region("Кіровоградська область",48.51,32.26),
    Region("Луганська область",48.57,39.31), Region("Львівська область",49.84,24.03),
    Region("Миколаївська область",46.97,31.99), Region("Одеська область",46.48,30.73),
    Region("Полтавська область",49.59,34.55), Region("Рівненська область",50.62,26.25),
    Region("Сумська область",50.91,34.80), Region("Тернопільська область",49.55,25.59),
    Region("Харківська область",49.99,36.23), Region("Херсонська область",46.64,32.62),
    Region("Хмельницька область",49.42,26.99), Region("Черкаська область",49.44,32.06),
    Region("Чернівецька область",48.29,25.94), Region("Чернігівська область",51.50,31.29),
    Region("м. Київ",50.45,30.52), Region("АР Крим",44.95,34.10), Region("м. Севастополь",44.62,33.53)
)

class MainActivity : ComponentActivity() {
    private val notificationPermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) {}
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        createChannel()
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
        setContent { TryvohaApp(this) }
    }
    private fun createChannel() {
        val channel = NotificationChannel("air_alerts", "Повітряні тривоги", NotificationManager.IMPORTANCE_HIGH).apply {
            description = "Сповіщення про регіональні повітряні загрози"
            enableVibration(true)
        }
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }
    fun notifyAlert(count: Int) {
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val n = NotificationCompat.Builder(this, "air_alerts")
            .setSmallIcon(android.R.drawable.ic_dialog_alert)
            .setContentTitle("ТРИВОГА ДЛЯ УКРАЇНИ")
            .setContentText("Оновлено активні попередження: $count регіонів")
            .setPriority(NotificationCompat.PRIORITY_HIGH).setAutoCancel(true).build()
        getSystemService(NotificationManager::class.java).notify(1001, n)
    }
}

@Composable
private fun TryvohaApp(context: MainActivity) {
    val prefs = remember { context.getSharedPreferences("tryvoha", Context.MODE_PRIVATE) }
    var token by remember { mutableStateOf(prefs.getString("token", "") ?: "") }
    var showSettings by remember { mutableStateOf(false) }
    var regions by remember { mutableStateOf(regionBase) }
    var status by remember { mutableStateOf("ДАНІ ЩЕ НЕ ОТРИМАНО") }
    var updated by remember { mutableStateOf("Підключіть API-токен у налаштуваннях") }
    var busy by remember { mutableStateOf(false) }
    var lastAlertCount by remember { mutableIntStateOf(-1) }
    val scope = rememberCoroutineScope()

    suspend fun refresh() {
        if (token.isBlank()) { status = "ДЖЕРЕЛО НЕ ПІДКЛЮЧЕНО"; updated = "Потрібен персональний токен alerts.in.ua"; return }
        busy = true
        try {
            val result = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val conn = (URL("https://api.alerts.in.ua/v1/alerts/active.json").openConnection() as HttpURLConnection)
                conn.connectTimeout = 12000; conn.readTimeout = 12000
                conn.setRequestProperty("Authorization", "Bearer $token")
                try {
                    if (conn.responseCode != 200) throw Exception("HTTP ${conn.responseCode}")
                    JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
                } finally { conn.disconnect() }
            }
            val active = mutableMapOf<String, MutableSet<String>>()
            val arr = result.optJSONArray("alerts") ?: throw Exception("Невідомий формат відповіді API")
            for (i in 0 until arr.length()) {
                val a = arr.optJSONObject(i) ?: continue
                val name = a.optString("location_oblast", a.optString("location_title", ""))
                if (name.isBlank()) continue
                val set = active.getOrPut(name) { mutableSetOf() }
                val threats = a.optJSONArray("threats")
                if (threats != null) for (j in 0 until threats.length()) {
                    val t = threats.optJSONObject(j) ?: continue
                    set.add(t.optString("threat_type", "інша загроза"))
                }
                if (set.isEmpty()) set.add(a.optString("alert_type", "повітряна тривога"))
            }
            regions = regionBase.map { base ->
                val match = active.entries.firstOrNull { (key, _) -> key.contains(base.name, true) || base.name.contains(key, true) }
                base.copy(active = match != null, threats = match?.value?.toList() ?: emptyList())
            }
            val count = regions.count { it.active }
            status = if (count > 0) "АКТИВНІ ПОПЕРЕДЖЕННЯ: $count" else "АКТИВНИХ ПОПЕРЕДЖЕНЬ НЕ ОТРИМАНО"
            updated = "Джерело alerts.in.ua • ${java.text.SimpleDateFormat("dd.MM.yyyy HH:mm:ss", java.util.Locale("uk","UA")).format(java.util.Date())}"
            if (lastAlertCount >= 0 && count > lastAlertCount) context.notifyAlert(count)
            lastAlertCount = count
        } catch (e: Exception) {
            updated = "Не вдалося оновити дані: ${e.message ?: "помилка мережі"}. Попередній стан не вважайте актуальним."
            status = "СТАН ТРИВОГ НЕВІДОМИЙ"
        } finally { busy = false }
    }

    LaunchedEffect(token) {
        while (true) { refresh(); delay(60_000) }
    }

    MaterialTheme(colorScheme = darkColorScheme(
        background = Black, surface = Panel, primary = Gold, onPrimary = Black,
        onBackground = White, onSurface = White, error = Red
    )) {
        Surface(Modifier.fillMaxSize(), color = Black) {
            Column(Modifier.fillMaxSize().padding(horizontal = 16.dp)) {
                Row(Modifier.fillMaxWidth().padding(top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("ТРИВОГА ДЛЯ УКРАЇНИ", color = Gold, fontSize = 22.sp, fontWeight = FontWeight.Black)
                        Text("ОФІЦІЙНІ РЕГІОНАЛЬНІ ПОПЕРЕДЖЕННЯ", color = Muted, fontSize = 10.sp)
                    }
                    IconButton(onClick = { showSettings = true }) { Icon(Icons.Default.Settings, "Налаштування", tint = Gold) }
                    IconButton(onClick = { scope.launch { refresh() } }, enabled = !busy) { Icon(Icons.Default.Refresh, "Оновити", tint = Gold) }
                }
                Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(16.dp), modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(status, color = if (regions.any { it.active }) Red else Gold, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                        Spacer(Modifier.height(6.dp))
                        Text(updated, color = Muted, fontSize = 11.sp)
                        if (busy) { Spacer(Modifier.height(10.dp)); LinearProgressIndicator(Modifier.fillMaxWidth(), color = Gold) }
                    }
                }
                Text("СТАН ОБЛАСТЕЙ УКРАЇНИ", color = Gold, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
                LazyColumn(verticalArrangement = Arrangement.spacedBy(7.dp), contentPadding = PaddingValues(bottom = 18.dp)) {
                    items(regions) { r ->
                        Card(colors = CardDefaults.cardColors(containerColor = Panel), shape = RoundedCornerShape(10.dp), modifier = Modifier.fillMaxWidth()) {
                            Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                                Column(Modifier.weight(1f)) {
                                    Text(r.name, color = White, fontWeight = FontWeight.SemiBold)
                                    Text(if (r.active) r.threats.joinToString().ifBlank { "Активне попередження" } else "Даних про активну тривогу не отримано", color = Muted, fontSize = 11.sp)
                                }
                                Text(if (r.active) "ТРИВОГА" else "—", color = if (r.active) Red else Green, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                            }
                        }
                    }
                }
                if (showSettings) {
                    AlertDialog(onDismissRequest = { showSettings = false }, containerColor = Panel,
                        title = { Text("Налаштування API", color = Gold) },
                        text = {
                            Column {
                                Text("Введіть власний персональний токен alerts.in.ua. Не публікуйте його та не надсилайте стороннім.", color = Muted, fontSize = 12.sp)
                                Spacer(Modifier.height(10.dp))
                                OutlinedTextField(value = token, onValueChange = { token = it }, label = { Text("API token") }, visualTransformation = PasswordVisualTransformation(), singleLine = true)
                            }
                        },
                        confirmButton = { TextButton(onClick = { prefs.edit().putString("token", token.trim()).apply(); showSettings = false; scope.launch { refresh() } }) { Text("ЗБЕРЕГТИ", color = Gold) } },
                        dismissButton = { TextButton(onClick = { showSettings = false }) { Text("СКАСУВАТИ", color = Muted) } }
                    )
                }
                Text("Не замінює сирени та офіційні вказівки. Не використовуйте як єдине джерело безпеки. Точні координати й маршрути повітряних цілей не показуються.", color = Muted, fontSize = 10.sp, modifier = Modifier.padding(bottom = 8.dp))
            }
        }
    }
}
