package app.liquidplayer.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import android.view.KeyEvent
import android.view.View
import android.widget.Button
import android.widget.Toast
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.OptIn
import androidx.appcompat.app.AppCompatActivity
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.recyclerview.widget.LinearLayoutManager
import app.liquidplayer.BuildConfig
import app.liquidplayer.R
import app.liquidplayer.audioengine.AudioEngine
import app.liquidplayer.audioengine.DecodeVerifier
import app.liquidplayer.databinding.ActivityMainBinding
import app.liquidplayer.diagnostics.DeviceDiagnostics
import app.liquidplayer.diagnostics.FullTest
import app.liquidplayer.diagnostics.Reports
import app.liquidplayer.library.BaseRoot
import app.liquidplayer.library.FileRoot
import app.liquidplayer.library.MediaRoot
import app.liquidplayer.library.Node
import app.liquidplayer.library.PfdSource
import app.liquidplayer.library.Sources
import app.liquidplayer.library.readBytes
import app.liquidplayer.player.Engine
import app.liquidplayer.player.Tracks
import app.liquidplayer.playlist.M3u
import app.liquidplayer.usb.StorageProbe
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
import kotlin.random.Random

/**
 * Tela inicial: playlists do pendrive, navegação por pastas e ferramentas. Tocar uma música abre o
 * player em tela cheia ([PlayerActivity]); a reprodução continua no serviço ao sair das telas.
 */
@OptIn(UnstableApi::class)
class MainActivity : AppCompatActivity() {

    private enum class Tab { PLAYLISTS, FOLDERS, TOOLS }

    private lateinit var b: ActivityMainBinding
    private val scope = MainScope()
    private lateinit var conn: PlayerConnection
    private val adapter = RowAdapter(::onRowClick)

    private var tab = Tab.PLAYLISTS
    private var folder = ""
    private var openPlaylist: Node? = null
    private var shownTracks: List<Row.Track> = emptyList()
    private var shownLabel: String? = null
    private var candidates: List<Sources.Candidate> = emptyList()
    private var scanning = false
    private var loadJob: Job? = null
    private var busy: Job? = null
    private var miniUri: String? = null

    private val pickTree = registerForActivityResult(ActivityResultContracts.StartActivityForResult(), ::onTreePicked)

