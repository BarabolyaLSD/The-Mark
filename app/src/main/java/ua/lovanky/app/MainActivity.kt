package ua.lovanky.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.*
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import kotlinx.coroutines.delay
import ua.lovanky.app.ble.BleGameService
import ua.lovanky.app.game.GameRepository
import java.util.Locale

private enum class GameScreen { HOME, SESSION, PLAYERS, PROFILE, SETTINGS }

private fun tr(key: String, language: String): String {
    val translations = mapOf(
        "ОТРИМАНІ МІТКИ" to listOf("TAGS RECEIVED", "OTRZYMANE ZNACZNIKI"),
        "МОВА" to listOf("LANGUAGE", "JĘZYK")
    )
    val values = translations[key] ?: return key
    return when (language) { "en" -> values[0]; "pl" -> values[1]; else -> key }
}

class MainActivity : ComponentActivity() {
    private var tagHolder by mutableStateOf(false)
    private var playerCount by mutableIntStateOf(1)
    private var peerNames by mutableStateOf(emptyList<String>())
    private var receivedTags by mutableIntStateOf(0)
    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == "ua.lovanky.app.PEERS_CHANGED") {
                playerCount = intent.getIntExtra("count", 1).coerceAtLeast(1)
                peerNames = intent.getStringArrayListExtra("names")?.toList() ?: emptyList()
            } else { tagHolder = GameRepository.isTagHolder(this@MainActivity); receivedTags = GameRepository.receivedTagCount(this@MainActivity) }
        }
    }
    private var registered = false
    private var hasBlePermissions by mutableStateOf(false)
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) {
        hasBlePermissions = bluetoothPermissions().all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
    }
    private val enableBluetooth = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNeededPermissions()
        tagHolder = GameRepository.isTagHolder(this)
        setContent {
            val forest = Color(0xFF10251F)
            val panel = Color(0xFF1B382F)
            val mint = Color(0xFF9BE3B0)
            val amber = Color(0xFFFFB45C)
            MaterialTheme(colorScheme = darkColorScheme(primary = mint, secondary = amber, background = forest, surface = panel, onSurface = Color.White, onBackground = Color.White)) {
                var language by remember { mutableStateOf(GameRepository.language(this)) }
                var nickname by remember { mutableStateOf(GameRepository.currentName(this)) }
                var avatar by remember { mutableStateOf(GameRepository.currentAvatar(this)) }
                var gameCode by remember { mutableStateOf(GameRepository.currentCode(this)) }
                var activeCode by remember { mutableStateOf(GameRepository.currentCode(this@MainActivity)) }
                var showQr by remember { mutableStateOf(false) }
                var status by remember { mutableStateOf(tr("Офлайн-гра поруч із друзями. Інтернет не потрібен.", language)) }
                var screen by remember { mutableStateOf(if (activeCode.isBlank()) GameScreen.HOME else GameScreen.SESSION) }
                var cooldown by remember { mutableLongStateOf(GameRepository.cooldownRemainingMs(this@MainActivity)) }
                LaunchedEffect(activeCode) {
                    while (true) { cooldown = GameRepository.cooldownRemainingMs(this@MainActivity); delay(1000L) }
                }
                Scaffold(containerColor = forest, bottomBar = {
                    NavigationBar(containerColor = Color(0xFF0B1C17)) {
                        listOf(Triple(GameScreen.HOME, tr("Старт", language), "⌂"), Triple(GameScreen.SESSION, tr("Сесія", language), "●"),
                            Triple(GameScreen.PLAYERS, tr("Гравці", language), "♟"), Triple(GameScreen.PROFILE, tr("Аватар", language), "☺"),
                            Triple(GameScreen.SETTINGS, tr("Опції", language), "⚙")).forEach { (target, label, glyph) ->
                            NavigationBarItem(selected = screen == target, onClick = {
                                if ((target == GameScreen.SESSION || target == GameScreen.PLAYERS) && activeCode.isBlank()) {
                                    status = tr("Спочатку створи або приєднайся до сесії.", language); screen = GameScreen.HOME
                                } else screen = target
                            }, icon = { Text(glyph, fontSize = 20.sp) }, label = { Text(label, fontSize = 10.sp) })
                        }
                    }
                }) { padding ->
                    Column(Modifier.fillMaxSize().padding(padding).padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                            Image(painter = painterResource(R.drawable.the_mark_icon), contentDescription = "The Mark",
                                modifier = Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text("TAGRUN", fontSize = 28.sp, fontWeight = FontWeight.Black, color = mint, letterSpacing = 3.sp)
                                Text(tr("ГРА ПОЧИНАЄТЬСЯ ПОРУЧ", language), fontSize = 10.sp, color = amber, letterSpacing = 2.sp)
                            }
                            Surface(shape = CircleShape, color = panel) { Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) { Text(avatar, fontSize = 28.sp) } }
                        }
                        Spacer(Modifier.height(16.dp))
                        AnimatedContent(targetState = screen, transitionSpec = {
                            (fadeIn() + slideInHorizontally { it / 5 }).togetherWith(fadeOut() + slideOutHorizontally { -it / 5 })
                        }, label = "game-screens") { page ->
                            when (page) {
                                GameScreen.HOME -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                                    Hero(tr("ПОЛЮВАННЯ ПОЧИНАЄТЬСЯ", language), tr("Створи сесію або приєднайся до друзів поблизу.", language), amber)
                                    Text(tr("ТВІЙ ПРОФІЛЬ", language), color = mint, fontWeight = FontWeight.Bold)
                                    OutlinedTextField(nickname, { nickname = it.take(20) }, label = { Text(tr("Ім’я гравця", language)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    Button(enabled = nickname.isNotBlank() && hasBlePermissions, onClick = {
                                        if (!ensureBluetoothEnabled()) { status = tr("Увімкни Bluetooth і повтори спробу.", language); return@Button }
                                        GameRepository.saveProfile(this@MainActivity, nickname, avatar)
                                        activeCode = GameRepository.createGame(this@MainActivity, nickname)
                                        gameCode = activeCode; tagHolder = true; playerCount = 1; peerNames = emptyList()
                                        startBle(activeCode, nickname, true); status = tr("Сесію створено. Запроси друзів за кодом або QR.", language)
                                        screen = GameScreen.SESSION
                                    }, modifier = Modifier.fillMaxWidth().height(54.dp), colors = ButtonDefaults.buttonColors(containerColor = amber, contentColor = Color(0xFF2C1700))) {
                                        Text(tr("＋  СТВОРИТИ СЕСІЮ", language), fontWeight = FontWeight.ExtraBold)
                                    }
                                    Divider(color = Color(0xFF3B5B4E))
                                    Text(tr("ПРИЄДНАТИСЯ ДО СЕСІЇ", language), color = mint, fontWeight = FontWeight.Bold)
                                    OutlinedTextField(gameCode, { gameCode = it.uppercase(Locale.ROOT).filter(Char::isLetterOrDigit).take(6) },
                                        label = { Text(tr("Код із 6 символів", language)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        Button(enabled = nickname.isNotBlank() && gameCode.length == 6 && hasBlePermissions, onClick = {
                                            if (!ensureBluetoothEnabled()) { status = tr("Увімкни Bluetooth і повтори спробу.", language); return@Button }
                                            GameRepository.saveProfile(this@MainActivity, nickname, avatar)
                                            activeCode = GameRepository.joinGame(this@MainActivity, gameCode, nickname)
                                            tagHolder = false; playerCount = 1; peerNames = emptyList()
                                            startBle(activeCode, nickname, false); status = tr("Шукаємо гравців цієї сесії через Bluetooth.", language)
                                            screen = GameScreen.SESSION
                                        }, modifier = Modifier.weight(1f).height(50.dp)) { Text(tr("ПРИЄДНАТИСЯ", language)) }
                                        OutlinedButton(onClick = {
                                            GmsBarcodeScanning.getClient(this@MainActivity).startScan()
                                                .addOnSuccessListener { barcode ->
                                                    val parsed = barcode.rawValue.orEmpty().removePrefix("TAGRUN:").trim().uppercase(Locale.ROOT)
                                                    if (parsed.matches(Regex("[A-HJ-NP-Z2-9]{6}"))) { gameCode = parsed; status = tr("QR зчитано. Натисни «Приєднатися».", language) }
                                                    else status = tr("Некоректний QR-код ЛОВАНОК.", language)
                                                }.addOnFailureListener { status = it.localizedMessage ?: tr("Помилка сканування QR", language) }
                                        }, modifier = Modifier.weight(1f).height(50.dp)) { Text(tr("СКАНУВАТИ QR", language)) }
                                    }
                                    if (!hasBlePermissions) Text(tr("Потрібні дозволи Bluetooth і сповіщень.", language), color = amber)
                                    Text(status, color = Color.LightGray, style = MaterialTheme.typography.bodySmall)
                                }
                                GameScreen.SESSION -> Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(13.dp)) {
                                    Hero(tr("СЕСІЯ АКТИВНА", language), status, mint)
                                    Text(tr("КОД СЕСІЇ", language), color = amber, fontWeight = FontWeight.Bold, letterSpacing = 2.sp)
                                    Text(activeCode, fontSize = 34.sp, fontWeight = FontWeight.Black, letterSpacing = 7.sp)
                                    OutlinedButton(onClick = { showQr = !showQr }) { Text(if (showQr) tr("СХОВАТИ QR", language) else tr("ПОКАЗАТИ QR ДЛЯ ПРИЄДНАННЯ", language)) }
                                    if (showQr) Image(makeQr("TAGRUN:$activeCode").asImageBitmap(), tr("QR-код сесії", language), Modifier.size(185.dp).clip(RoundedCornerShape(16.dp)))
                                    Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp),
                                        colors = CardDefaults.cardColors(containerColor = if (tagHolder) Color(0xFF5A2026) else Color(0xFF174A36))) {
                                        Column(Modifier.fillMaxWidth().padding(22.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text(if (tagHolder) tr("●  ТИ ЛОВЕЦЬ", language) else tr("●  ТИ НЕ ЛОВЕЦЬ", language), fontSize = 25.sp, fontWeight = FontWeight.Black,
                                                color = if (tagHolder) Color(0xFFFF8A8A) else mint)
                                            Text(if (tagHolder) tr("Знайди наступного гравця та передай мітку.", language) else tr("Ти в безпеці. Але будь напоготові.", language),
                                                color = Color.White, textAlign = TextAlign.Center)
                                        }
                                    }
                                    if (cooldown > 0) Text(tr("ЗАХИСТ ВІД ПОВЕРНЕННЯ: ", language) + timeText(cooldown), color = amber, fontWeight = FontWeight.Bold)
                                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                                        Stat(tr("ГРАВЦІ", language), playerCount.toString(), Modifier.weight(1f))
                                        Stat(tr("ЗВ’ЯЗОК", language), "Bluetooth", Modifier.weight(1f))
                                        Stat(tr("ОТРИМАНІ МІТКИ", language), receivedTags.toString(), Modifier.weight(1f))
                                    }
                                    Button(onClick = { screen = GameScreen.PLAYERS }, modifier = Modifier.fillMaxWidth()) { Text(tr("ПЕРЕГЛЯНУТИ ГРАВЦІВ", language)) }
                                }
                                GameScreen.PLAYERS -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Hero(tr("УЧАСНИКИ СЕСІЇ", language), tr("Кількість телефонів, виявлених через Bluetooth.", language), amber)
                                    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = panel)) {
                                        Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                            Text(playerCount.toString(), fontSize = 54.sp, fontWeight = FontWeight.Black, color = mint)
                                            Text(tr("ГРАВЦІ У СЕСІЇ", language), color = Color.LightGray, fontWeight = FontWeight.Bold)
                                        }
                                    }
                                    Player(avatar, if (nickname.isBlank()) tr("Ти", language) else nickname, tr("ЦЕ ТИ", language))
                                    peerNames.forEach { Player("🎮", it, tr("ПОРУЧ", language)) }
                                    if (peerNames.isEmpty()) Text(tr("Очікуємо на інших гравців. Переконайся, що в них відкрита ця сама сесія.", language), color = Color.LightGray)
                                    OutlinedButton(onClick = { screen = GameScreen.SESSION }, modifier = Modifier.fillMaxWidth()) { Text(tr("НАЗАД ДО СЕСІЇ", language)) }
                                }
                                GameScreen.PROFILE -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(13.dp)) {
                                    Hero(tr("ТВІЙ ПЕРСОНАЖ", language), tr("Обери аватар і введи ім’я, яке побачать інші.", language), mint)
                                    OutlinedTextField(nickname, { nickname = it.take(20) }, label = { Text(tr("Ім’я гравця", language)) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                                    Text(tr("ОБЕРИ АВАТАР", language), color = amber, fontWeight = FontWeight.Bold)
                                    listOf("🐺", "🦊", "🐻", "🐱", "🐸", "🦝", "🐯", "🐼", "🦁", "🐵", "🤖", "👾").chunked(4).forEach { group ->
                                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
                                            group.forEach { choice ->
                                                Surface(onClick = { avatar = choice }, shape = RoundedCornerShape(16.dp),
                                                    color = if (avatar == choice) Color(0xFF426B55) else panel,
                                                    border = if (avatar == choice) androidx.compose.foundation.BorderStroke(2.dp, mint) else null) {
                                                    Box(Modifier.size(64.dp), contentAlignment = Alignment.Center) { Text(choice, fontSize = 31.sp) }
                                                }
                                            }
                                        }
                                    }
                                    Button(onClick = {
                                        GameRepository.saveProfile(this@MainActivity, nickname, avatar)
                                        status = tr("Профіль збережено.", language)
                                        screen = if (activeCode.isBlank()) GameScreen.HOME else GameScreen.SESSION
                                    }, modifier = Modifier.fillMaxWidth()) { Text(tr("ЗБЕРЕГТИ ПРОФІЛЬ", language)) }
                                    Text(tr("Вибір зберігається на телефоні й доступний офлайн.", language), color = Color.LightGray)
                                }
                                GameScreen.SETTINGS -> Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                    Hero(tr("НАЛАШТУВАННЯ", language), tr("Параметри поточної гри.", language), amber)
                                    Text(tr("МОВА", language), color = Color(0xFF9BE3B0), fontWeight = FontWeight.Bold)
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                                        listOf("uk" to "Українська", "en" to "English", "pl" to "Polski").forEach { (code, label) ->
                                            if (language == code) Button(onClick = { language = code; GameRepository.saveLanguage(this@MainActivity, code) }, modifier = Modifier.weight(1f)) { Text(label) }
                                            else OutlinedButton(onClick = { language = code; GameRepository.saveLanguage(this@MainActivity, code) }, modifier = Modifier.weight(1f)) { Text(label) }
                                        }
                                    }
                                    Setting(tr("Режим", language), tr("Повністю офлайн", language))
                                    Setting(tr("Передача мітки", language), tr("Автоматично через Bluetooth", language))
                                    Setting(tr("Захист від повернення", language), tr("5 хвилин", language))
                                    Setting(tr("Сповіщення", language), tr("З вібровідгуком", language))
                                    if (activeCode.isNotBlank()) OutlinedButton(onClick = {
                                        stopService(Intent(this@MainActivity, BleGameService::class.java))
                                        GameRepository.clear(this@MainActivity)
                                        activeCode = ""; gameCode = ""; showQr = false; tagHolder = false
                                        playerCount = 1; peerNames = emptyList(); status = tr("Ти завершив сесію.", language)
                                        screen = GameScreen.HOME
                                    }, modifier = Modifier.fillMaxWidth(), colors = ButtonDefaults.outlinedButtonColors(contentColor = Color(0xFFFF8A8A))) {
                                        Text(tr("ЗАВЕРШИТИ СЕСІЮ", language))
                                    }
                                    Text(tr("Bluetooth працює у фоні, поки активна сесія.", language), color = Color.LightGray)
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    @Composable private fun Hero(title: String, subtitle: String, accent: Color) {
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(22.dp), colors = CardDefaults.cardColors(containerColor = Color(0xFF1B382F))) {
            Column(Modifier.padding(18.dp)) {
                Text(title, color = accent, fontWeight = FontWeight.Black, letterSpacing = 1.3.sp)
                Spacer(Modifier.height(5.dp))
                Text(subtitle, color = Color(0xFFD8E5DC))
            }
        }
    }
    @Composable private fun Stat(label: String, value: String, modifier: Modifier) {
        Card(modifier, colors = CardDefaults.cardColors(containerColor = Color(0xFF1B382F)), shape = RoundedCornerShape(16.dp)) {
            Column(Modifier.fillMaxWidth().padding(13.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(value, color = Color(0xFF9BE3B0), fontWeight = FontWeight.Bold)
                Text(label, color = Color.LightGray, fontSize = 10.sp)
            }
        }
    }
    @Composable private fun Player(avatar: String, name: String, detail: String) {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF1B382F)), shape = RoundedCornerShape(16.dp)) {
            Row(Modifier.fillMaxWidth().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(avatar, fontSize = 28.sp); Spacer(Modifier.width(14.dp))
                Text(name, Modifier.weight(1f), color = Color.White, fontWeight = FontWeight.Bold)
                Text(detail, color = Color(0xFF9BE3B0), fontSize = 10.sp)
            }
        }
    }
    @Composable private fun Setting(title: String, value: String) {
        Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color(0xFF1B382F)), shape = RoundedCornerShape(14.dp)) {
            Row(Modifier.fillMaxWidth().padding(15.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(title, Modifier.weight(1f)); Text(value, color = Color(0xFFFFB45C), fontWeight = FontWeight.Bold)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        if (!registered) {
            ContextCompat.registerReceiver(this, receiver, IntentFilter().apply {
                addAction("ua.lovanky.app.TAG_STATE_CHANGED"); addAction("ua.lovanky.app.PEERS_CHANGED")
            }, ContextCompat.RECEIVER_NOT_EXPORTED)
            registered = true
        }
        tagHolder = GameRepository.isTagHolder(this)
    }
    override fun onStop() {
        if (registered) { unregisterReceiver(receiver); registered = false }
        super.onStop()
    }
    private fun ensureBluetoothEnabled(): Boolean {
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter?.isEnabled == true) return true
        enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)); return false
    }
    private fun startBle(code: String, name: String, host: Boolean) {
        val intent = Intent(this, BleGameService::class.java).apply {
            putExtra(BleGameService.EXTRA_CODE, code); putExtra(BleGameService.EXTRA_NAME, name); putExtra(BleGameService.EXTRA_HOST, host)
        }
        ContextCompat.startForegroundService(this, intent)
    }
    private fun makeQr(value: String): Bitmap {
        val matrix = MultiFormatWriter().encode(value, BarcodeFormat.QR_CODE, 600, 600)
        val bitmap = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        for (x in 0 until 600) for (y in 0 until 600) bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        return bitmap
    }
    private fun timeText(ms: Long): String {
        val seconds = (ms / 1000L).coerceAtLeast(0L)
        return String.format(Locale.ROOT, "%d:%02d", seconds / 60L, seconds % 60L)
    }
    private fun bluetoothPermissions(): List<String> {
        val result = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            result += Manifest.permission.BLUETOOTH_SCAN; result += Manifest.permission.BLUETOOTH_ADVERTISE; result += Manifest.permission.BLUETOOTH_CONNECT
        } else result += Manifest.permission.ACCESS_FINE_LOCATION
        return result
    }
    private fun requestNeededPermissions() {
        val required = bluetoothPermissions() + if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
        val missing = required.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        hasBlePermissions = bluetoothPermissions().all { ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
    }
}
