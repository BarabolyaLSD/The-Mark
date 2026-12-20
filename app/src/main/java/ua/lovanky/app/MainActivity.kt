package ua.lovanky.app

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.IntentFilter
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import com.google.mlkit.vision.codescanner.GmsBarcodeScanning
import com.google.zxing.BarcodeFormat
import com.google.zxing.MultiFormatWriter
import ua.lovanky.app.ble.BleGameService
import ua.lovanky.app.game.GameRepository
import java.util.Locale

class MainActivity : ComponentActivity() {
    private var tagHolder by mutableStateOf(false)
    private val tagStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            tagHolder = GameRepository.isTagHolder(this@MainActivity)
        }
    }
    private var receiverRegistered = false
    private var hasBlePermissions by mutableStateOf(false)
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { result ->
        hasBlePermissions = bluetoothPermissions().all {
            ContextCompat.checkSelfPermission(this, it) == PackageManager.PERMISSION_GRANTED
        }
    }
    private val enableBluetooth = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNeededPermissions()
        tagHolder = GameRepository.isTagHolder(this)
        setContent {
            MaterialTheme {
                var nickname by remember { mutableStateOf(GameRepository.currentName(this)) }
                var gameCode by remember { mutableStateOf(GameRepository.currentCode(this)) }
                var activeCode by remember { mutableStateOf(GameRepository.currentCode(this@MainActivity)) }
                val isTagHolder = tagHolder
                var showQr by remember { mutableStateOf(false) }
                var status by remember { mutableStateOf(if (GameRepository.currentCode(this@MainActivity).isNotBlank()) "Сесію відновлено на цьому телефоні." else "Офлайн-режим. Дозволь Bluetooth і сповіщення.") }
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("ЛОВАНКИ", style = MaterialTheme.typography.displaySmall)
                        Text("Грай поруч — без інтернету та серверів")
                        OutlinedTextField(nickname, { nickname = it }, label = { Text("Твоє ім’я") },
                            singleLine = true, modifier = Modifier.fillMaxWidth())
                        if (activeCode.isBlank()) {
                            Button(enabled = nickname.isNotBlank() && hasBlePermissions, onClick = {
                                if (!ensureBluetoothEnabled()) { status = "Увімкни Bluetooth, а потім натисни кнопку ще раз."; return@Button }
                                activeCode = GameRepository.createGame(this@MainActivity, nickname)
                                gameCode = activeCode
                                tagHolder = true
                                startBle(activeCode, nickname, true)
                                status = "Сесію створено. Покажи QR або передай код гравцям."
                            }, modifier = Modifier.fillMaxWidth()) { Text("Створити гру") }
                            OutlinedTextField(gameCode, { gameCode = it.uppercase(Locale.ROOT).filter(Char::isLetterOrDigit).take(6) },
                                label = { Text("Код гри") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                                Button(enabled = nickname.isNotBlank() && gameCode.length == 6 && hasBlePermissions, onClick = {
                                    if (!ensureBluetoothEnabled()) { status = "Увімкни Bluetooth, а потім натисни кнопку ще раз."; return@Button }
                                    activeCode = GameRepository.joinGame(this@MainActivity, gameCode, nickname)
                                    tagHolder = false
                                    startBle(activeCode, nickname, false)
                                    status = "Шукаємо організатора цієї сесії через Bluetooth."
                                }, modifier = Modifier.weight(1f)) { Text("Приєднатися") }
                                OutlinedButton(onClick = {
                                    GmsBarcodeScanning.getClient(this@MainActivity).startScan()
                                        .addOnSuccessListener { barcode ->
                                            val parsed = barcode.rawValue.orEmpty().removePrefix("LOVANKY:").trim().uppercase(Locale.ROOT)
                                            if (parsed.matches(Regex("[A-HJ-NP-Z2-9]{6}"))) {
                                                gameCode = parsed
                                                status = "QR зчитано. Введи ім’я та натисни «Приєднатися»."
                                            } else status = "Некоректний QR-код ЛОВАНОК."
                                        }.addOnFailureListener { status = it.localizedMessage ?: "Помилка сканування QR" }
                                }, modifier = Modifier.weight(1f)) { Text("Сканувати QR") }
                            }
                            if (!hasBlePermissions) Text("Для пошуку потрібні дозволи Bluetooth. Дозволь їх у системному вікні.", style = MaterialTheme.typography.bodySmall)
                        } else {
                            Text("Код локальної гри", style = MaterialTheme.typography.titleMedium)
                            Text(activeCode, style = MaterialTheme.typography.headlineLarge)
                            OutlinedButton(onClick = { showQr = !showQr }) { Text(if (showQr) "Сховати QR" else "Показати QR") }
                            if (showQr) Image(makeQr("LOVANKY:$activeCode").asImageBitmap(),
                                contentDescription = "QR-код гри", modifier = Modifier.size(220.dp))
                            Text("Гравець: $nickname")
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                colors = CardDefaults.cardColors(containerColor = if (isTagHolder) Color(0xFFFFDADA) else Color(0xFFDDF5E1))
                            ) {
                                Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                    Text(
                                        if (isTagHolder) "МІТКА: ТИ ЛОВЕЦЬ" else "МІТКА: ТИ НЕ ЛОВЕЦЬ",
                                        style = MaterialTheme.typography.headlineSmall,
                                        color = if (isTagHolder) Color(0xFFB71C1C) else Color(0xFF1B5E20)
                                    )
                                    Text(
                                        if (isTagHolder) "Твій статус — ловець. Тримайся готовим передати мітку."
                                        else "Твій статус — звичайний гравець. Мітки в тебе немає.",
                                        color = if (isTagHolder) Color(0xFF7F0000) else Color(0xFF174A1E)
                                    )
                                }
                            }
                            Text("Bluetooth-пошук працює у фоні. Зараз відображається початковий локальний статус мітки.")
                            OutlinedButton(onClick = {
                                stopService(Intent(this@MainActivity, BleGameService::class.java))
                                GameRepository.clear(this@MainActivity)
                                activeCode = ""; gameCode = ""; showQr = false; tagHolder = false; status = "Ти вийшов із сесії."
                            }, modifier = Modifier.fillMaxWidth()) { Text("Завершити / вийти") }
                        }
                        Text(status, style = MaterialTheme.typography.bodyMedium)
                        Text("QR містить лише ключ сесії. Для виявлення телефони мають бути поруч, з увімкненим Bluetooth.", style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }


    override fun onStart() {
        super.onStart()
        if (!receiverRegistered) {
            androidx.core.content.ContextCompat.registerReceiver(
                this, tagStateReceiver, IntentFilter("ua.lovanky.app.TAG_STATE_CHANGED"),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED
            )
            receiverRegistered = true
        }
        tagHolder = GameRepository.isTagHolder(this)
    }

    override fun onStop() {
        if (receiverRegistered) {
            unregisterReceiver(tagStateReceiver)
            receiverRegistered = false
        }
        super.onStop()
    }

    private fun ensureBluetoothEnabled(): Boolean {
        val adapter = (getSystemService(BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter?.isEnabled == true) return true
        enableBluetooth.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
        return false
    }

    private fun startBle(code: String, name: String, host: Boolean) {
        val intent = Intent(this, BleGameService::class.java).apply {
            putExtra(BleGameService.EXTRA_CODE, code)
            putExtra(BleGameService.EXTRA_NAME, name)
            putExtra(BleGameService.EXTRA_HOST, host)
        }
        ContextCompat.startForegroundService(this, intent)
    }

    private fun makeQr(value: String): Bitmap {
        val matrix = MultiFormatWriter().encode(value, BarcodeFormat.QR_CODE, 600, 600)
        val bitmap = Bitmap.createBitmap(600, 600, Bitmap.Config.ARGB_8888)
        for (x in 0 until 600) for (y in 0 until 600)
            bitmap.setPixel(x, y, if (matrix[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
        return bitmap
    }

    private fun bluetoothPermissions(): List<String> {
        val result = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            result += Manifest.permission.BLUETOOTH_SCAN
            result += Manifest.permission.BLUETOOTH_ADVERTISE
            result += Manifest.permission.BLUETOOTH_CONNECT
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