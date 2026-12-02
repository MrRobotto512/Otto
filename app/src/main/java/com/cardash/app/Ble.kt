@file:Suppress("DEPRECATION")

package com.cardash.app

import android.Manifest
import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothManager
import android.bluetooth.BluetoothProfile
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanResult
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.UUID
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

/**
 * Serial-style link to a Bluetooth Low Energy OBD adapter (Veepeak OBDCheck BLE and similar).
 * These adapters expose one characteristic that notifies with the adapter's replies and one that
 * accepts commands; this wraps the pair as an InputStream / OutputStream so the ELM327 code is unchanged.
 */
@SuppressLint("MissingPermission")
class BleLink(private val ctx: Context, private val device: BluetoothDevice) {
    private val rx = ConcurrentLinkedQueue<Int>()
    @Volatile private var closed = false
    @Volatile private var failure: String? = null
    private var gatt: BluetoothGatt? = null
    private var writeChar: BluetoothGattCharacteristic? = null
    private val ready = CountDownLatch(1)
    private val writeDone = Semaphore(0)
    private var chunk = 20

    val input: InputStream = object : InputStream() {
        override fun available(): Int {
            if (closed && rx.isEmpty()) throw IOException("Adapter disconnected")
            return rx.size
        }
        override fun read(): Int = rx.poll() ?: if (closed) -1 else 0
    }

    val output: OutputStream = object : OutputStream() {
        override fun write(b: Int) = write(byteArrayOf(b.toByte()), 0, 1)
        override fun write(b: ByteArray, off: Int, len: Int) {
            val g = gatt ?: throw IOException("Not connected")
            val c = writeChar ?: throw IOException("Not connected")
            var i = off
            while (i < off + len) {
                if (closed) throw IOException("Adapter disconnected")
                val n = minOf(chunk, off + len - i)
                c.value = b.copyOfRange(i, i + n)
                writeDone.drainPermits()
                if (!g.writeCharacteristic(c)) throw IOException("Adapter refused the command")
                writeDone.tryAcquire(1500, TimeUnit.MILLISECONDS)
                i += n
            }
        }
    }

    /** Connects and finds the adapter's serial characteristics. Blocks for up to 15 seconds. */
    fun open() {
        gatt = device.connectGatt(ctx, false, callback, BluetoothDevice.TRANSPORT_LE)
            ?: throw IOException("Bluetooth is unavailable")
        if (!ready.await(15, TimeUnit.SECONDS)) { close(); throw IOException("Adapter not found") }
        failure?.let { close(); throw IOException(it) }
    }

