package ua.lovanky.app.ble

import android.app.*
import android.bluetooth.BluetoothManager
import android.bluetooth.le.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.ParcelUuid
import androidx.core.app.NotificationCompat
import java.nio.ByteBuffer
import java.util.UUID

class BleGameService : Service() {
    companion object {
        const val EXTRA_CODE = "session_code"
        const val EXTRA_NAME = "player_name"
        const val EXTRA_HOST = "is_host"
        private val SERVICE_UUID = UUID.fromString("7f2a9d10-6d3b-4c8a-9b21-4c4f4f56414e")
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
        scanner = adapter?.bluetoothLeScanner; advertiser = adapter?.bluetoothLeAdvertiser
    }
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        sessionCode = intent?.getStringExtra(EXTRA_CODE).orEmpty()
        host = intent?.getBooleanExtra(EXTRA_HOST, false) ?: false
        startBle()
        return START_STICKY
    }
    private fun startBle() {
        if (sessionCode.length != 6) { stopSelf(); return }
        val token = sessionCode.hashCode()
        val uuid = ParcelUuid(SERVICE_UUID)
        val filter = ScanFilter.Builder().setServiceUuid(uuid).setServiceData(uuid, ByteBuffer.allocate(4).putInt(token).array()).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).build()
        scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val bytes = result.scanRecord?.getServiceData(uuid) ?: return
                if (bytes.size == 4 && ByteBuffer.wrap(bytes).int == token) updateNotification("Телефон цієї гри поблизу • BLE ${result.rssi} dBm")
            }
            override fun onScanFailed(errorCode: Int) { updateNotification("Помилка BLE-сканування: $errorCode") }
        }
        try { scanner?.startScan(listOf(filter), settings, scanCallback) } catch (_: SecurityException) { updateNotification("Немає дозволу на Bluetooth-сканування") }
        val data = AdvertiseData.Builder().addServiceUuid(uuid).addServiceData(uuid, ByteBuffer.allocate(4).putInt(token).array()).setIncludeDeviceName(false).build()
        advertiseCallback = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) { updateNotification(if (host) "Організатор транслює сесію" else "Пошук учасників активний") }
            override fun onStartFailure(errorCode: Int) { updateNotification("BLE-реклама недоступна: $errorCode") }
        }
        try { advertiser?.startAdvertising(AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY).setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH).setConnectable(false).build(), data, advertiseCallback) }
        catch (_: SecurityException) { updateNotification("Немає дозволу на BLE-рекламу") }
    }
    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) getSystemService(NotificationManager::class.java).createNotificationChannel(NotificationChannel("lovanky_ble", "ЛОВАНКИ — Bluetooth", NotificationManager.IMPORTANCE_LOW))
    }
    private fun notification(message: String) = NotificationCompat.Builder(this, "lovanky_ble").setContentTitle("ЛОВАНКИ").setContentText(message).setSmallIcon(android.R.drawable.stat_sys_data_bluetooth).setOngoing(true).build()
    private fun updateNotification(message: String) { getSystemService(NotificationManager::class.java).notify(41, notification(message)) }
    override fun onDestroy() {
        try { scanCallback?.let { scanner?.stopScan(it) } } catch (_: SecurityException) { }
        try { advertiseCallback?.let { advertiser?.stopAdvertising(it) } } catch (_: SecurityException) { }
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}