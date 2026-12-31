package nl.aeronearby

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import java.util.concurrent.Callable
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.asin
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

data class Airport(val lat: Double, val lon: Double, val code: String, val city: String)

/** Het deel van de route waar het toestel nu op zit. [share] is de afgelegde fractie (0 tot 1). */
data class Leg(val from: Airport, val to: Airport, val doneKm: Double, val share: Double)

data class Photo(val url: String, val by: String?, val link: String?)

data class Flight(
    val hex: String,
    val callsign: String,
    val flightNumber: String?,
    val registration: String?,
    val typeCode: String?,
    val typeName: String?,
    val year: Int?,
    val category: String,
    val distanceKm: Double,
    val lat: Double,
    val lon: Double,
    val altitudeM: Int?,
    val speedKmh: Int?,
    val track: Float,
    val leg: Leg? = null,
    val departedAt: Long? = null, // schatting, in milliseconden sinds 1970
    val photo: Photo? = null,
) {
    val title get() = flightNumber
        ?: callsign.takeIf { it.isNotEmpty() && it != registration?.replace("-", "") }
        ?: registration ?: hex.uppercase()
    fun age(currentYear: Int) = year?.let { maxOf(0, currentYear - it) }
}

/**
 * Haalt het dichtstbijzijnde vliegtuig op, met dezelfde bronnen en controles als de
 * Claude-widget "Vliegtuig dichtbij": adsb.fi (reserve: adsb.lol), adsbdb.com en hexdb.io.
 */
object FlightApi {
    private var nextCall = 0L

    /** adsb.fi staat 1 verzoek per seconde toe, voor de tag en de widget samen. */
    @Synchronized
    private fun adsbFi(path: String): String {
        val wait = nextCall - System.currentTimeMillis()
        if (wait in 1..1200) Thread.sleep(wait)
        try {
            return required("https://opendata.adsb.fi/api/v3/$path")
        } finally {
            nextCall = System.currentTimeMillis() + 1200
        }
    }

    /** Zoekt alleen de foto erbij; de vlucht zelf wordt niet opnieuw opgehaald. */
    fun withPhoto(f: Flight): Flight = f.copy(photo = photoOf(aircraft(f, withPhoto = true)))

    fun nearest(lat: Double, lon: Double, withPhoto: Boolean): Flight? {
        val at = String.format(Locale.US, "lat/%.4f/lon/%.4f", lat, lon)
        val base = try {
            parseNearest(adsbFi("$at/dist/25"), lat, lon) ?: parseNearest(adsbFi("$at/dist/120"), lat, lon)
        } catch (e: IOException) {
            AppState.log("adsb.fi werkt niet (${e.message}), probeer adsb.lol")
            val point = String.format(Locale.US, "%.4f/%.4f", lat, lon)
            parseNearest(required("https://api.adsb.lol/v2/point/$point/100"), lat, lon)
        }
        return base?.let { enrich(it, withPhoto) }
    }

    fun parseNearest(json: String, lat: Double, lon: Double): Flight? {
        val root = JSONObject(json)
        val list = root.optJSONArray("ac") ?: root.optJSONArray("aircraft")
            ?: throw IOException("geen lijst met vliegtuigen in het antwoord")
        return objects(list)
            .filter { number(it, "lat") != null && number(it, "lon") != null }
            // Categorie C: grondvoertuigen en vaste bakens
            .filter { it.optString("alt_baro") != "ground" && !it.optString("category").startsWith("C") }
            .filter { it.optDouble("seen_pos", 0.0) < 90 }
            .map { it to distanceKm(lat, lon, it.getDouble("lat"), it.getDouble("lon")) }
            .minByOrNull { it.second }
            ?.let { (a, km) ->
                Flight(
                    hex = text(a, "hex").orEmpty(),
                    callsign = text(a, "flight").orEmpty().uppercase().filter { it in 'A'..'Z' || it in '0'..'9' },
                    flightNumber = null,
                    registration = text(a, "r")?.uppercase(),
                    typeCode = text(a, "t"),
                    typeName = text(a, "desc"),
                    year = a.optInt("year", 0).takeIf { it > 1900 },
                    category = text(a, "category").orEmpty(),
                    distanceKm = km,
                    lat = a.getDouble("lat"),
                    lon = a.getDouble("lon"),
                    altitudeM = (number(a, "alt_baro") ?: number(a, "alt_geom"))?.let { (it * 0.3048).roundToInt() },
                    speedKmh = number(a, "gs")?.let { (it * 1.852).roundToInt() },
                    track = (number(a, "track") ?: 0.0).toFloat(),
                )
            }
    }