    fun close() {
        closed = true
        runCatching { gatt?.disconnect() }
        runCatching { gatt?.close() }
        gatt = null
    }

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, newState: Int) {
            if (newState == BluetoothProfile.STATE_CONNECTED) {
                g.discoverServices()
            } else if (newState == BluetoothProfile.STATE_DISCONNECTED) {
                closed = true
                if (ready.count > 0) { failure = "Adapter not found"; ready.countDown() }
            }
        }

        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) {
            if (status == BluetoothGatt.GATT_SUCCESS) chunk = (mtu - 3).coerceIn(20, 180)
            g.discoverServices()
        }

        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) {
            val notifyBits = BluetoothGattCharacteristic.PROPERTY_NOTIFY or BluetoothGattCharacteristic.PROPERTY_INDICATE
            val writeBits = BluetoothGattCharacteristic.PROPERTY_WRITE or BluetoothGattCharacteristic.PROPERTY_WRITE_NO_RESPONSE
            // Skip the standard housekeeping services; prefer the ones OBD adapters are known to use.
            val preferred = listOf("fff0", "ffe0", "ffe5", "18f0", "e7810a71", "6e400001")
            fun rank(u: UUID) = preferred.indexOfFirst { u.toString().contains(it) }.let { if (it < 0) 99 else it }
            val services = g.services
                .filter { s -> val u = s.uuid.toString(); !(u.startsWith("00001800") || u.startsWith("00001801") || u.startsWith("0000180a")) }
                .sortedBy { rank(it.uuid) }
            android.util.Log.i("Obd", "BLE services: " + services.joinToString { s -> s.uuid.toString().substring(4, 8) + "[" + s.characteristics.joinToString(",") { c -> c.uuid.toString().substring(4, 8) + ":" + c.properties } + "]" })
            // Usually both are in one service, but some adapters split them (notify in ffe0, write in ffe5).
            val pair = services.firstNotNullOfOrNull { s ->
                val n = s.characteristics.firstOrNull { it.properties and notifyBits != 0 }
                val w = s.characteristics.firstOrNull { it.properties and writeBits != 0 }
                if (n != null && w != null) n to w else null
            }
            val notify = pair?.first ?: services.flatMap { it.characteristics }.firstOrNull { it.properties and notifyBits != 0 }
            val write = pair?.second ?: services.flatMap { it.characteristics }.firstOrNull { it.properties and writeBits != 0 }
            if (notify == null || write == null) { failure = "Not an OBD adapter"; ready.countDown(); return }
            write.writeType = if (write.properties and BluetoothGattCharacteristic.PROPERTY_WRITE != 0)
                BluetoothGattCharacteristic.WRITE_TYPE_DEFAULT else BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
            writeChar = write
            g.setCharacteristicNotification(notify, true)
            val cccd = notify.getDescriptor(UUID.fromString("00002902-0000-1000-8000-00805f9b34fb"))
            if (cccd == null) { ready.countDown(); return }
            cccd.value = if (notify.properties and BluetoothGattCharacteristic.PROPERTY_NOTIFY != 0)
                BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE else BluetoothGattDescriptor.ENABLE_INDICATION_VALUE
            if (!g.writeDescriptor(cccd)) ready.countDown()
        }

        override fun onDescriptorWrite(g: BluetoothGatt, descriptor: BluetoothGattDescriptor, status: Int) { ready.countDown() }

        override fun onCharacteristicWrite(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic, status: Int) { writeDone.release() }

        override fun onCharacteristicChanged(g: BluetoothGatt, characteristic: BluetoothGattCharacteristic) {
            characteristic.value?.forEach { rx.add(it.toInt() and 0xFF) }
        }
    }
}

/** Finds nearby Bluetooth Low Energy adapters, which (unlike classic ones) don't need pairing first. */
@SuppressLint("MissingPermission")
object BleScan {
    /** name, address, isLowEnergy */
    var found by mutableStateOf(listOf<Triple<String, String, Boolean>>())
    var scanning by mutableStateOf(false)
    var message by mutableStateOf<String?>(null)
    private val main = Handler(Looper.getMainLooper())

    fun start(ctx: Context) {
        if (scanning) return
        val perm = if (Build.VERSION.SDK_INT >= 31) Manifest.permission.BLUETOOTH_SCAN else Manifest.permission.ACCESS_FINE_LOCATION
        if (ctx.checkSelfPermission(perm) != PackageManager.PERMISSION_GRANTED) {
            message = "Allow \"Nearby devices\" for CarDash, then scan again."; Otto.requestPermission?.invoke(perm); return
        }
        val scanner = (ctx.getSystemService(Context.BLUETOOTH_SERVICE) as BluetoothManager).adapter?.bluetoothLeScanner
        if (scanner == null) { message = "Bluetooth is off."; return }
        found = emptyList(); message = null; scanning = true
        val cb = object : ScanCallback() {
            override fun onScanResult(callbackType: Int, r: ScanResult) {
                val name = r.device.name ?: r.scanRecord?.deviceName ?: return
                if (found.none { it.second == r.device.address }) found = found + Triple(name, r.device.address, true)
            }
            override fun onScanFailed(errorCode: Int) { scanning = false; message = "Scan failed (code $errorCode)." }
        }
        runCatching { scanner.startScan(cb) }.onFailure { scanning = false; message = "Scan couldn't start."; return }
        main.postDelayed({
            runCatching { scanner.stopScan(cb) }
            scanning = false
            if (found.isEmpty()) message = "No Bluetooth LE devices found. Is the adapter plugged in with the ignition on?"
        }, 8000)
    }
}
