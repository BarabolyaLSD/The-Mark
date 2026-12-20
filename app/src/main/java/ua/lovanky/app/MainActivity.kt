package ua.lovanky.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.android.gms.mlkit.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import ua.lovanky.app.ble.BleGameService
import ua.lovanky.app.game.GamePlayer
import ua.lovanky.app.game.GameRepository
import kotlinx.coroutines.launch
import java.util.Locale
import com.google.firebase.firestore.ListenerRegistration

class MainActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    private var firebaseReady = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        firebaseReady = GameRepository.initialize(applicationContext)
        requestNeededPermissions()
        setContent {
            MaterialTheme {
                var nickname by remember { mutableStateOf("") }
                var gameCode by remember { mutableStateOf("") }
                var activeCode by remember { mutableStateOf("") }
                var players by remember { mutableStateOf(emptyList<GamePlayer>()) }
                var status by remember { mutableStateOf(if (firebaseReady) "Створи гру або приєднайся за кодом чи QR" else "Потрібно налаштувати Firebase для онлайн-гри") }
                var busy by remember { mutableStateOf(false) }
                var showQr by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()

                DisposableEffect(activeCode) {
                    var registration: ListenerRegistration? = null
                    if (activeCode.isNotBlank() && firebaseReady) {
                        registration = GameRepository.listenPlayers(activeCode, { players = it }, { status = it })
                    }
                    onDispose { registration?.remove() }
                }

                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("ЛОВАНКИ", style = MaterialTheme.typography.displaySmall)
                        Text("Міська гра в реальному часі")
                        OutlinedTextField(nickname, { nickname = it }, label = { Text("Ім’я гравця") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        if (activeCode.isBlank()) {
                            Button(enabled = !busy && firebaseReady && nickname.isNotBlank(), onClick = {
                                scope.launch {
                                    busy = true
                                    try { activeCode = GameRepository.createGame(nickname); gameCode = activeCode; status = "Гру створено. Поділися кодом або QR." }
                                    catch (e: Exception) { status = e.localizedMessage ?: "Не вдалося створити гру" }
                                    busy = false
                                }
                            }, modifier = Modifier.fillMaxWidth()) { Text(if (busy) "Зачекай..." else "Створити гру") }
                            OutlinedTextField(gameCode, { gameCode = it.uppercase(Locale.ROOT).filter { c -> c.isLetterOrDigit() }.take(6) },
                                label = { Text("Код гри") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(enabled = !busy && firebaseReady && nickname.isNotBlank() && gameCode.length == 6, onClick = {
                                    scope.launch {
                                        busy = true
                                        try { activeCode = GameRepository.joinGame(gameCode, nickname); status = "Ти приєднався до гри." }
                                        catch (e: Exception) { status = e.localizedMessage ?: "Не вдалося приєднатися" }
                                        busy = false
                                    }
                                }, modifier = Modifier.weight(1f)) { Text("Приєднатися") }
                                OutlinedButton(enabled = firebaseReady, onClick = {
                                    GmsBarcodeScanning.getClient(this@MainActivity).startScan()
                                        .addOnSuccessListener { barcode ->
                                            val raw = barcode.rawValue.orEmpty()
                                            val parsed = raw.removePrefix("LOVANKY:").trim().uppercase(Locale.ROOT)
                                            if (parsed.matches(Regex("[A-HJ-NP-Z2-9]{6}"))) gameCode = parsed else status = "QR-код не містить коректного ключа гри"
                                        }
                                        .addOnFailureListener { status = it.localizedMessage ?: "Не вдалося відсканувати QR" }
                                }, modifier = Modifier.weight(1f)) { Text("Сканувати QR") }
                            }
                        } else {
                            Text("Код гри", style = MaterialTheme.typography.titleMedium)
                            Text(activeCode, style = MaterialTheme.typography.headlineLarge)
                            OutlinedButton(onClick = { showQr = !showQr }) { Text(if (showQr) "Сховати QR" else "Показати QR-код") }
                            if (showQr) {
                                val qr = remember(activeCode) { makeQr("LOVANKY:$activeCode") }
                                Image(qr.asImageBitmap(), contentDescription = "QR-код приєднання до гри", modifier = Modifier.size(220.dp))
                            }
                            Text("Учасники: ${players.size}", style = MaterialTheme.typography.titleMedium)
                            LazyColumn(Modifier.weight(1f, fill = false).fillMaxWidth()) {
                                items(players) { player -> Text("• ${player.name}", modifier = Modifier.padding(vertical = 4.dp)) }
                            }
                            OutlinedButton(onClick = {
                                activeCode = ""; players = emptyList(); showQr = false; status = "Ти вийшов із перегляду сесії"
                                stopService(Intent(this@MainActivity, BleGameService::class.java))
                            }, modifier = Modifier.fillMaxWidth()) { Text("Вийти з гри") }
                        }
                        Text(status, style = MaterialTheme.typography.bodyMedium)
                        if (!firebaseReady) Text("Для онлайн-сесій потрібні Firebase API key, App ID, Project ID і Sender ID у Gradle properties.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    private fun makeQr(value: String): Bitmap {
        val matrix = MultiFormatWriter().encode(value, BarcodeFormat.QR_CODE, 600, 600)
        val bitmap = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        for (x in 0 until 600) for (y in 0 until 600) bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        return bitmap
    }

    private fun requestNeededPermissions() {
        val p = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            p += Manifest.permission.BLUETOOTH_SCAN
            p += Manifest.permission.BLUETOOTH_ADVERTISE
            p += Manifest.permission.BLUETOOTH_CONNECT
        } else p += Manifest.permission.ACCESS_FINE_LOCATION
        if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.POST_NOTIFICATIONS
        val missing = p.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
    }
}