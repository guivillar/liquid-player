package app.liquidplayer.library

import android.content.Context
import android.os.Build
import android.provider.DocumentsContract
import android.provider.MediaStore
import app.liquidplayer.usb.StorageVolumes
import java.io.File

/**
 * Descobre por quais caminhos o pendrive pode ser lido nesta central e escolhe um.
 * A escolha do usuário (seletor do Android ou fonte tocada em Ferramentas) fica salva.
 */
object Sources {

    data class Candidate(
        val id: String,
        val kind: MediaRoot.Kind,
        val title: String,
        val detail: String,
        val root: BaseRoot?,
        /** Pontuação da raiz: playlists e músicas na raiz pesam mais (separa pendrive de cartão de mapas). */
        val score: Int = 0,
    ) {
        val usable: Boolean get() = root != null && score > 0
    }

    @Volatile var current: BaseRoot? = null

    private fun prefs(c: Context) = c.getSharedPreferences("fonte", Context.MODE_PRIVATE)
    fun savedId(c: Context): String? = prefs(c).getString("id", null)
    fun save(c: Context, id: String) = prefs(c).edit().putString("id", id).apply()

    fun detect(context: Context): List<Candidate> {
        val out = ArrayList<Candidate>()

        for (perm in context.contentResolver.persistedUriPermissions) {
            val uri = perm.uri
            if (!perm.isReadPermission || !DocumentsContract.isTreeUri(uri)) continue
            out += try {
                val r = TreeRoot(context, uri)
                val items = r.list("")
                val (sc, note) = score(r, items)
                Candidate(r.id, r.kind, r.label, "${items.size} itens na raiz$note", r, sc)
            } catch (e: Exception) {
                Candidate("tree:$uri", MediaRoot.Kind.TREE, uri.lastPathSegment ?: "pasta autorizada",
                    "não abriu agora (pendrive fora do USB?): ${e.message ?: e}", null)
            }
        }

        for ((dir, label) in directPaths(context)) {
            out += try {
                val r = FileRoot(dir, label)
                val items = r.list("")
                val (sc, note) = score(r, items)
                Candidate(r.id, r.kind, label, "${dir.path}: ${items.size} itens na raiz$note", r, sc)
            } catch (e: Exception) {
                Candidate("file:${dir.path}", MediaRoot.Kind.FILE, label, "${dir.path}: ${e.message ?: e}", null)
            }
        }

        if (Build.VERSION.SDK_INT >= 29) {
            val names = try { MediaStore.getExternalVolumeNames(context) } catch (e: Exception) { emptySet() }
            for (vol in names) {
                if (vol == MediaStore.VOLUME_EXTERNAL_PRIMARY) continue
                out += try {
                    val r = MediaStoreRoot(context, vol, volumeLabel(context, vol))
                    Candidate(r.id, r.kind, r.label, "${r.audioCount} músicas indexadas pelo Android", r,
                        if (r.audioCount > 0) score(r, r.list("")).first + 1 else 0)
                } catch (e: Exception) {
                    Candidate("mediastore:$vol", MediaRoot.Kind.MEDIASTORE, vol, "erro: ${e.message ?: e}", null)
                }
            }
        }
        return out
    }

    /** Fonte salva, se funcionar agora; senão a de maior pontuação (acesso direto antes do seletor). */
    fun choose(context: Context, candidates: List<Candidate>): Candidate? {
        val saved = savedId(context)
        candidates.firstOrNull { it.id == saved && it.usable }?.let { return it }
        val kindOrder = listOf(MediaRoot.Kind.FILE, MediaRoot.Kind.TREE, MediaRoot.Kind.MEDIASTORE)
        return candidates.filter { it.usable }.sortedWith(
            compareByDescending<Candidate> { it.score }.thenBy { kindOrder.indexOf(it.kind) },
        ).firstOrNull()
    }

    /**
     * Pontuação de uma raiz e observação para o usuário. Se a raiz só mostra pastas, procura alguma
     * música algumas pastas abaixo: sem permissão completa o Android mostra as pastas mas esconde os
     * arquivos, e essa fonte não serve.
     */
    private fun score(root: BaseRoot, items: List<Node>): Pair<Int, String> {
        val base = items.count { it.isPlaylist } * 100 + items.count { it.isAudio } * 10 + items.count { it.isDir }
        if (items.any { !it.isDir }) return base to ""
        val queue = ArrayDeque(items.filter { it.isDir }.map { it.relPath }.take(8))
        var listed = 0
        while (queue.isNotEmpty() && listed < 30) {
            val dir = queue.removeFirst()
            listed++
            val sub = try { root.list(dir) } catch (e: Exception) { continue }
            if (sub.any { it.isAudio }) return base + 5 to " (músicas só dentro das pastas)"
            sub.filter { it.isDir }.take(4).forEach { queue.addLast(it.relPath) }
        }
        return 0 to " — só pastas visíveis, nenhuma música: o Android está escondendo os arquivos"
    }

    /** Volumes removíveis do StorageManager e pontos de montagem USB comuns em centrais. */
    fun directPaths(context: Context): List<Pair<File, String>> {
        val out = LinkedHashMap<String, Pair<File, String>>()
        fun add(f: File, label: String) {
            val key = try { f.canonicalPath } catch (e: Exception) { f.path }
            if (key !in out) out[key] = f to label
        }
        StorageVolumes.list(context).filter { !it.primary && it.root != null }.forEach { add(it.root!!, it.description) }
        for (mp in StorageVolumes.mountedPaths()) add(File(mp), mp)
        for (base in listOf("/storage", "/mnt")) {
            File(base).listFiles()?.filter { Regex("usb|udisk|otg", RegexOption.IGNORE_CASE).containsMatchIn(it.name) }
                ?.forEach { add(it, it.path) }
        }
        return out.values.toList()
    }

    private fun volumeLabel(context: Context, mediaStoreVolume: String): String =
        StorageVolumes.list(context).firstOrNull { it.uuid?.lowercase() == mediaStoreVolume }?.description ?: mediaStoreVolume
}
