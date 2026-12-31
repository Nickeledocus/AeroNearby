package nl.aeronearby

import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import android.util.SizeF
import android.view.View
import android.widget.RemoteViews
import java.time.LocalTime
import java.time.Year
import java.time.format.DateTimeFormatter
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** De widget "Vliegtuig dichtbij" op het startscherm. */
class FlightWidget : AppWidgetProvider() {
    override fun onUpdate(context: Context, manager: AppWidgetManager, ids: IntArray) {
        show(context) { it.message("Even zoeken") }
        val scheduler = context.getSystemService(JobScheduler::class.java)
        scheduler.schedule(job(context, JOB_PERIODIC).setPeriodic(15 * 60_000L).build())
        refresh(context)
    }

    override fun onDisabled(context: Context) {
        val scheduler = context.getSystemService(JobScheduler::class.java)
        scheduler.cancel(JOB_PERIODIC)
        scheduler.cancel(JOB_NOW)
    }

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == ACTION_REFRESH) refresh(context) else super.onReceive(context, intent)
    }

    companion object {
        private val FACTS = listOf(
            R.id.fact_registration, R.id.fact_hex, R.id.fact_age, R.id.fact_altitude, R.id.fact_speed, R.id.fact_year,
        )
        private const val ACTION_REFRESH = "nl.aeronearby.VERNIEUW"
        private const val JOB_PERIODIC = 1
        private const val JOB_NOW = 2

        private fun job(context: Context, id: Int) = JobInfo.Builder(id, ComponentName(context, WidgetJob::class.java))
            .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)

        private fun widgetIds(context: Context): IntArray =
            AppWidgetManager.getInstance(context).getAppWidgetIds(ComponentName(context, FlightWidget::class.java))

        /** Vernieuwt de widget zo snel mogelijk, als er een op het startscherm staat. */
        fun refresh(context: Context) {
            if (widgetIds(context).isEmpty()) return
            val scheduler = context.getSystemService(JobScheduler::class.java)
            // Is het quotum voor voorrang op, dan start Android de taak gewoon.
            if (scheduler.schedule(job(context, JOB_NOW).setExpedited(true).build()) != JobScheduler.RESULT_SUCCESS) {
                scheduler.schedule(job(context, JOB_NOW).build())
            }
        }

        /** Android kiest zelf de opmaak die het best bij het formaat past. */
        private fun show(context: Context, fill: (Painter) -> Unit) {
            val ids = widgetIds(context)
            if (ids.isEmpty()) return
            fun build(layout: Int, roomy: Boolean = false) =
                RemoteViews(context.packageName, layout).also { fill(Painter(context, it, roomy)) }
            val views = RemoteViews(mapOf(
                SizeF(110f, 110f) to build(R.layout.widget_small),
                SizeF(250f, 185f) to build(R.layout.widget_large),
                SizeF(110f, 300f) to build(R.layout.widget_tall, roomy = true),
                SizeF(250f, 340f) to build(R.layout.widget_full, roomy = true),
            ))
            AppWidgetManager.getInstance(context).updateAppWidget(ids, views)
        }

        /** Haalt gegevens op en tekent de widget. Niet aanroepen op de hoofdthread. */
        fun load(context: Context) {
            if (widgetIds(context).isEmpty()) return
            val recent = FlightSource.recent?.takeIf { SystemClock.elapsedRealtime() - it.at < 10_000 }
            val place = recent?.place ?: FlightSource.place(context, waitForFresh = false)
            val flight = recent?.let { FlightApi.withPhoto(it.flight) } ?: FlightApi.nearest(place.lat, place.lon, withPhoto = true)
            if (flight == null) {
                show(context) { it.message("Niets in de lucht") }
                return
            }
            val photo = flight.photo?.let { runCatching { decode(FlightApi.download(it.url)) }.getOrNull() }
            show(context) { it.flight(flight, place, photo) }
        }

        /** Verkleint alleen; de foto zelf blijft onbewerkt en wordt niet opgeslagen. */
        private fun decode(bytes: ByteArray): Bitmap? {
            val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, size)
            var sample = 1
            while (size.outWidth / sample > 700) sample *= 2
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
        }

        private fun refreshIntent(context: Context) = PendingIntent.getBroadcast(
            context, 1, Intent(context, FlightWidget::class.java).setAction(ACTION_REFRESH), PendingIntent.FLAG_IMMUTABLE,
        )
    }

    /**
     * Vult elke opmaak; ze gebruiken dezelfde namen voor hun onderdelen. Een onderdeel dat een
     * opmaak niet heeft, slaat Android over. [roomy]: er is altijd plaats voor hoogte en snelheid.
     */
    private class Painter(val context: Context, val v: RemoteViews, val roomy: Boolean) {
        private fun open(id: Int, url: String?) {
            val intent = if (url == null) Intent(context, MainActivity::class.java) else Intent(Intent.ACTION_VIEW, Uri.parse(url))
            val flags = PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            v.setOnClickPendingIntent(id, PendingIntent.getActivity(context, 0, intent, flags))
        }

        private fun text(id: Int, value: String?) {
            v.setTextViewText(id, value.orEmpty())
            v.setViewVisibility(id, if (value.isNullOrEmpty()) View.GONE else View.VISIBLE)
        }

        private fun base() {
            v.setOnClickPendingIntent(R.id.refresh, refreshIntent(context))
            open(R.id.root, null)
        }

        fun message(words: String) {
            base()
            text(R.id.near, "Vliegtuig dichtbij")
            text(R.id.title, words)
            for (id in listOf(R.id.type, R.id.ids, R.id.from, R.id.to, R.id.since, R.id.sky, R.id.credit)) text(id, null)
            for (id in FACTS) v.setTextViewText(id, "-")
            v.setViewVisibility(R.id.lane, View.GONE)
            v.setImageViewResource(R.id.photo, R.drawable.ic_vliegtuig)
        }

        fun flight(f: Flight, place: Place, photo: Bitmap?) {
            base()
            val time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
            text(R.id.near, "${Words.km(f.distanceKm)} km van ${place.name}, $time")
            text(R.id.title, f.title)
            text(R.id.type, f.typeName ?: f.typeCode ?: "Type onbekend")
            val age = f.age(Year.now().value)?.let { "$it jaar" }
            text(R.id.ids, listOfNotNull(f.registration, f.hex.uppercase().ifEmpty { null }, age).joinToString(" · "))
            if (f.hex.matches(Regex("[0-9A-Fa-f]{6}"))) open(R.id.title, "https://globe.adsb.fi/?icao=${f.hex.lowercase()}")

            val leg = f.leg
            text(R.id.from, leg?.from?.city ?: "Route onbekend")
            text(R.id.to, leg?.to?.city)
            v.setViewVisibility(R.id.lane, if (leg == null) View.GONE else View.VISIBLE)
            v.setProgressBar(R.id.lane, 100, ((leg?.share ?: 0.0) * 100).roundToInt(), false)
            val since = Words.since(f.departedAt, System.currentTimeMillis())
            text(R.id.since, if (since != null) "Vertrok $since geleden" else if (roomy) "Vertrek onbekend" else null)
            val altitude = f.altitudeM?.let { "$it m" }
            val speed = f.speedKmh?.let { "$it km/u" }
            val sky = listOfNotNull(altitude, speed).joinToString(" · ").ifEmpty { "Hoogte onbekend" }
            text(R.id.sky, if (roomy || leg == null) sky else null)
            val facts = listOf(f.registration, f.hex.uppercase().ifEmpty { null }, age, altitude, speed, f.year?.toString())
            FACTS.zip(facts).forEach { (id, value) -> v.setTextViewText(id, value ?: "Onbekend") }

            if (photo != null) v.setImageViewBitmap(R.id.photo, photo) else v.setImageViewResource(R.id.photo, R.drawable.ic_vliegtuig)
            text(R.id.credit, if (photo != null) f.photo?.by?.let { "© $it" } else "Geen foto")
            if (photo != null && f.photo?.link != null) open(R.id.photo, f.photo.link)
        }
    }
}

/** Android start deze taak elke 15 minuten en na een tik op de vernieuwknop. */
class WidgetJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        thread {
            try {
                FlightWidget.load(applicationContext)
            } catch (e: Exception) {
                // De vorige vlucht blijft staan; het tijdstip laat zien hoe oud die is.
                AppState.log("Widget niet vernieuwd: ${e.message}")
            }
            jobFinished(params, false)
        }
        return true
    }

    override fun onStopJob(params: JobParameters) = false
}
