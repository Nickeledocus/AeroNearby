package nl.aeronearby

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.location.Location
import android.location.LocationManager
import android.os.CancellationSignal
import android.os.SystemClock
import java.util.concurrent.CompletableFuture
import java.util.concurrent.TimeUnit

/** De plek van waaruit we zoeken. [isUser] is false bij de vaste terugvalplek. */
data class Place(val lat: Double, val lon: Double, val name: String, val isUser: Boolean)

/** Locatie bepalen, vliegtuig ophalen en plaatje tekenen. Niet aanroepen op de hoofdthread. */
object FlightSource {
    class Result(val bitmap: Bitmap, val flight: Flight?)
    class Recent(val flight: Flight, val place: Place, val at: Long)

    /** De laatst opgehaalde vlucht. De widget gebruikt die, zodat er geen tweede verzoek nodig is. */
    @Volatile var recent: Recent? = null
        private set

    // Zelfde plek als in de Claude-widget. Alleen gebruikt zolang er nog nooit een locatie was.
    private val FALLBACK = Place(52.09, 5.12, "Utrecht", false)

    /** Plaatje voor het display. De widget op het startscherm krijgt dezelfde vlucht. */
    fun createImage(context: Context): Result {
        val result = try {
            val place = place(context, waitForFresh = true)
            val flight = FlightApi.nearest(place.lat, place.lon, withPhoto = false)
            if (flight == null) {
                AppState.log("Geen vliegtuig in de buurt")
                Result(FlightImage.message("Geen vliegtuig", "Alleen verdachte vogels"), null)
            } else {
                AppState.log("Gevonden: ${flight.title}, ${flight.registration}, ${flight.typeName}, ${Words.km(flight.distanceKm)} km")
                recent = Recent(flight, place, SystemClock.elapsedRealtime())
                Result(FlightImage.draw(flight, place), flight)
            }
        } catch (e: Exception) {
            AppState.log("Ophalen mislukt: ${e.javaClass.simpleName}: ${e.message}")
            Result(FlightImage.message("Geen gegevens", "Ophalen mislukt"), null)
        }
        AppState.preview = result.bitmap
        AppState.changed()
        if (result.flight != null) FlightWidget.refresh(context)
        return result
    }

    /**
     * Op de achtergrond geeft Android meestal geen locatie. Daarom bewaren we de laatste plek:
     * de widget zoekt dan vanaf waar je de app of de tag het laatst gebruikte.
     */
    fun place(context: Context, waitForFresh: Boolean): Place {
        val prefs = context.getSharedPreferences("plek", Context.MODE_PRIVATE)
        val found = runCatching { location(context, waitForFresh) }.getOrNull()
        if (found != null) {
            prefs.edit().putFloat("lat", found.latitude.toFloat()).putFloat("lon", found.longitude.toFloat()).apply()
            return Place(found.latitude, found.longitude, "jou", true)
        }
        if (prefs.contains("lat")) {
            return Place(prefs.getFloat("lat", 0f).toDouble(), prefs.getFloat("lon", 0f).toDouble(), "jou", true)
        }
        AppState.log("Nog geen locatie bekend: zoek vanaf ${FALLBACK.name}")
        return FALLBACK
    }

    @SuppressLint("MissingPermission") // zonder toestemming gooit Android een fout; place() vangt die op
    private fun location(context: Context, waitForFresh: Boolean): Location? {
        val manager = context.getSystemService(LocationManager::class.java)
        val last = manager.getProviders(true)
            .mapNotNull { manager.getLastKnownLocation(it) }
            .maxByOrNull { it.elapsedRealtimeNanos }
        val ageMs = last?.let { (SystemClock.elapsedRealtimeNanos() - it.elapsedRealtimeNanos) / 1_000_000 }
        if (!waitForFresh || (ageMs != null && ageMs < 5 * 60_000)) return last

        val provider = listOf(LocationManager.FUSED_PROVIDER, LocationManager.NETWORK_PROVIDER, LocationManager.GPS_PROVIDER)
            .firstOrNull { manager.isProviderEnabled(it) } ?: return last
        val result = CompletableFuture<Location?>()
        val cancel = CancellationSignal()
        manager.getCurrentLocation(provider, cancel, { it.run() }) { result.complete(it) }
        val fresh = runCatching { result.get(3, TimeUnit.SECONDS) }.getOrNull()
        cancel.cancel()
        return fresh ?: last
    }
}
