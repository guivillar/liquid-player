package app.liquidplayer.audioengine

import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaCodecList
import android.media.MediaFormat
import android.os.SystemClock
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.ffmpeg.FfmpegAudioDecoder
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import app.liquidplayer.metadata.AudioFileInfo
import app.liquidplayer.metadata.Mp4Reader
import app.liquidplayer.metadata.SeekableSource
import java.nio.ByteBuffer

/**
 * Decodifica um arquivo inteiro o mais rápido possível, sem tocar, e calcula o MD5 do PCM
 * (ver [PcmHasher]). Mede também a velocidade em relação ao tempo real, o que mostra se a CPU
 * da central dá conta do arquivo (ex.: 24-bit/192 kHz).
 */
object DecodeVerifier {

    enum class Path(val label: String) { FFMPEG("FFmpeg"), PLATFORM("Sistema (MediaCodec)") }

    data class Result(
        val path: Path,
        val ok: Boolean,
        val decoderName: String,
        val md5: String?,
        val outputDescription: String,
        val samplesPerChannel: Long,
        val expectedSamplesPerChannel: Long,
        val decodeMs: Long,
        val realtimeFactor: Double,
        val clipped: Long,
        val inexact: Long,
        val error: String?,
    )

    /** Decodificadores ALAC do aparelho (sistema/fabricante), pela lista de codecs do Android. */
    fun platformAlacDecoders(): List<String> =
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos
            .filter { !it.isEncoder && it.supportedTypes.any { t -> t.equals(MimeTypes.AUDIO_ALAC, true) } }
            .map { it.name }

    /** [open] abre o arquivo (caminho direto ou `content://`); é chamado uma vez por tentativa. */
    fun verify(open: () -> SeekableSource, path: Path, info: AudioFileInfo): Result =
        when (path) {
            Path.FFMPEG -> verifyFfmpeg(open, info)
            Path.PLATFORM -> verifyPlatform(open, info)
        }

    private fun expected(info: AudioFileInfo) = info.durationMs * info.sampleRate / 1000

    private fun fail(path: Path, info: AudioFileInfo, name: String, msg: String) = Result(
        path, false, name, null, "-", 0, expected(info), 0, 0.0, 0, 0, msg,
    )

    // --- FFmpeg ------------------------------------------------------------------------------

    @OptIn(UnstableApi::class)
    private fun verifyFfmpeg(open: () -> SeekableSource, info: AudioFileInfo): Result {
        if (!FfmpegLibrary.isAvailable()) return fail(Path.FFMPEG, info, "FFmpeg", "biblioteca FFmpeg não carregou")
        val cookie = info.codecConfig
        val mime = if (info.codec == "alac") MimeTypes.AUDIO_ALAC else MimeTypes.AUDIO_AAC
        if (info.codec == "alac" && cookie == null) return fail(Path.FFMPEG, info, "FFmpeg", "ALAC sem magic cookie")
        val bits = info.bitsPerSample ?: 16
        open().use { src ->
            val table = Mp4Reader.readSampleTable(src)
            val format = Format.Builder()
                .setSampleMimeType(mime)
                .setChannelCount(info.channels)
                .setSampleRate(info.sampleRate)
                .setInitializationData(cookie?.let { listOf(it) } ?: emptyList())
                .setMaxInputSize(table.maxSize)
                .build()
            val decoder = FfmpegAudioDecoder(format, 16, 16, table.maxSize, /* outputFloat= */ true)
            val hasher = PcmHasher(bits)
            val start = SystemClock.elapsedRealtime()
            var next = 0
            var eosQueued = false
            var outputEncoding = C.ENCODING_INVALID
            try {
                loop@ while (true) {
                    // Entrega todos os pacotes disponíveis.
                    while (!eosQueued) {
                        val inBuf: DecoderInputBuffer = decoder.dequeueInputBuffer() ?: break
                        if (next < table.count) {
                            val size = table.sizes[next]
                            inBuf.ensureSpaceForWrite(size)
                            val tmp = ByteArray(size)
                            src.readFully(table.offsets[next], tmp)
                            inBuf.data!!.put(tmp)
                            inBuf.flip()
                            inBuf.timeUs = next.toLong()
                            next++
                        } else {
                            inBuf.setFlags(C.BUFFER_FLAG_END_OF_STREAM)
                            eosQueued = true
                        }
                        decoder.queueInputBuffer(inBuf)
                    }
                    // Recolhe a saída.
                    var gotOutput = false
                    while (true) {
                        val out = decoder.dequeueOutputBuffer() ?: break
                        gotOutput = true
                        if (out.isEndOfStream) { out.release(); break@loop }
                        if (!out.shouldBeSkipped) {
                            outputEncoding = decoder.encoding
                            val data: ByteBuffer = out.data!!
                            if (outputEncoding == C.ENCODING_PCM_FLOAT) hasher.updateFloat(data) else hasher.updatePcm16(data)
                        }
                        out.release()
                    }
                    if (!gotOutput) Thread.sleep(1)
                }
            } catch (e: Exception) {
                return fail(Path.FFMPEG, info, "FFmpeg ${FfmpegLibrary.getVersion()}", e.toString())
            } finally {
                decoder.release()
            }
            val ms = SystemClock.elapsedRealtime() - start
            val perChannel = hasher.samples / info.channels.coerceAtLeast(1)
            val enc = if (outputEncoding == C.ENCODING_PCM_FLOAT) "PCM float 32-bit" else "PCM 16-bit"
            return Result(
                Path.FFMPEG, true, "FFmpeg ${FfmpegLibrary.getVersion()} (${info.codec})", hasher.hex(),
                "$enc, ${decoder.sampleRate} Hz, ${decoder.channelCount} canais",
                perChannel, expected(info), ms,
                if (ms > 0) info.durationMs.toDouble() / ms else 0.0, hasher.clipped, hasher.inexact, null,
            )
        }
    }

