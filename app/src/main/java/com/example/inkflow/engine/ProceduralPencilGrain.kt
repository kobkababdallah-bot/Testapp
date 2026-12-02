package com.example.inkflow.engine

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Color as AndroidColor
import android.graphics.Matrix
import android.graphics.Shader
import com.example.inkflow.model.ColorMath
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Procedural seamless 128x128 tileable graphite grain generator & LRU shader cache.
 * Produces authentic paper-tooth pencil shading without bundling bitmap assets.
 */
object ProceduralPencilGrain {
    private const val TILE_SIZE = 128
    private const val MAX_CACHED_SHADERS = 14

    @Volatile
    private var grainField: FloatArray? = null

    private val shaderCache = object : LinkedHashMap<String, BitmapShader>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, BitmapShader>?): Boolean {
            return size > MAX_CACHED_SHADERS
        }
    }

    fun getGrainField(): FloatArray {
        grainField?.let { return it }
        synchronized(this) {
            grainField?.let { return it }
            val size = TILE_SIZE
            val raw = FloatArray(size * size)
            var seed = 0x5f3759df
            for (i in raw.indices) {
                seed = seed xor (seed shl 13)
                seed = seed xor (seed ushr 17)
                seed = seed xor (seed shl 5)
                raw[i] = ((seed.toLong() and 0xFFFFFFFFL) % 10000L) / 10000f
            }
            val field = FloatArray(size * size)
            for (y in 0 until size) {
                val ym = ((y - 1 + size) % size) * size
                val y0 = y * size
                val yp = ((y + 1) % size) * size
                for (x in 0 until size) {
                    val xm = (x - 1 + size) % size
                    val xp = (x + 1) % size
                    val fine = raw[y0 + x]
                    val coarse = (raw[ym + x] + raw[yp + x] + raw[y0 + xm] + raw[y0 + xp]) * 0.25f
                    val ridge = 0.5f + 0.5f * sin((y * 0.49f) + (raw[y0 + x] * 1.4f))
                    field[y0 + x] = fine * 0.62f + coarse * 0.26f + ridge * 0.12f
                }
            }
            grainField = field
            return field
        }
    }

    fun getShader(
        hex: String,
        grainPct: Int,
        worldOffsetX: Float,
        worldOffsetY: Float,
        matrixOut: Matrix,
    ): BitmapShader {
        val gBucket = ((grainPct / 5.0).roundToInt() * 5).coerceIn(20, 100)
        val key = "${hex.uppercase()}_$gBucket"
        val shader = synchronized(shaderCache) {
            shaderCache.getOrPut(key) {
                val size = TILE_SIZE
                val pixels = IntArray(size * size)
                val (r, g, b) = ColorMath.hexToRgb(hex)
                val field = getGrainField()
                val contrast = (gBucket / 100f).coerceIn(0.2f, 1.0f)
                val threshold = 0.16f + contrast * 0.30f
                val softness = 0.34f - contrast * 0.10f
                for (i in field.indices) {
                    val v = field[i]
                    var a = ((v - threshold) / softness).coerceIn(0f, 1f)
                    a = a * a * (3f - 2f * a)
                    val alphaByte = (a * (0.94f - contrast * 0.08f)).coerceIn(0f, 1f)
                    pixels[i] = AndroidColor.argb((alphaByte * 255f).roundToInt(), r, g, b)
                }
                val bmp = Bitmap.createBitmap(pixels, size, size, Bitmap.Config.ARGB_8888)
                BitmapShader(bmp, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT)
            }
        }
        matrixOut.setTranslate(-worldOffsetX, -worldOffsetY)
        shader.setLocalMatrix(matrixOut)
        return shader
    }

    fun clearCache() {
        synchronized(shaderCache) {
            shaderCache.clear()
        }
    }
}
