package app.liquidplayer.ui

import android.content.res.ColorStateList
import android.net.Uri
import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.SeekBar
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.media3.common.Player
import app.liquidplayer.R
import app.liquidplayer.databinding.ActivityPlayerBinding
import app.liquidplayer.player.Engine
import app.liquidplayer.player.Tracks
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Player em tela cheia, sem barras do sistema. A seta no alto volta para a tela inicial. */
class PlayerActivity : AppCompatActivity() {

    private lateinit var b: ActivityPlayerBinding
    private val scope = MainScope()
    private lateinit var conn: PlayerConnection
    private var shownUri: String? = null
    private var userSeeking = false

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = render(player)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityPlayerBinding.inflate(layoutInflater)
        setContentView(b.root)
        hideSystemBars()
        conn = PlayerConnection(this) { c -> c.addListener(listener); render(c) }

        b.btnClose.setOnClickListener { finish() }
        b.btnPlay.setOnClickListener { conn.controller?.let(Controls::playPause) }
        b.btnNext.setOnClickListener { conn.controller?.let(Controls::next) }
        b.btnPrev.setOnClickListener { conn.controller?.let(Controls::previous) }
        b.btnShuffle.setOnClickListener { conn.controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }
        b.btnRepeat.setOnClickListener {
            conn.controller?.let {
                it.repeatMode = when (it.repeatMode) {
                    Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                    Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                    else -> Player.REPEAT_MODE_OFF
                }
            }
        }
        b.seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                val c = conn.controller ?: return
                if (fromUser && c.duration > 0) times(c.duration * p / 1000, c.duration)
            }
            override fun onStartTrackingTouch(s: SeekBar) { userSeeking = true }
            override fun onStopTrackingTouch(s: SeekBar) {
                userSeeking = false
                val c = conn.controller ?: return
                if (c.duration > 0) c.seekTo(c.duration * s.progress / 1000)
            }
        })
        b.txtTitle.isSelected = true // ativa o letreiro de títulos longos
        startProgressLoop()
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) hideSystemBars()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun hideSystemBars() {
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
    }

    private fun render(p: Player) {
        b.btnPlay.setImageResource(if (p.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        val on = ColorStateList.valueOf(ContextCompat.getColor(this, R.color.accent))
        val off = ColorStateList.valueOf(0x99FFFFFF.toInt())
        b.btnShuffle.imageTintList = if (p.shuffleModeEnabled) on else off
        b.btnRepeat.imageTintList = if (p.repeatMode != Player.REPEAT_MODE_OFF) on else off
        b.btnRepeat.setImageResource(if (p.repeatMode == Player.REPEAT_MODE_ONE) R.drawable.ic_repeat_one else R.drawable.ic_repeat)

        val item = p.currentMediaItem
        if (item == null) {
            b.txtTitle.text = "Nada tocando"
            b.txtArtist.text = "Escolha uma playlist ou pasta na tela inicial"
            b.txtAlbum.text = ""
            b.txtQueuePos.text = ""
            return
        }
        val uri = Tracks.uriOf(item)
        val tags = uri?.let { TagCache.peek(it) }
        val md = p.mediaMetadata
        b.txtTitle.text = md.title ?: tags?.title ?: Formats.fileTitle(Tracks.relPathOf(item))
        b.txtArtist.text = md.artist ?: tags?.artist ?: ""
        val album = md.albumTitle ?: tags?.album
        val year = tags?.year
        b.txtAlbum.text = listOfNotNull(album?.toString(), year).joinToString(" • ")
        b.txtAlbum.visibility = if (b.txtAlbum.text.isNullOrEmpty()) View.GONE else View.VISIBLE
        b.txtContext.text = Engine.queueLabel ?: ""
        b.txtQueuePos.text = if (p.mediaItemCount > 1) "${p.currentMediaItemIndex + 1} de ${p.mediaItemCount}" else ""
        if (uri != null && uri.toString() != shownUri) loadDetails(uri)
    }

    /** Tags, formato, capa e fundo desfocado da música atual, lidos do arquivo em segundo plano. */
    private fun loadDetails(uri: Uri) {
        shownUri = uri.toString()
        b.badgeQuality.visibility = View.GONE
        b.badgeFormat.visibility = View.GONE
        scope.launch {
            val coverPx = b.cover.height.takeIf { it > 0 } ?: (resources.displayMetrics.heightPixels * 0.9).toInt()
            val info = withContext(Dispatchers.IO) { TagCache.info(this@PlayerActivity, uri) }
            val cover = withContext(Dispatchers.IO) { TagCache.cover(this@PlayerActivity, uri, coverPx) }
            val back = withContext(Dispatchers.Default) { cover?.let(Backdrop::make) }
            if (shownUri != uri.toString()) return@launch
            if (info != null) {
                b.badgeFormat.text = Formats.quality(info)
                b.badgeFormat.visibility = View.VISIBLE
                Formats.badge(info)?.let { b.badgeQuality.text = it; b.badgeQuality.visibility = View.VISIBLE }
            }
            Backdrop.crossfade(b.cover, Backdrop.drawable(b.cover, cover))
            Backdrop.crossfade(b.backdrop, Backdrop.drawable(b.backdrop, back))
            conn.controller?.let(::render)
        }
    }

    private fun startProgressLoop() = scope.launch {
        while (isActive) {
            conn.controller?.let { c ->
                // Fila retomada e ainda não preparada: duração pelas tags do arquivo.
                val d = c.duration.takeIf { it > 0 } ?: Tracks.uriOf(c.currentMediaItem)?.let { TagCache.peek(it)?.durationMs } ?: 0
                if (!userSeeking && d > 0) {
                    b.seek.progress = (c.currentPosition * 1000 / d).toInt()
                    times(c.currentPosition, d)
                }
            }
            b.txtEngine.text = Formats.engineLine()
            delay(500)
        }
    }

    private fun times(pos: Long, duration: Long) {
        b.txtElapsed.text = Formats.time(pos)
        b.txtRemaining.text = "-" + Formats.time((duration - pos).coerceAtLeast(0))
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode != KeyEvent.KEYCODE_BACK) Engine.recordKey("player", event)
        return super.dispatchKeyEvent(event)
    }
}
