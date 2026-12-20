package ua.lovanky.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import ua.lovanky.app.ble.BleGameService

class MainActivity : ComponentActivity() {
    private val permissions = registerForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { }
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requestNeededPermissions()
        setContent {
            MaterialTheme {
                var nickname by remember { mutableStateOf("") }
                var gameCode by remember { mutableStateOf("") }
                var status by remember { mutableStateOf("Гру ще не розпочато") }
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        Text("ЛОВАНКИ", style = MaterialTheme.typography.displaySmall)
                        Text("Міська гра в реальному часі")
                        OutlinedTextField(nickname, { nickname = it }, label = { Text("Ім'я гравця") }, singleLine = true)
                        OutlinedTextField(gameCode, { gameCode = it }, label = { Text("Код гри") }, singleLine = true)
                        Button(onClick = {
                            if (nickname.isBlank() || gameCode.isBlank()) status = "Вкажіть ім'я та код гри"
                            else {
                                val i = Intent(this@MainActivity, BleGameService::class.java).apply {
                                    putExtra("nickname", nickname.trim())
                                    putExtra("gameCode", gameCode.trim())
                                }
                                ContextCompat.startForegroundService(this@MainActivity, i)
                                status = "Bluetooth-службу запущено. Очікуємо серверну авторизацію."
                            }
                        }, modifier = Modifier.fillMaxWidth()) { Text("Почати пошук гравців") }
                        OutlinedButton(onClick = { stopService(Intent(this@MainActivity, BleGameService::class.java)); status = "Пошук зупинено" },
                            modifier = Modifier.fillMaxWidth()) { Text("Зупинити гру") }
                        Text(status, style = MaterialTheme.typography.bodyMedium)
                        Text("Демо-збірка 0.1.0 · Передача мітки потребує підключення Firebase.",
                            style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }

    private fun requestNeededPermissions() {
        val p = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= 31) {
            p += Manifest.permission.BLUETOOTH_SCAN
            p += Manifest.permission.BLUETOOTH_ADVERTISE
            p += Manifest.permission.BLUETOOTH_CONNECT
        } else {
            p += Manifest.permission.ACCESS_FINE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= 33) p += Manifest.permission.POST_NOTIFICATIONS
        val missing = p.filter { ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED }
        if (missing.isNotEmpty()) permissions.launch(missing.toTypedArray())
    }
}