    private val playerListener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) = updateMini(player)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        b = ActivityMainBinding.inflate(layoutInflater)
        setContentView(b.root)
        conn = PlayerConnection(this) { c -> c.addListener(playerListener); updateMini(c) }

        // Em telas baixas o título sai do menu lateral para caberem os botões grandes.
        b.railTitle.visibility = if (resources.getBoolean(R.bool.rail_title)) View.VISIBLE else View.GONE
        // Ícones do menu lateral no tamanho dos botões (os vetores têm 24 dp).
        val tabIcon = resources.getDimensionPixelSize(R.dimen.tab_icon)
        for (tv in listOf(b.tabPlaylists, b.tabFolders, b.tabTools)) {
            tv.compoundDrawablesRelative[0]?.let { d -> d.setBounds(0, 0, tabIcon, tabIcon); tv.setCompoundDrawablesRelative(d, null, null, null) }
        }

        b.list.layoutManager = LinearLayoutManager(this)
        b.list.adapter = adapter
        roundCorners(b.miniCover, 10f)

        b.tabPlaylists.setOnClickListener { selectTab(Tab.PLAYLISTS, reset = tab == Tab.PLAYLISTS) }
        b.tabFolders.setOnClickListener { selectTab(Tab.FOLDERS, reset = tab == Tab.FOLDERS) }
        b.tabTools.setOnClickListener { selectTab(Tab.TOOLS) }
        b.btnBack.setOnClickListener { goBack() }
        b.btnPlayAll.setOnClickListener { playShown(null, shuffle = false) }
        b.btnShuffleAll.setOnClickListener { playShown(null, shuffle = true) }

        b.mini.setOnClickListener { openPlayer() }
        b.miniPlay.setOnClickListener { conn.controller?.let(Controls::playPause) }
        b.miniNext.setOnClickListener { conn.controller?.let(Controls::next) }
        b.miniPrev.setOnClickListener { conn.controller?.let(Controls::previous) }

        b.setupPermission.setOnClickListener { requestAccess() }
        b.btnPermission.setOnClickListener { requestAccess() }
        b.setupPick.setOnClickListener { pickUsb() }
        b.btnPickUsb.setOnClickListener { pickUsb() }
        b.setupRetry.setOnClickListener { refreshSources() }
        b.btnRescan.setOnClickListener { refreshSources() }
        b.setupDiag.setOnClickListener { selectTab(Tab.TOOLS); runDiagnostics() }
        b.btnDiag.setOnClickListener { runDiagnostics() }
        b.btnFullTest.setOnClickListener { runFullTest() }
        b.btnVerify.setOnClickListener { verifyCurrent() }
        b.btnDecoder.setOnClickListener { toggleDecoder() }
        updateDecoderButton()

        // Primeira abertura: pede a permissão de leitura de arquivos (diálogo padrão do Android).
        val prefs = getSharedPreferences("ui", MODE_PRIVATE)
        if (!StorageVolumes.hasReadPermission(this) && !prefs.getBoolean("pediu_leitura", false)) {
            prefs.edit().putBoolean("pediu_leitura", true).apply()
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_READ)
        }

        selectTab(Tab.PLAYLISTS)
        refreshSources()
        startMiniLoop()

        // Só na versão de depuração (emulador): `--es pick_doc VOLUME:pasta` abre o seletor já na pasta;
        // `--es autotest /pasta` roda o teste completo.
        if (BuildConfig.DEBUG) intent.getStringExtra("pick_doc")?.let { pickUsb(it) }
        if (BuildConfig.DEBUG) intent.getStringExtra("autotest")?.let { path ->
            Sources.current = FileRoot(File(path), path)
            selectTab(Tab.TOOLS)
            runFullTest()
        }
    }

    override fun onResume() {
        super.onResume()
        // Ao voltar das configurações de permissão ou do seletor, tenta de novo.
        if (Sources.current == null && !scanning) refreshSources()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    // --- Fonte (pendrive) ---------------------------------------------------------------------

    private fun refreshSources(then: (() -> Unit)? = null) {
        scanning = true
        if (tab != Tab.TOOLS) showMessage(null, loading = true)
        scope.launch {
            val (found, chosen) = withContext(Dispatchers.IO) {
                val c = Sources.detect(this@MainActivity)
                c to Sources.choose(this@MainActivity, c)
            }
            scanning = false
            candidates = found
            val changed = Sources.current?.id != chosen?.root?.id
            Sources.current = chosen?.root
            if (changed) { folder = ""; openPlaylist = null }
            renderSourceInfo()
            selectTab(tab)
            then?.invoke()
        }
    }

    private fun renderSourceInfo() {
        val r = Sources.current
        b.txtSource.text = r?.let { "${it.label}\n${it.kind.label}" } ?: "pendrive não encontrado"
        b.txtSourceInfo.text = r?.let { "Lendo de: ${it.label} — ${it.kind.label}" }
            ?: "Nenhuma forma de leitura funcionou ainda. Toque em \"Permitir acesso\" e, se continuar assim, em \"Escolher pendrive\"."
        b.sourcesList.removeAllViews()
        if (candidates.isEmpty()) {
            b.sourcesList.addView(sourceButton("Nenhum volume externo encontrado", null))
        }
        for (c in candidates) {
            val mark = if (c.root?.id == r?.id && r != null) "● " else if (c.usable) "○ " else "✕ "
            b.sourcesList.addView(sourceButton("$mark${c.kind.label}: ${c.title}\n${c.detail}", c.takeIf { it.usable }))
        }
    }

    private fun sourceButton(text: String, c: Sources.Candidate?) = Button(this, null, 0, R.style.GlassButton).apply {
        this.text = text
        gravity = android.view.Gravity.START or android.view.Gravity.CENTER_VERTICAL
        textSize = 13f
        isAllCaps = false
        isEnabled = c != null
        setPadding(28, 14, 28, 14)
        layoutParams = android.widget.LinearLayout.LayoutParams(
            android.widget.LinearLayout.LayoutParams.MATCH_PARENT, android.widget.LinearLayout.LayoutParams.WRAP_CONTENT,
        ).apply { setMargins(0, 6, 0, 0) }
        setOnClickListener {
            c?.root ?: return@setOnClickListener
            Sources.save(this@MainActivity, c.id)
            Sources.current = c.root
            folder = ""; openPlaylist = null
            renderSourceInfo()
            selectTab(Tab.PLAYLISTS)
        }
    }

    private fun requestAccess() {
        if (!StorageVolumes.hasReadPermission(this)) {
            requestPermissions(arrayOf(Manifest.permission.READ_EXTERNAL_STORAGE, Manifest.permission.WRITE_EXTERNAL_STORAGE), REQ_ACCESS)
            return
        }
        if (Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()) {
            try {
                startActivity(Intent(Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION, Uri.parse("package:$packageName")))
            } catch (e: Exception) {
                try { startActivity(Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)) } catch (e2: Exception) {
                    log("Esta central não abriu a tela de \"Acesso a todos os arquivos\": $e2")
                }
            }
            return
        }
        toast("As permissões de arquivos já estão concedidas.")
        refreshSources()
    }

    @Deprecated("Deprecated in Java")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        refreshSources {
            // Pela tela de permissões: se a leitura foi concedida e ainda falta o acesso total, segue.
            if (requestCode == REQ_ACCESS && Sources.current == null && StorageVolumes.hasReadPermission(this) &&
                Build.VERSION.SDK_INT >= 30 && !Environment.isExternalStorageManager()
            ) requestAccess()
        }
    }

    /** Seletor de pastas do Android: o usuário escolhe a raiz do pendrive e autoriza o app. */
    private fun pickUsb(initialDocId: String? = null) {
        val usb = StorageVolumes.list(this).firstOrNull { !it.primary && it.mounted }
        val intent = if (Build.VERSION.SDK_INT >= 29 && usb != null) usb.platform.createOpenDocumentTreeIntent()
        else Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
        if (initialDocId != null && Build.VERSION.SDK_INT >= 26) {
            intent.putExtra(android.provider.DocumentsContract.EXTRA_INITIAL_URI,
                android.provider.DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", initialDocId))
        }
        intent.addFlags(
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
        )
        try {
            pickTree.launch(intent)
            toast("Escolha o pendrive, toque em \"Usar esta pasta\" e depois em \"Permitir\".")
        } catch (e: ActivityNotFoundException) {
            log("Esta central não tem o seletor de pastas do Android ($e).")
            toast("Esta central não tem o seletor de pastas do Android.")
        }
    }

    private fun onTreePicked(result: ActivityResult) {
        val uri = result.data?.data ?: return
        try {
            contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        } catch (e: SecurityException) {
            try { contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) } catch (e2: SecurityException) {
                log("O Android não guardou a autorização da pasta: $e2")
            }
        }
        Sources.save(this, "tree:$uri")
        folder = ""; openPlaylist = null
        log("Pasta autorizada: $uri")
        refreshSources()
    }

    // --- Abas e listas ------------------------------------------------------------------------

    private fun selectTab(t: Tab, reset: Boolean = false) {
        tab = t
        if (reset) { folder = ""; openPlaylist = null }
        b.tabPlaylists.isSelected = t == Tab.PLAYLISTS
        b.tabFolders.isSelected = t == Tab.FOLDERS
        b.tabTools.isSelected = t == Tab.TOOLS
        loadJob?.cancel()
        if (t == Tab.TOOLS) {
            header("Ferramentas", "pendrive, áudio e testes", back = false)
            setPlayButtons(false)
            showPanel(b.toolsPanel)
            return
        }
        val root = Sources.current
        if (root == null) {
            if (scanning) showMessage(null, loading = true) else showSetup()
            return
        }
        when (t) {
            Tab.PLAYLISTS -> openPlaylist?.let { showPlaylist(root, it) } ?: showPlaylists(root)
            Tab.FOLDERS -> showFolder(root, folder)
            Tab.TOOLS -> {}
        }
    }

    private fun showPlaylists(root: BaseRoot) {
        loadJob?.cancel()
        header("Playlists", root.label, back = false)
        setPlayButtons(false)
        showMessage(null, loading = true)
        loadJob = scope.launch {
            val rows = withContext(Dispatchers.IO) {
                playlistNodes(root).map { n ->
                    val detail = try {
                        val e = M3u.parse(M3u.decode(readBytes(n.uri)))
                        val total = e.sumOf { (it.durationSec ?: 0).toLong() } * 1000
                        "${e.size} músicas" + if (total > 0) " • ${Formats.totalTime(total)}" else ""
                    } catch (ex: Exception) { "não abriu: ${ex.message}" }
                    Row.Playlist(n, n.name.substringBeforeLast('.'), detail)
                }
            }
            if (rows.isEmpty()) showMessage(
                "Nenhuma playlist .m3u ou .m3u8 na raiz do pendrive.\nUse \"Pastas\" para navegar pelas músicas." +
                    if (root.kind == MediaRoot.Kind.FILE && !StorageVolumes.hasAllFilesAccess() && Build.VERSION.SDK_INT >= 30)
                        "\n\nSe o pendrive tem playlists, o Android pode estar escondendo esses arquivos: em Ferramentas, " +
                            "toque em \"Permitir acesso\" (acesso a todos os arquivos) ou em \"Escolher pendrive\"."
                    else "",
            )
            else showRows(rows)
        }
    }

    /** Playlists na raiz e numa pasta "Playlists" (ou, na biblioteca do Android, em qualquer lugar). */
    private fun playlistNodes(root: BaseRoot): List<Node> {
        if (root.kind == MediaRoot.Kind.MEDIASTORE) return root.walkFiles().filter { it.isPlaylist }.sortedBy { it.name.lowercase() }.toList()
        val top = root.list("")
        val sub = top.firstOrNull { it.isDir && it.name.equals("playlists", true) }?.let { d ->
            try { root.list(d.relPath) } catch (e: Exception) { emptyList() }
        }.orEmpty()
        return (top + sub).filter { it.isPlaylist }.sortedBy { it.name.lowercase() }
    }

    private fun showPlaylist(root: BaseRoot, node: Node) {
        loadJob?.cancel()
        openPlaylist = node
        val name = node.name.substringBeforeLast('.')
        header(name, "abrindo…", back = true)
        setPlayButtons(false)
        showMessage(null, loading = true)
        loadJob = scope.launch {
            val entries = try {
                withContext(Dispatchers.IO) { M3u.parse(M3u.decode(readBytes(node.uri))) }
            } catch (e: Exception) { showMessage("Não consegui abrir a playlist: ${e.message}"); return@launch }
            val dir = node.relPath.substringBeforeLast('/', "")
            val rows = entries.mapIndexed { i, e ->
                Row.Track(i + 1, null, "", e.title ?: Formats.fileTitle(e.path), e.artist ?: "", (e.durationSec ?: 0) * 1000L,
                    metaTitle = e.title, metaArtist = e.artist, pending = true)
            }.toMutableList()
            showRows(rows)
            // Localiza cada música no pendrive (caminho relativo; tolerante a maiúsculas e acentos).
            var missing = 0
            for (i in entries.indices) {
                val found = withContext(Dispatchers.IO) {
                    M3u.candidates(entries[i].path, dir).firstNotNullOfOrNull { root.find(it) }
                }
                if (found == null) missing++
                rows[i] = rows[i].copy(uri = found?.uri, relPath = found?.relPath ?: "", missing = found == null, pending = false)
                if (i % 25 == 24 || i == entries.lastIndex) {
                    adapter.submit(rows.toList())
                    header(name, "${i + 1} de ${entries.size} localizadas…", back = true)
                }
            }
            val total = entries.sumOf { (it.durationSec ?: 0).toLong() } * 1000
            header(name, "${entries.size} músicas" + (if (total > 0) " • ${Formats.totalTime(total)}" else "") +
                (if (missing == 1) " • 1 não encontrada" else if (missing > 1) " • $missing não encontradas" else ""), back = true)
            shownTracks = rows.toList()
            shownLabel = "Playlist $name"
            setPlayButtons(rows.any { !it.missing })
        }
    }

    private fun showFolder(root: BaseRoot, rel: String) {
        loadJob?.cancel()
        folder = rel
        val title = if (rel.isEmpty()) root.label else rel.substringAfterLast('/')
        header(title, if (rel.isEmpty()) "raiz do pendrive" else rel, back = rel.isNotEmpty())
        setPlayButtons(false)
        showMessage(null, loading = true)
        loadJob = scope.launch {
            val nodes = try { withContext(Dispatchers.IO) { root.list(rel) } } catch (e: Exception) {
                showMessage("Não consegui ler esta pasta.\n${e.message}\n\nVeja \"Ferramentas\" → \"Diagnóstico\".")
                return@launch
            }
            val dirs = nodes.filter { it.isDir }.map { Row.Folder(it.relPath, it.name) }
            val lists = nodes.filter { it.isPlaylist }.map { Row.Playlist(it, it.name.substringBeforeLast('.'), "playlist") }
            val tracks = nodes.filter { it.isAudio }.mapIndexed { i, n ->
                Row.Track(i + 1, n.uri, n.relPath, n.title ?: n.name.substringBeforeLast('.'), n.artist ?: "", n.durationMs,
                    metaTitle = n.title, metaArtist = n.artist, metaAlbum = n.album)
            }.toMutableList()
            val rows: List<Row> = dirs + lists + tracks
            if (rows.isEmpty()) { showMessage("Pasta vazia."); return@launch }
            showRows(rows)
            shownTracks = tracks.toList()
            shownLabel = "Pasta $title"
            setPlayButtons(tracks.isNotEmpty())
            // Tags (título, artista, formato) lidas em segundo plano, linha por linha.
            val offset = dirs.size + lists.size
            for (i in tracks.indices) {
                val t = tracks[i]
                val info = withContext(Dispatchers.IO) { t.uri?.let { TagCache.info(this@MainActivity, it) } } ?: continue
                tracks[i] = t.copy(
                    number = info.trackNumber ?: t.number,
                    title = info.title ?: t.title,
                    subtitle = listOfNotNull(info.artist, Formats.quality(info)).joinToString(" • "),
                    durationMs = info.durationMs,
                    metaTitle = info.title, metaArtist = info.artist, metaAlbum = info.album,
                )
                adapter.replace(offset + i, tracks[i])
                shownTracks = tracks.toList()
            }
        }
    }

    private fun onRowClick(r: Row) {
        val root = Sources.current ?: return
        when (r) {
            is Row.Folder -> showFolder(root, r.relPath)
            is Row.Playlist -> {
                if (tab != Tab.PLAYLISTS) { tab = Tab.PLAYLISTS; b.tabPlaylists.isSelected = true; b.tabFolders.isSelected = false }
                showPlaylist(root, r.node)
            }
            is Row.Track -> if (r.missing || r.uri == null) toast(if (r.pending) "Localizando no pendrive…" else "Música não encontrada no pendrive.")
            else playShown(r, shuffle = null)
        }
    }

    private fun goBack(): Boolean = when {
        tab == Tab.PLAYLISTS && openPlaylist != null -> { openPlaylist = null; selectTab(Tab.PLAYLISTS); true }
        tab == Tab.FOLDERS && folder.isNotEmpty() -> { Sources.current?.let { showFolder(it, folder.substringBeforeLast('/', "")) }; true }
        else -> false
    }

    @Deprecated("Deprecated in Java")
    override fun onBackPressed() {
        if (!goBack()) moveTaskToBack(true)
    }

    // --- Reprodução --------------------------------------------------------------------------

    /** Toca a lista mostrada: a partir de [start], ou do começo / de um ponto sorteado. */
    private fun playShown(start: Row.Track?, shuffle: Boolean?) {
        val c = conn.controller ?: run { toast("O player ainda está iniciando, tente de novo."); return }
        val playable = shownTracks.filter { it.uri != null && !it.missing }
        if (playable.isEmpty()) return
        val items: List<MediaItem> = playable.map { Tracks.item(it.uri!!, it.relPath, it.metaTitle, it.metaArtist, it.metaAlbum) }
        val index = when {
            start != null -> playable.indexOfFirst { it.uri == start.uri }.coerceAtLeast(0)
            shuffle == true -> Random.nextInt(items.size)
            else -> 0
        }
        Engine.queueLabel = shownLabel
        if (shuffle != null) c.shuffleModeEnabled = shuffle
        c.setMediaItems(items, index, 0)
        c.prepare()
        c.play()
        openPlayer()
    }

    private fun openPlayer() = startActivity(Intent(this, PlayerActivity::class.java))

    private fun updateMini(p: Player) {
        val item = p.currentMediaItem
        b.mini.visibility = if (item == null) View.GONE else View.VISIBLE
        b.miniPlay.setImageResource(if (p.isPlaying) R.drawable.ic_pause else R.drawable.ic_play)
        item ?: return
        val uri = Tracks.uriOf(item)
        val md = p.mediaMetadata
        b.miniTitle.text = md.title ?: uri?.let { TagCache.peek(it)?.title } ?: Formats.fileTitle(Tracks.relPathOf(item))
        b.miniArtist.text = md.artist ?: uri?.let { TagCache.peek(it)?.artist } ?: ""
        adapter.playingUri = uri?.toString()
        if (uri != null && uri.toString() != miniUri) {
            miniUri = uri.toString()
            val size = resources.getDimensionPixelSize(R.dimen.mini_cover)
            scope.launch {
                val cover = withContext(Dispatchers.IO) { TagCache.cover(this@MainActivity, uri, size * 2) }
                val back = withContext(Dispatchers.Default) { cover?.let(Backdrop::make) }
                if (miniUri != uri.toString()) return@launch
                if (cover != null) b.miniCover.setImageBitmap(cover) else b.miniCover.setImageDrawable(null)
                Backdrop.crossfade(b.backdrop, Backdrop.drawable(b.backdrop, back))
                if (b.miniTitle.text.isNullOrEmpty() || md.title == null) {
                    TagCache.peek(uri)?.let { b.miniTitle.text = it.title ?: b.miniTitle.text; b.miniArtist.text = it.artist ?: "" }
                }
            }
        }
    }

    private fun startMiniLoop() = scope.launch {
        while (isActive) {
            conn.controller?.let { c ->
                val d = c.duration.takeIf { it > 0 } ?: Tracks.uriOf(c.currentMediaItem)?.let { TagCache.peek(it)?.durationMs } ?: 0
                b.miniProgress.progress = if (d > 0) (c.currentPosition * 1000 / d).toInt() else 0
            }
            delay(1000)
        }
    }

    // --- Ferramentas -------------------------------------------------------------------------

    private fun toggleDecoder() {
        val next = AudioEngine.DecoderPreference.values()[(Engine.preference(this).ordinal + 1) % 2]
        Engine.setPreference(this, next)
        updateDecoderButton()
        log("Ordem dos decodificadores: ${next.label}")
    }

    private fun updateDecoderButton() {
        b.btnDecoder.text = if (Engine.preference(this) == AudioEngine.DecoderPreference.AUTO) "Decodificador: Automático" else "Decodificador: forçar FFmpeg"
    }

    private fun verifyCurrent() {
        val uri = Tracks.uriOf(conn.controller?.currentMediaItem) ?: run { log("Toque numa música primeiro."); return }
        if (busy?.isActive == true) return
        busy = scope.launch {
            val info = withContext(Dispatchers.IO) { TagCache.info(this@MainActivity, uri) }
                ?: run { log("Não consegui ler o formato desta música (só M4A/MP4)."); return@launch }
            for (path in DecodeVerifier.Path.values()) {
                log("Decodificando com ${path.label}…")
                val r = withContext(Dispatchers.Default) { DecodeVerifier.verify({ PfdSource.open(this@MainActivity, uri) }, path, info) }
                if (r.ok) log("${path.label}: MD5 ${r.md5}\n  ${r.decoderName}; ${r.outputDescription}\n  ${r.samplesPerChannel} amostras/canal (esperado ≈${r.expectedSamplesPerChannel}); ${r.decodeMs} ms = ${"%.1f".format(r.realtimeFactor)}× tempo real; limitadas=${r.clipped} inexatas=${r.inexact}")
                else log("${path.label}: não decodificou — ${r.error}")
            }
        }
    }

    private fun runDiagnostics() {
        if (busy?.isActive == true) return
        busy = scope.launch {
            log("Gerando diagnóstico…")
            val text = withContext(Dispatchers.IO) {
                val found = Sources.detect(this@MainActivity)
                DeviceDiagnostics.report(this@MainActivity) + "\n" + StorageProbe.report(this@MainActivity, found)
            }
            log(text)
            val where = withContext(Dispatchers.IO) {
                Reports.save(this@MainActivity, Sources.current, "LiquidPlayer-diagnostico-${Reports.stamp()}.txt", text)
            }
            log("Diagnóstico gravado em: $where")
            toast("Diagnóstico gravado em: $where")
        }
    }

    private fun runFullTest() {
        val root = Sources.current ?: run { log("Nenhum pendrive em uso. Veja \"Formas de leitura\" acima."); return }
        if (busy?.isActive == true) return
        conn.controller?.pause()
        busy = scope.launch {
            log("Teste completo em ${root.label} (${root.kind.label}). Pode levar de 5 a 20 minutos.")
            val where = try { FullTest(this@MainActivity, root) { log(it) }.run() } catch (e: Exception) { log("Teste interrompido: $e"); return@launch }
            log("Relatório gravado em: $where")
            toast("Relatório gravado em: $where")
        }
    }

    // --- Teclas (painel) ---------------------------------------------------------------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action == KeyEvent.ACTION_DOWN && event.keyCode != KeyEvent.KEYCODE_BACK) log("Tecla: " + Engine.recordKey("tela inicial", event))
        return super.dispatchKeyEvent(event)
    }

    // --- Utilidades --------------------------------------------------------------------------

    private fun header(title: String, subtitle: String, back: Boolean) {
        b.txtHeader.text = title
        b.txtSubheader.text = subtitle
        b.btnBack.visibility = if (back) View.VISIBLE else View.GONE
    }

    private fun setPlayButtons(visible: Boolean) {
        val v = if (visible) View.VISIBLE else View.GONE
        b.btnPlayAll.visibility = v
        b.btnShuffleAll.visibility = v
        if (!visible) shownTracks = emptyList()
    }

    private fun showPanel(panel: View) {
        for (v in listOf(b.list, b.txtEmpty, b.progress, b.setupPanel, b.toolsPanel)) v.visibility = if (v === panel) View.VISIBLE else View.GONE
    }

    private fun showRows(rows: List<Row>) {
        adapter.submit(rows)
        b.list.scrollToPosition(0)
        showPanel(b.list)
    }

    private fun showMessage(text: String?, loading: Boolean = false) {
        if (loading) showPanel(b.progress) else { b.txtEmpty.text = text; showPanel(b.txtEmpty) }
    }

    private fun showSetup() {
        header("Pendrive", "não encontrado", back = false)
        setPlayButtons(false)
        val read = StorageVolumes.hasReadPermission(this)
        val all = Build.VERSION.SDK_INT < 30 || Environment.isExternalStorageManager()
        b.setupText.text = buildString {
            appendLine("1. Toque em \"Permitir acesso\" e aceite. ${if (read && all) "(já concedido ✓)" else "(pendente)"}")
            appendLine("2. Se ainda não aparecer, toque em \"Escolher pendrive\". Na tela que abrir, escolha o pendrive, toque em \"Usar esta pasta\" e depois em \"Permitir\". Isso funciona mesmo quando a central bloqueia o acesso direto.")
            append("Se nada funcionar, toque em \"Diagnóstico\": o relatório é gravado na pasta Download da central.")
        }
        showPanel(b.setupPanel)
    }

    private fun log(msg: String) {
        b.txtLog.append(msg + "\n")
        if (tab == Tab.TOOLS) b.toolsPanel.post { b.toolsPanel.fullScroll(View.FOCUS_DOWN) }
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    companion object {
        private const val REQ_READ = 1
        private const val REQ_ACCESS = 2
    }
}