    /** Toestel en route zijn extra. Lukt dit niet binnen 5 seconden, dan gaan we door zonder. */
    private fun enrich(f: Flight, withPhoto: Boolean): Flight {
        val pool = Executors.newFixedThreadPool(2)
        try {
            val craft = pool.submit(Callable { aircraft(f, withPhoto) })
            val way = pool.submit(Callable { route(f) })
            val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
            val a = runCatching { craft.get(deadline - System.nanoTime(), TimeUnit.NANOSECONDS) }.getOrNull()
            val r = runCatching { way.get(maxOf(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS) }.getOrNull()
            return merge(f, a, r?.first, r?.second, System.currentTimeMillis())
        } finally {
            pool.shutdownNow()
        }
    }

    private fun aircraft(f: Flight, withPhoto: Boolean): JSONObject? {
        if (!f.hex.matches(Regex("[0-9A-Fa-f]{6}"))) return null
        val hex = f.hex.uppercase()
        val byRegistration = f.registration?.takeIf { it.matches(Regex("[A-Z0-9-]{3,10}")) }
            ?.let { optional("https://hexdb.io/api/v2/aircraft?registration=$it") }
            ?.optJSONArray("results")?.let(::objects)
            ?.firstOrNull { it.optString("hex").equals(hex, ignoreCase = true) }
        if (byRegistration != null && (!withPhoto || byRegistration.optJSONObject("images") != null)) return byRegistration
        return optional("https://hexdb.io/api/v2/aircraft/$hex") ?: byRegistration
    }

    /** Geeft het routedeel en het vluchtnummer terug. */
    private fun route(f: Flight): Pair<Leg?, String?>? {
        if (!f.callsign.matches(Regex("[A-Z]{3}\\d.*"))) return null // alleen lijnvluchten
        val db = optional("https://api.adsbdb.com/v0/callsign/${f.callsign}")
            ?.optJSONObject("response")?.optJSONObject("flightroute")
        val number = db?.let { text(it, "callsign_iata") }
        val leg = db?.let { legOf(airports(it, "origin", "midpoint", "destination"), f.lat, f.lon) }
        if (leg != null) return leg to number
        val hexdb = optional("https://hexdb.io/api/v2/routes/${f.callsign}") ?: return null to number
        val stops = hexdb.optJSONArray("airports")?.let { objects(it).mapNotNull(::airport) }
            ?: airports(hexdb, "origin", "destination")
        return legOf(stops, f.lat, f.lon) to number
    }

    private fun airports(o: JSONObject, vararg keys: String) = keys.mapNotNull { k -> o.optJSONObject(k)?.let(::airport) }

    fun airport(o: JSONObject): Airport? {
        val lat = number(o, "latitude") ?: return null
        val lon = number(o, "longitude") ?: return null
        val code = text(o, "iata_code") ?: text(o, "iata") ?: text(o, "icao_code") ?: text(o, "icao") ?: return null
        val name = text(o, "name")?.replace(Regex(" (International )?Airport.*$", RegexOption.IGNORE_CASE), "")
        return Airport(lat, lon, code, text(o, "municipality") ?: name ?: code)
    }

    /** Past de positie niet bij de route, dan is de route in de database fout en tonen we niets. */
    fun legOf(stops: List<Airport>, lat: Double, lon: Double): Leg? = stops.zipWithNext().mapNotNull { (from, to) ->
        val whole = distanceKm(from.lat, from.lon, to.lat, to.lon)
        val done = distanceKm(from.lat, from.lon, lat, lon)
        val left = distanceKm(lat, lon, to.lat, to.lon)
        val detour = done + left - whole
        if (whole > 20 && detour < whole * 0.3 + 120) detour to Leg(from, to, done, done / (done + left)) else null
    }.minByOrNull { it.first }?.second

    fun merge(f: Flight, a: JSONObject?, leg: Leg?, number: String?, now: Long): Flight {
        val type = a?.let { text(it, "type") }
        val maker = a?.let { text(it, "manufacturer") }
        val name = when {
            type == null -> null
            maker == null || type.startsWith(maker, ignoreCase = true) -> type
            else -> "$maker $type"
        }
        // ADS-B zendt geen vertrektijd uit: schatting uit afstand en snelheid op kruishoogte
        val departed = leg?.let {
            val cruise = if (f.speedKmh != null && (f.altitudeM ?: 0) > 7620) (f.speedKmh * 0.92).coerceIn(400.0, 900.0) else 700.0
            now - ((it.doneKm / (if (it.doneKm < 300) 450.0 else cruise) + 0.1) * 3_600_000).toLong()
        }
        return f.copy(
            flightNumber = number,
            registration = f.registration ?: a?.let { text(it, "registration") },
            typeCode = f.typeCode ?: a?.let { text(it, "icao_type_code") },
            typeName = name ?: f.typeName,
            leg = leg,
            departedAt = departed,
            photo = photoOf(a),
        )
    }

    private fun photoOf(a: JSONObject?): Photo? {
        val image = a?.optJSONObject("images") ?: return null
        val url = text(image, "full")?.takeIf { it.matches(Regex("https://(hexdb\\.io|t\\.plnspttrs\\.net)/.*")) } ?: return null
        return Photo(url, text(image, "photographer"), text(image, "link")?.takeIf { it.startsWith("https://") })
    }

    private fun objects(a: JSONArray) = (0 until a.length()).mapNotNull { a.optJSONObject(it) }
    private fun text(o: JSONObject, key: String): String? = if (o.isNull(key)) null else o.optString(key).trim().ifEmpty { null }
    private fun number(o: JSONObject, key: String): Double? = (o.opt(key) as? Number)?.toDouble()?.takeIf { it.isFinite() }

    private fun required(url: String) = String(download(url), Charsets.UTF_8)
    private fun optional(url: String): JSONObject? = runCatching { JSONObject(required(url)) }.getOrNull()

    fun download(url: String): ByteArray {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 3000
        c.readTimeout = 4000
        c.setRequestProperty("User-Agent", "AeroNearby/1.3 (persoonlijk hobbyproject)")
        try {
            if (c.responseCode != 200) throw IOException("status ${c.responseCode}")
            return c.inputStream.use { it.readBytes() }
        } finally {
            c.disconnect()
        }
    }

    fun distanceKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val a = sin(Math.toRadians(lat2 - lat1) / 2).pow(2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) * sin(Math.toRadians(lon2 - lon1) / 2).pow(2)
        return 2 * 6371.0 * asin(min(1.0, sqrt(a)))
    }
}