    // --- Decodificador do sistema --------------------------------------------------------------

    private fun verifyPlatform(open: () -> SeekableSource, info: AudioFileInfo): Result {
        val names = platformAlacDecoders()
        if (info.codec != "alac") return fail(Path.PLATFORM, info, "-", "arquivo não é ALAC")
        if (names.isEmpty()) return fail(Path.PLATFORM, info, "-", "o sistema não declara decodificador ALAC")
        val cookie = info.codecConfig ?: return fail(Path.PLATFORM, info, "-", "ALAC sem magic cookie")
        // Alguns decodificadores esperam só o ALACSpecificConfig (24 bytes); outros, a caixa "alac"
        // completa (36 bytes). Tentamos as duas formas com cada decodificador declarado.
        val atom = ByteBuffer.allocate(36).putInt(36).putInt(0x616c6163).putInt(0).put(cookie).array()
        var last: Result? = null
        for (name in names) for (csd in listOf(cookie, atom)) {
            val r = runMediaCodec(open, info, name, csd)
            if (r.ok) return r
            last = r
        }
        return last!!
    }

    private fun runMediaCodec(open: () -> SeekableSource, info: AudioFileInfo, name: String, csd: ByteArray): Result {
        val bits = info.bitsPerSample ?: 16
        val hasher = PcmHasher(bits)
        var codec: MediaCodec? = null
        val start = SystemClock.elapsedRealtime()
        var outDesc = "-"
        try {
            open().use { src ->
                val table = Mp4Reader.readSampleTable(src)
                val fmt = MediaFormat.createAudioFormat(MimeTypes.AUDIO_ALAC, info.sampleRate, info.channels).apply {
                    setByteBuffer("csd-0", ByteBuffer.wrap(csd))
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, table.maxSize)
                    setInteger(MediaFormat.KEY_PCM_ENCODING, AudioFormat.ENCODING_PCM_FLOAT)
                }
                codec = MediaCodec.createByCodecName(name).also { it.configure(fmt, null, null, 0); it.start() }
                val c = codec!!
                val bi = MediaCodec.BufferInfo()
                var next = 0
                var eos = false
                var encoding = AudioFormat.ENCODING_PCM_16BIT
                while (true) {
                    if (!eos) {
                        val i = c.dequeueInputBuffer(10_000)
                        if (i >= 0) {
                            val buf = c.getInputBuffer(i)!!
                            if (next < table.count) {
                                val tmp = ByteArray(table.sizes[next]); src.readFully(table.offsets[next], tmp)
                                buf.clear(); buf.put(tmp)
                                c.queueInputBuffer(i, 0, tmp.size, next.toLong(), 0); next++
                            } else {
                                c.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); eos = true
                            }
                        }
                    }
                    val o = c.dequeueOutputBuffer(bi, 10_000)
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                        val of = c.outputFormat
                        encoding = if (of.containsKey(MediaFormat.KEY_PCM_ENCODING)) of.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                        outDesc = (if (encoding == AudioFormat.ENCODING_PCM_FLOAT) "PCM float 32-bit" else "PCM 16-bit") +
                            ", ${of.getInteger(MediaFormat.KEY_SAMPLE_RATE)} Hz, ${of.getInteger(MediaFormat.KEY_CHANNEL_COUNT)} canais"
                    } else if (o >= 0) {
                        val ob = c.getOutputBuffer(o)!!
                        ob.position(bi.offset); ob.limit(bi.offset + bi.size)
                        if (encoding == AudioFormat.ENCODING_PCM_FLOAT) hasher.updateFloat(ob) else hasher.updatePcm16(ob)
                        c.releaseOutputBuffer(o, false)
                        if (bi.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
                    }
                }
            }
        } catch (e: Exception) {
            return fail(Path.PLATFORM, info, name, "${csd.size} bytes de csd: $e")
        } finally {
            try { codec?.stop() } catch (_: Exception) {}
            codec?.release()
        }
        val ms = SystemClock.elapsedRealtime() - start
        return Result(
            Path.PLATFORM, true, name, hasher.hex(), outDesc,
            hasher.samples / info.channels.coerceAtLeast(1), expected(info), ms,
            if (ms > 0) info.durationMs.toDouble() / ms else 0.0, hasher.clipped, hasher.inexact, null,
        )
    }
}
