package nl.aeronearby

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Typeface
import java.time.LocalTime
import java.time.Year
import java.time.format.DateTimeFormatter

/** Tekent het plaatje van 200x200 in de vier kleuren van het display. */
object FlightImage {
    private val colors = intArrayOf(Color.BLACK, Color.WHITE, Color.YELLOW, Color.RED)
    private val bold = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

    fun draw(f: Flight, place: Place): Bitmap {
        val bitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        c.drawColor(Color.WHITE)

        // Kop: vluchtnummer en registratie
        c.drawRect(0f, 0f, 200f, 32f, fill(Color.BLACK))
        text(c, f.title, 6f, 24f, 22f, 112f, Color.WHITE, Paint.Align.LEFT)
        if (f.registration != null && f.registration != f.title) {
            text(c, f.registration, 194f, 23f, 15f, 72f, Color.YELLOW, Paint.Align.RIGHT)
        }

        // Type
        text(c, f.typeName ?: f.typeCode ?: "Type onbekend", 100f, 49f, 16f, 192f, Color.BLACK, Paint.Align.CENTER)

        // Silhouet, gedraaid in de vliegrichting (boven = noord)
        c.drawRect(0f, 56f, 200f, 112f, fill(Color.YELLOW))
        c.save()
        c.translate(100f, 84f)
        c.rotate(f.track)
        c.scale(0.55f, 0.55f)
        silhouette(c, f)
        c.restore()
        text(c, "N", 188f, 71f, 13f, 20f, Color.BLACK, Paint.Align.CENTER)
        c.drawRect(187f, 75f, 189f, 87f, fill(Color.BLACK))

        // Route met voortgang: rood is het afgelegde deel
        val now = System.currentTimeMillis()
        val leg = f.leg
        if (leg != null) {
            text(c, leg.from.code, 5f, 135f, 20f, 52f, Color.RED, Paint.Align.LEFT)
            text(c, leg.to.code, 195f, 135f, 20f, 52f, Color.RED, Paint.Align.RIGHT)
            val x = 64f + 72f * leg.share.toFloat()
            c.drawRect(64f, 127f, 136f, 129f, fill(Color.BLACK))
            c.drawRect(64f, 125f, x, 131f, fill(Color.RED))
            c.drawPath(polygon(x - 5f, 120f, x + 6f, 128f, x - 5f, 136f), fill(Color.BLACK))
        } else {
            text(c, "Route onbekend", 100f, 134f, 16f, 190f, Color.RED, Paint.Align.CENTER)
        }
        val extra = listOfNotNull(
            Words.since(f.departedAt, now)?.let { "$it onderweg" },
            f.age(Year.now().value)?.let { "$it jaar oud" },
        ).joinToString(", ")
        text(c, extra, 100f, 153f, 12f, 192f, Color.BLACK, Paint.Align.CENTER)

        // Afstand, hoogte, snelheid
        c.drawRect(8f, 160f, 192f, 161f, fill(Color.BLACK))
        val values = listOf(
            Words.km(f.distanceKm) to if (place.isUser) "km ver" else "km ${place.name}",
            (f.altitudeM?.toString() ?: "?") to "m hoog",
            (f.speedKmh?.toString() ?: "?") to "km/u",
        )
        values.forEachIndexed { i, (value, unit) ->
            val x = 34f + i * 66f
            text(c, value, x, 180f, 17f, 62f, Color.BLACK, Paint.Align.CENTER)
            text(c, unit, x, 195f, 12f, 64f, Color.BLACK, Paint.Align.CENTER)
        }
        return bitmap
    }

    fun message(line1: String, line2: String): Bitmap {
        val bitmap = Bitmap.createBitmap(200, 200, Bitmap.Config.ARGB_8888)
        val c = Canvas(bitmap)
        c.drawColor(Color.WHITE)
        c.drawRect(0f, 0f, 200f, 32f, fill(Color.BLACK))
        text(c, "AeroNearby", 100f, 23f, 18f, 190f, Color.WHITE, Paint.Align.CENTER)
        text(c, line1, 100f, 95f, 20f, 188f, Color.RED, Paint.Align.CENTER)
        text(c, line2, 100f, 122f, 15f, 188f, Color.BLACK, Paint.Align.CENTER)
        val time = LocalTime.now().format(DateTimeFormatter.ofPattern("HH:mm"))
        text(c, time, 100f, 188f, 14f, 188f, Color.BLACK, Paint.Align.CENTER)
        return bitmap
    }

    /** Zet elk beeldpunt om naar de dichtstbijzijnde displaykleur. */
    fun toCodes(bitmap: Bitmap): ByteArray {
        val pixels = IntArray(200 * 200)
        bitmap.getPixels(pixels, 0, 200, 0, 0, 200, 200)
        return ByteArray(pixels.size) { i ->
            val p = pixels[i]
            colors.indices.minByOrNull { k ->
                val dr = Color.red(p) - Color.red(colors[k])
                val dg = Color.green(p) - Color.green(colors[k])
                val db = Color.blue(p) - Color.blue(colors[k])
                dr * dr + dg * dg + db * db
            }!!.toByte()
        }
    }

    // Categorie A7 = helikopter, A1 = licht vliegtuig, B1 = zweefvliegtuig.
    private fun silhouette(c: Canvas, f: Flight) {
        val black = fill(Color.BLACK)
        val red = fill(Color.RED)
        when (f.category) {
            "A7" -> {
                c.drawOval(-11f, -26f, 11f, 16f, black)
                c.drawRect(-3f, 10f, 3f, 44f, black)
                c.drawRect(-11f, 38f, 11f, 43f, black)
                c.save()
                c.rotate(35f)
                c.drawRect(-44f, -7f, 44f, -3f, red)
                c.drawRect(-2f, -49f, 2f, 39f, red)
                c.restore()
            }
            "A1", "B1" -> {
                c.drawOval(-6f, -34f, 6f, 40f, black)
                c.drawRect(-46f, -16f, 46f, -5f, black)
                c.drawRect(-17f, 30f, 17f, 38f, black)
                if (f.category == "A1") c.drawRect(-14f, -38f, 14f, -34f, red)
            }
            else -> {
                c.drawPath(
                    polygon(
                        0f, -48f, 5f, -38f, 5f, -14f, 45f, 14f, 45f, 21f, 5f, 8f, 4f, 31f, 18f, 42f, 18f, 48f, 0f, 43f,
                        -18f, 48f, -18f, 42f, -4f, 31f, -5f, 8f, -45f, 21f, -45f, 14f, -5f, -14f, -5f, -38f,
                    ),
                    black,
                )
                c.drawRect(14f, -12f, 21f, 2f, red)
                c.drawRect(-21f, -12f, -14f, 2f, red)
            }
        }
    }

    private fun polygon(vararg p: Float) = Path().apply {
        moveTo(p[0], p[1])
        for (i in 2 until p.size step 2) lineTo(p[i], p[i + 1])
        close()
    }

    // Zonder anti-aliasing: grijze randjes bestaan niet op dit display.
    private fun fill(color: Int) = Paint().apply {
        isAntiAlias = false
        this.color = color
    }

    /** Tekst krimpt tot minimaal 11 beeldpunten en wordt daarna afgekapt. */
    private fun text(c: Canvas, s: String, x: Float, y: Float, size: Float, max: Float, color: Int, align: Paint.Align) {
        val paint = fill(color).apply {
            typeface = bold
            textSize = size
            textAlign = align
        }
        while (paint.measureText(s) > max && paint.textSize > 11f) paint.textSize -= 1f
        c.drawText(s, 0, paint.breakText(s, true, max, null), x, y, paint)
    }
}
