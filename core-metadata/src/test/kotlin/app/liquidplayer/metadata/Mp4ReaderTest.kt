package app.liquidplayer.metadata

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File

class Mp4ReaderTest {

    // --- Arquivo sintético mínimo -------------------------------------------------------------

    private fun box(type: String, vararg children: ByteArray): ByteArray {
        val payload = children.fold(ByteArray(0)) { acc, b -> acc + b }
        val out = ByteArrayOutputStream()
        DataOutputStream(out).apply { writeInt(8 + payload.size); writeBytes(type); write(payload) }
        return out.toByteArray()
    }

    private fun bytes(block: DataOutputStream.() -> Unit): ByteArray =
        ByteArrayOutputStream().also { DataOutputStream(it).block() }.toByteArray()

    private fun dataText(key: String, value: String) =
        box(key, box("data", bytes { writeInt(1); writeInt(0) }, value.toByteArray(Charsets.UTF_8)))

    private fun alacFile(sampleRate: Int, bits: Int, durationSamples: Long, withCover: Boolean): ByteArray {
        val alacCookie = bytes {
            writeInt(0) // FullBox
            writeInt(4096); writeByte(0); writeByte(bits); writeByte(40); writeByte(10); writeByte(14)
            writeByte(2); writeShort(255); writeInt(0); writeInt(5_426_381); writeInt(sampleRate)
        }
        val entry = box(
            "alac",
            bytes {
                write(ByteArray(6)); writeShort(1) // reservado + data reference index
                writeShort(0); writeShort(0); writeInt(0) // versão, revisão, fornecedor
                writeShort(2); writeShort(bits); writeShort(0); writeShort(0)
                writeInt((sampleRate and 0xffff) shl 16) // 16.16 — transborda acima de 65535 Hz
            },
            box("alac", alacCookie),
        )
        val stsd = box("stsd", bytes { writeInt(0); writeInt(1) }, entry)
        val mdhd = box("mdhd", bytes {
            writeInt(0); writeInt(0); writeInt(0); writeInt(sampleRate); writeInt(durationSamples.toInt())
            writeInt(0)
        })
        val hdlr = box("hdlr", bytes { writeInt(0); writeInt(0); writeBytes("soun"); write(ByteArray(12)) })
        val trak = box("trak", box("mdia", mdhd, hdlr, box("minf", box("stbl", stsd))))
        val items = mutableListOf(
            dataText("©nam", "Wish You Were Here"),
            dataText("©ART", "Pink Floyd"),
            dataText("©alb", "Wish You Were Here"),
            dataText("©day", "1975\r1975-09-12"),
            box("trkn", box("data", bytes { writeInt(0); writeInt(0); writeShort(0); writeShort(4); writeShort(5); writeShort(0) })),
        )
        if (withCover) {
            items += box("covr", box("data", bytes { writeInt(13); writeInt(0) },
                byteArrayOf(0xFF.toByte(), 0xD8.toByte(), 0xFF.toByte(), 0xE0.toByte(), 1, 2, 3)))
        }
        val meta = box("meta", bytes { writeInt(0) },
            box("hdlr", bytes { writeInt(0); writeInt(0); writeBytes("mdir"); write(ByteArray(12)) }),
            box("ilst", *items.toTypedArray()))
        val moov = box("moov", trak, box("udta", meta))
        return box("ftyp", bytes { writeBytes("M4A "); writeInt(0) }) + moov + box("mdat", ByteArray(16))
    }

    private fun write(bytes: ByteArray): File =
        File.createTempFile("alac", ".m4a").apply { deleteOnExit(); writeBytes(bytes) }

    @Test fun lesAlac24bit192kHz() {
        val f = write(alacFile(192_000, 24, 192_000L * 338, withCover = true))
        val info = Mp4Reader.read(f)
        assertEquals("alac", info.codec)
        assertEquals(192_000, info.sampleRate)
        assertEquals(24, info.bitsPerSample)
        assertEquals(2, info.channels)
        assertEquals(338_000, info.durationMs)
        assertEquals("Wish You Were Here", info.title)
        assertEquals("Pink Floyd", info.artist)
        assertEquals("1975", info.year)
        assertEquals(4, info.trackNumber); assertEquals(5, info.trackTotal)
        assertTrue(info.isLossless); assertTrue(info.isHiRes)
        val pic = assertNotNull(info.picture).let { info.picture!! }
        assertEquals("image/jpeg", pic.mimeType)
        assertEquals(7, FileSource(f).use { Mp4Reader.readPicture(it, pic) }.size)
    }

