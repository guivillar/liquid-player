package app.liquidplayer.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import app.liquidplayer.R
import app.liquidplayer.audioengine.AudioEngine
import app.liquidplayer.audioengine.DecodeVerifier
import app.liquidplayer.databinding.ActivityMainBinding
import app.liquidplayer.diagnostics.DeviceDiagnostics
import app.liquidplayer.diagnostics.FullTest
import app.liquidplayer.metadata.AudioFileInfo
import app.liquidplayer.metadata.FileSource
import app.liquidplayer.metadata.Mp4Reader
import app.liquidplayer.usb.StorageVolumes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Tela de teste da Etapa 3: navegar até as músicas, tocar (com busca, avanço e retrocesso),
 * ver qual decodificador está em uso, verificar a decodificação por MD5 e gerar o relatório.
 */
@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {

    private lateinit var b: ActivityMainBinding
    private val scope = MainScope()
    private val status = AudioEngine.Status()
    private lateinit var player: ExoPlayer
    private var session: MediaSession? = null
    private var preference = AudioEngine.DecoderPreference.AUTO
    private val adapter = EntryAdapter { onEntryClicked(it) }
    private var currentDir: File? = null
    private var queue: List<File> = emptyList()
    private val infos = HashMap<File, AudioFileInfo>()
    private val keyLog = ArrayList<String>()
    private var busy: Job? = null
    private var userSeeking = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        preference = AudioEngine.DecoderPreference.values()[getPreferences(MODE_PRIVATE).getInt("decoder", 0)]
        buildPlayer()

        b.list.layoutManager = LinearLayoutManager(this)
        b.list.adapter = adapter
        b.btnVolumes.setOnClickListener { showVolumes() }
        b.btnUp.setOnClickListener { currentDir?.parentFile?.let { if (it.canRead()) openDir(it) else showVolumes() } ?: showVolumes() }
        b.btnPermission.setOnClickListener { requestFileAccess() }
        b.btnPlay.setOnClickListener { if (player.isPlaying) player.pause() else { if (player.playbackState == Player.STATE_ENDED) player.seekTo(0); player.play() } }
        b.btnPrev.setOnClickListener { if (player.currentPosition > 3_000) player.seekTo(0) else player.seekToPreviousMediaItem() }
        b.btnNext.setOnClickListener { player.seekToNextMediaItem() }
        b.btnRew.setOnClickListener { player.seekTo((player.currentPosition - 10_000).coerceAtLeast(0)) }
        b.btnFwd.setOnClickListener { player.seekTo(player.currentPosition + 10_000) }
        b.btnDecoder.setOnClickListener { toggleDecoder() }
        b.btnVerify.setOnClickListener { verifyCurrent() }
        b.btnDiag.setOnClickListener { runDiagnostics() }
        b.btnFullTest.setOnClickListener { runFullTest() }
        b.seek.max = 1000
        b.seek.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(s: SeekBar, p: Int, fromUser: Boolean) {
                if (fromUser) updateTimes(player.duration * p / 1000)
            }
            override fun onStartTrackingTouch(s: SeekBar) { userSeeking = true }
            override fun onStopTrackingTouch(s: SeekBar) {
                userSeeking = false
                if (player.duration > 0) player.seekTo(player.duration * s.progress / 1000)
            }
        })
        updateDecoderButton()
        showVolumes()
        startProgressLoop()
        log("Pronto. Escolha o pendrive em \"Volumes\". " + if (!StorageVolumes.hasFileAccess(this)) "Antes, toque em \"Permitir\" para liberar o acesso aos arquivos." else "")

        // Só na versão de depuração: `am start ... --es autotest /pasta` roda o teste completo
        // sem tocar na tela (usado nos testes automatizados no emulador).
        if (app.liquidplayer.BuildConfig.DEBUG) intent.getStringExtra("autotest")?.let { path ->
            openDir(File(path)); runFullTest()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        session?.release()
        player.release()
        super.onDestroy()
    }

    // --- Player ----------------------------------------------------------------------------

    private fun buildPlayer() {
        if (::player.isInitialized) { session?.release(); player.release() }
        player = AudioEngine.createPlayer(this, preference, status)
        player.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                b.btnPlay.setImageResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
            }
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) { showNowPlaying() }
            override fun onPlayerError(error: androidx.media3.common.PlaybackException) {
                log("ERRO de reprodução: ${error.errorCodeName} — ${error.cause ?: error.message}")
            }
        })
        session = MediaSession.Builder(this, player)
            .setId("teste-" + System.nanoTime())
            .setCallback(object : MediaSession.Callback {
                override fun onMediaButtonEvent(s: MediaSession, c: MediaSession.ControllerInfo, intent: Intent): Boolean {
                    @Suppress("DEPRECATION")
                    val ev = intent.getParcelableExtra<KeyEvent>(Intent.EXTRA_KEY_EVENT)
                    if (ev?.action == KeyEvent.ACTION_DOWN) recordKey("sessão de mídia", ev)
                    return super.onMediaButtonEvent(s, c, intent)
                }
            })
            .build()
    }

    private fun playFrom(file: File) {
        val dirFiles = adapter.entries.mapNotNull { (it as? Entry.Track)?.file }
        queue = dirFiles.ifEmpty { listOf(file) }
        val items = queue.map { f ->
            val i = infos[f]
            MediaItem.Builder().setUri(Uri.fromFile(f)).setMediaId(f.path).setMediaMetadata(
                MediaMetadata.Builder().setTitle(i?.title ?: f.nameWithoutExtension).setArtist(i?.artist).setAlbumTitle(i?.album).build(),
            ).build()
        }
        player.setMediaItems(items, queue.indexOf(file).coerceAtLeast(0), 0)
        player.prepare()
        player.play()
    }

    private fun currentFile(): File? = player.currentMediaItem?.mediaId?.let(::File)

    private fun showNowPlaying() {
        val f = currentFile() ?: return
        val info = infos[f] ?: try { Mp4Reader.read(f).also { infos[f] = it } } catch (e: Exception) { null }
        b.txtTitle.text = info?.title ?: f.nameWithoutExtension
        b.txtArtist.text = listOfNotNull(info?.artist, info?.album).joinToString(" — ")
        b.txtFormat.text = info?.let { describe(it) } ?: "formato desconhecido"
        scope.launch {
            val bmp = withContext(Dispatchers.IO) { info?.picture?.let { loadCover(f, info) } }
            if (currentFile() == f) {
                if (bmp != null) b.imgCover.setImageBitmap(bmp) else b.imgCover.setImageDrawable(null)
            }
        }
    }

    private fun loadCover(f: File, info: AudioFileInfo): Bitmap? = try {
        val bytes = FileSource(f).use { Mp4Reader.readPicture(it, info.picture!!) }
        val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
        val target = (300 * resources.displayMetrics.density).toInt()
        var sample = 1
        while (o.outWidth / (sample * 2) >= target && o.outHeight / (sample * 2) >= target) sample *= 2
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    } catch (e: Exception) { null }

    private fun startProgressLoop() = scope.launch {
        while (isActive) {
            val d = player.duration
            if (!userSeeking && d > 0) {
                b.seek.progress = (player.currentPosition * 1000 / d).toInt()
                updateTimes(player.currentPosition)
            }
            b.txtEngine.text = "Decodificador: ${status.decoderName ?: "-"}  •  Entrada: ${status.inputDescription()}\n" +
                "Saída: ${status.outputDescription()}  •  underruns: ${status.underruns}  •  modo: ${preference.label}"
            delay(500)
        }
    }

    private fun updateTimes(pos: Long) {
        val d = player.duration.coerceAtLeast(0)
        b.txtElapsed.text = mmss(pos)
        b.txtRemaining.text = "-" + mmss((d - pos).coerceAtLeast(0))
    }

    private fun toggleDecoder() {
        preference = AudioEngine.DecoderPreference.values()[(preference.ordinal + 1) % 2]
        getPreferences(MODE_PRIVATE).edit().putInt("decoder", preference.ordinal).apply()
        val items = (0 until player.mediaItemCount).map { player.getMediaItemAt(it) }
        val idx = player.currentMediaItemIndex
        val pos = player.currentPosition
        val wasPlaying = player.isPlaying
        status.decoderName = null; status.output = null
        buildPlayer()
        if (items.isNotEmpty()) {
            player.setMediaItems(items, idx, pos); player.prepare(); if (wasPlaying) player.play()
        }
        updateDecoderButton()
        log("Modo do decodificador: ${preference.label}")
    }

    private fun updateDecoderButton() {
        b.btnDecoder.text = if (preference == AudioEngine.DecoderPreference.AUTO) "Dec.: Automático" else "Dec.: FFmpeg"
    }

    // --- Navegação --------------------------------------------------------------------------

    private fun showVolumes() {
        currentDir = null
        b.txtPath.text = "Volumes de armazenamento"
        adapter.submit(StorageVolumes.list(this).map { v ->
            Entry.Folder(v.root, "${v.description}${if (v.removable) "  (removível)" else ""}", "${v.state}  ${v.root ?: "sem caminho"}")
        })
    }

    private fun openDir(dir: File) {
        if (!StorageVolumes.hasFileAccess(this)) { log("Sem acesso aos arquivos. Toque em \"Permitir\"."); return }
        currentDir = dir
        b.txtPath.text = dir.path
        scope.launch {
            val (folders, tracks) = withContext(Dispatchers.IO) {
                val children = dir.listFiles()?.filter { !it.name.startsWith(".") }?.sortedBy { it.name.lowercase() } ?: emptyList()
                val folders = children.filter { it.isDirectory }.map { Entry.Folder(it, it.name, null) }
                val tracks = children.filter { it.isFile && it.extension.equals("m4a", true) }.map { f ->
                    val i = try { Mp4Reader.read(f).also { infos[f] = it } } catch (e: Exception) { null }
                    Entry.Track(f, i?.title ?: f.nameWithoutExtension, i?.let { describe(it) } ?: "não foi possível ler")
                }
                folders to tracks
            }
            if (currentDir == dir) adapter.submit(folders + tracks)
        }
    }

    private fun onEntryClicked(e: Entry) = when (e) {
        is Entry.Folder -> e.dir?.let { openDir(it) } ?: log("Este volume não informa caminho.")
        is Entry.Track -> playFrom(e.file)
    }

    private fun requestFileAccess() {
        if (StorageVolumes.hasFileAccess(this)) { log("O acesso aos arquivos já está liberado."); return }
        if (Build.VERSION.SDK_INT >= 30) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                try { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (e2: Exception) {
                    log("Esta central não abriu a tela de \"Acesso a todos os arquivos\": $e2")
                }
            }
        } else {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), 1)
        }
    }

    // --- Testes -----------------------------------------------------------------------------

    private fun verifyCurrent() {
        val f = currentFile() ?: run { log("Toque numa música primeiro."); return }
        if (busy?.isActive == true) return
        busy = scope.launch {
            val info = infos[f] ?: withContext(Dispatchers.IO) { Mp4Reader.read(f) }
            for (path in DecodeVerifier.Path.values()) {
                log("Decodificando \"${f.name}\" com ${path.label}…")
                val r = withContext(Dispatchers.Default) { DecodeVerifier.verify(f, path, info) }
                if (r.ok) {
                    log("${path.label}: MD5 ${r.md5}\n  ${r.decoderName}; ${r.outputDescription}\n  ${r.samplesPerChannel} amostras/canal (esperado ≈${r.expectedSamplesPerChannel}); ${r.decodeMs} ms = ${"%.1f".format(r.realtimeFactor)}× tempo real; limitadas=${r.clipped} inexatas=${r.inexact}")
                } else {
                    log("${path.label}: não decodificou — ${r.error}")
                }
            }
        }
    }

    private fun runDiagnostics() {
        scope.launch {
            val text = withContext(Dispatchers.Default) { DeviceDiagnostics.report(this@MainActivity) }
            log(text)
        }
    }

    private fun runFullTest() {
        val dir = currentDir ?: run { log("Abra a pasta das músicas (ex.: o pendrive) e toque em \"Teste completo\"."); return }
        if (busy?.isActive == true) return
        busy = scope.launch {
            log("Teste completo em $dir — pode levar alguns minutos.")
            val report = FullTest(this@MainActivity, dir, player, status) { log(it) }.run(keyLog.toList())
            log("Relatório gravado em: ${report.path}")
            Toast.makeText(this@MainActivity, "Relatório: ${report.name}", Toast.LENGTH_LONG).show()
        }
    }

    // --- Teclas (volante, painel) ------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN) recordKey("tela", event)
        return super.dispatchKeyEvent(event)
    }

    private fun recordKey(source: String, ev: KeyEvent) {
        val line = "${SimpleDateFormat("HH:mm:ss", Locale.US).format(Date())} [$source] ${KeyEvent.keyCodeToString(ev.keyCode)} (código ${ev.keyCode}, scan ${ev.scanCode}, dispositivo ${ev.device?.name ?: ev.deviceId})"
        keyLog += line
        log("Tecla: $line")
    }

    // --- Utilidades -------------------------------------------------------------------------

    private fun log(msg: String) {
        b.txtLog.append(msg + "\n")
        b.logScroll.post { b.logScroll.fullScroll(View.FOCUS_DOWN) }
    }

    private fun describe(i: AudioFileInfo): String {
        val kbps = if (i.averageBitrate > 0) " • ${i.averageBitrate / 1000} kbps" else ""
        val kind = if (i.isHiRes) " • Hi-Res Lossless" else if (i.isLossless) " • Lossless" else ""
        return "${FullTest.formatKey(i)}$kind$kbps • ${mmss(i.durationMs)}"
    }

    private fun mmss(ms: Long): String { val s = ms / 1000; return "%02d:%02d".format(s / 60, s % 60) }

    // --- Lista ------------------------------------------------------------------------------

    sealed class Entry {
        data class Folder(val dir: File?, val title: String, val subtitle: String?) : Entry()
        data class Track(val file: File, val title: String, val subtitle: String) : Entry()
    }

    class EntryAdapter(private val onClick: (Entry) -> Unit) : RecyclerView.Adapter<EntryAdapter.VH>() {
        var entries: List<Entry> = emptyList(); private set

        @SuppressLint("NotifyDataSetChanged")
        fun submit(list: List<Entry>) { entries = list; notifyDataSetChanged() }

        class VH(v: View) : RecyclerView.ViewHolder(v) {
            val title: TextView = v.findViewById(android.R.id.text1)
            val sub: TextView = v.findViewById(android.R.id.text2)
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
            val v = LayoutInflater.from(parent.context).inflate(android.R.layout.simple_list_item_2, parent, false)
            v.minimumHeight = (56 * parent.resources.displayMetrics.density).toInt()
            return VH(v)
        }

        override fun getItemCount() = entries.size

        override fun onBindViewHolder(h: VH, pos: Int) {
            val e = entries[pos]
            when (e) {
                is Entry.Folder -> { h.title.text = "📁  ${e.title}"; h.sub.text = e.subtitle ?: "" }
                is Entry.Track -> { h.title.text = e.title; h.sub.text = e.subtitle }
            }
            h.title.setTextColor(0xFFF5F5F7.toInt()); h.sub.setTextColor(0x99FFFFFF.toInt())
            h.sub.visibility = if (h.sub.text.isNullOrEmpty()) View.GONE else View.VISIBLE
            h.itemView.setOnClickListener { onClick(e) }
        }
    }
}
