package app.liquidplayer.library

import android.content.ContentUris
import android.content.Context
import android.database.Cursor
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import android.provider.MediaStore
import androidx.annotation.RequiresApi
import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/** Pendrive lido pelo caminho do sistema de arquivos. */
class FileRoot(val dir: File, override val label: String) : BaseRoot() {
    override val id = "file:" + dir.path
    override val kind = MediaRoot.Kind.FILE

    override fun list(relDir: String): List<Node> {
        val d = if (relDir.isEmpty()) dir else File(dir, relDir)
        val children = d.listFiles() ?: throw IOException("sem permissão para ler ${d.path}")
        return children.filter { !it.name.startsWith(".") }.map { node(child(relDir, it.name), it) }.sortedWith(ORDER)
    }

    override fun lookup(relPath: String): Node? = File(dir, relPath).takeIf { it.isFile }?.let { node(relPath, it) }

    override fun walkFiles(): Sequence<Node> = dir.walkTopDown()
        .onEnter { it == dir || (!it.name.startsWith(".") && it.name != "LOST.DIR") }
        .filter { it.isFile && !it.name.startsWith(".") }
        .map { node(it.relativeTo(dir).path, it) }

    override fun writeText(name: String, text: String): String? =
        File(dir, name).let { it.writeText(text); it.path }

    private fun node(rel: String, f: File) = Node(rel, f.name, f.isDirectory, if (f.isFile) f.length() else 0, Uri.fromFile(f))
}

/** Pasta autorizada pelo usuário no seletor do Android (funciona mesmo sem acesso direto ao USB). */
class TreeRoot(private val context: Context, val treeUri: Uri) : BaseRoot() {
    override val id = "tree:$treeUri"
    override val kind = MediaRoot.Kind.TREE
    private val rootDocId: String = DocumentsContract.getTreeDocumentId(treeUri)
    private val docIds = ConcurrentHashMap<String, String>().apply { put("", rootDocId) }

    /** No provedor padrão do Android o ID do documento é "VOLUME:caminho"; dá para montar direto. */
    private val pathBasedIds = treeUri.authority == "com.android.externalstorage.documents"

    override val label: String by lazy {
        query(DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId), arrayOf(Document.COLUMN_DISPLAY_NAME)) {
            if (it.moveToFirst()) it.getString(0) else null
        } ?: rootDocId
    }

    private fun docIdFor(rel: String): String? = docIds[rel] ?: if (pathBasedIds && rel.isNotEmpty()) {
        if (rootDocId.endsWith(":")) rootDocId + rel else "$rootDocId/$rel"
    } else null

    /** ID de uma pasta: direto quando possível, senão descendo pela árvore a partir da raiz. */
    private fun ensureDocId(rel: String): String? {
        docIdFor(rel)?.let { return it }
        var dir = ""
        for (segment in rel.split('/').filter { it.isNotEmpty() }) {
            val key = app.liquidplayer.playlist.M3u.matchKey(segment)
            dir = cachedList(dir).firstOrNull { it.isDir && app.liquidplayer.playlist.M3u.matchKey(it.name) == key }?.relPath ?: return null
        }
        return docIds[dir]
    }

    override fun list(relDir: String): List<Node> {
        val docId = ensureDocId(relDir) ?: throw IOException("pasta não encontrada: $relDir")
        val children = DocumentsContract.buildChildDocumentsUriUsingTree(treeUri, docId)
        val cols = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)
        val out = query(children, cols) { c ->
            val list = ArrayList<Node>(c.count)
            while (c.moveToNext()) {
                val childId = c.getString(0)
                val name = c.getString(1) ?: continue
                if (name.startsWith(".")) continue
                val rel = child(relDir, name)
                docIds[rel] = childId
                list += Node(rel, name, c.getString(2) == Document.MIME_TYPE_DIR, if (c.isNull(3)) 0 else c.getLong(3),
                    DocumentsContract.buildDocumentUriUsingTree(treeUri, childId))
            }
            list
        } ?: throw IOException("o seletor do Android não listou a pasta \"$relDir\"")
        return out.sortedWith(ORDER)
    }

    override fun lookup(relPath: String): Node? {
        val docId = docIdFor(relPath) ?: return null
        val uri = DocumentsContract.buildDocumentUriUsingTree(treeUri, docId)
        return try {
            query(uri, arrayOf(Document.COLUMN_DISPLAY_NAME, Document.COLUMN_MIME_TYPE, Document.COLUMN_SIZE)) { c ->
                if (!c.moveToFirst() || c.getString(1) == Document.MIME_TYPE_DIR) null
                else Node(relPath, c.getString(0) ?: relPath.substringAfterLast('/'), false, if (c.isNull(2)) 0 else c.getLong(2), uri)
            }
        } catch (e: Exception) { null }
    }

    override fun walkFiles(): Sequence<Node> = sequence {
        val stack = ArrayDeque<String>().apply { add("") }
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val entries = try { list(dir) } catch (e: Exception) { continue }
            for (n in entries) if (n.isDir) { if (n.name != "LOST.DIR") stack.add(n.relPath) } else yield(n)
        }
    }

    override fun writeText(name: String, text: String): String? {
        val parent = DocumentsContract.buildDocumentUriUsingTree(treeUri, rootDocId)
        val doc = DocumentsContract.createDocument(context.contentResolver, parent, "text/plain", name) ?: return null
        context.contentResolver.openOutputStream(doc, "w")?.use { it.write(text.toByteArray()) } ?: return null
        return "$label/$name"
    }

    private fun <T> query(uri: Uri, cols: Array<String>, block: (Cursor) -> T): T? =
        context.contentResolver.query(uri, cols, null, null, null)?.use(block)
}

