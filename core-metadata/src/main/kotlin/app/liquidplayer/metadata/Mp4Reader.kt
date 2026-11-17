package app.liquidplayer.metadata

import java.io.File
import java.io.IOException
import java.io.RandomAccessFile

/** Fonte de bytes com acesso aleatório (arquivo local, ou descritor do Storage Access Framework). */
interface SeekableSource : AutoCloseable {
    val size: Long
    /** Lê exatamente [len] bytes a partir de [position]; lança [IOException] se o arquivo acabar. */
    fun readFully(position: Long, buffer: ByteArray, offset: Int = 0, len: Int = buffer.size)
}

class FileSource(file: File) : SeekableSource {
    private val raf = RandomAccessFile(file, "r")
    override val size: Long = raf.length()
    override fun readFully(position: Long, buffer: ByteArray, offset: Int, len: Int) {
        raf.seek(position)
        raf.readFully(buffer, offset, len)
    }
    override fun close() = raf.close()
}

/** Capa embutida: guardamos só a posição; os bytes são lidos sob demanda. */
data class EmbeddedPicture(val offset: Long, val length: Int, val mimeType: String)

data class AudioFileInfo(
    /** "alac", "aac" ou o identificador de 4 letras do contêiner (ex.: "mp4a" com outro objeto). */
    val codec: String,
    val sampleRate: Int,
    /** Profundidade de bits do arquivo (ALAC). Nula para codecs com perdas, onde não se aplica. */
    val bitsPerSample: Int?,
    val channels: Int,
    val durationMs: Long,
    /** Taxa média em bits/s: a declarada no arquivo quando plausível, senão estimada pelo tamanho. */
    val averageBitrate: Long,
    val title: String?,
    val artist: String?,
    val album: String?,
    val albumArtist: String?,
    val trackNumber: Int?,
    val trackTotal: Int?,
    val discNumber: Int?,
    val discTotal: Int?,
    val year: String?,
    val genre: String?,
    val compilation: Boolean,
    val picture: EmbeddedPicture?,
    /** Configuração do decodificador: ALACSpecificConfig (24 bytes) ou AudioSpecificConfig do AAC. */
    val codecConfig: ByteArray?,
) {
    val isLossless: Boolean get() = codec == "alac"
    val isHiRes: Boolean get() = isLossless && ((bitsPerSample ?: 16) > 16 || sampleRate > 48_000)
}

class Mp4FormatException(message: String) : IOException(message)

/** Pacotes de áudio na ordem de decodificação. */
class SampleTable(val offsets: LongArray, val sizes: IntArray) {
    val count: Int get() = sizes.size
    val maxSize: Int get() = sizes.maxOrNull() ?: 0
}

/**
 * Leitor mínimo de contêiner ISO/MP4 (M4A): percorre só as caixas necessárias, sem carregar o áudio.
 * Não depende do Android, de modo que roda nos testes do Mac contra arquivos reais.
 */
object Mp4Reader {
    private const val MAX_DEPTH = 12
    private const val MAX_TAG_BYTES = 64 * 1024

    fun read(file: File): AudioFileInfo = FileSource(file).use { read(it) }

    fun read(src: SeekableSource): AudioFileInfo {
        val st = State()
        val head = header(src, 0) ?: throw Mp4FormatException("arquivo vazio")
        if (head.type != "ftyp") throw Mp4FormatException("não é MP4 (primeira caixa: ${head.type})")
        walk(src, 0, src.size, st, 0, parent = "")
        val track = st.audioTrack ?: throw Mp4FormatException("nenhuma faixa de áudio")
        val durationMs = when {
            track.timescale > 0 && track.duration > 0 -> track.duration * 1000 / track.timescale
            st.movieTimescale > 0 -> st.movieDuration * 1000 / st.movieTimescale
            else -> 0L
        }
        return AudioFileInfo(
            codec = track.codec,
            sampleRate = track.sampleRate,
            bitsPerSample = track.bits,
            channels = track.channels,
            durationMs = durationMs,
            // O ALAC costuma declarar a taxa do áudio sem compressão (ex.: 9216 kbps em 24/192).
            // Nesse caso, ou se faltar, estimamos pela relação tamanho do arquivo / duração.
            averageBitrate = track.avgBitrate.takeIf {
                it > 0 && it < track.sampleRate.toLong() * (track.bits ?: 16) * track.channels
            } ?: if (durationMs > 0) src.size * 8_000 / durationMs else 0L,
            title = st.tags["©nam"],
            artist = st.tags["©ART"],
            album = st.tags["©alb"],
            albumArtist = st.tags["aART"],
            trackNumber = st.trackNo, trackTotal = st.trackTotal,
            discNumber = st.discNo, discTotal = st.discTotal,
            year = st.tags["©day"]?.let(::cleanYear),
            genre = st.tags["©gen"],
            compilation = st.compilation,
            picture = st.picture,
            codecConfig = track.cookie,
        )
    }

