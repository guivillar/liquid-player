package app.liquidplayer.background

import android.app.PendingIntent
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.view.KeyEvent
import androidx.annotation.OptIn
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import app.liquidplayer.audioengine.AudioEngine
import app.liquidplayer.player.Engine
import app.liquidplayer.player.Tracks
import app.liquidplayer.ui.PlayerActivity
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture

/**
 * Reprodução em segundo plano: o player vive aqui, não nas telas. A música continua com o app
 * fechado ou com outro app (navegação) na frente, com notificação e controles do Android.
 */
@OptIn(UnstableApi::class)
class PlaybackService : MediaSessionService() {

    private var session: MediaSession? = null
    private val handler = Handler(Looper.getMainLooper())
    private var skipStreak = 0

    val player: ExoPlayer? get() = session?.player as? ExoPlayer

    private val saveTick = object : Runnable {
        override fun run() {
            player?.let { if (it.isPlaying) QueueStore.save(this@PlaybackService, it) }
            handler.postDelayed(this, 10_000)
        }
    }

    private val listener = object : Player.Listener {
        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            player?.let { QueueStore.save(this@PlaybackService, it) }
        }

        override fun onIsPlayingChanged(isPlaying: Boolean) {
            if (isPlaying) skipStreak = 0
            player?.let { QueueStore.save(this@PlaybackService, it) }
        }

        override fun onPlayerError(error: PlaybackException) {
            val p = player ?: return
            // Arquivo ausente, ilegível ou corrompido: segue para a próxima. No máximo 5 seguidas,
            // para não varrer a fila inteira se o pendrive for removido.
            if (error.errorCode in 2000..4999 && p.hasNextMediaItem() && skipStreak < 5) {
                skipStreak++
                p.seekToNextMediaItem()
                p.prepare()
                p.play()
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        val p = newPlayer()
        session = MediaSession.Builder(this, p)
            .setSessionActivity(
                PendingIntent.getActivity(
                    this, 0, Intent(this, PlayerActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                ),
            )
            .setCallback(Callback())
            .build()
        Engine.service = this
        QueueStore.restore(this, p)
        handler.postDelayed(saveTick, 10_000)
    }

    private fun newPlayer(): ExoPlayer =
        AudioEngine.createPlayer(this, Engine.preference(this), Engine.status).also { it.addListener(listener) }

    /** Recria o player com a ordem de decodificadores atual, mantendo fila, posição e estado. */
    fun rebuildPlayer() {
        val s = session ?: return
        val old = s.player as ExoPlayer
        val items = (0 until old.mediaItemCount).map(old::getMediaItemAt)
        val index = old.currentMediaItemIndex
        val position = old.currentPosition
        val playWhenReady = old.playWhenReady
        Engine.status.reset()
        val p = newPlayer()
        p.shuffleModeEnabled = old.shuffleModeEnabled
        p.repeatMode = old.repeatMode
        if (items.isNotEmpty()) {
            p.setMediaItems(items, index, position)
            p.prepare()
            p.playWhenReady = playWhenReady
        }
        s.player = p
        old.release()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        player?.let { QueueStore.save(this, it) }
        Engine.service = null
        session?.run {
            player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    private inner class Callback : MediaSession.Callback {
        override fun onAddMediaItems(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo, mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> = Futures.immediateFuture(mediaItems.map(Tracks::withUri).toMutableList())

        override fun onMediaButtonEvent(session: MediaSession, controllerInfo: MediaSession.ControllerInfo, intent: Intent): Boolean {
            @Suppress("DEPRECATION")
            val ev = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
            if (ev?.action == KeyEvent.ACTION_DOWN) Engine.recordKey("sessão de mídia", ev)
            return super.onMediaButtonEvent(session, controllerInfo, intent)
        }

        /** Botão "play" (Bluetooth, painel) com o app fechado: retoma a última fila salva. */
        override fun onPlaybackResumption(
            mediaSession: MediaSession, controller: MediaSession.ControllerInfo,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
            val saved = QueueStore.load(this@PlaybackService)
                ?: return Futures.immediateFailedFuture(UnsupportedOperationException("nenhuma fila salva"))
            return Futures.immediateFuture(MediaSession.MediaItemsWithStartPosition(saved.items, saved.index, saved.positionMs))
        }
    }
}
