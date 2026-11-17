package app.liquidplayer.background

import android.content.Context
import android.net.Uri
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.liquidplayer.player.Engine
import app.liquidplayer.player.Tracks
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

/**
 * Guarda a fila, a música e a posição no armazenamento interno, para retomar onde parou quando a
 * central for desligada junto com o carro. Só caminhos e textos: nenhum áudio é copiado.
 */
object QueueStore {
    private val io = Executors.newSingleThreadExecutor()

    class Saved(val items: List<MediaItem>, val index: Int, val positionMs: Long, val shuffle: Boolean, val repeat: Int, val label: String?)

    private fun file(c: Context) = File(c.filesDir, "fila.json")

    /** Lê o estado do player na thread principal e grava em segundo plano. */
    fun save(c: Context, p: Player) {
        if (p.mediaItemCount == 0) return
        val arr = JSONArray()
        for (i in 0 until p.mediaItemCount) {
            val it = p.getMediaItemAt(i)
            arr.put(JSONObject().apply {
                put("u", Tracks.uriOf(it)?.toString() ?: return@apply)
                put("r", Tracks.relPathOf(it) ?: "")
                it.mediaMetadata.title?.let { v -> put("t", v.toString()) }
                it.mediaMetadata.artist?.let { v -> put("a", v.toString()) }
                it.mediaMetadata.albumTitle?.let { v -> put("l", v.toString()) }
            })
        }
        val json = JSONObject()
            .put("items", arr)
            .put("index", p.currentMediaItemIndex)
            .put("pos", p.currentPosition)
            .put("shuffle", p.shuffleModeEnabled)
            .put("repeat", p.repeatMode)
            .put("label", Engine.queueLabel ?: "")
            .toString()
        val target = file(c)
        io.execute {
            val tmp = File(target.path + ".tmp")
            tmp.writeText(json)
            tmp.renameTo(target)
        }
    }

    fun load(c: Context): Saved? = try {
        val o = JSONObject(file(c).readText())
        val arr = o.getJSONArray("items")
        val items = (0 until arr.length()).mapNotNull { i ->
            val e = arr.getJSONObject(i)
            val u = e.optString("u").ifEmpty { return@mapNotNull null }
            Tracks.item(Uri.parse(u), e.optString("r"), e.optString("t").ifEmpty { null },
                e.optString("a").ifEmpty { null }, e.optString("l").ifEmpty { null })
        }
        Saved(items, o.optInt("index").coerceIn(0, (items.size - 1).coerceAtLeast(0)), o.optLong("pos"),
            o.optBoolean("shuffle"), o.optInt("repeat"), o.optString("label").ifEmpty { null })
    } catch (e: Exception) { null }

    /** Recoloca a última fila no player, pausada (sem abrir o arquivo até o usuário tocar). */
    fun restore(c: Context, p: Player) {
        val s = load(c) ?: return
        if (s.items.isEmpty()) return
        // Rótulo e modos antes da fila: setMediaItems já dispara o salvamento (onMediaItemTransition).
        Engine.queueLabel = s.label
        p.shuffleModeEnabled = s.shuffle
        p.repeatMode = s.repeat
        p.setMediaItems(s.items, s.index, s.positionMs)
    }
}