    fun readPicture(src: SeekableSource, pic: EmbeddedPicture): ByteArray =
        ByteArray(pic.length).also { src.readFully(pic.offset, it) }

    /**
     * Posição e tamanho de cada pacote de áudio da primeira faixa de som (stsz + stsc + stco/co64).
     * Usado pelo verificador de decodificação, que alimenta o decodificador sem passar pelo player.
     */
    fun readSampleTable(src: SeekableSource): SampleTable {
        val st = State()
        walk(src, 0, src.size, st, 0, parent = "")
        val t = st.audioTrack ?: throw Mp4FormatException("nenhuma faixa de áudio")
        val stsz = t.tables["stsz"] ?: throw Mp4FormatException("sem stsz")
        val stsc = t.tables["stsc"] ?: throw Mp4FormatException("sem stsc")
        val chunkBox = t.tables["stco"] ?: t.tables["co64"] ?: throw Mp4FormatException("sem stco/co64")

        val sz = body(src, stsz, Int.MAX_VALUE)
        val fixed = u32(sz, 4).toInt()
        val count = u32(sz, 8).toInt()
        val sizes = IntArray(count) { if (fixed != 0) fixed else u32(sz, 12 + it * 4).toInt() }

        val co = body(src, chunkBox, Int.MAX_VALUE)
        val chunks = u32(co, 4).toInt()
        val is64 = chunkBox.type == "co64"
        val chunkOffsets = LongArray(chunks) { if (is64) u64(co, 8 + it * 8) else u32(co, 8 + it * 4) }

        val sc = body(src, stsc, Int.MAX_VALUE)
        val entries = u32(sc, 4).toInt()
        val firstChunk = IntArray(entries) { u32(sc, 8 + it * 12).toInt() }
        val perChunk = IntArray(entries) { u32(sc, 12 + it * 12).toInt() }

        val offsets = LongArray(count)
        var sample = 0
        for (e in 0 until entries) {
            val last = if (e + 1 < entries) firstChunk[e + 1] - 1 else chunks
            for (c in firstChunk[e]..last) {
                var off = chunkOffsets[c - 1]
                repeat(perChunk[e]) {
                    if (sample < count) { offsets[sample] = off; off += sizes[sample]; sample++ }
                }
            }
        }
        if (sample != count) throw Mp4FormatException("tabela de amostras inconsistente ($sample de $count)")
        return SampleTable(offsets, sizes)
    }

    private val SAMPLE_TABLES = setOf("stsz", "stsc", "stco", "co64")

    // ---------------------------------------------------------------------------------------

    private class Box(val type: String, val start: Long, val headerSize: Int, val size: Long) {
        val bodyStart get() = start + headerSize
        val end get() = start + size
    }

    private class Track {
        var isSound = false
        var timescale = 0L
        var duration = 0L
        var codec = ""
        var sampleRate = 0
        var bits: Int? = null
        var channels = 0
        var avgBitrate = 0L
        var cookie: ByteArray? = null
        val tables = HashMap<String, Box>()
    }

    private class State {
        var movieTimescale = 0L
        var movieDuration = 0L
        var current: Track? = null
        var audioTrack: Track? = null
        val tags = HashMap<String, String>()
        var trackNo: Int? = null; var trackTotal: Int? = null
        var discNo: Int? = null; var discTotal: Int? = null
        var compilation = false
        var picture: EmbeddedPicture? = null
    }

    private val CONTAINERS = setOf("moov", "trak", "mdia", "minf", "stbl", "udta", "ilst")

