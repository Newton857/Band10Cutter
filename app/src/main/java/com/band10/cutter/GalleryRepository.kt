package com.band10.cutter

import android.content.ContentValues
import android.content.Context
import android.os.Environment
import android.provider.MediaStore
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object GalleryRepository {
    private val ALBUM_RELATIVE_PATH = Environment.DIRECTORY_PICTURES + "/手环切图"
    private const val FILE_PREFIX = "B10_"

    fun saveSlices(context: Context, slices: List<ProcessedSlice>): Int {
        if (slices.isEmpty()) return 0
        val resolver = context.contentResolver
        val batchTs = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val baseTimeMs = System.currentTimeMillis()
        var saved = 0

        slices.forEachIndexed { idx, slice ->
            val fileName = String.format(Locale.US, "%s%s_%02d.jpg", FILE_PREFIX, batchTs, idx + 1)
            val takenMs = baseTimeMs + idx * 1000L
            val values = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, fileName)
                put(MediaStore.Images.Media.MIME_TYPE, "image/jpeg")
                put(MediaStore.Images.Media.RELATIVE_PATH, ALBUM_RELATIVE_PATH)
                put(MediaStore.Images.Media.DATE_TAKEN, takenMs)
                put(MediaStore.Images.Media.DATE_ADDED, takenMs / 1000L)
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }

            val uri = resolver.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values)
                ?: throw IllegalStateException("创建相册文件失败：$fileName")

            try {
                resolver.openOutputStream(uri)?.use { out ->
                    out.write(slice.jpegBytes)
                } ?: throw IllegalStateException("写入相册文件失败：$fileName")

                val doneValues = ContentValues().apply {
                    put(MediaStore.Images.Media.IS_PENDING, 0)
                }
                resolver.update(uri, doneValues, null, null)
                saved++
            } catch (e: Exception) {
                resolver.delete(uri, null, null)
                throw e
            }
        }
        return saved
    }

    fun countSavedImages(context: Context): Int {
        val resolver = context.contentResolver
        val projection = arrayOf(MediaStore.Images.Media._ID)
        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("$ALBUM_RELATIVE_PATH%", "$FILE_PREFIX%")
        return resolver.query(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            projection,
            selection,
            args,
            null
        )?.use { it.count } ?: 0
    }

    fun clearSavedImages(context: Context): Int {
        val resolver = context.contentResolver
        val selection = "${MediaStore.Images.Media.RELATIVE_PATH} LIKE ? AND ${MediaStore.Images.Media.DISPLAY_NAME} LIKE ?"
        val args = arrayOf("$ALBUM_RELATIVE_PATH%", "$FILE_PREFIX%")
        return resolver.delete(
            MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
            selection,
            args
        )
    }
}
