package app.liquidplayer.library

import android.content.Context
import android.net.Uri
import android.os.ParcelFileDescriptor
import app.liquidplayer.metadata.SeekableSource
import app.liquidplayer.playlist.M3u
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap

/**
 * Item da biblioteca (pasta ou arquivo), identificado pelo caminho **relativo à raiz do pendrive**
 * (ex.: "Finch/What It Is to Burn/02 Letters to You.m4a"). [uri] é o que o player abre.
 */
data class Node(
    val relPath: String,
    val name: String,
    val isDir: Boolean,
    val size: Long,
    val uri: Uri,
    /** Já conhecidos sem abrir o arquivo (só quando vêm da biblioteca de mídia do Android). */
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val durationMs: Long = 0,
) {
    val extension: String get() = name.substringAfterLast('.', "").lowercase()
    val isAudio: Boolean get() = !isDir && extension in AUDIO_EXTENSIONS
    val isPlaylist: Boolean get() = !isDir && extension in PLAYLIST_EXTENSIONS

    companion object {
        val AUDIO_EXTENSIONS = setOf("m4a", "mp4", "alac", "flac", "mp3", "aac", "wav", "ogg", "opus")
        val PLAYLIST_EXTENSIONS = setOf("m3u", "m3u8")
    }
}

/**
 * Raiz da biblioteca. Há três formas de chegar ao pendrive, porque cada central restringe uma:
 * - [Kind.FILE]: caminho direto (`/storage/XXXX-XXXX`), com as permissões de arquivos;
 * - [Kind.TREE]: pasta escolhida pelo usuário no seletor do Android (Storage Access Framework);
 * - [Kind.MEDIASTORE]: biblioteca de mídia do próprio Android, que indexa o pendrive.
 */
interface MediaRoot {
    enum class Kind(val label: String) {
        FILE("acesso direto"),
        TREE("pasta autorizada"),
        MEDIASTORE("biblioteca do Android"),
    }

    /** Identificador persistente (preferências): `file:/…`, `tree:content://…`, `mediastore:nome`. */
    val id: String
    val kind: Kind
    val label: String

    /** Conteúdo da pasta [relDir] ("" = raiz). Lança [IOException] se a pasta não puder ser lida. */
    fun list(relDir: String): List<Node>

    /** Arquivo pelo caminho relativo exato; nulo se não existir. Ver [find] para a busca tolerante. */
    fun lookup(relPath: String): Node?

    /** Todos os arquivos, recursivamente. */
    fun walkFiles(): Sequence<Node>

    /** Grava um texto na raiz (relatórios). Devolve onde gravou, ou nulo se esta raiz não permite. */
    fun writeText(name: String, text: String): String?
}

/** Busca tolerante comum: caminho exato e, se falhar, pasta por pasta ignorando caixa e NFC/NFD. */
abstract class BaseRoot : MediaRoot {
    private val listings = ConcurrentHashMap<String, List<Node>>()

    fun cachedList(relDir: String): List<Node> = listings[relDir] ?: list(relDir).also { listings[relDir] = it }

    fun clearCache() = listings.clear()

    fun find(relPath: String): Node? {
        try { lookup(relPath)?.let { return it } } catch (_: Exception) {}
        var dir = ""
        var found: Node? = null
        for (segment in relPath.split('/').filter { it.isNotEmpty() }) {
            val key = M3u.matchKey(segment)
            found = try { cachedList(dir).firstOrNull { M3u.matchKey(it.name) == key } } catch (_: Exception) { null }
                ?: return null
            dir = found.relPath
        }
        return found?.takeIf { !it.isDir }
    }

    protected fun child(relDir: String, name: String) = if (relDir.isEmpty()) name else "$relDir/$name"

    companion object {
        /** Ordem natural por nome ("2 x" antes de "10 x"), pastas primeiro. */
        val ORDER: Comparator<Node> = compareBy<Node> { !it.isDir }.thenComparator { a, b -> natural(a.name, b.name) }

        private fun natural(a: String, b: String): Int {
            val ra = Regex("\\d+|\\D+").findAll(a.lowercase()).map { it.value }.toList()
            val rb = Regex("\\d+|\\D+").findAll(b.lowercase()).map { it.value }.toList()
            for (i in 0 until minOf(ra.size, rb.size)) {
                val x = ra[i]; val y = rb[i]
                val c = if (x[0].isDigit() && y[0].isDigit()) {
                    (x.trimStart('0').length - y.trimStart('0').length).takeIf { it != 0 } ?: x.trimStart('0').compareTo(y.trimStart('0'))
                } else x.compareTo(y)
                if (c != 0) return c
            }
            return ra.size - rb.size
        }
    }
}

/** Fonte de bytes sobre um descritor do Android (arquivo comum ou `content://`). */
class PfdSource(private val pfd: ParcelFileDescriptor) : SeekableSource {
    private val stream = FileInputStream(pfd.fileDescriptor)
    private val channel = stream.channel
    override val size: Long = pfd.statSize.takeIf { it >= 0 } ?: channel.size()

    override fun readFully(position: Long, buffer: ByteArray, offset: Int, len: Int) {
        val bb = ByteBuffer.wrap(buffer, offset, len)
        var pos = position
        while (bb.hasRemaining()) {
            val n = channel.read(bb, pos)
            if (n < 0) throw IOException("fim do arquivo em $pos (tamanho $size)")
            pos += n
        }
    }

    override fun close() { try { stream.close() } finally { pfd.close() } }

    companion object {
        fun open(context: Context, uri: Uri): PfdSource =
            PfdSource(context.contentResolver.openFileDescriptor(uri, "r") ?: throw IOException("não abriu $uri"))
    }
}

fun Context.readBytes(uri: Uri): ByteArray =
    contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: throw IOException("não abriu $uri")
