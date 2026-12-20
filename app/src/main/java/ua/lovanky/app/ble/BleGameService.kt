package ua.lovanky.app.ble

import android.app.*
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.ParcelUuid
import androidx.core.app.NotificationCompat
import java.util.UUID

/**
 * BLE transport prototype.
 * Advertising/scanning only discovers peers; it NEVER grants the tag locally.
 * A verified server transaction must authorize every tag transfer.
 */
class BleGameService : Service() {
    private val serviceUuid = ParcelUuid(UUID.fromString("7f2a9d10-6d3b-4c8a-9b21-4c4f4f56414e"))
    private var scanner: BluetoothLeScanner? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var callback: ScanCallback? = null
    private var advertiseCallback: AdvertiseCallback? = null
    private var adapter: BluetoothAdapter? = null

    override fun onCreate() {
        super.onCreate()
        val manager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
        adapter = manager.adapter
        scanner = adapter?.bluetoothLeScanner
        advertiser = adapter?.bluetoothLeAdvertiser
        createChannel()
        startForeground(41, notification("Пошук гравців поблизу активний"))
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startBle()
        return START_STICKY
    }

    private fun startBle() {
        val scanSettings = ScanSettings.Builder()
            .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
            .build()
        callback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                // TODO: Validate service UUID + rotating session token, then report peer to repository.
                // RSSI is only a noisy proximity estimate; calibrate threshold on real devices.
            }
            override fun onScanFailed(errorCode: Int) { }
        }
        try { scanner?.startScan(null, scanSettings, callback) } catch (_: SecurityException) { }

        val data = AdvertiseData.Builder()
            .addServiceUuid(serviceUuid)
            .setIncludeDeviceName(false)
            .build()
        advertiseCallback = object : AdvertiseCallback() {
            override fun onStartFailure(errorCode: Int) { }
        }
        try { advertiser?.startAdvertising(
            AdvertiseSettings.Builder().setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH).setConnectable(false).build(),
            data, advertiseCallback
        ) } catch (_: SecurityException) { }
    }

    private fun createChannel() {
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel("lovanky_ble", "ЛОВАНКИ — Bluetooth",
                NotificationManager.IMPORTANCE_LOW)
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
    private fun notification(message: String) = NotificationCompat.Builder(this, "lovanky_ble")
        .setContentTitle("ЛОВАНКИ").setContentText(message)
        .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth).setOngoing(true).build()

    override fun onDestroy() {
        try { callback?.let { scanner?.stopScan(it) } } catch (_: SecurityException) { }
        try { advertiseCallback?.let { advertiser?.stopAdvertising(it) } } catch (_: SecurityException) { }
        super.onDestroy()
    }
    override fun onBind(intent: Intent?): IBinder? = null
}
