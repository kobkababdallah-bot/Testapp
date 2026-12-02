package com.example.inkflow.persistence

import android.content.Context
import com.example.inkflow.engine.StrokeBounds
import com.example.inkflow.model.ColorMath
import com.example.inkflow.model.InkStroke
import com.example.inkflow.model.PenStyle
import com.example.inkflow.model.StrokePoint
import com.example.inkflow.model.ToolType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.security.MessageDigest
import kotlin.math.roundToInt

/**
 * Compact Binary Stroke Store keyed per foreground app package / document context.
 *
 * Binary Format (INKF v1):
 * - Header: magic `0x494E4B46` ("INKF"), version `1`, strokeCount (Int)
 * - Per stroke:
 *   - flags byte: bit 0 = isHighlighter, bits 1..3 = PenStyle.code (0..5),
 *     bit 4 = hasNibAngle, bit 5 = hasGrain
 *   - rgb (Int, 24-bit), opacityByte (UByte 0..255)
 *   - sizeQuant (Int: 0.01 px), sizeScaleQuant (Short: 0.01)
 *   - optional nibAngleRad (Float), optional grain (UByte)
 *   - pointCount (Int), followed by flat quantized array:
 *     x (Int quantized to 0.05 dp/px), y (Int quantized to 0.05 dp/px), r (Short quantized to 0.01 dp/px)
 *
 * Guarantees zero disk writes on untouched screens and deletes the context file when cleared.
 */
class StrokeBinaryStore(context: Context) {

    private val storeDir: File = File(context.applicationContext.filesDir, "inkflow_bin_v1").apply {
        if (!exists()) mkdirs()
    }

    private fun fileForKey(contextKey: String): File {
        val digest = MessageDigest.getInstance("SHA-256").digest(contextKey.toByteArray(Charsets.UTF_8))
        val hash = digest.take(12).joinToString("") { "%02x".format(it) }
        return File(storeDir, "ctx_$hash.inkf")
    }

    suspend fun saveContextStrokes(contextKey: String, strokes: List<InkStroke>) = withContext(Dispatchers.IO) {
        val file = fileForKey(contextKey)
        if (strokes.isEmpty()) {
            // Zero-footprint cleanup when screen has no ink
            if (file.exists()) file.delete()
            return@withContext
        }
        val bytes = encodeToBytes(strokes)
        val tmp = File(storeDir, "${file.name}.tmp")
        BufferedOutputStream(tmp.outputStream()).use { it.write(bytes) }
        if (!tmp.renameTo(file)) {
            file.writeBytes(bytes)
            tmp.delete()
        }
    }

    suspend fun loadContextStrokes(contextKey: String): List<InkStroke> = withContext(Dispatchers.IO) {
        val file = fileForKey(contextKey)
        if (!file.exists() || file.length() <= 0L) return@withContext emptyList()
        runCatching {
            BufferedInputStream(file.inputStream()).use { decodeFromBytes(it.readBytes()) }
        }.getOrElse { emptyList() }
    }

    suspend fun deleteContext(contextKey: String) = withContext(Dispatchers.IO) {
        val file = fileForKey(contextKey)
        if (file.exists()) file.delete()
    }

    companion object {
        private const val MAGIC = 0x494E4B46 // "INKF"
        private const val VERSION = 1
        private const val XY_QUANT = 20f    // 0.05 precision
        private const val R_QUANT = 100f    // 0.01 precision

        fun encodeToBytes(strokes: List<InkStroke>): ByteArray {
            val baos = ByteArrayOutputStream(maxOf(256, strokes.size * 128))
            DataOutputStream(baos).use { out ->
                out.writeInt(MAGIC)
                out.writeByte(VERSION)
                out.writeInt(strokes.size)
                for (st in strokes) {
                    val isHl = if (st.tool == ToolType.HIGHLIGHTER) 1 else 0
                    val styleBits = (st.style.code and 0x7) shl 1
                    val hasNib = if (st.nibAngleRad != null) (1 shl 4) else 0
                    val hasGrain = if (st.grain != null) (1 shl 5) else 0
                    out.writeByte(isHl or styleBits or hasNib or hasGrain)

                    val (r, g, b) = ColorMath.hexToRgb(st.colorHex)
                    out.writeByte(r)
                    out.writeByte(g)
                    out.writeByte(b)
                    out.writeByte((st.opacity.coerceIn(0f, 1f) * 255f).roundToInt().coerceIn(0, 255))

                    out.writeInt((st.size * R_QUANT).roundToInt())
                    out.writeShort((st.sizeScale * R_QUANT).roundToInt().coerceIn(1, 32000))
                    if (st.nibAngleRad != null) out.writeFloat(st.nibAngleRad)
                    if (st.grain != null) out.writeByte(st.grain.coerceIn(0, 255))

                    val pts = st.pts
                    out.writeInt(pts.size)
                    for (i in pts.indices) {
                        val p = pts[i]
                        out.writeInt((p.x * XY_QUANT).roundToInt())
                        out.writeInt((p.y * XY_QUANT).roundToInt())
                        out.writeShort((p.r * R_QUANT).roundToInt().coerceIn(1, 32767))
                    }
                }
            }
            return baos.toByteArray()
        }

        fun decodeFromBytes(bytes: ByteArray): List<InkStroke> {
            if (bytes.size < 9) return emptyList()
            val result = ArrayList<InkStroke>()
            DataInputStream(ByteArrayInputStream(bytes)).use { inp ->
                val magic = inp.readInt()
                if (magic != MAGIC) return emptyList()
                val version = inp.readUnsignedByte()
                if (version != VERSION) return emptyList()
                val count = inp.readInt().coerceIn(0, 100_000)
                for (s in 0 until count) {
                    val flags = inp.readUnsignedByte()
                    val tool = if ((flags and 1) != 0) ToolType.HIGHLIGHTER else ToolType.PEN
                    val style = PenStyle.fromCode((flags shr 1) and 0x7)
                    val hasNib = (flags and (1 shl 4)) != 0
                    val hasGrain = (flags and (1 shl 5)) != 0

                    val r = inp.readUnsignedByte()
                    val g = inp.readUnsignedByte()
                    val b = inp.readUnsignedByte()
                    val hex = ColorMath.rgbToHex(r, g, b)
                    val opacity = inp.readUnsignedByte() / 255f

                    val size = inp.readInt() / R_QUANT
                    val sizeScale = inp.readShort().toInt() / R_QUANT
                    val nibAngle = if (hasNib) inp.readFloat() else null
                    val grain = if (hasGrain) inp.readUnsignedByte() else null

                    val ptCount = inp.readInt().coerceIn(0, 500_000)
                    val pts = ArrayList<StrokePoint>(ptCount)
                    for (i in 0 until ptCount) {
                        val px = inp.readInt() / XY_QUANT
                        val py = inp.readInt() / XY_QUANT
                        val pr = inp.readShort().toInt() / R_QUANT
                        pts.add(StrokePoint(px, py, pr))
                    }
                    if (pts.isNotEmpty()) {
                        result.add(
                            StrokeBounds.computeStrokeBounds(
                                InkStroke(
                                    tool = tool,
                                    style = style,
                                    size = size,
                                    sizeScale = sizeScale,
                                    colorHex = hex,
                                    opacity = opacity,
                                    nibAngleRad = nibAngle,
                                    grain = grain,
                                    pts = pts,
                                )
                            )
                        )
                    }
                }
            }
            return result
        }
    }
}
