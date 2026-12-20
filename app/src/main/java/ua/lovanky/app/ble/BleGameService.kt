package ua.lovanky.app.ble

import android.app.*
import android.bluetooth.*
import android.bluetooth.le.*
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import org.json.JSONObject
import org.json.JSONArray
import java.nio.ByteBuffer
import java.util.UUID
import java.util.ArrayDeque
import java.util.concurrent.ConcurrentHashMap
import ua.lovanky.app.game.GameRepository

/** Offline BLE discovery and peer-to-peer tag transfer. */
class BleGameService : Service() {
    companion object {
        const val EXTRA_CODE = "session_code"
        const val EXTRA_NAME = "player_name"
        const val EXTRA_HOST = "is_host"
        const val ACTION_SELECT_TARGET = "ua.lovanky.app.SELECT_TAG_TARGET"
        const val EXTRA_TARGET_ID = "target_player_id"
        private const val COMPANY_ID = 0xFFFF
        private val SERVICE_UUID: UUID = UUID.fromString("6d4f0001-7b6a-4f2c-9a31-4c4f56414e4b")
        private val MESSAGE_UUID: UUID = UUID.fromString("6d4f0002-7b6a-4f2c-9a31-4c4f56414e4b")
        private val CCCD_UUID: UUID = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }

    private var scanner: BluetoothLeScanner? = null
    private var advertiser: BluetoothLeAdvertiser? = null
    private var scanCallback: ScanCallback? = null
    private var advertiseCallback: AdvertiseCallback? = null
    private var gattServer: BluetoothGattServer? = null
    private var messageCharacteristic: BluetoothGattCharacteristic? = null
    private var sessionCode = ""
    private var playerName = ""
    private var playerId = ""
    private val handler = Handler(Looper.getMainLooper())
    private val firstSeen = ConcurrentHashMap<String, Long>()
    private val lastSeen = ConcurrentHashMap<String, Long>()
    private val clients = ConcurrentHashMap<String, BluetoothGatt>()
    private val writeQueues = ConcurrentHashMap<String, ArrayDeque<ByteArray>>()
    private val writesInFlight = ConcurrentHashMap.newKeySet<String>()
    private val peers = ConcurrentHashMap<String, Peer>()
    private val pendingOffers = ConcurrentHashMap<String, Offer>()
    private val offerScheduled = ConcurrentHashMap.newKeySet<String>()

    private data class Peer(val id: String, val name: String)
    private data class Offer(val fromId: String, val fromName: String, val toId: String, val toName: String)