    private fun header(src: SeekableSource, pos: Long, limit: Long = src.size): Box? {
        if (pos + 8 > limit) return null
        val b = ByteArray(16)
        src.readFully(pos, b, 0, 8)
        var size = u32(b, 0)
        val type = String(b, 4, 4, Charsets.ISO_8859_1)
        var hs = 8
        if (size == 1L) {
            if (pos + 16 > limit) return null
            src.readFully(pos + 8, b, 8, 8)
            size = u64(b, 8); hs = 16
        } else if (size == 0L) {
            size = limit - pos
        }
        if (size < hs || pos + size > limit) {
            // Caixa truncada: aceita até o limite (arquivos cortados ainda podem ter as tags).
            size = limit - pos
            if (size < hs) return null
        }
        return Box(type, pos, hs, size)
    }

    private fun walk(src: SeekableSource, from: Long, to: Long, st: State, depth: Int, parent: String) {
        if (depth > MAX_DEPTH) return
        var pos = from
        while (true) {
            val box = header(src, pos, to) ?: break
            when {
                box.type == "mdat" -> Unit
                box.type == "trak" -> {
                    st.current = Track()
                    walk(src, box.bodyStart, box.end, st, depth + 1, box.type)
                    val t = st.current
                    if (t != null && t.isSound && st.audioTrack == null) st.audioTrack = t
                    st.current = null
                }
                box.type in CONTAINERS -> walk(src, box.bodyStart, box.end, st, depth + 1, box.type)
                box.type == "meta" -> {
                    // Em MP4 "meta" é FullBox (4 bytes de versão/flags); em QuickTime não é.
                    val probe = ByteArray(8)
                    src.readFully(box.bodyStart, probe, 0, minOf(8L, box.size - box.headerSize).toInt())
                    val skip = if (String(probe, 4, 4, Charsets.ISO_8859_1) == "hdlr") 0 else 4
                    walk(src, box.bodyStart + skip, box.end, st, depth + 1, box.type)
                }
                box.type == "mvhd" -> readMvhd(src, box, st)
                box.type == "mdhd" -> st.current?.let { readMdhd(src, box, it) }
                box.type == "hdlr" && parent == "mdia" -> st.current?.let { readHdlr(src, box, it) }
                box.type == "stsd" -> st.current?.let { readStsd(src, box, it) }
                parent == "stbl" && box.type in SAMPLE_TABLES -> st.current?.tables?.put(box.type, box)
                parent == "ilst" -> readIlstItem(src, box, st)
            }
            pos = box.end
            if (pos >= to) break
        }
    }

    private fun body(src: SeekableSource, box: Box, max: Int = MAX_TAG_BYTES): ByteArray {
        val n = minOf(box.size - box.headerSize, max.toLong()).toInt()
        return ByteArray(n).also { if (n > 0) src.readFully(box.bodyStart, it) }
    }

    private fun readMvhd(src: SeekableSource, box: Box, st: State) {
        val b = body(src, box, 32)
        if (b.isEmpty()) return
        if (b[0].toInt() == 1 && b.size >= 32) {
            st.movieTimescale = u32(b, 20); st.movieDuration = u64(b, 24)
        } else if (b.size >= 20) {
            st.movieTimescale = u32(b, 12); st.movieDuration = u32(b, 16)
        }
    }

    private fun readMdhd(src: SeekableSource, box: Box, t: Track) {
        val b = body(src, box, 32)
        if (b.isEmpty()) return
        if (b[0].toInt() == 1 && b.size >= 32) {
            t.timescale = u32(b, 20); t.duration = u64(b, 24)
        } else if (b.size >= 20) {
            t.timescale = u32(b, 12); t.duration = u32(b, 16)
        }
    }

    private fun readHdlr(src: SeekableSource, box: Box, t: Track) {
        val b = body(src, box, 12)
        if (b.size >= 12) t.isSound = String(b, 8, 4, Charsets.ISO_8859_1) == "soun"
    }