    @Test fun lesAlac16bitSemCapa() {
        val info = Mp4Reader.read(write(alacFile(44_100, 16, 44_100L * 60, withCover = false)))
        assertEquals(44_100, info.sampleRate)
        assertEquals(16, info.bitsPerSample)
        assertTrue(!info.isHiRes)
        assertNull(info.picture)
    }

    @Test(expected = Mp4FormatException::class) fun rejeitaArquivoQueNaoEMp4() {
        Mp4Reader.read(write("ID3 isto é um mp3".toByteArray()))
    }

    // --- Músicas reais (opcional) ------------------------------------------------------------
    // MUSIC_SAMPLES=/Volumes/MUSICAS ./gradlew :core-metadata:test
    // Compara cada arquivo com o afinfo do macOS (decodificador da Apple).

    @Test fun comparaComAfinfoNasMusicasReais() {
        val dir = System.getProperty("musicSamples")?.let(::File)
        assumeTrue("defina MUSIC_SAMPLES para rodar", dir != null && dir.isDirectory)
        assumeTrue(File("/usr/bin/afinfo").exists())
        val files = dir!!.walkTopDown().filter { it.isFile && it.extension.equals("m4a", true) && !it.name.startsWith(".") }.toList()
        assumeTrue(files.isNotEmpty())
        val failures = mutableListOf<String>()
        val byFormat = sortedMapOf<String, Int>()
        for (f in files) {
            // Arquivos temporários de um download em andamento podem sumir no meio da varredura.
            val info = try { Mp4Reader.read(f) } catch (e: Exception) {
                if (f.exists()) failures += "${f.path}: ${e.message}"
                continue
            }
            val af = ProcessBuilder("/usr/bin/afinfo", f.path).redirectErrorStream(true).start()
                .inputStream.bufferedReader().readText()
            val m = Regex("""(\d+) ch,\s+(\d+) Hz, '?(\w+)'?""").find(af)
            val dur = Regex("""estimated duration: ([\d.]+) sec""").find(af)?.groupValues?.get(1)?.toDouble()
            val bits = Regex("""from (\d+)-bit source""").find(af)?.groupValues?.get(1)?.toInt()
            if (m == null || dur == null) { failures += "${f.path}: afinfo sem formato"; continue }
            val (ch, hz, codec) = m.destructured
            val expectCodec = if (codec == "alac") "alac" else "aac"
            val problems = buildList {
                if (info.codec != expectCodec) add("codec ${info.codec}≠$codec")
                if (info.sampleRate != hz.toInt()) add("taxa ${info.sampleRate}≠$hz")
                if (info.channels != ch.toInt()) add("canais ${info.channels}≠$ch")
                if (bits != null && info.isLossless && info.bitsPerSample != bits) add("bits ${info.bitsPerSample}≠$bits")
                if (kotlin.math.abs(info.durationMs / 1000.0 - dur) > 1.0) add("duração ${info.durationMs}ms≠${dur}s")
                if (info.title.isNullOrBlank() && info.isLossless) add("sem título")
                val packets = Regex("""audio packets: (\d+)""").find(af)?.groupValues?.get(1)?.toInt()
                val audioBytes = Regex("""audio bytes: (\d+)""").find(af)?.groupValues?.get(1)?.toLong()
                val table = FileSource(f).use { Mp4Reader.readSampleTable(it) }
                if (packets != null && table.count != packets) add("pacotes ${table.count}≠$packets")
                if (audioBytes != null && table.sizes.sumOf { it.toLong() } != audioBytes) add("bytes de áudio ≠ $audioBytes")
                if (table.offsets.indices.any { table.offsets[it] + table.sizes[it] > f.length() }) add("pacote fora do arquivo")
            }
            if (problems.isNotEmpty()) failures += "${f.path}: ${problems.joinToString()}"
            val key = "${info.codec} ${info.bitsPerSample ?: "-"}bit ${info.sampleRate}Hz"
            byFormat[key] = (byFormat[key] ?: 0) + 1
        }
        println("Arquivos verificados: ${files.size}")
        byFormat.forEach { (k, v) -> println("  $v × $k") }
        failures.take(30).forEach { println("FALHA $it") }
        assertTrue("${failures.size} divergências (ver saída)", failures.isEmpty())
    }
}
