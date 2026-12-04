package com.cardash.app

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Puts the maintainer's report where it can be reached from a computer: the tablet's Download/CarDash folder. */
object Export {
    /** Writes the report for the vehicle in use. Returns where it went, or null if it could not be written. */
    fun report(ctx: Context): String? = runCatching {
        val name = Report.fileName()
        val bytes = Report.html().toByteArray()
        if (Build.VERSION.SDK_INT >= 29) {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, name)
                put(MediaStore.Downloads.MIME_TYPE, "text/html")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/CarDash")
            }
            val uri = ctx.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return null
            ctx.contentResolver.openOutputStream(uri)?.use { it.write(bytes) } ?: return null
            "Download/CarDash/$name"
        } else {
            val dir = File(ctx.getExternalFilesDir(null), "reports").apply { mkdirs() }
            File(dir, name).writeBytes(bytes)
            File(dir, name).path
        }
    }.getOrNull()
}
