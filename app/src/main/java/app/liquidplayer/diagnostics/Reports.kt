package app.liquidplayer.diagnostics

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.provider.MediaStore
import app.liquidplayer.library.MediaRoot
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Grava relatórios no pendrive; se não der, na pasta Download da memória interna. */
object Reports {

    fun stamp(): String = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())

    fun save(context: Context, root: MediaRoot?, name: String, text: String): String {
        val errors = ArrayList<String>()
        if (root != null) {
            try { root.writeText(name, text)?.let { return "pendrive: $it" } } catch (e: Exception) { errors += "pendrive: ${e.message ?: e}" }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            try {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
                    put(MediaStore.MediaColumns.RELATIVE_PATH, "Download/")
                }
                val uri = context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    context.contentResolver.openOutputStream(uri)?.use { it.write(text.toByteArray()) }
                    return "memória interna › Download › $name" + if (errors.isEmpty()) "" else " (${errors.joinToString()})"
                }
            } catch (e: Exception) { errors += "Download: ${e.message ?: e}" }
        }
        val f = File(context.getExternalFilesDir(null), name)
        f.writeText(text)
        return f.path + if (errors.isEmpty()) "" else " (${errors.joinToString()})"
    }
}
