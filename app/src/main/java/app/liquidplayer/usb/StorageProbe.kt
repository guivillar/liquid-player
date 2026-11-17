package app.liquidplayer.usb

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.MediaStore
import android.system.Os
import app.liquidplayer.library.Sources
import java.io.File

/**
 * Relatório de armazenamento: testa cada forma de chegar ao pendrive e mostra o erro exato de cada
 * uma. É o que permite entender a central sem ADB.
 */
object StorageProbe {

    fun report(context: Context, candidates: List<Sources.Candidate>): String = buildString {
        appendLine("== Armazenamento")
        appendLine("permissão de leitura (READ_EXTERNAL_STORAGE): ${StorageVolumes.hasReadPermission(context)}")
        if (Build.VERSION.SDK_INT >= 30) appendLine("acesso a todos os arquivos: ${StorageVolumes.hasAllFilesAccess()}")

        appendLine("volumes (StorageManager):")
        StorageVolumes.list(context).forEach { v ->
            appendLine("  \"${v.description}\" removível=${v.removable} principal=${v.primary} estado=${v.state} uuid=${v.uuid}")
            v.root?.let { appendLine("    ${probe(it)}") }
        }

        appendLine("caminhos diretos testados:")
        Sources.directPaths(context).forEach { (f, _) -> appendLine("  ${probe(f)}") }
        listOf("/storage", "/mnt", "/mnt/media_rw").forEach { appendLine("  ${probe(File(it))}") }

        appendLine("pontos de montagem (/proc/mounts):")
        StorageVolumes.mountPoints().forEach { appendLine("  $it") }

        val pickers = context.packageManager.queryIntentActivities(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), 0)
        appendLine("seletor de pastas do Android: " +
            if (pickers.isEmpty()) "NÃO existe nesta central" else pickers.joinToString { it.activityInfo.packageName })
        context.contentResolver.persistedUriPermissions.forEach {
            appendLine("  pasta autorizada: ${it.uri} leitura=${it.isReadPermission} escrita=${it.isWritePermission}")
        }

        if (Build.VERSION.SDK_INT >= 29) {
            appendLine("biblioteca de mídia do Android (MediaStore):")
            val names = try { MediaStore.getExternalVolumeNames(context) } catch (e: Exception) { setOf("erro: $e") }
            for (vol in names) appendLine("  volume $vol: ${mediaStoreProbe(context, vol)}")
        }

        appendLine("fontes encontradas:")
        candidates.forEach { c ->
            appendLine("  [${if (c.usable) "OK" else "--"}] ${c.kind.label}: ${c.title} — ${c.detail}")
        }
        appendLine("fonte em uso: ${Sources.current?.let { "${it.kind.label}: ${it.label} (${it.id})" } ?: "nenhuma"}")
    }

    /** Existe? É legível? Quantos itens lista? Dono e permissões (stat) e o erro exato do sistema. */
    fun probe(f: File): String = buildString {
        append(f.path)
        append(": existe=${f.exists()} pasta=${f.isDirectory} legível=${f.canRead()}")
        try {
            val st = Os.stat(f.path)
            append(" modo=${Integer.toOctalString(st.st_mode and 0x1ff)} uid=${st.st_uid} gid=${st.st_gid}")
        } catch (e: Exception) { append(" stat=${e.message}") }
        if (f.isDirectory) {
            if (Build.VERSION.SDK_INT >= 26) {
                try {
                    java.nio.file.Files.newDirectoryStream(f.toPath()).use { s -> append(" itens=${s.count()}") }
                } catch (e: Exception) { append(" listar=ERRO ${e.javaClass.simpleName}: ${e.message}") }
            } else {
                append(" itens=${f.list()?.size ?: "null (sem permissão)"}")
            }
        }
    }

    private fun mediaStoreProbe(context: Context, vol: String): String = try {
        val uri = MediaStore.Audio.Media.getContentUri(vol)
        context.contentResolver.query(uri, arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH), null, null, null)?.use { c ->
            val n = c.count
            if (n > 0 && c.moveToFirst()) {
                val first = ContentUris.withAppendedId(uri, c.getLong(0))
                val open = try {
                    context.contentResolver.openFileDescriptor(first, "r")?.use { "abriu (${it.statSize} bytes)" } ?: "não abriu"
                } catch (e: Exception) { "não abriu: ${e.message}" }
                "$n músicas; primeira em \"${c.getString(1)}\" $open"
            } else "$n músicas"
        } ?: "consulta devolveu nulo"
    } catch (e: Exception) { "erro: ${e.message}" }
}
