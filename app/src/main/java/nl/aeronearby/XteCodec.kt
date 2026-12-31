package nl.aeronearby

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

/**
 * Vertaalt een plaatje van 200x200 naar de berichten die de StarTag MS01 begrijpt.
 * Protocol: zie THIRD_PARTY_NOTICES.txt (eigger/hass-ble-esl, MIT-licentie).
 * Dit bestand gebruikt geen Android-onderdelen en is dus los te testen.
 */
object XteCodec {
    const val SIZE = 200
    const val BLACK = 0
    const val WHITE = 1
    const val YELLOW = 2
    const val RED = 3

    private const val BLOCK_DATA = 1211

    // De MS01 struikelt over datablokken met precies deze controlegetallen.
    private val UNSAFE_CHECKSUMS = setOf(0x01, 0x1a)

    class Run(val count: Int, val value: Byte)

    /** Een kleurcode (0 t/m 3) per beeldpunt wordt een compleet, verzendbaar beeldobject. */
    fun encode(codes: ByteArray): ByteArray {
        require(codes.size == SIZE * SIZE) { "Verwacht 200x200 beeldpunten" }
        val packed = ByteArray(codes.size / 4) { i ->
            var b = 0
            for (j in 0..3) {
                val code = codes[i * 4 + j].toInt()
                require(code in 0..3) { "Ongeldige kleurcode $code" }
                b = (b shl 2) or code
            }
            b.toByte()
        }
        val half = packed.size / 2
        val runs = runLength(packed, 0, half) + runLength(packed, half, packed.size)

        val plain = buildObject(runs)
        if (isSafe(plain)) return plain
        // Reeksen opsplitsen verandert de controlegetallen, maar niet het beeld.
        val splittable = runs.indices.filter { runs[it].count > 1 }
        for (start in listOf(0, splittable.size / 4, splittable.size / 2, splittable.size * 3 / 4)) {
            for (amount in 1..200) {
                val chosen = splittable.drop(start).take(amount).toSet()
                if (chosen.size < amount) break
                val candidate = buildObject(runs.flatMapIndexed { i, r ->
                    if (i in chosen) listOf(Run(1, r.value), Run(r.count - 1, r.value)) else listOf(r)
                })
                if (isSafe(candidate)) return candidate
            }
        }
        error("Geen veilige codering gevonden voor dit plaatje")
    }

    private fun isSafe(obj: ByteArray) =
        blocks(obj).none { (it[6].toInt() and 255) in UNSAFE_CHECKSUMS }

    private fun runLength(data: ByteArray, from: Int, to: Int): List<Run> {
        val out = ArrayList<Run>()
        var i = from
        while (i < to) {
            var end = i + 1
            while (end < to && end - i < 255 && data[end] == data[i]) end++
            out.add(Run(end - i, data[i]))
            i = end
        }
        return out
    }

    private fun buildObject(runs: List<Run>): ByteArray {
        val rle = ByteArray(runs.size * 2)
        runs.forEachIndexed { i, r ->
            rle[i * 2] = r.count.toByte()
            rle[i * 2 + 1] = r.value
        }
        val body = ByteArrayOutputStream()
        body.write(byteArrayOf(1, 0, 0, 0, 17, 0, 0, 0, 0, 0, 0, 0, 0))
        body.write(u32(SIZE))
        body.write(u32(SIZE))
        body.write(1)
        body.write(u32(rle.size))
        body.write(rle)
        val b = body.toByteArray()
        return "XTEK".toByteArray(Charsets.US_ASCII) + u32(sum(b)) + u32(12 + b.size) + b
    }

    fun prepareCommand(objectSize: Int) = command(byteArrayOf(1) + u32(objectSize))
    fun finishCommand() = command(byteArrayOf(4, 0))

    private fun command(payload: ByteArray): ByteArray =
        "XTE".toByteArray(Charsets.US_ASCII) +
            byteArrayOf(1, (6 + payload.size).toByte(), sum(payload).toByte()) + payload

    fun blocks(obj: ByteArray): List<ByteArray> {
        val count = (obj.size + BLOCK_DATA - 1) / BLOCK_DATA
        require(count in 1..255) { "Plaatje te groot" }
        return List(count) { i ->
            val payload = byteArrayOf(count.toByte(), i.toByte()) +
                obj.copyOfRange(i * BLOCK_DATA, minOf((i + 1) * BLOCK_DATA, obj.size))
            val length = 7 + payload.size
            "XTE".toByteArray(Charsets.US_ASCII) +
                byteArrayOf(2, (length shr 8).toByte(), length.toByte(), sum(payload).toByte()) + payload
        }
    }

    /** Geeft de inhoud van een antwoord terug, of null als het bericht geen antwoord is. */
    fun replyBody(msg: ByteArray): ByteArray? {
        if (msg.size < 4 || String(msg, 0, 3, Charsets.US_ASCII) != "XTE" || msg[3].toInt() != 4) return null
        if (msg.size < 7) error("Antwoord van display is te kort: ${hex(msg)}")
        val length = msg[4].toInt() and 255
        if (length < 7 || length > msg.size) error("Antwoord van display is te kort: ${hex(msg)}")
        val body = msg.copyOfRange(6, length)
        if (sum(body).toByte() != msg[5]) error("Antwoord met ongeldig controlegetal: ${hex(msg)}")
        return body
    }

    fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it.toInt() and 255) }
    private fun sum(b: ByteArray): Int = b.sumOf { it.toInt() and 255 }
    private fun u32(v: Int): ByteArray = ByteBuffer.allocate(4).putInt(v).array()
}
