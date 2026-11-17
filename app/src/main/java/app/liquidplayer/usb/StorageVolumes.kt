package app.liquidplayer.usb

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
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
    val platform: StorageVolume,
) {
    val mounted: Boolean get() = state == Environment.MEDIA_MOUNTED || state == Environment.MEDIA_MOUNTED_READ_ONLY
}

/**
 * Descobre os volumes pelo StorageManager, sem presumir caminhos fixos. Como algumas centrais
 * montam o USB em lugares fora do padrão, [mountPoints] também lê /proc/mounts.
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
                platform = v,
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

    private val FS_TYPES = setOf("vfat", "exfat", "texfat", "ntfs", "tntfs", "ntfs3", "fuseblk", "fuse", "sdcardfs", "ext4")
    private val SYSTEM_PREFIXES = listOf(
        "/storage/emulated", "/storage/self", "/mnt/runtime", "/mnt/user", "/mnt/installer", "/mnt/androidwritable",
        "/mnt/pass_through", "/mnt/expand", "/mnt/vendor", "/mnt/product", "/mnt/secure", "/mnt/asec", "/mnt/obb",
        "/mnt/appfuse", "/mnt/scratch", "/mnt/sdcard",
    )

    /** Linhas de /proc/mounts que parecem armazenamento externo (para o relatório). */
    fun mountPoints(): List<String> = try {
        File("/proc/mounts").readLines().filter { l ->
            listOf("/storage", "/mnt/media_rw", "/mnt/usb", "/mnt/udisk", "/udisk", "usbhost", "vfat", "exfat", "fuse", "sdcardfs")
                .any { l.contains(it) }
        }
    } catch (e: Exception) { listOf("erro ao ler /proc/mounts: $e") }

    /** Pontos de montagem de discos externos em /storage ou /mnt, segundo /proc/mounts. */
    fun mountedPaths(): List<String> = try {
        File("/proc/mounts").readLines().mapNotNull { l ->
            val f = l.split(' ')
            if (f.size < 3) return@mapNotNull null
            val path = f[1].replace("\\040", " ")
            path.takeIf {
                f[2] in FS_TYPES && (it.startsWith("/storage/") || it.startsWith("/mnt/")) &&
                    SYSTEM_PREFIXES.none { p -> it == p || it.startsWith("$p/") } && it != "/mnt/media_rw"
            }
        }.distinct()
    } catch (e: Exception) { emptyList() }

    fun hasReadPermission(context: Context): Boolean =
        context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED

    fun hasAllFilesAccess(): Boolean = Build.VERSION.SDK_INT >= 30 && Environment.isExternalStorageManager()

    /** O app tem todas as permissões de arquivo que esta versão do Android oferece? */
    fun hasFileAccess(context: Context): Boolean =
        hasReadPermission(context) && (Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager())
}