    private fun readStsd(src: SeekableSource, box: Box, t: Track) {
        // FullBox(4) + entry_count(4) + primeira entrada.
        val entry = header(src, box.bodyStart + 8, box.end) ?: return
        val b = body(src, entry, 4096)
        if (b.size < 28) return
        t.codec = entry.type
        val version = u16(b, 8)
        t.channels = u16(b, 16)
        val sampleSize = u16(b, 18)
        t.sampleRate = (u32(b, 24) ushr 16).toInt()
        // Tamanho da parte fixa da entrada de áudio (QuickTime v0/v1/v2), a partir do corpo.
        val fixed = when (version) { 1 -> 28 + 16; 2 -> 28 + 36; else -> 28 }
        if (version == 2 && b.size >= 64) {
            // v2: taxa em double (64 bits) e canais em 32 bits.
            t.sampleRate = java.lang.Double.longBitsToDouble(u64(b, 32)).toInt()
            t.channels = u32(b, 40).toInt()
        }
        var p = fixed
        while (p + 8 <= b.size) {
            val sz = u32(b, p).toInt()
            val ty = String(b, p + 4, 4, Charsets.ISO_8859_1)
            if (sz < 8 || p + sz > b.size) break
            if (entry.type == "alac" && ty == "alac" && sz >= 12 + 24) {
                // FullBox(4) + ALACSpecificConfig: frameLength(4) compatibleVersion(1) bitDepth(1)
                // pb(1) mb(1) kb(1) numChannels(1) maxRun(2) maxFrameBytes(4) avgBitRate(4) sampleRate(4)
                val c = p + 12
                t.cookie = b.copyOfRange(c, c + 24)
                t.bits = b[c + 5].toInt() and 0xff
                t.channels = b[c + 9].toInt() and 0xff
                t.avgBitrate = u32(b, c + 16)
                t.sampleRate = u32(b, c + 20).toInt()
                t.codec = "alac"
            } else if (entry.type == "mp4a" && ty == "esds") {
                val (codec, dsi) = parseEsds(b, p + 12, p + sz)
                t.codec = codec
                t.cookie = dsi
            }
            p += sz
        }
        if (t.codec == "alac" && t.bits == null && sampleSize > 0) t.bits = sampleSize
        if (t.codec != "alac") t.bits = null
        // mdhd com timescale = taxa de amostragem é a referência mais confiável para > 65535 Hz.
        if (t.sampleRate <= 0 && t.timescale in 8000..768000) t.sampleRate = t.timescale.toInt()
    }

    /**
     * Lê o ES_Descriptor (ISO 14496-1): tipo do objeto (0x40 = AAC; 0x69/0x6B = MP3) e o
     * DecoderSpecificInfo (para AAC, o AudioSpecificConfig que o decodificador precisa).
     */
    private fun parseEsds(b: ByteArray, from: Int, to: Int): Pair<String, ByteArray?> {
        var p = from
        fun tag(expected: Int): Int? { // devolve o tamanho do descritor e avança p até o conteúdo
            if (p >= to || (b[p].toInt() and 0xff) != expected) return null
            p++
            var len = 0
            repeat(4) {
                if (p >= to) return null
                val c = b[p++].toInt() and 0xff
                len = (len shl 7) or (c and 0x7f)
                if (c and 0x80 == 0) return len
            }
            return len
        }
        if (tag(0x03) == null) return "aac" to null
        if (p + 3 > to) return "aac" to null
        val flags = b[p + 2].toInt() and 0xff
        p += 3
        if (flags and 0x80 != 0) p += 2                                  // streamDependenceFlag
        if (flags and 0x40 != 0 && p < to) p += 1 + (b[p].toInt() and 0xff) // URL_Flag
        if (flags and 0x20 != 0) p += 2                                  // OCRstreamFlag
        if (tag(0x04) == null || p + 13 > to) return "aac" to null
        val codec = when (b[p].toInt() and 0xff) {
            0x40, 0x66, 0x67, 0x68 -> "aac"
            0x69, 0x6B -> "mp3"
            else -> "mp4a"
        }
        p += 13
        val dsiLen = tag(0x05) ?: return codec to null
        if (p + dsiLen > to) return codec to null
        return codec to b.copyOfRange(p, p + dsiLen)
    }

    private fun readIlstItem(src: SeekableSource, item: Box, st: State) {
        var pos = item.bodyStart
        var mean: String? = null
        var name: String? = null
        while (pos + 8 <= item.end) {
            val d = header(src, pos, item.end) ?: break
            when (d.type) {
                "mean" -> mean = String(body(src, d, 512).drop(4).toByteArray(), Charsets.UTF_8)
                "name" -> name = String(body(src, d, 512).drop(4).toByteArray(), Charsets.UTF_8)
                "data" -> {
                    val payloadLen = d.size - d.headerSize - 8
                    if (payloadLen >= 0) {
                        val hdr = ByteArray(8)
                        src.readFully(d.bodyStart, hdr)
                        val kind = (u32(hdr, 0) and 0xFFFFFF).toInt()
                        handleData(src, item.type, kind, d.bodyStart + 8, payloadLen, st, mean, name)
                    }
                    return
                }
            }
            pos = d.end
        }
    }

