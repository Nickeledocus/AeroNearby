package nl.aeronearby

import android.annotation.SuppressLint
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothGatt
import android.bluetooth.BluetoothGattCallback
import android.bluetooth.BluetoothGattCharacteristic
import android.bluetooth.BluetoothGattDescriptor
import android.bluetooth.BluetoothProfile
import android.bluetooth.BluetoothStatusCodes
import android.content.Context
import android.os.Build
import java.io.IOException
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * Stuurt een plaatje naar de MS01. Android meldt elk Bluetooth-resultaat via een callback;
 * de wachtrijen maken daar gewone stappen na elkaar van. Niet aanroepen op de hoofdthread.
 */
@SuppressLint("MissingPermission") // MainActivity vraagt de toestemming vooraf
class TagUploader(private val context: Context) {
    private class Event(val kind: String, val status: Int, val value: Int = 0)

    private val events = LinkedBlockingQueue<Event>()
    private val replies = LinkedBlockingQueue<ByteArray>()
    @Volatile private var lost = false

    private val callback = object : BluetoothGattCallback() {
        override fun onConnectionStateChange(g: BluetoothGatt, status: Int, state: Int) {
            if (state == BluetoothProfile.STATE_CONNECTED && status == BluetoothGatt.GATT_SUCCESS) {
                events.add(Event("connect", status))
            } else if (state == BluetoothProfile.STATE_DISCONNECTED) {
                lost = true
                events.add(Event("disconnect", status))
            }
        }
        override fun onMtuChanged(g: BluetoothGatt, mtu: Int, status: Int) { events.add(Event("mtu", status, mtu)) }
        override fun onServicesDiscovered(g: BluetoothGatt, status: Int) { events.add(Event("services", status)) }
        override fun onDescriptorWrite(g: BluetoothGatt, d: BluetoothGattDescriptor, status: Int) { events.add(Event("descriptor", status)) }
        override fun onCharacteristicWrite(g: BluetoothGatt, c: BluetoothGattCharacteristic, status: Int) { events.add(Event("write", status)) }

        // Android 13 en hoger
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic, value: ByteArray) { received(value) }

