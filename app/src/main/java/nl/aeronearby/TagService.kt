package nl.aeronearby

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.bluetooth.BluetoothDevice
import android.bluetooth.BluetoothManager
import android.bluetooth.le.BluetoothLeScanner
import android.bluetooth.le.ScanCallback
import android.bluetooth.le.ScanFilter
import android.bluetooth.le.ScanResult
import android.bluetooth.le.ScanSettings
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import java.util.concurrent.Callable
import java.util.concurrent.Executors

/** Luistert naar de MS01. Verschijnt hij, dan is er op de knop gedrukt. */
@SuppressLint("MissingPermission") // MainActivity vraagt de toestemming vooraf
class TagService : Service() {
    private val main = Handler(Looper.getMainLooper())
    private val pool = Executors.newCachedThreadPool()
    private var scanner: BluetoothLeScanner? = null
    private var busy = false
    private val detector = PressDetector()
    private val ready = Runnable { if (AppState.running && !busy) notify(READY) }

    // Android zet lange scans op een lager pitje; daarom regelmatig opnieuw starten.
    private val restart = Runnable {
        if (!busy) {
            stopScan()
            startScan()
        }
    }

    private val scanCallback = object : ScanCallback() {
        override fun onScanResult(type: Int, result: ScanResult) {
            if (busy) return
            val seen = detector.seen(SystemClock.elapsedRealtime())
            if (seen == PressDetector.Seen.STILL_VISIBLE) return
            // De uitzenddata helpt later misschien om een druk op de knop direct te herkennen.
            val data = result.scanRecord?.bytes?.let { XteCodec.hex(it).trimEnd('0') }
            AppState.log("$TAG_NAME zichtbaar, data $data")
            when (seen) {
                PressDetector.Seen.PRESSED -> buttonPressed(result.device)
                PressDetector.Seen.IGNORED -> AppState.log("Genegeerd: rustperiode na de vorige verzending")
                else -> {
                    AppState.log("Gestopt: te vaak wakker in korte tijd. Dit spaart de batterij van de tag.")
                    stopSelf()
                }
            }
        }
        override fun onScanFailed(code: Int) { AppState.log("Luisteren mislukt (code $code)") }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE or ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION
        startForeground(NOTIFICATION_ID, notification(READY), types)
        if (!AppState.running) {
            AppState.running = true
            startScan()
        }
        AppState.changed()
        return START_NOT_STICKY
    }

    private fun startScan() {
        val s = getSystemService(BluetoothManager::class.java).adapter?.bluetoothLeScanner
        if (s == null) {
            AppState.log("Bluetooth staat uit. Zet Bluetooth aan en start opnieuw.")
            stopSelf()
            return
        }
        scanner = s
        // Zoeken op naam: het Bluetooth-adres van de tag kan veranderen.
        val filter = ScanFilter.Builder().setDeviceName(TAG_NAME).build()
        val settings = ScanSettings.Builder().setScanMode(ScanSettings.SCAN_MODE_BALANCED).build()
        s.startScan(listOf(filter), settings, scanCallback)
        main.removeCallbacks(restart)
        main.postDelayed(restart, RESTART_MS)
        AppState.log("Luistert naar $TAG_NAME")
    }

    private fun stopScan() {
        main.removeCallbacks(restart)
        runCatching { scanner?.stopScan(scanCallback) }
        scanner = null
    }

    private fun buttonPressed(device: BluetoothDevice) {
        busy = true
        AppState.log("Knop ingedrukt")
        main.removeCallbacks(ready)
        stopScan()
        notify("Vliegtuig zoeken en versturen...")
        val wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "AeroNearby:upload")
        wakeLock.acquire(90_000)

        val image = pool.submit(Callable { XteCodec.encode(FlightImage.toCodes(FlightSource.createImage(this).bitmap)) })
        pool.execute {
            var success = false
            val outcome = try {
                TagUploader(this).upload(device) { image.get() }
                success = true
                "Verstuurd. Opnieuw drukken kan over ruim een minuut."
            } catch (e: Exception) {
                "Mislukt: ${e.message}. Wacht een halve minuut en druk opnieuw."
            }
            AppState.log(outcome)
            if (wakeLock.isHeld) wakeLock.release()
            main.post {
                busy = false
                detector.finished(SystemClock.elapsedRealtime(), success)
                if (AppState.running) {
                    notify(outcome)
                    main.postDelayed(ready, if (success) PressDetector.REST_MS else PressDetector.REST_AFTER_ERROR_MS)
                    startScan()
                }
            }
        }
    }

    private fun notification(text: String): Notification {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(CHANNEL, "Luisteren naar de tag", NotificationManager.IMPORTANCE_LOW))
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_vliegtuig)
            .setContentTitle("AeroNearby")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    private fun notify(text: String) =
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text))

    override fun onDestroy() {
        AppState.running = false
        main.removeCallbacks(ready)
        stopScan()
        pool.shutdown()
        AppState.log("Gestopt met luisteren")
        super.onDestroy()
    }

    companion object {
        const val ACTION_STOP = "nl.aeronearby.STOP"
        private const val TAG_NAME = "MS01"
        private const val CHANNEL = "luisteren"
        private const val NOTIFICATION_ID = 1
        private const val READY = "Druk op de knop van je tag"
        private const val RESTART_MS = 8 * 60_000L
    }
}
