package app.liquidplayer.playlist

import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset
import java.nio.charset.CodingErrorAction
import java.text.Normalizer

/** Uma linha de música da playlist, como está escrita no arquivo. */
data class M3uEntry(
    /** Caminho como aparece no arquivo (relativo, absoluto, com `\` ou `file://`). */
    val path: String,
    /** Duração do `#EXTINF` em segundos; nula se ausente ou -1. */
    val durationSec: Int?,
    /** Texto do `#EXTINF` depois da vírgula (normalmente "Artista - Título"). */
    val display: String?,
) {
    /** Artista e título separados pelo primeiro " - " do `#EXTINF`, se houver. */
    val artist: String? get() = display?.takeIf { it.contains(" - ") }?.substringBefore(" - ")?.trim()?.ifEmpty { null }
    val title: String? get() = (display?.takeIf { it.contains(" - ") }?.substringAfter(" - ") ?: display)?.trim()?.ifEmpty { null }
}

/**
 * Leitura e escrita de playlists M3U/M3U8, sem Android, para rodar nos testes do Mac.
 *
 * Os caminhos são resolvidos em relação à **raiz da biblioteca** (o pendrive), nunca a um caminho
 * absoluto do aparelho: [candidates] gera, em ordem de preferência, os caminhos relativos a tentar.
 */
object M3u {

    private val WINDOWS_1252: Charset = Charset.forName("windows-1252")

    /** UTF-8 (com ou sem BOM); se o arquivo não for UTF-8 válido, Windows-1252 (M3U antigos). */
    fun decode(bytes: ByteArray): String {
        if (bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte()) {
            return String(bytes, 3, bytes.size - 3, Charsets.UTF_8)
        }
        return try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (e: CharacterCodingException) {
            String(bytes, WINDOWS_1252)
        }
    }

    fun parse(text: String): List<M3uEntry> {
        val out = ArrayList<M3uEntry>()
        var duration: Int? = null
        var display: String? = null
        for (raw in text.lineSequence()) {
            val line = raw.trim().trimStart('\uFEFF')
            if (line.isEmpty()) continue
            if (line.startsWith("#")) {
                if (line.startsWith("#EXTINF:", ignoreCase = true)) {
                    val body = line.substring(8)
                    val comma = body.indexOf(',')
                    val head = if (comma >= 0) body.substring(0, comma) else body
                    duration = head.trim().split(' ', '\t').firstOrNull()?.toDoubleOrNull()?.toInt()?.takeIf { it >= 0 }
                    display = if (comma >= 0) body.substring(comma + 1).trim().ifEmpty { null } else null
                }
                continue
            }
            out += M3uEntry(line, duration, display)
            duration = null
            display = null
        }
        return out
    }

    /** Gera um M3U8 (UTF-8, CRLF) com caminhos relativos à pasta da playlist. */
    fun write(entries: List<M3uEntry>): String = buildString {
        append("#EXTM3U\r\n")
        for (e in entries) {
            if (e.durationSec != null || e.display != null) {
                append("#EXTINF:").append(e.durationSec ?: -1).append(',').append(e.display ?: "").append("\r\n")
            }
            append(e.path).append("\r\n")
        }
    }

    /**
     * Caminhos relativos à raiz da biblioteca a tentar para [entryPath], do mais provável ao menos.
     * [playlistDir] é a pasta da playlist relativa à raiz ("" para a raiz).
     *
     * - relativo: resolvido a partir da pasta da playlist (com `.` e `..`), depois a partir da raiz;
     * - absoluto (`/storage/XXXX/...`, `E:\...`, `file:///...`): sufixos do caminho, do mais longo
     *   ao mais curto, com pelo menos pasta + arquivo, porque o ponto de montagem muda de aparelho
     *   para aparelho.
     */
    fun candidates(entryPath: String, playlistDir: String): List<String> {
        var p = entryPath.trim()
        var absolute = false
        if (p.startsWith("file:", ignoreCase = true)) {
            p = percentDecode(p.substring(5))
            p = p.removePrefix("//localhost").let { if (it.startsWith("//")) it.substring(2).let { r -> r.substring(r.indexOf('/').coerceAtLeast(0)) } else it }
            absolute = true
        }
        p = p.replace('\\', '/')
        if (Regex("^[A-Za-z]:/").containsMatchIn(p)) { p = p.substring(2); absolute = true }
        if (p.startsWith("/")) absolute = true
        val segments = p.split('/').filter { it.isNotEmpty() && it != "." }

        val out = LinkedHashSet<String>()
        if (absolute) {
            val clean = normalize(segments) ?: return emptyList()
            val minSegments = if (clean.size >= 2) 2 else 1
            for (i in 0..clean.size - minSegments) out += clean.subList(i, clean.size).joinToString("/")
        } else {
            val base = playlistDir.split('/').filter { it.isNotEmpty() }
            normalize(base + segments)?.let { out += it.joinToString("/") }
            if (base.isNotEmpty()) normalize(segments)?.let { out += it.joinToString("/") }
        }
        return out.filter { it.isNotEmpty() }
    }

    /** Chave de comparação tolerante: NFC (o macOS grava nomes em NFD) e sem diferença de caixa. */
    fun matchKey(name: String): String = Normalizer.normalize(name, Normalizer.Form.NFC).lowercase()

    private fun normalize(segments: List<String>): List<String>? {
        val out = ArrayList<String>()
        for (s in segments) {
            when (s) {
                "", "." -> {}
                ".." -> if (out.isEmpty()) return null else out.removeAt(out.size - 1)
                else -> out += s
            }
        }
        return out
    }

    private fun percentDecode(s: String): String {
        if (!s.contains('%')) return s
        val bytes = java.io.ByteArrayOutputStream()
        var i = 0
        while (i < s.length) {
            val c = s[i]
            if (c == '%' && i + 2 < s.length) {
                val v = s.substring(i + 1, i + 3).toIntOrNull(16)
                if (v != null) { bytes.write(v); i += 3; continue }
            }
            bytes.write(c.toString().toByteArray(Charsets.UTF_8))
            i++
        }
        return String(bytes.toByteArray(), Charsets.UTF_8)
    }
}
