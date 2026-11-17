package app.liquidplayer.player

import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import app.liquidplayer.audioengine.AudioEngine
import app.liquidplayer.background.PlaybackService
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.CopyOnWriteArrayList

/** Estado do motor compartilhado entre o serviço de reprodução e as telas (mesmo processo). */
object Engine {
    val status = AudioEngine.Status()
    @Volatile var service: PlaybackService? = null
    /** De onde vem a fila atual ("Playlist Screamo", "Pasta Finch"), para mostrar no player. */
    @Volatile var queueLabel: String? = null
    val keyLog = CopyOnWriteArrayList<String>()

    private fun prefs(c: Context) = c.getSharedPreferences("motor", Context.MODE_PRIVATE)

    fun preference(c: Context): AudioEngine.DecoderPreference =
        AudioEngine.DecoderPreference.values().getOrElse(prefs(c).getInt("decoder", 0)) { AudioEngine.DecoderPreference.AUTO }

    /** Troca a ordem dos decodificadores; o serviço recria o player mantendo fila e posição. */
    fun setPreference(c: Context, p: AudioEngine.DecoderPreference) {
        prefs(c).edit().putInt("decoder", p.ordinal).apply()
        service?.rebuildPlayer()
    }

    fun recordKey(source: String, ev: KeyEvent): String {
        val line = "${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())} [$source] ${KeyEvent.keyCodeToString(ev.keyCode)} " +
            "(código ${ev.keyCode}, scan ${ev.scanCode}, dispositivo ${ev.device?.name ?: ev.deviceId})"
        keyLog += line
        return line
    }
}

/** Itens da fila: o ID é a URI do arquivo, que sobrevive à passagem pela sessão de mídia. */
object Tracks {
    private const val EXTRA_REL = "rel"

    fun item(uri: Uri, relPath: String, title: String?, artist: String?, album: String?): MediaItem =
        MediaItem.Builder()
            .setMediaId(uri.toString())
            .setUri(uri)
            .setRequestMetadata(MediaItem.RequestMetadata.Builder().setMediaUri(uri).build())
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(title).setArtist(artist).setAlbumTitle(album)
                    .setExtras(Bundle().apply { putString(EXTRA_REL, relPath) })
                    .build(),
            )
            .build()

    fun uriOf(item: MediaItem?): Uri? = item?.let {
        it.localConfiguration?.uri ?: it.requestMetadata.mediaUri ?: it.mediaId.takeIf { id -> id.isNotEmpty() }?.let(Uri::parse)
    }

    fun relPathOf(item: MediaItem?): String? = item?.mediaMetadata?.extras?.getString(EXTRA_REL)

    /** A sessão recebe os itens sem a URI de reprodução; ela é refeita a partir do ID. */
    fun withUri(item: MediaItem): MediaItem =
        if (item.localConfiguration != null) item else item.buildUpon().setUri(uriOf(item)).build()
}
