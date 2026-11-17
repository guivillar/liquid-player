package app.liquidplayer.diagnostics

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.liquidplayer.audioengine.AudioEngine
import app.liquidplayer.audioengine.DecodeVerifier
import app.liquidplayer.library.BaseRoot
import app.liquidplayer.library.Node
import app.liquidplayer.library.PfdSource
import app.liquidplayer.library.Sources
import app.liquidplayer.metadata.AudioFileInfo
import app.liquidplayer.metadata.Mp4Reader
import app.liquidplayer.player.Engine
import app.liquidplayer.usb.StorageProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Teste completo, pensado para rodar na central sem ADB:
 * 1. varre o pendrive e lê o formato real de cada M4A;
 * 2. escolhe um arquivo de cada formato (16/44,1 … 24/192);
 * 3. decodifica cada um inteiro com FFmpeg e com o decodificador do sistema (se houver),
 *    medindo MD5 e velocidade;
 * 4. toca cada um num player de teste, com busca no meio da faixa;
 * 5. grava tudo num relatório de texto no pendrive (ou em Download), para conferir no Mac com
 *    `tools/referencia-alac.py --compara RELATORIO PASTA`.
 */
class FullTest(
    private val context: Context,
    private val root: BaseRoot,
    private val progress: (String) -> Unit,
) {
    private val status = AudioEngine.Status()

    /** Devolve onde o relatório foi gravado. */
    suspend fun run(): String {
        val sb = StringBuilder()
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        sb.appendLine("RELATÓRIO LIQUID PLAYER — TESTE COMPLETO — $stamp")
        sb.appendLine("fonte testada: ${root.kind.label}: ${root.label} (${root.id})")
        sb.appendLine(withContext(Dispatchers.Default) { DeviceDiagnostics.report(context) })
        sb.appendLine(withContext(Dispatchers.IO) { StorageProbe.report(context, Sources.detect(context)) })

        // 1. Varredura
        progress("Lendo os arquivos do pendrive…")
        val scanStart = SystemClock.elapsedRealtime()
        var seen = 0
        val infos = withContext(Dispatchers.IO) {
            scan(context, root) { n -> seen = n; if (n % 50 == 0) progress("Lendo os arquivos do pendrive… $n") }
        }
        val scanMs = SystemClock.elapsedRealtime() - scanStart
        sb.appendLine("\n== Varredura")
        sb.appendLine("${infos.size} arquivos M4A lidos em $scanMs ms (${if (infos.isEmpty()) 0 else scanMs / infos.size} ms/arquivo; $seen arquivos no total)")
        val groups = infos.entries.groupBy { formatKey(it.value) }.toSortedMap()
        groups.forEach { (k, v) -> sb.appendLine("  ${v.size} × $k") }

        // 2-3. Decodificação
        val picks = groups.map { (_, v) -> v.minByOrNull { it.value.durationMs }!! }
        sb.appendLine("\n== Decodificação completa (um arquivo por formato)")
        sb.appendLine("decodificadores ALAC do sistema: ${DecodeVerifier.platformAlacDecoders().ifEmpty { listOf("nenhum") }.joinToString()}")
        for ((i, e) in picks.withIndex()) {
            val (node, info) = e
            for (path in DecodeVerifier.Path.values()) {
                if (path == DecodeVerifier.Path.PLATFORM && info.codec != "alac") continue
                progress("Decodificando ${i + 1}/${picks.size} (${path.label}): ${node.name}")
                val r = withContext(Dispatchers.Default) {
                    try { DecodeVerifier.verify({ PfdSource.open(context, node.uri) }, path, info) } catch (t: Throwable) {
                        DecodeVerifier.Result(path, false, "-", null, "-", 0, 0, 0, 0.0, 0, 0, t.toString())
                    }
                }
                sb.appendLine("-- ${formatKey(info)} | ${path.label} | ${node.relPath}")
                if (r.ok) {
                    sb.appendLine("   decodificador=${r.decoderName} saída=${r.outputDescription}")
                    sb.appendLine("   amostras/canal=${r.samplesPerChannel} esperado≈${r.expectedSamplesPerChannel} tempo=${r.decodeMs} ms velocidade=${"%.1f".format(r.realtimeFactor)}× tempo real")
                    sb.appendLine("   amostras limitadas=${r.clipped} inexatas=${r.inexact}")
                    sb.appendLine("MD5 ${node.relPath} | ${path.label} | ${r.md5}")
                } else {
                    sb.appendLine("   FALHOU: ${r.error}")
                }
            }
        }

        // 4. Reprodução real, num player próprio do teste (o da música fica pausado).
        sb.appendLine("\n== Reprodução no player (Media3)")
        val player = AudioEngine.createPlayer(context, Engine.preference(context), status)
        try {
            for ((i, e) in picks.withIndex()) {
                progress("Tocando ${i + 1}/${picks.size}: ${e.key.name}")
                sb.appendLine(playbackCheck(player, e.key, e.value))
            }
        } finally {
            player.release()
        }

        sb.appendLine("\n== Teclas e botões de mídia recebidos nesta sessão")
        if (Engine.keyLog.isEmpty()) sb.appendLine("(nenhuma tecla recebida)")
        Engine.keyLog.forEach { sb.appendLine("  $it") }

        val name = "LiquidPlayer-relatorio-${Reports.stamp()}.txt"
        return withContext(Dispatchers.IO) { Reports.save(context, root, name, sb.toString()) }
    }

    private suspend fun playbackCheck(player: ExoPlayer, node: Node, info: AudioFileInfo): String {
        status.reset()
        val underrunsBefore = status.underruns
        player.setMediaItem(MediaItem.fromUri(node.uri))
        player.prepare()
        player.play()
        val t0 = SystemClock.elapsedRealtime()
        while (player.playbackState != Player.STATE_READY && status.lastError == null && SystemClock.elapsedRealtime() - t0 < 10_000) delay(50)
        val startupMs = SystemClock.elapsedRealtime() - t0
        delay(4_000)
        val p1 = player.currentPosition
        val target = info.durationMs * 6 / 10
        player.seekTo(target)
        delay(3_000)
        val p2 = player.currentPosition
        player.stop()
        val ok = status.lastError == null && p1 in 2_500..6_000 && p2 >= target + 1_500
        return buildString {
            append("-- ${formatKey(info)} | ${node.name}: ")
            appendLine(if (ok) "OK" else "PROBLEMA")
            appendLine("   início em $startupMs ms; posição após 4 s=$p1 ms; após busca para $target ms e 3 s=$p2 ms")
            appendLine("   decodificador=${status.decoderName ?: "?"}; entrada=${status.inputDescription()}; saída=${status.outputDescription()}")
            appendLine("   underruns=${status.underruns - underrunsBefore}" + (status.lastError?.let { "; ERRO=$it" } ?: ""))
        }
    }

    companion object {
        fun formatKey(i: AudioFileInfo): String =
            if (i.codec == "alac") "ALAC ${i.bitsPerSample}-bit/${"%.1f".format(Locale.US, i.sampleRate / 1000.0)} kHz"
            else "${i.codec.uppercase()} ${"%.1f".format(Locale.US, i.sampleRate / 1000.0)} kHz"

        fun scan(context: Context, root: BaseRoot, limit: Int = 5_000, onCount: (Int) -> Unit = {}): Map<Node, AudioFileInfo> {
            val out = LinkedHashMap<Node, AudioFileInfo>()
            var n = 0
            for (node in root.walkFiles()) {
                if (node.extension != "m4a" && node.extension != "mp4") continue
                if (++n > limit) break
                onCount(n)
                try { out[node] = PfdSource.open(context, node.uri).use { Mp4Reader.read(it) } } catch (_: Exception) {}
            }
            return out
        }
    }
}