        // Android 12
        @Deprecated("Alleen voor Android 12")
        @Suppress("DEPRECATION")
        override fun onCharacteristicChanged(g: BluetoothGatt, c: BluetoothGattCharacteristic) {
            if (Build.VERSION.SDK_INT < 33) received(c.value.copyOf())
        }
    }

    private fun received(value: ByteArray) {
        AppState.log("Display antwoordt: ${XteCodec.hex(value)}")
        replies.add(value)
    }

    /** [image] mag wachten: het ophalen van de vlucht loopt door tijdens het verbinden. */
    fun upload(device: BluetoothDevice, image: () -> ByteArray) {
        val gatt = connect(device)
        try {
            check(gatt.requestMtu(247)) { "Pakketgrootte aanvragen mislukt" }
            val mtu = await("mtu", 5).let { if (it.status == BluetoothGatt.GATT_SUCCESS) it.value else 23 }
            val chunk = when {
                mtu >= 247 -> 244
                mtu >= 183 -> 180
                else -> 20
            }
            check(gatt.discoverServices()) { "Zoeken naar diensten mislukt" }
            awaitOk("services", 10)
            val service = gatt.getService(SERVICE) ?: throw IOException("Dit display heeft niet de verwachte dienst")
            val write = service.getCharacteristic(WRITE) ?: throw IOException("Schrijfkanaal ontbreekt")
            val notify = service.getCharacteristic(NOTIFY) ?: throw IOException("Antwoordkanaal ontbreekt")
            enableNotifications(gatt, notify)
            Thread.sleep(500)

            val obj = image()
            val blocks = XteCodec.blocks(obj)
            AppState.log("Versturen: ${obj.size} bytes in ${blocks.size} blokken, pakket $chunk")

            control(gatt, write, chunk, XteCodec.prepareCommand(obj.size), byteArrayOf(1, -1, -21)) // 01 ff eb
            blocks.forEach { send(gatt, write, chunk, it, watchReplies = true) }
            Thread.sleep(300)
            failOnUnexpectedReply()
            control(gatt, write, chunk, XteCodec.finishCommand(), byteArrayOf(4, -1)) // 04 ff
            Thread.sleep(300)
        } finally {
            gatt.disconnect()
            gatt.close()
        }
    }

    private fun connect(device: BluetoothDevice): BluetoothGatt {
        for (attempt in 1..2) {
            events.clear()
            replies.clear()
            lost = false
            val gatt = device.connectGatt(context, false, callback, BluetoothDevice.TRANSPORT_LE)
                ?: throw IOException("Verbinden niet mogelijk")
            val e = events.poll(8, TimeUnit.SECONDS)
            if (e?.kind == "connect") {
                AppState.log("Verbonden met display")
                gatt.requestConnectionPriority(BluetoothGatt.CONNECTION_PRIORITY_HIGH)
                return gatt
            }
            gatt.close()
            AppState.log("Verbinden mislukt (poging $attempt, status ${e?.status ?: "geen antwoord"})")
            Thread.sleep(300)
        }
        throw IOException("Kon niet verbinden met het display")
    }

    @Suppress("DEPRECATION")
    private fun enableNotifications(gatt: BluetoothGatt, notify: BluetoothGattCharacteristic) {
        check(gatt.setCharacteristicNotification(notify, true)) { "Antwoordkanaal aanzetten mislukt" }
        val d = notify.getDescriptor(CLIENT_CONFIG) ?: throw IOException("Antwoordkanaal is niet instelbaar")
        val value = BluetoothGattDescriptor.ENABLE_NOTIFICATION_VALUE
        val started = if (Build.VERSION.SDK_INT >= 33) {
            gatt.writeDescriptor(d, value) == BluetoothStatusCodes.SUCCESS
        } else {
            d.value = value
            gatt.writeDescriptor(d)
        }
        check(started) { "Antwoordkanaal aanzetten mislukt" }
        awaitOk("descriptor", 5)
    }

    private fun control(g: BluetoothGatt, w: BluetoothGattCharacteristic, chunk: Int, frame: ByteArray, expected: ByteArray) {
        send(g, w, chunk, frame, watchReplies = false)
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (System.nanoTime() < deadline) {
            val msg = replies.poll(200, TimeUnit.MILLISECONDS)
            if (msg == null) {
                if (lost) throw IOException("Display heeft de verbinding verbroken")
                continue
            }
            val body = XteCodec.replyBody(msg) ?: continue
            if (!body.contentEquals(expected)) throw IOException("Onverwacht antwoord: ${XteCodec.hex(body)}")
            return
        }
        throw IOException("Display antwoordt niet")
    }

    private fun send(g: BluetoothGatt, w: BluetoothGattCharacteristic, chunk: Int, frame: ByteArray, watchReplies: Boolean) {
        var at = 0
        while (at < frame.size) {
            if (watchReplies) failOnUnexpectedReply()
            val part = frame.copyOfRange(at, minOf(at + chunk, frame.size))
            writePart(g, w, part)
            awaitOk("write", 5)
            Thread.sleep(20)
            at += part.size
        }
    }

    @Suppress("DEPRECATION")
    private fun writePart(g: BluetoothGatt, w: BluetoothGattCharacteristic, part: ByteArray) {
        val type = BluetoothGattCharacteristic.WRITE_TYPE_NO_RESPONSE
        repeat(20) {
            if (lost) throw IOException("Display heeft de verbinding verbroken")
            val started = if (Build.VERSION.SDK_INT >= 33) {
                g.writeCharacteristic(w, part, type) == BluetoothStatusCodes.SUCCESS
            } else {
                w.writeType = type
                w.value = part
                g.writeCharacteristic(w)
            }
            if (started) return
            Thread.sleep(25) // Bluetooth is nog bezig met het vorige pakket
        }
        throw IOException("Bluetooth blijft bezet")
    }

    /** Tijdens het versturen hoort het display stil te zijn. Een antwoord betekent dus een fout. */
    private fun failOnUnexpectedReply() {
        while (true) {
            val msg = replies.poll() ?: return
            val body = XteCodec.replyBody(msg) ?: continue
            throw IOException("Display meldt een fout tijdens het versturen: ${XteCodec.hex(body)}")
        }
    }

    private fun await(kind: String, seconds: Long): Event {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(seconds)
        while (true) {
            val e = events.poll(deadline - System.nanoTime(), TimeUnit.NANOSECONDS)
                ?: throw IOException("Geen reactie op stap '$kind'")
            if (e.kind == "disconnect") throw IOException("Display heeft de verbinding verbroken (status ${e.status})")
            if (e.kind == kind) return e
        }
    }

    private fun awaitOk(kind: String, seconds: Long) {
        val e = await(kind, seconds)
        if (e.status != BluetoothGatt.GATT_SUCCESS) throw IOException("Stap '$kind' mislukt (status ${e.status})")
    }

    companion object {
        private val SERVICE = UUID.fromString("00002760-08c2-11e1-9073-0e8ac72e1001")
        private val WRITE = UUID.fromString("00002760-08c2-11e1-9073-0e8ac72e0001")
        private val NOTIFY = UUID.fromString("00002760-08c2-11e1-9073-0e8ac72e0002")
        private val CLIENT_CONFIG = UUID.fromString("00002902-0000-1000-8000-00805f9b34fb")
    }
}