    private fun handleData(
        src: SeekableSource, key: String, kind: Int, at: Long, len: Long, st: State,
        mean: String?, name: String?,
    ) {
        when (key) {
            "covr" -> if (st.picture == null && len in 1..Int.MAX_VALUE) {
                val mime = when (kind) { 14 -> "image/png"; 27 -> "image/bmp"; else -> sniffImage(src, at) }
                st.picture = EmbeddedPicture(at, len.toInt(), mime)
            }
            "trkn", "disk" -> if (len >= 6) {
                val b = ByteArray(6).also { src.readFully(at, it) }
                val n = u16(b, 2).takeIf { it > 0 }; val total = u16(b, 4).takeIf { it > 0 }
                if (key == "trkn") { st.trackNo = n; st.trackTotal = total } else { st.discNo = n; st.discTotal = total }
            }
            "cpil" -> if (len >= 1) {
                val b = ByteArray(1).also { src.readFully(at, it) }
                st.compilation = b[0].toInt() != 0
            }
            "gnre" -> if (len >= 2 && st.tags["©gen"] == null) {
                val b = ByteArray(2).also { src.readFully(at, it) }
                ID3_GENRES.getOrNull(u16(b, 0) - 1)?.let { st.tags["©gen"] = it }
            }
            "----" -> Unit // Tags livres (iTunNORM etc.) não são usadas.
            else -> if (kind == 1 && len in 1..MAX_TAG_BYTES) {
                val b = ByteArray(len.toInt()).also { src.readFully(at, it) }
                val v = String(b, Charsets.UTF_8).trim().trimEnd('\u0000')
                if (v.isNotEmpty() && st.tags[key] == null) st.tags[key] = v
            }
        }
    }

    private fun sniffImage(src: SeekableSource, at: Long): String {
        val b = ByteArray(4)
        return try {
            src.readFully(at, b)
            when {
                b[0] == 0x89.toByte() && b[1] == 'P'.code.toByte() -> "image/png"
                else -> "image/jpeg"
            }
        } catch (e: IOException) { "image/jpeg" }
    }

    /** "1988\r1988-09-06" (vimos isso na biblioteca) ou "2001-06-12T07:00:00Z" → ano de 4 dígitos. */
    private fun cleanYear(raw: String): String? = Regex("\\d{4}").find(raw)?.value

    private fun u16(b: ByteArray, o: Int) = ((b[o].toInt() and 0xff) shl 8) or (b[o + 1].toInt() and 0xff)
    private fun u32(b: ByteArray, o: Int): Long =
        ((b[o].toLong() and 0xff) shl 24) or ((b[o + 1].toLong() and 0xff) shl 16) or
            ((b[o + 2].toLong() and 0xff) shl 8) or (b[o + 3].toLong() and 0xff)
    private fun u64(b: ByteArray, o: Int): Long = (u32(b, o) shl 32) or u32(b, o + 4)

    private val ID3_GENRES = listOf(
        "Blues", "Classic Rock", "Country", "Dance", "Disco", "Funk", "Grunge", "Hip-Hop", "Jazz",
        "Metal", "New Age", "Oldies", "Other", "Pop", "R&B", "Rap", "Reggae", "Rock", "Techno",
        "Industrial", "Alternative", "Ska", "Death Metal", "Pranks", "Soundtrack", "Euro-Techno",
        "Ambient", "Trip-Hop", "Vocal", "Jazz+Funk", "Fusion", "Trance", "Classical", "Instrumental",
        "Acid", "House", "Game", "Sound Clip", "Gospel", "Noise", "Alternative Rock", "Bass", "Soul",
        "Punk", "Space", "Meditative", "Instrumental Pop", "Instrumental Rock", "Ethnic", "Gothic",
        "Darkwave", "Techno-Industrial", "Electronic", "Pop-Folk", "Eurodance", "Dream",
        "Southern Rock", "Comedy", "Cult", "Gangsta", "Top 40", "Christian Rap", "Pop/Funk", "Jungle",
        "Native American", "Cabaret", "New Wave", "Psychedelic", "Rave", "Showtunes", "Trailer",
        "Lo-Fi", "Tribal", "Acid Punk", "Acid Jazz", "Polka", "Retro", "Musical", "Rock & Roll",
        "Hard Rock",
    )
}
