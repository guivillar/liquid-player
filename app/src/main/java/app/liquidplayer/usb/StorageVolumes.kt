package app.liquidplayer.usb

import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.storage.StorageManager
import android.os.storage.StorageVolume
import java.io.File

/** Volume de armazenamento visível pelo app (memória interna, cartão, pendrive). */
data class Volume(
    val description: String,
    val root: File?,
    val removable: Boolean,
    val primary: Boolean,
    val state: String,
    val uuid: String?,
) {
    val mounted: Boolean get() = state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_MOUNTED_READ_ONLY
}

/**
 * Descobre os volumes pelo StorageManager, sem presumir caminhos fixos. Como algumas centrais
 * montam o USB em lugares fora do padrão, [mountPoints] também lê /proc/mounts para o diagnóstico.
 */
object StorageVolumes {

    fun list(context: Context): List<Volume> {
        val sm = context.getSystemService(StorageManager::class.java)
        return sm.storageVolumes.map { v ->
            Volume(
                description = v.getDescription(context),
                root = rootOf(v),
                removable = v.isRemovable,
                primary = v.isPrimary,
                state = v.state,
                uuid = v.uuid,
            )
        }
    }

    private fun rootOf(v: StorageVolume): File? {
        if (Build.VERSION.SDK_INT >= 30) return v.directory
        return try {
            (StorageVolume::class.java.getMethod("getPathFile").invoke(v) as? File)
                ?: (StorageVolume::class.java.getMethod("getPath").invoke(v) as? String)?.let(::File)
        } catch (e: Exception) { null }
    }

    /** Linhas de /proc/mounts que parecem armazenamento externo (para o relatório). */
    fun mountPoints(): List<String> = try {
        File("/proc/mounts").readLines().filter { l ->
            listOf("/storage", "/mnt/media_rw", "/mnt/usb", "/mnt/udisk", "/udisk", "usbhost", "vfat", "exfat", "fuse")
                .any { l.contains(it) }
        }
    } catch (e: Exception) { listOf("erro ao ler /proc/mounts: $e") }

    /** O app pode ler os arquivos de música diretamente? */
    fun hasFileAccess(context: Context): Boolean =
        if (Build.VERSION.SDK_INT >= 30) Environment.isExternalStorageManager()
        else context.checkSelfPermission(android.Manifest.permission.READ_EXTERNAL_STORAGE) ==
            android.content.pm.PackageManager.PERMISSION_GRANTED
}
