package com.example.inkflow.persistence

import android.content.ContentValues
import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.RectF
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * One-tap "Save Screenshot with Ink (PNG)" exporter using zero-permission MediaStore
 * (Pictures/InkFlow/) on Android 10+ and app-scoped Pictures fallback on older APIs.
 */
object InkScreenshotExporter {

    data class ExportResult(
        val success: Boolean,
        val uri: Uri? = null,
        val displayName: String? = null,
        val errorMessage: String? = null,
    )

    suspend fun saveCompositedPng(
        context: Context,
        inkBitmap: Bitmap,
        backgroundBitmap: Bitmap? = null,
    ): ExportResult = withContext(Dispatchers.IO) {
        runCatching {
            val width = maxOf(1, backgroundBitmap?.width ?: inkBitmap.width)
            val height = maxOf(1, backgroundBitmap?.height ?: inkBitmap.height)
            val composite = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(composite)
            if (backgroundBitmap != null) {
                canvas.drawBitmap(backgroundBitmap, 0f, 0f, null)
            }
            canvas.drawBitmap(inkBitmap, null, RectF(0f, 0f, width.toFloat(), height.toFloat()), null)

            val stamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val filename = "InkFlow_$stamp.png"

            val savedUri: Uri? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Images.Media.DISPLAY_NAME, filename)
                    put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                    put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/InkFlow")
                    put(MediaStore.Images.Media.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                    ?: error("Could not create MediaStore entry")
                resolver.openOutputStream(uri)?.use { out ->
                    composite.compress(Bitmap.CompressFormat.PNG, 100, out)
                } ?: error("Could not open MediaStore stream")
                values.clear()
                values.put(MediaStore.Images.Media.IS_PENDING, 0)
                resolver.update(uri, values, null, null)
                uri
            } else {
                val dir = File(context.getExternalFilesDir(Environment.DIRECTORY_PICTURES), "InkFlow").apply {
                    if (!exists()) mkdirs()
                }
                val outFile = File(dir, filename)
                outFile.outputStream().use { out ->
                    composite.compress(Bitmap.CompressFormat.PNG, 100, out)
                }
                Uri.fromFile(outFile)
            }

            composite.recycle()
            ExportResult(success = true, uri = savedUri, displayName = filename)
        }.getOrElse { ex ->
            ExportResult(success = false, errorMessage = ex.message ?: "Failed to export PNG")
        }
    }
}
