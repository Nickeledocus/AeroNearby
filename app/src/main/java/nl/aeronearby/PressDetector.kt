package nl.aeronearby

/**
 * Bepaalt of het verschijnen van de MS01 een druk op de knop is. Tijden in milliseconden.
 *
 * Na een verzending ververst de tag zijn scherm en wordt hij circa 28 seconden later vanzelf nog
 * een keer zichtbaar. Dat is geen druk op de knop. Daarom is er na elke verzending een rustperiode.
 * Dit bestand gebruikt geen Android-onderdelen en is dus los te testen.
 */
class PressDetector {
    enum class Seen { STILL_VISIBLE, IGNORED, PRESSED, TOO_MANY }

    private var lastSeen: Long? = null
    private var restUntil = 0L
    private val presses = ArrayDeque<Long>()

    fun seen(now: Long): Seen {
        val before = lastSeen
        lastSeen = now
        if (before != null && now - before < QUIET_MS) return Seen.STILL_VISIBLE
        if (now < restUntil) return Seen.IGNORED
        while (presses.isNotEmpty() && now - presses.first() > BRAKE_WINDOW_MS) presses.removeFirst()
        // Noodrem: zo vaak drukt niemand, dus de tag wordt kennelijk om een andere reden wakker.
        if (presses.size >= BRAKE_COUNT) return Seen.TOO_MANY
        presses.addLast(now)
        return Seen.PRESSED
    }

    fun finished(now: Long, success: Boolean) {
        lastSeen = now
        restUntil = now + if (success) REST_MS else REST_AFTER_ERROR_MS
    }

    companion object {
        const val QUIET_MS = 15_000L
        const val REST_MS = 75_000L // 28 s tot de tag vanzelf ontwaakt + 20 s zichtbaar + marge
        const val REST_AFTER_ERROR_MS = 25_000L
        const val BRAKE_COUNT = 6
        const val BRAKE_WINDOW_MS = 15 * 60_000L
    }
}
