package nl.aeronearby

import android.Manifest
import android.app.Activity
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.BitmapDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import kotlin.concurrent.thread

class MainActivity : Activity() {
    private lateinit var status: TextView
    private lateinit var toggle: Button
    private lateinit var test: Button
    private lateinit var preview: ImageView
    private lateinit var log: TextView
    private var afterPermission: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val dp = resources.displayMetrics.density
        val column = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val p = (16 * dp).toInt()
            setPadding(p, p, p, p)
        }
        fun label(size: Float) = TextView(this).apply { textSize = size }
        fun button(text: String, action: () -> Unit) = Button(this).apply {
            this.text = text
            setOnClickListener { action() }
        }

        status = label(18f)
        toggle = button("") { if (AppState.running) stopListening() else withPermissions { startListening() } }
        test = button("Test zonder display") { withPermissions { testImage() } }
        preview = ImageView(this).apply { contentDescription = "Voorbeeld van het plaatje" }
        log = label(11f).apply {
            typeface = Typeface.MONOSPACE
            setTextIsSelectable(true)
        }
        column.addView(status)
        column.addView(toggle, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(test, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(button("Widget op startscherm zetten") { addWidget() }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(preview, LinearLayout.LayoutParams((300 * dp).toInt(), (300 * dp).toInt()).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            topMargin = (12 * dp).toInt()
            bottomMargin = (12 * dp).toInt()
        })
        column.addView(label(12f).apply { text = "Bronnen: adsb.fi (https://adsb.fi), adsb.lol, adsbdb.com en hexdb.io" })
        column.addView(button("Logboek delen") { shareLog() }, LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        column.addView(log)
        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            addView(column)
        })
    }

    override fun onResume() {
        super.onResume()
        AppState.listener = ::refresh
        refresh()
    }

    override fun onPause() {
        AppState.listener = null
        super.onPause()
    }

    private fun refresh() {
        status.text = if (AppState.running) "Luistert. Druk op de knop van je tag." else "Luistert niet."
        toggle.text = if (AppState.running) "Stop met luisteren" else "Start met luisteren"
        preview.setImageDrawable(AppState.preview?.let {
            BitmapDrawable(resources, it).apply { isFilterBitmap = false }
        })
        log.text = AppState.logText()
    }

    private fun startListening() {
        startForegroundService(Intent(this, TagService::class.java))
    }

    private fun stopListening() {
        startService(Intent(this, TagService::class.java).setAction(TagService.ACTION_STOP))
    }

    private fun testImage() {
        test.isEnabled = false
        thread {
            try {
                val bitmap = FlightSource.createImage(applicationContext).bitmap
                AppState.log("Plaatje is ${XteCodec.encode(FlightImage.toCodes(bitmap)).size} bytes")
            } catch (e: Exception) {
                AppState.log("Test mislukt: ${e.message}")
            }
            runOnUiThread { test.isEnabled = true }
        }
    }

    private fun addWidget() {
        val manager = AppWidgetManager.getInstance(this)
        val done = manager.isRequestPinAppWidgetSupported &&
            manager.requestPinAppWidget(ComponentName(this, FlightWidget::class.java), null, null)
        if (!done) AppState.log("Houd je startscherm ingedrukt, kies Widgets en zoek AeroNearby.")
    }

    private fun shareLog() {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, AppState.logText())
        startActivity(Intent.createChooser(send, "Logboek delen"))
    }

    private fun required() = listOf(
        Manifest.permission.ACCESS_FINE_LOCATION,
        Manifest.permission.BLUETOOTH_SCAN,
        Manifest.permission.BLUETOOTH_CONNECT,
    )

    private fun missing(list: List<String>) = list.filter { checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED }

    private fun withPermissions(action: () -> Unit) {
        if (missing(required()).isEmpty()) return action()
        afterPermission = action
        val ask = required() + Manifest.permission.ACCESS_COARSE_LOCATION +
            if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()
        requestPermissions(missing(ask).toTypedArray(), 1)
    }

    override fun onRequestPermissionsResult(code: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(code, permissions, results)
        val action = afterPermission
        afterPermission = null
        val denied = missing(required())
        if (denied.isEmpty()) action?.invoke()
        else AppState.log("Toestemming ontbreekt: ${denied.joinToString { it.substringAfterLast('.') }}. Kies 'Exacte locatie' en sta Bluetooth toe.")
    }
}
