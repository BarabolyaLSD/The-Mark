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
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import ua.lovanky.app.ble.BleGameService
import ua.lovanky.app.game.GameRepository
import java.util.Locale

class MainActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNeededPermissions()
        setContent {
            MaterialTheme {
                var nickname by remember { mutableStateOf(GameRepository.currentName(this)) }
                var gameCode by remember { mutableStateOf(GameRepository.currentCode(this)) }
                var activeCode by remember { mutableStateOf("") }
                var showQr by remember { mutableStateOf(false) }
                var status by remember { mutableStateOf("Офлайн-режим. Увімкни Bluetooth на телефонах.") }
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("ЛОВАНКИ", style = MaterialTheme.typography.displaySmall)
                        Text("Грай поруч — без інтернету та серверів")
                        OutlinedTextField(nickname, { nickname = it }, label = { Text("Твоє ім’я") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                        if (activeCode.isBlank()) {
                            Button(enabled = nickname.isNotBlank(), onClick = {
                                activeCode = GameRepository.createGame(this@MainActivity, nickname)
                                gameCode = activeCode
                                startBle(activeCode, nickname, true)
                                status = "Сесію створено. Поділися кодом або QR."
                            }, modifier = Modifier.fillMaxWidth()) { Text("Створити гру") }
                            OutlinedTextField(gameCode, { gameCode = it.uppercase(Locale.ROOT).filter(Char::isLetterOrDigit).take(6) }, label = { Text("Код гри") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(enabled = nickname.isNotBlank() && gameCode.length == 6, onClick = {
                                    activeCode = GameRepository.joinGame(this@MainActivity, gameCode, nickname)
                                    startBle(activeCode, nickname, false)
                                    status = "Пошук організатора цієї сесії через Bluetooth."
                                }, modifier = Modifier.weight(1f)) { Text("Приєднатися") }
                                OutlinedButton(onClick = {
                                    GmsBarcodeScanning.getClient(this@MainActivity).startScan()
                                        .addOnSuccessListener { barcode ->
                                            val parsed = barcode.rawValue.orEmpty().removePrefix("LOVANKY:").trim().uppercase(Locale.ROOT)
                                            if (parsed.matches(Regex("[A-HJ-NP-Z2-9]{6}"))) gameCode = parsed else status = "Некоректний QR-код."
                                        }.addOnFailureListener { status = it.localizedMessage ?: "Помилка сканування QR" }
                                }, modifier = Modifier.weight(1f)) { Text("Сканувати QR") }
                            }
                        } else {
                            Text("Код локальної гри", style = MaterialTheme.typography.titleMedium)
                            Text(activeCode, style = MaterialTheme.typography.headlineLarge)
                            OutlinedButton(onClick = { showQr = !showQr }) { Text(if (showQr) "Сховати QR" else "Показати QR") }
                            if (showQr) Image(makeQr("LOVANKY:$activeCode").asImageBitmap(), contentDescription = "QR-код гри", modifier = Modifier.size(220.dp))
                            Text("Гравець: $nickname")
                            Text("BLE-служба працює у фоні.")
                            OutlinedButton(onClick = {
                                stopService(Intent(this@MainActivity, BleGameService::class.java))
                                GameRepository.clear(this@MainActivity)
                                activeCode = ""; gameCode = ""; showQr = false; status = "Ти вийшов із сесії."
                            }, modifier = Modifier.fillMaxWidth()) { Text("Завершити / вийти") }
                        }
                        Text(status, style = MaterialTheme.typography.bodyMedium)
                        Text("QR містить лише ключ сесії. Для виявлення телефони мають бути поруч і мати Bluetooth.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
    private fun startBle(code: String, name: String, host: Boolean) {
        val i = Intent(this, BleGameService::class.java).apply {
            putExtra(BleGameService.EXTRA_CODE, code); putExtra(BleGameService.EXTRA_NAME, name); putExtra(BleGameService.EXTRA_HOST, host)
        }
        ContextCompat.startForegroundService(this, i)
    }
    private fun makeQr(value: String): Bitmap {
        val matrix = MultiFormatWriter().encode(value, BarcodeFormat.QR_CODE, 600, 600)
        val bitmap = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        for (x in 0 until 600) for (y in 0 until 600) bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        return bitmap
    }
    private fun requestNeededPermissions() {
        val p = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) { p += Manifest.permission.BLUETOOTH_SCAN; p += Manifest.permission.BLUETOOTH_ADVERTISE; p += Manifest.permission.BLUETOOTH_CONNECT }
        else p += Manifest.permission.ACCESS_FINE_LOCATION
        if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.POST_NOTIFICATIONS
        val missing = p.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
    }
}