/**
 * Biblioteca de mídia do Android (MediaStore) de um volume. Só enxerga o que o próprio Android
 * indexou: áudio e playlists. A árvore de pastas é montada a partir de RELATIVE_PATH.
 */
@RequiresApi(Build.VERSION_CODES.Q)
class MediaStoreRoot(private val context: Context, val volumeName: String, override val label: String) : BaseRoot() {
    override val id = "mediastore:$volumeName"
    override val kind = MediaRoot.Kind.MEDIASTORE

    private val files = HashMap<String, MutableList<Node>>()
    private val dirs = HashMap<String, MutableSet<String>>()
    private val byPath = HashMap<String, Node>()

    init { load() }

    val audioCount: Int get() = byPath.values.count { it.isAudio }

    private fun load() {
        val audio = MediaStore.Audio.Media.getContentUri(volumeName)
        val cols = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DISPLAY_NAME,
            MediaStore.MediaColumns.SIZE, MediaStore.Audio.AudioColumns.TITLE, MediaStore.Audio.AudioColumns.ARTIST,
            MediaStore.Audio.AudioColumns.ALBUM, MediaStore.Audio.AudioColumns.DURATION,
        )
        context.contentResolver.query(audio, cols, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                val name = c.getString(2) ?: continue
                add(c.getString(1), Node(
                    "", name, false, c.getLong(3), ContentUris.withAppendedId(audio, c.getLong(0)),
                    title = c.getString(4), artist = c.getString(5)?.takeIf { it != MediaStore.UNKNOWN_STRING },
                    album = c.getString(6), durationMs = c.getLong(7),
                ))
            }
        } ?: throw IOException("a biblioteca de mídia não respondeu para o volume $volumeName")

        // Playlists M3U ficam na tabela geral de arquivos.
        val all = MediaStore.Files.getContentUri(volumeName)
        val sel = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? OR ${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ?"
        try {
            context.contentResolver.query(all, cols.copyOf(4).requireNoNulls(), sel, arrayOf("%.m3u", "%.m3u8"), null)?.use { c ->
                while (c.moveToNext()) {
                    val name = c.getString(2) ?: continue
                    add(c.getString(1), Node("", name, false, c.getLong(3), ContentUris.withAppendedId(all, c.getLong(0))))
                }
            }
        } catch (_: Exception) {}
    }

    private fun add(relativePath: String?, n: Node) {
        val dir = (relativePath ?: "").trim('/')
        val rel = child(dir, n.name)
        val node = n.copy(relPath = rel)
        files.getOrPut(dir) { ArrayList() } += node
        byPath[rel] = node
        var d = dir
        while (d.isNotEmpty()) {
            val parent = d.substringBeforeLast('/', "")
            dirs.getOrPut(parent) { HashSet() } += d.substringAfterLast('/')
            d = parent
        }
    }

    override fun list(relDir: String): List<Node> {
        val sub = dirs[relDir].orEmpty().map { Node(child(relDir, it), it, true, 0, Uri.EMPTY) }
        return (sub + files[relDir].orEmpty()).filter { !it.name.startsWith(".") }.sortedWith(ORDER)
    }

    override fun lookup(relPath: String): Node? = byPath[relPath]

    override fun walkFiles(): Sequence<Node> = byPath.values.asSequence()

    override fun writeText(name: String, text: String): String? = null
}
