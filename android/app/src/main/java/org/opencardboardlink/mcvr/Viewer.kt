package org.opencardboardlink.mcvr

import kotlin.math.*

/**
 * The measurements of a phone viewer, without Android dependencies, so they are unit tested. Lengths are in meters.
 *
 * From OpenCardboardLink's Android client. The fields and the formats read here follow Google's open source Cardboard SDK,
 * https://github.com/googlevr/cardboard (proto/cardboard_device.proto, CardboardParamsUtils.java).
 */
data class Viewer(
    val name: String,
    val screenToLens: Float,
    /** Between the centers of the two lenses. */
    val betweenLenses: Float,
    val alignment: Alignment,
    /** From the tray the phone rests on to the lens centers. Unused with [Alignment.CENTER]. */
    val trayToLens: Float,
    /** What the left eye can see to its left, right, bottom and top, in degrees. Mirrored for the right eye. */
    val fov: List<Float>,
    /** K1, K2, ... in r' = r (1 + K1 r^2 + K2 r^4 + ...), where r is the tangent of the angle from the lens center. */
    val distortion: List<Float>,
) {
    /** Which part of the phone is at a known place in the viewer. The order is that of Google's format. */
    enum class Alignment { BOTTOM, CENTER, TOP }

    /**
     * False for measurements no phone viewer has. Web pages can offer viewers, and one that hides the picture or keeps the
     * eyes from joining it could not be undone from inside the headset. NaN is in no range.
     */
    val valid get() = screenToLens in 0.025f..0.15f && betweenLenses in 0.05f..0.08f && trayToLens in 0.005f..0.1f &&
        fov.size == 4 && fov.all { it in 20f..90f } &&
        distortion.size <= MAX_COEFFICIENTS && distortion.all { it in -10f..10f }

    /** For the preferences; [load] reads it. */
    fun save() = listOf(FORMAT, alignment.name, screenToLens, betweenLenses, trayToLens, fov.joinToString(","),
        distortion.joinToString(","), name).joinToString(";")

    companion object {
        private const val FORMAT = "1"
        private const val MAX_COEFFICIENTS = 8
        private const val MAX_NAME = 40
        private const val MAX_LINK = 4096
        private const val MAX_PARAMS = 2048 // bytes
        private const val SENTINEL = 0x35587a2b
        /** Where Cardboard apps keep the viewer in use, on shared storage. Since Android 10 they keep it private. */
        const val FILE = "Cardboard/current_device_params"
        /** Nothing longer is a viewer file, so there is no need to read more than one byte beyond this. */
        const val MAX_FILE = MAX_PARAMS + 8

        /** The original viewer, from sdk/qrcode/cardboard_v1/cardboard_v1.h. */
        val CARDBOARD_V1 = Viewer("Cardboard v1", 0.042f, 0.06f, Alignment.BOTTOM, 0.035f,
            listOf(40f, 40f, 40f, 40f), listOf(0.441f, 0.156f))
        /** The 2015 viewer, decoded from the link in sdk/include/cardboard.h and rounded. */
        val CARDBOARD_V2 = Viewer("Cardboard v2", 0.0364f, 0.0639f, Alignment.BOTTOM, 0.035f,
            listOf(50f, 50f, 50f, 50f), listOf(0.2416f, 0.30125f))
        val PRESETS = listOf(CARDBOARD_V1, CARDBOARD_V2)

        fun load(saved: String?): Viewer? {
            val parts = saved?.split(";", limit = 8) ?: return null
            if (parts.size != 8 || parts[0] != FORMAT) return null
            fun numbers(text: String) = if (text.isEmpty()) listOf() else text.split(",").map { it.toFloatOrNull() ?: Float.NaN }
            val alignment = Alignment.values().firstOrNull { it.name == parts[1] } ?: return null
            val (screen, between, tray) = parts.subList(2, 5).map { it.toFloatOrNull() ?: return null }
            return Viewer(cleanName(parts[7]), screen, between, alignment, tray, numbers(parts[5]), numbers(parts[6]))
                .takeIf { it.valid }
        }

        /** Reads the content of [FILE]: a marker and a length, 4 bytes each with the highest first, then the viewer. */
        fun fromFile(data: ByteArray): Viewer? {
            if (data.size !in 8..MAX_FILE) return null
            fun int(at: Int) = (0..3).fold(0) { value, i -> value shl 8 or (data[at + i].toInt() and 0xff) }
            val length = int(4)
            if (int(0) != SENTINEL || length !in 1..data.size - 8) return null
            return fromParams(data.copyOfRange(8, 8 + length))
        }

        /**
         * Reads a link from a viewer's QR code. The viewer is in the link itself, so nothing is loaded.
         * Other short links than g.co/cardboard, the original viewer, would need the network and give null.
         */
        fun fromLink(link: String): Viewer? {
            if (link.length > MAX_LINK) return null
            val address = link.trim().replaceFirst(Regex("^https?://", RegexOption.IGNORE_CASE), "").substringBefore('#')
            val host = address.substringBefore('/').lowercase(java.util.Locale.ROOT)
            val path = address.substringAfter('/', "").substringBefore('?')
            if (host == "g.co" && path == "cardboard") return CARDBOARD_V1
            if (host != "google.com" || path != "cardboard/cfg") return null
            val code = address.substringAfter('?', "").split('&').firstOrNull { it.startsWith("p=") } ?: return null
            return base64(code.drop(2).replace("%3D", "=", ignoreCase = true))?.let { fromParams(it) }
        }

        /** Reads a CardboardDevice.DeviceParams message. Null unless it is complete and believable. */
        fun fromParams(data: ByteArray): Viewer? {
            if (data.size > MAX_PARAMS) return null
            return try { ParamsReader(data).read() } catch (_: BadParams) { null }?.takeIf { it.valid }
        }

        /** Without line breaks and invisible characters, and short enough to show. */
        private fun cleanName(text: String) = text
            .filter { !it.isISOControl() && !it.isSurrogate() && it.category != CharCategory.FORMAT && it != '\uFFFD' }
            .trim().take(MAX_NAME).trim().ifEmpty { "Unnamed viewer" }

        /** Both alphabets, padded or not. android.util.Base64 is not there in unit tests, java.util's not before Android 8. */
        private fun base64(text: String): ByteArray? {
            val digits = text.trimEnd('=')
            if (digits.isEmpty() || digits.length % 4 == 1 || text.length - digits.length > 2) return null
            val out = ByteArray(digits.length * 3 / 4)
            var bits = 0
            var count = 0
            var n = 0
            for (c in digits) {
                val value = when (c) {
                    in 'A'..'Z' -> c - 'A'
                    in 'a'..'z' -> c - 'a' + 26
                    in '0'..'9' -> c - '0' + 52
                    '-', '+' -> 62
                    '_', '/' -> 63
                    else -> return null
                }
                bits = bits and 0xff shl 6 or value
                count += 6
                if (count >= 8) { count -= 8; out[n++] = (bits shr count).toByte() }
            }
            return out
        }

        private class BadParams : Exception()

        /** Just enough of the protobuf format. Unknown fields are skipped, as the format demands. */
        private class ParamsReader(private val data: ByteArray) {
            private var at = 0

            fun read(): Viewer {
                var vendor = ""
                var model = ""
                var screen = Float.NaN
                var between = Float.NaN
                var tray = Float.NaN
                var alignment = 0L
                val fov = ArrayList<Float>()
                val distortion = ArrayList<Float>()
                while (at < data.size) {
                    val tag = varint()
                    if (tag !in 8L..0xffffffffL) throw BadParams()
                    val wire = (tag and 7).toInt()
                    when ((tag shr 3).toInt() to wire) {
                        1 to BYTES -> vendor = text()
                        2 to BYTES -> model = text()
                        3 to FIXED32 -> screen = float()
                        4 to FIXED32 -> between = float()
                        5 to BYTES -> floats(fov, 4)
                        5 to FIXED32 -> add(fov, 4)
                        6 to FIXED32 -> tray = float()
                        7 to BYTES -> floats(distortion, MAX_COEFFICIENTS)
                        7 to FIXED32 -> add(distortion, MAX_COEFFICIENTS)
                        11 to VARINT -> alignment = varint()
                        else -> when (wire) {
                            VARINT -> varint()
                            FIXED64 -> take(8)
                            BYTES -> take(length())
                            FIXED32 -> take(4)
                            else -> throw BadParams()
                        }
                    }
                }
                if (alignment !in 0..2) throw BadParams()
                val kind = Alignment.values()[alignment.toInt()]
                // Nothing depends on the tray of a centered phone, so a missing one is replaced by Google's usual value.
                if (kind == Alignment.CENTER && tray !in 0.005f..0.1f) tray = 0.035f
                return Viewer(cleanName(if (model.startsWith(vendor)) model else "$vendor $model"),
                    screen, between, kind, tray, fov, distortion)
            }

            /** Moves past [count] bytes and returns where they start. */
            private fun take(count: Int): Int {
                if (count < 0 || count > data.size - at) throw BadParams()
                return at.also { at += count }
            }

            private fun varint(): Long {
                var value = 0L
                for (shift in 0..63 step 7) {
                    val byte = data[take(1)].toLong()
                    value = value or (byte and 0x7f shl shift)
                    if (byte >= 0) return value
                }
                throw BadParams()
            }

            private fun length(): Int = varint().let { if (it in 0..MAX_PARAMS) it.toInt() else throw BadParams() }

            private fun text(): String {
                val length = length()
                return String(data, take(length), length, Charsets.UTF_8)
            }

            private fun float(): Float { // lowest byte first
                val start = take(4)
                return Float.fromBits((3 downTo 0).fold(0) { value, i -> value shl 8 or (data[start + i].toInt() and 0xff) })
            }

            private fun add(list: MutableList<Float>, limit: Int) {
                if (list.size == limit) throw BadParams()
                list += float()
            }

            private fun floats(list: MutableList<Float>, limit: Int) {
                val length = length()
                if (length % 4 != 0) throw BadParams()
                repeat(length / 4) { add(list, limit) }
            }

            private companion object {
                const val VARINT = 0
                const val FIXED64 = 1
                const val BYTES = 2
                const val FIXED32 = 5
            }
        }
    }
}

/** The size of the lit screen in meters, held sideways. */
data class ScreenSize(val width: Float, val height: Float) {
    companion object {
        private const val INCH = 0.0254f

        /**
         * From the size in pixels and DisplayMetrics' xdpi and ydpi. Some phones report nonsense there; then the
         * rougher [densityDpi] is used. Null if the result is no phone held sideways.
         */
        fun of(width: Int, height: Int, xdpi: Float, ydpi: Float, densityDpi: Int): ScreenSize? {
            fun size(x: Float, y: Float) = ScreenSize(width / x * INCH, height / y * INCH).takeIf {
                x in 80f..1200f && y in 80f..1200f && x / y in 0.8f..1.25f &&
                    it.width in 0.07f..0.22f && it.height in 0.04f..0.14f && it.width > it.height
            }
            return size(xdpi, ydpi) ?: size(densityDpi.toFloat(), densityDpi.toFloat())
        }
    }
}
