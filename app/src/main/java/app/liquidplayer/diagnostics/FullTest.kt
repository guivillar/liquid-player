package app.liquidplayer.diagnostics

import android.content.Context
import android.os.SystemClock
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.liquidplayer.audioengine.AudioEngine
import app.liquidplayer.audioengine.DecodeVerifier
import app.liquidplayer.metadata.AudioFileInfo
import app.liquidplayer.metadata.Mp4Reader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Teste completo da Etapa 3, pensado para rodar na central sem ADB:
 * 1. varre a pasta escolhida e lê o formato real de cada M4A;
 * 2. escolhe um arquivo de cada formato (16/44,1 … 24/192);
 * 3. decodifica cada um inteiro com FFmpeg e com o decodificador do sistema (se houver),
 *    medindo MD5 e velocidade;
 * 4. toca cada um no player real, com busca no meio da faixa;
 * 5. grava tudo num relatório de texto na própria pasta (o pendrive), para conferir no Mac com
 *    `tools/referencia-alac.py --compara RELATORIO PASTA`.
 */
class FullTest(
    private val context: Context,
    private val root: File,
    private val player: ExoPlayer,
    private val status: AudioEngine.Status,
    private val progress: (String) -> Unit,
) {
    suspend fun run(keyLog: List<String>): File {
        val sb = StringBuilder()
        val stamp = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
        sb.appendLine("RELATÓRIO LIQUID PLAYER — ETAPA 3 — $stamp")
        sb.appendLine("pasta testada: $root")
        sb.appendLine(withContext(Dispatchers.Default) { DeviceDiagnostics.report(context) })

        // 1. Varredura
        progress("Lendo os arquivos da pasta…")
        val scanStart = SystemClock.elapsedRealtime()
        val infos = withContext(Dispatchers.IO) { scan(root) }
        val scanMs = SystemClock.elapsedRealtime() - scanStart
        sb.appendLine("\n== Varredura")
        sb.appendLine("${infos.size} arquivos M4A lidos em ${scanMs} ms (${if (infos.isEmpty()) 0 else scanMs / infos.size} ms/arquivo)")
        val groups = infos.entries.groupBy { formatKey(it.value) }.toSortedMap()
        groups.forEach { (k, v) -> sb.appendLine("  ${v.size} × $k") }

        // 2-3. Decodificação
        val picks = groups.map { (_, v) -> v.minByOrNull { it.value.durationMs }!! }
        sb.appendLine("\n== Decodificação completa (um arquivo por formato)")
        sb.appendLine("decodificadores ALAC do sistema: ${DecodeVerifier.platformAlacDecoders().ifEmpty { listOf("nenhum") }.joinToString()}")
        for ((i, e) in picks.withIndex()) {
            val (file, info) = e
            val rel = file.relativeTo(root).path
            for (path in DecodeVerifier.Path.values()) {
                if (path == DecodeVerifier.Path.PLATFORM && info.codec != "alac") continue
                progress("Decodificando ${i + 1}/${picks.size} (${path.label}): ${file.name}")
                val r = withContext(Dispatchers.Default) {
                    try { DecodeVerifier.verify(file, path, info) } catch (t: Throwable) {
                        DecodeVerifier.Result(path, false, "-", null, "-", 0, 0, 0, 0.0, 0, 0, t.toString())
                    }
                }
                sb.appendLine("-- ${formatKey(info)} | ${path.label} | $rel")
                if (r.ok) {
                    sb.appendLine("   decodificador=${r.decoderName} saída=${r.outputDescription}")
                    sb.appendLine("   amostras/canal=${r.samplesPerChannel} esperado≈${r.expectedSamplesPerChannel} tempo=${r.decodeMs} ms velocidade=${"%.1f".format(r.realtimeFactor)}× tempo real")
                    sb.appendLine("   amostras limitadas=${r.clipped} inexatas=${r.inexact}")
                    sb.appendLine("MD5 $rel | ${path.label} | ${r.md5}")
                } else {
                    sb.appendLine("   FALHOU: ${r.error}")
                }
            }
        }

        // 4. Reprodução real
        sb.appendLine("\n== Reprodução no player (Media3)")
        for ((i, e) in picks.withIndex()) {
            val (file, info) = e
            progress("Tocando ${i + 1}/${picks.size}: ${file.name}")
            sb.appendLine(playbackCheck(file, info))
        }
        player.stop()

        sb.appendLine("\n== Teclas e botões de mídia recebidos nesta sessão")
        if (keyLog.isEmpty()) sb.appendLine("(nenhum — aperte os botões do volante com o app aberto e gere o relatório de novo)")
        keyLog.forEach { sb.appendLine("  $it") }

        // 5. Gravação
        val name = "LiquidPlayer-relatorio-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".txt"
        return withContext(Dispatchers.IO) {
            val target = File(root, name)
            try { target.writeText(sb.toString()); target } catch (e: Exception) {
                val fallback = File(context.getExternalFilesDir(null), name)
                fallback.writeText(sb.toString() + "\n(não foi possível gravar em $root: $e)\n")
                fallback
            }
        }
    }

    private suspend fun playbackCheck(file: File, info: AudioFileInfo): String {
        status.decoderName = null; status.output = null; status.lastError = null
        val underrunsBefore = status.underruns
        player.setMediaItem(MediaItem.fromUri(android.net.Uri.fromFile(file)))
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
        val ok = status.lastError == null && p1 in 2_500..6_000 && p2 >= target + 1_500
        return buildString {
            append("-- ${formatKey(info)} | ${file.name}: ")
            appendLine(if (ok) "OK" else "PROBLEMA")
            appendLine("   início em ${startupMs} ms; posição após 4 s=${p1} ms; após busca para ${target} ms e 3 s=${p2} ms")
            appendLine("   decodificador=${status.decoderName ?: "?"}; entrada=${status.inputDescription()}; saída=${status.outputDescription()}")
            appendLine("   underruns=${status.underruns - underrunsBefore}" + (status.lastError?.let { "; ERRO=$it" } ?: ""))
        }
    }

    companion object {
        fun formatKey(i: AudioFileInfo): String =
            if (i.codec == "alac") "ALAC ${i.bitsPerSample}-bit/${"%.1f".format(Locale.US, i.sampleRate / 1000.0)} kHz"
            else "${i.codec.uppercase()} ${"%.1f".format(Locale.US, i.sampleRate / 1000.0)} kHz"

        fun scan(root: File, limit: Int = 5_000): Map<File, AudioFileInfo> {
            val out = LinkedHashMap<File, AudioFileInfo>()
            root.walkTopDown()
                .onEnter { !it.name.startsWith(".") && it.name != "LOST.DIR" }
                .filter { it.isFile && !it.name.startsWith(".") && it.extension.equals("m4a", true) }
                .take(limit)
                .forEach { f -> try { out[f] = Mp4Reader.read(f) } catch (_: Exception) {} }
            return out
        }
    }
}
