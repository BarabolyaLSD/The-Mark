package ua.lovanky.app.ble

import android.app.*
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import java.nio.ByteBuffer

/** Offline BLE beacon. Manufacturer data keeps the advertisement below 31 bytes. */
class BleGameService : Service() {
    companion object {
        const val EXTRA_CODE = "session_code"
        const val EXTRA_NAME = "player_name"
        const val EXTRA_HOST = "is_host"
        private const val COMPANY_ID = 0xFFFF
    }
    private var scanner: BluetoothLeScanner? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanCallback: ScanCallback? = null
    private var advertiseCallback: AdvertiseCallback? = null
    private var sessionCode = ""
    private var host = false

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(41, notification("Підготовка Bluetooth…"))
        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        scanner = adapter?.bluetoothLeScanner
        advertiser = adapter?.bluetoothLeAdvertiser
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        stopBle()
        sessionCode = intent?.getStringExtra(EXTRA_CODE).orEmpty()
        host = intent?.getBooleanExtra(EXTRA_HOST, false) ?: false
        startBle()
        return START_NOT_STICKY
    }

    private fun startBle() {
        if (!sessionCode.matches(Regex("[A-HJ-NP-Z2-9]{6}"))) {
            updateNotification("Невірний код сесії")
            stopSelf()
            return
        }
        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) {
            updateNotification("Увімкни Bluetooth і натисни кнопку пошуку ще раз")
            return
        }
        val bleScanner = scanner
        val bleAdvertiser = advertiser
        if (bleScanner == null || bleAdvertiser == null) {
            updateNotification("Телефон не підтримує BLE-сканування або BLE-рекламу")
            return
        }
        val token = ByteBuffer.allocate(4).putInt(sessionCode.hashCode()).array()
        val filter = ScanFilter.Builder().setManufacturerData(COMPANY_ID, token).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(0L).build()
        scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val data = result.scanRecord?.getManufacturerSpecificData(COMPANY_ID) ?: return
                if (data.contentEquals(token)) updateNotification("Знайдено телефон цієї гри поруч • сигнал ${result.rssi} dBm")
            }
            override fun onScanFailed(errorCode: Int) {
                updateNotification("Помилка BLE-сканування ($errorCode). Перевір дозволи й Bluetooth.")
            }
        }
        try {
            bleScanner.startScan(listOf(filter), settings, scanCallback)
        } catch (_: SecurityException) {
            updateNotification("Немає дозволу на Bluetooth-сканування")
            return
        } catch (e: Exception) {
            updateNotification("Помилка запуску пошуку: ${e.localizedMessage ?: "BLE"}")
            return
        }

        val data = AdvertiseData.Builder().addManufacturerData(COMPANY_ID, token).setIncludeDeviceName(false).build()
        advertiseCallback = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                updateNotification(if (host) "Організатор транслює BLE-сесію" else "Шукаємо організатора поруч")
            }
            override fun onStartFailure(errorCode: Int) {
                updateNotification("BLE-реклама не запустилась ($errorCode). Перевір сумісність телефона.")
            }
        }
        try {
            bleAdvertiser.startAdvertising(
                AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                    .setConnectable(false).build(),
                data, advertiseCallback
            )
        } catch (_: SecurityException) {
            updateNotification("Немає дозволу на Bluetooth-рекламу")
        } catch (e: Exception) {
            updateNotification("Помилка BLE-реклами: ${e.localizedMessage ?: "BLE"}")
        }
    }

    private fun stopBle() {
        try { scanCallback?.let { scanner?.stopScan(it) } } catch (_: Exception) { }
        try { advertiseCallback?.let { advertiser?.stopAdvertising(it) } } catch (_: Exception) { }
        scanCallback = null
        advertiseCallback = null
    }
    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java)
            .createNotificationChannel(NotificationChannel("lovanky_ble", "ЛОВАНКИ — Bluetooth", NotificationManager.IMPORTANCE_LOW))
    }
    private fun notification(message: String) = NotificationCompat.Builder(this, "lovanky_ble")
        .setContentTitle("ЛОВАНКИ").setContentText(message)
        .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth).setOngoing(true).build()
    private fun updateNotification(message: String) { getSystemService(NotificationManager::class.java).notify(41, notification(message)) }
    override fun onDestroy() { stopBle(); super.onDestroy() }
    override fun onBind(intent: Intent?): IBinder? = null
}