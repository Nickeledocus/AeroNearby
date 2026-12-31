package nl.aeronearby

import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import java.time.LocalTime
import java.time.format.DateTimeFormatter

/** Gedeelde toestand tussen de achtergronddienst en het scherm. */
object AppState {
    private val main = Handler(Looper.getMainLooper())
    private val lines = ArrayDeque<String>()
    private val timeFormat = DateTimeFormatter.ofPattern("HH:mm:ss.SSS")

    @Volatile var running = false
    @Volatile var preview: Bitmap? = null
    var listener: (() -> Unit)? = null // alleen gebruiken op de hoofdthread

    fun log(text: String) {
        synchronized(lines) {
            lines.addLast("${LocalTime.now().format(timeFormat)} $text")
            while (lines.size > 300) lines.removeFirst()
        }
        changed()
    }

    fun logText(): String = synchronized(lines) { lines.joinToString("\n") }
    fun changed() { main.post { listener?.invoke() } }
}