    override fun onCreate() {
        super.onCreate()
        createChannel()
        startForeground(41, notification(localized("Підготовка Bluetooth…", "Preparing Bluetooth…", "Przygotowywanie Bluetooth…")))
        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        scanner = adapter?.bluetoothLeScanner
        advertiser = adapter?.bluetoothLeAdvertiser
        openGattServer()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_SELECT_TARGET) {
            requestTransferTo(intent.getStringExtra(EXTRA_TARGET_ID).orEmpty())
            return START_STICKY
        }
        stopBle()
        sessionCode = intent?.getStringExtra(EXTRA_CODE).orEmpty()
        playerName = intent?.getStringExtra(EXTRA_NAME).orEmpty()
        playerId = GameRepository.playerId(this)
        startBle()
        return START_NOT_STICKY
    }

    private fun openGattServer() {
        try {
            val manager = getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager
            gattServer = manager.openGattServer(this, serverCallback)
            val service = BluetoothGattService(SERVICE_UUID, BluetoothGattService.SERVICE_TYPE_PRIMARY)
            messageCharacteristic = BluetoothGattCharacteristic(
                MESSAGE_UUID,
                BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_NOTIFY,
                BluetoothGattCharacteristic.PERMISSION_WRITE
            )
            messageCharacteristic?.addDescriptor(BluetoothGattDescriptor(
                CCCD_UUID,
                BluetoothGattDescriptor.PERMISSION_READ or BluetoothGattDescriptor.PERMISSION_WRITE
            ))
            service.addCharacteristic(messageCharacteristic)
            gattServer?.addService(service)
        } catch (_: Exception) {
            updateNotification(localized("Не вдалося запустити BLE-з'єднання", "Could not start BLE connection", "Nie udało się uruchomić połączenia BLE"))
        }
    }

    private val serverCallback = object : BluetoothGattServerCallback() {
        override fun onConnectionStateChange(device: BluetoothDevice, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_DISCONNECTED) { peers.remove(device.address); publishPeers() }
        }

        override fun onDescriptorWriteRequest(device: BluetoothDevice, requestId: Int, descriptor: BluetoothGattDescriptor,
            preparedWrite: Boolean, responseNeeded: Boolean, offset: Int, value: ByteArray) {
            descriptor.value = value
            if (responseNeeded) gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, value)
        }

        override fun onCharacteristicWriteRequest(device: BluetoothDevice, requestId: Int,
            characteristic: BluetoothGattCharacteristic, preparedWrite: Boolean, responseNeeded: Boolean,
            offset: Int, value: ByteArray) {
            if (characteristic.uuid == MESSAGE_UUID) handleIncoming(device, value)
            if (responseNeeded) gattServer?.sendResponse(device, requestId, BluetoothGatt.GATT_SUCCESS, 0, null)
        }
    }

    private fun startBle() {
        if (!sessionCode.matches(Regex("[A-HJ-NP-Z2-9]{6}"))) {
            updateNotification(localized("Невірний код сесії", "Invalid session code", "Nieprawidłowy kod sesji"))
            stopSelf()
            return
        }
        val adapter = (getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter
        if (adapter == null || !adapter.isEnabled) {
            updateNotification(localized("Увімкни Bluetooth і перезапусти пошук", "Turn on Bluetooth and restart scanning", "Włącz Bluetooth i uruchom skanowanie ponownie"))
            return
        }
        val bleScanner = scanner
        val bleAdvertiser = advertiser
        if (bleScanner == null || bleAdvertiser == null) {
            updateNotification(localized("Телефон не підтримує BLE-сканування або рекламу", "This phone does not support BLE scanning or advertising", "Ten telefon nie obsługuje skanowania ani reklam BLE"))
            return
        }
        val token = ByteBuffer.allocate(4).putInt(sessionCode.hashCode()).array()
        val filter = ScanFilter.Builder().setManufacturerData(COMPANY_ID, token).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY).setReportDelay(0L).build()
        scanCallback = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, result: ScanResult) {
                val data = result.scanRecord?.getManufacturerSpecificData(COMPANY_ID) ?: return
                if (!data.contentEquals(token)) return
                val address = result.device.address
                val now = System.currentTimeMillis()
                firstSeen.putIfAbsent(address, now)
                lastSeen[address] = now
                if (!clients.containsKey(address)) {
                    try {
                        val gatt = if (Build.VERSION.SDK_INT >= 23)
                            result.device.connectGatt(this@BleGameService, false, clientCallback, BluetoothDevice.TRANSPORT_LE)
                        else result.device.connectGatt(this@BleGameService, false, clientCallback)
                        if (gatt != null) clients[address] = gatt
                    } catch (_: SecurityException) {
                        updateNotification(localized("Немає дозволу на BLE-з'єднання", "BLE connection permission is missing", "Brak uprawnienia do połączenia BLE"))
                    } catch (e: Exception) {
                        updateNotification(localized("Не вдалося з'єднатися з телефоном", "Could not connect to the phone", "Nie udało się połączyć z telefonem"))
                    }
                }
            }
            override fun onScanFailed(errorCode: Int) {
                updateNotification(localized("Помилка BLE-сканування ($errorCode)", "BLE scan error ($errorCode)", "Błąd skanowania BLE ($errorCode)"))
            }
        }
        try {
            bleScanner.startScan(listOf(filter), settings, scanCallback)
        } catch (e: Exception) {
            updateNotification(localized("Не вдалося почати пошук Bluetooth", "Could not start Bluetooth scanning", "Nie udało się rozpocząć skanowania Bluetooth"))
            return
        }

        val data = AdvertiseData.Builder().addManufacturerData(COMPANY_ID, token).setIncludeDeviceName(false).build()
        advertiseCallback = object : AdvertiseCallback() {
            override fun onStartSuccess(settingsInEffect: AdvertiseSettings?) {
                updateNotification(localized("Гра активна • пошук гравців і передача мітки", "Game active • searching for players and passing the tag", "Gra aktywna • wyszukiwanie graczy i przekazywanie znacznika"))
            }
            override fun onStartFailure(errorCode: Int) {
                updateNotification(localized("BLE-реклама не запустилась ($errorCode)", "BLE advertising failed ($errorCode)", "Nie udało się uruchomić reklam BLE ($errorCode)"))
            }
        }
        try {
            bleAdvertiser.startAdvertising(
                AdvertiseSettings.Builder()
                    .setAdvertiseMode(AdvertiseSettings.ADVERTISE_MODE_LOW_LATENCY)
                    .setTxPowerLevel(AdvertiseSettings.ADVERTISE_TX_POWER_HIGH)
                    .setConnectable(true).build(),
                data, advertiseCallback
            )
        } catch (_: Exception) {
            updateNotification(localized("Не вдалося запустити BLE-рекламу", "Could not start BLE advertising", "Nie udało się uruchomić reklam BLE"))
        }
    }

    private fun localized(uk: String, en: String, pl: String): String = when (GameRepository.language(this)) {
        "en" -> en
        "pl" -> pl
        else -> uk
    }

    private val clientCallback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(gatt: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                try {
                    if (!gatt.requestMtu(247)) gatt.discoverServices()
                } catch (_: Exception) {
                    try { gatt.discoverServices() } catch (_: Exception) { }
                }
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                clients.remove(gatt.device.address)
                peers.remove(gatt.device.address)
                publishPeers()
                writeQueues.remove(gatt.device.address)
                writesInFlight.remove(gatt.device.address)
                try { gatt.close() } catch (_: Exception) { }
            }
        }

        override fun onMtuChanged(gatt: BluetoothGatt, mtu: Int, status: Int) {
            try { gatt.discoverServices() } catch (_: Exception) { }
        }

        override fun onServicesDiscovered(gatt: BluetoothGatt, status: Int) {
            if (status != BluetoothGatt.GATT_SUCCESS) return
            val characteristic = gatt.getService(SERVICE_UUID)?.getCharacteristic(MESSAGE_UUID) ?: return
            try {
                gatt.setCharacteristicNotification(characteristic, true)
                val descriptor = characteristic.getDescriptor(CCCD_UUID) ?: return
                descriptor.value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
                gatt.writeDescriptor(descriptor)
            } catch (_: Exception) { }
        }

        override fun onDescriptorWrite(gatt: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) {
            if (descriptor.uuid == CCCD_UUID && status == BluetoothGatt.GATT_SUCCESS) {
                sendClient(gatt, JSONObject().put("type", "HELLO").put("id", playerId)
                    .put("name", playerName).put("owner", GameRepository.tagOwnerId(this@BleGameService)).toString())
            }
        }

        override fun onCharacteristicWrite(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) {
            writesInFlight.remove(gatt.device.address)
            if (status == BluetoothGatt.GATT_SUCCESS) writeNext(gatt)
            else handler.postDelayed({ writeNext(gatt) }, 250L)
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            handleClientMessage(gatt, characteristic.value ?: return)
        }

        override fun onCharacteristicChanged(gatt: BluetoothGatt, characteristic: BluetoothGattCharacteristic, value: ByteArray) {
            handleClientMessage(gatt, value)
        }
    }

    private fun requestTransferTo(targetId: String) {
        if (!GameRepository.isTagHolder(this)) {
            updateNotification(localized("Лише ловець може передати мітку", "Only the tag holder can pass the tag", "Tylko osoba z znacznikiem może go przekazać"))
            return
        }
        if (targetId.isBlank() || targetId == playerId || GameRepository.isRecentPreviousHolder(this, targetId)) {
            updateNotification(localized("Цьому гравцю зараз не можна передати мітку", "This player cannot receive the tag right now", "Temu graczowi nie można teraz przekazać znacznika"))
            return
        }
        val entry = peers.entries.firstOrNull { it.value.id == targetId } ?: run {
            updateNotification(localized("Гравця більше не видно через Bluetooth", "Player is no longer visible over Bluetooth", "Gracz nie jest już widoczny przez Bluetooth"))
            return
        }
        val address = entry.key
        if (System.currentTimeMillis() - (lastSeen[address] ?: 0L) > 7000L) {
            updateNotification(localized("Гравця більше не видно через Bluetooth", "Player is no longer visible over Bluetooth", "Gracz nie jest już widoczny przez Bluetooth"))
            publishPeers()
            return
        }
        val gatt = clients[address] ?: run {
            updateNotification(localized("З’єднання з гравцем ще не готове", "Connection to this player is not ready yet", "Połączenie z tym graczem nie jest jeszcze gotowe"))
            return
        }
        if (pendingOffers.containsKey(address)) return
        val peer = entry.value
        val offer = Offer(playerId, playerName, peer.id, peer.name)
        pendingOffers[address] = offer
        sendClient(gatt, JSONObject().put("type", "OFFER").put("fromId", offer.fromId)
            .put("fromName", offer.fromName).put("toId", offer.toId).put("toName", offer.toName).toString())
        updateNotification(localized("Очікуємо підтвердження передачі мітки", "Waiting for tag transfer confirmation", "Oczekiwanie na potwierdzenie przekazania znacznika"))
    }

    private fun scheduleOffer(address: String) {
        if (!offerScheduled.add(address)) return
        handler.postDelayed({
            offerScheduled.remove(address)
            val last = lastSeen[address] ?: return@postDelayed
            val peer = peers[address] ?: return@postDelayed
            if (System.currentTimeMillis() - last > 7000) return@postDelayed
            if (!GameRepository.isTagHolder(this)) return@postDelayed
            if (peer.id == playerId || peer.id == GameRepository.tagOwnerId(this) || GameRepository.isRecentPreviousHolder(this, peer.id)) return@postDelayed
            val gatt = clients[address] ?: return@postDelayed
            val offer = Offer(playerId, playerName, peer.id, peer.name)
            pendingOffers[address] = offer
            sendClient(gatt, JSONObject().put("type", "OFFER").put("fromId", offer.fromId)
                .put("fromName", offer.fromName).put("toId", offer.toId).put("toName", offer.toName).toString())
        }, 2500L)
    }

    private fun handleIncoming(device: BluetoothDevice, bytes: ByteArray) {
        val message = try { JSONObject(String(bytes, Charsets.UTF_8)) } catch (_: Exception) { return }
        val address = device.address
        when (message.optString("type")) {
            "HELLO" -> {
                val id = message.optString("id")
                val name = message.optString("name")
                if (id.isBlank() || id == playerId) return
                peers[address] = Peer(id, name)
                publishPeers()
                val owner = GameRepository.tagOwnerId(this)
                if (owner.isNotBlank()) sendServer(device, JSONObject().put("type", "STATE").put("owner", owner))
            }
            "OFFER" -> {
                val offer = Offer(message.optString("fromId"), message.optString("fromName"),
                    message.optString("toId"), message.optString("toName"))
                if (offer.toId != playerId || offer.fromId.isBlank()) return
                // The connected peer is the authority for an OFFER: local STATE can be stale
                // after a previous handoff, especially when several phones discover each other at once.
                val knownPeer = peers[address]
                if (knownPeer == null || knownPeer.id != offer.fromId) return
                if (offer.toId != playerId || offer.fromId == playerId) return
                if (GameRepository.tagOwnerId(this) != offer.fromId) {
                    GameRepository.syncTagOwner(this, offer.fromId)
                }
                sendServer(device, JSONObject().put("type", "ACCEPT").put("fromId", offer.fromId)
                    .put("toId", offer.toId))
            }
            "STATE" -> {
                val owner = message.optString("owner")
                if (owner.isNotBlank()) GameRepository.syncTagOwner(this, owner)
            }
            "COMMIT" -> {
                val fromId = message.optString("fromId")
                val toId = message.optString("toId")
                val fromName = message.optString("fromName")
                if (toId != playerId || fromId.isBlank()) return
                // Accept COMMIT from the peer that sent the matching OFFER, even if our
                // cached owner was stale. Otherwise the chain stops after the first transfer.
                val knownPeer = peers[address]
                if (knownPeer == null || knownPeer.id != fromId || toId != playerId) return
                val owner = GameRepository.tagOwnerId(this)
                if (owner != toId) {
                    GameRepository.setTagOwner(this, toId, fromId)
                    GameRepository.recordReceivedTag(this)
                    postEvent(localized("Тобі передали мітку", "You received the tag", "Otrzymujesz znacznik"), localized("${fromName} передав тобі мітку. Тепер ти ловець!", "${fromName} passed you the tag. You are IT!", "${fromName} przekazał Ci znacznik. Teraz gonisz!"))
                    updateNotification(localized("Ти отримав мітку від ${fromName}", "You received the tag from ${fromName}", "Otrzymałeś znacznik od ${fromName}"))
                }
                sendServer(device, JSONObject().put("type", "COMMITTED").put("owner", toId))
                broadcastState()
            }
        }
    }

    private fun handleClientMessage(gatt: BluetoothGatt, bytes: ByteArray) {
        val message = try { JSONObject(String(bytes, Charsets.UTF_8)) } catch (_: Exception) { return }
        val address = gatt.device.address
        when (message.optString("type")) {
            "STATE" -> {
                val owner = message.optString("owner")
                if (owner.isNotBlank() && GameRepository.tagOwnerId(this) != owner) {
                    GameRepository.syncTagOwner(this, owner)
                }
            }
            "COMMITTED" -> {
                val owner = message.optString("owner")
                if (owner.isNotBlank()) GameRepository.syncTagOwner(this, owner)
            }
            "PEERS" -> {
                val namesArray = message.optJSONArray("names")
                val names = ArrayList<String>()
                if (namesArray != null) for (i in 0 until namesArray.length()) {
                    val name = namesArray.optString(i)
                    if (name.isNotBlank()) names.add(name)
                }
                sendBroadcast(Intent("ua.lovanky.app.PEERS_CHANGED").setPackage(packageName)
                    .putExtra("count", message.optInt("count", 1)).putStringArrayListExtra("names", names))
            }
            "ACCEPT" -> {
                val offer = pendingOffers.remove(address) ?: return
                if (message.optString("fromId") != offer.fromId || message.optString("toId") != offer.toId) return
                if (GameRepository.transferTag(this, offer.fromId, offer.toId)) {
                    postEvent(localized("Мітку передано", "Tag passed", "Znacznik przekazany"), localized("Ти передав мітку гравцю ${offer.toName}.", "You passed the tag to ${offer.toName}.", "Przekazałeś znacznik graczowi ${offer.toName}."))
                    sendClient(gatt, JSONObject().put("type", "COMMIT").put("fromId", offer.fromId)
                        .put("fromName", offer.fromName).put("toId", offer.toId).put("toName", offer.toName).toString())
                    updateNotification(localized("Мітку передано гравцю ${offer.toName}", "Tag passed to ${offer.toName}", "Znacznik przekazany graczowi ${offer.toName}"))
                }
            }
        }
    }


    private fun publishPeers() {
        val activePeers = peers.entries.filter { (address, peer) ->
            val seen = lastSeen[address] ?: 0L
            peer.name.isNotBlank() && System.currentTimeMillis() - seen <= 7000L
        }.distinctBy { it.value.id }
        val names = activePeers.map { it.value.name }
        val ids = activePeers.map { it.value.id }
        val count = names.size + 1
        sendBroadcast(Intent("ua.lovanky.app.PEERS_CHANGED").setPackage(packageName)
            .putExtra("count", count).putStringArrayListExtra("names", ArrayList(names))
            .putStringArrayListExtra("ids", ArrayList(ids)))
        val update = JSONObject().put("type", "PEERS").put("count", count).put("names", JSONArray(names)).toString()
        clients.values.forEach { sendClient(it, update) }
    }

    private fun broadcastState() {
        val owner = GameRepository.tagOwnerId(this)
        val message = JSONObject().put("type", "STATE").put("owner", owner).toString()
        clients.values.forEach { sendClient(it, message) }
    }

    private fun sendClient(gatt: BluetoothGatt, payload: String) {
        val address = gatt.device.address
        val queue = writeQueues.getOrPut(address) { ArrayDeque() }
        synchronized(queue) { queue.addLast(payload.toByteArray(Charsets.UTF_8)) }
        writeNext(gatt)
    }

    private fun writeNext(gatt: BluetoothGatt) {
        val address = gatt.device.address
        if (!writesInFlight.add(address)) return
        val queue = writeQueues[address]
        val bytes = if (queue == null) null else synchronized(queue) {
            if (queue.isEmpty()) null else queue.removeFirst()
        }
        if (bytes == null) { writesInFlight.remove(address); return }
        val characteristic = gatt.getService(SERVICE_UUID)?.getCharacteristic(MESSAGE_UUID)
        if (characteristic == null) { writesInFlight.remove(address); return }
        try {
            val accepted = if (Build.VERSION.SDK_INT >= 33) {
                gatt.writeCharacteristic(characteristic, bytes, BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT) == BluetoothStatusCodes.SUCCESS
            } else {
                characteristic.writeType = BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT
                characteristic.value = bytes
                gatt.writeCharacteristic(characteristic)
            }
            if (!accepted) {
                writesInFlight.remove(address)
                if (queue != null) synchronized(queue) { queue.addFirst(bytes) }
                handler.postDelayed({ writeNext(gatt) }, 300L)
            }
        } catch (_: Exception) {
            writesInFlight.remove(address)
            if (queue != null) synchronized(queue) { queue.addFirst(bytes) }
            handler.postDelayed({ writeNext(gatt) }, 500L)
        }
    }

    private fun sendServer(device: BluetoothDevice, message: JSONObject) {
        val characteristic = messageCharacteristic ?: return
        val bytes = message.toString().toByteArray(Charsets.UTF_8)
        try {
            if (Build.VERSION.SDK_INT >= 33) gattServer?.notifyCharacteristicChanged(device, characteristic, false, bytes)
            else {
                characteristic.value = bytes
                gattServer?.notifyCharacteristicChanged(device, characteristic, false)
            }
        } catch (_: Exception) { }
    }

    private fun stopBle() {
        try { scanCallback?.let { scanner?.stopScan(it) } } catch (_: Exception) { }
        try { advertiseCallback?.let { advertiser?.stopAdvertising(it) } } catch (_: Exception) { }
        scanCallback = null
        advertiseCallback = null
        clients.values.forEach { try { it.disconnect(); it.close() } catch (_: Exception) { } }
        clients.clear()
        writeQueues.clear()
        writesInFlight.clear()
        peers.clear()
        firstSeen.clear()
        lastSeen.clear()
        pendingOffers.clear()
        offerScheduled.clear()
    }

    private fun bleChannelId() = "tagrun_ble_${GameRepository.language(this)}"
    private fun eventChannelId() = "tagrun_events_${GameRepository.language(this)}"

    private fun createChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        val labels = listOf(
            Triple("uk", "TAGRUN — Bluetooth", "TAGRUN — Передача мітки"),
            Triple("en", "TAGRUN — Bluetooth", "TAGRUN — Tag transfer"),
            Triple("pl", "TAGRUN — Bluetooth", "TAGRUN — Przekazanie znacznika")
        )
        labels.forEach { (language, bleName, eventName) ->
            manager.createNotificationChannel(NotificationChannel("tagrun_ble_$language", bleName, NotificationManager.IMPORTANCE_LOW))
            val eventsChannel = NotificationChannel("tagrun_events_$language", eventName, NotificationManager.IMPORTANCE_HIGH).apply {
                enableVibration(true)
                vibrationPattern = longArrayOf(0L, 250L, 120L, 350L)
                setSound(android.provider.Settings.System.DEFAULT_NOTIFICATION_URI, android.media.AudioAttributes.Builder()
                    .setUsage(android.media.AudioAttributes.USAGE_NOTIFICATION).build())
            }
            manager.createNotificationChannel(eventsChannel)
        }
    }

    private fun notification(message: String) = NotificationCompat.Builder(this, bleChannelId())
        .setContentTitle("TAGRUN").setContentText(message)
        .setSmallIcon(android.R.drawable.stat_sys_data_bluetooth).setOngoing(true).build()

    private fun updateNotification(message: String) {
        getSystemService(NotificationManager::class.java).notify(41, notification(message))
    }

    private fun postEvent(title: String, message: String) {
        val notification = NotificationCompat.Builder(this, eventChannelId())
            .setVibrate(longArrayOf(0L, 250L, 120L, 350L))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setSmallIcon(android.R.drawable.stat_notify_more)
            .setContentTitle(title).setContentText(message)
            .setStyle(NotificationCompat.BigTextStyle().bigText(message))
            .setAutoCancel(true).build()
        getSystemService(NotificationManager::class.java).notify((System.currentTimeMillis() % Int.MAX_VALUE).toInt(), notification)
    }

    override fun onDestroy() {
        stopBle()
        try { gattServer?.close() } catch (_: Exception) { }
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}