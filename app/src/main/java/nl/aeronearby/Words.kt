package nl.aeronearby

import kotlin.math.roundToInt

/** Teksten die het display en de widget delen. */
object Words {
    fun km(v: Double): String = if (v < 10) String.format(java.util.Locale.forLanguageTag("nl-NL"), "%.1f", v) else v.roundToInt().toString()

    /** Geschatte vluchtduur. Boven een half uur afgerond op 10 minuten, want het blijft een schatting. */
    fun since(departedAt: Long?, now: Long): String? {
        if (departedAt == null) return null
        val raw = maxOf(1, ((now - departedAt) / 60_000.0).roundToInt())
        val m = if (raw > 30) (raw / 10.0).roundToInt() * 10 else raw
        return "± " + if (m < 60) "$m min" else "${m / 60} u" + if (m % 60 > 0) " ${m % 60} min" else ""
    }
}
