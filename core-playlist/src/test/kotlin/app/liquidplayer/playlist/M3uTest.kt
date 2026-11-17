package app.liquidplayer.playlist

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.io.File

class M3uTest {

    @Test fun leFormatoDoPendrive() {
        val text = "#EXTM3U\r\n#EXTINF:200,Finch - Letters to You\r\nFinch/What It Is to Burn/02 Letters to You.m4a\r\n" +
            "#EXTINF:232,Escape the Fate - Not Good Enough for Truth in Cliche'\r\nEscape the Fate/Dying Is Your Latest Fashion/03 Not Good.m4a\r\n"
        val e = M3u.parse(text)
        assertEquals(2, e.size)
        assertEquals("Finch/What It Is to Burn/02 Letters to You.m4a", e[0].path)
        assertEquals(200, e[0].durationSec)
        assertEquals("Finch", e[0].artist)
        assertEquals("Letters to You", e[0].title)
        assertEquals("Not Good Enough for Truth in Cliche'", e[1].title)
    }

    @Test fun semExtinfEDuracaoNegativa() {
        val e = M3u.parse("a.m4a\n#EXTINF:-1,Só título\nb.m4a\n#EXTINF:-1 tvg-id=\"x\",Rádio\nc.m4a")
        assertNull(e[0].durationSec); assertNull(e[0].display)
        assertNull(e[1].durationSec); assertEquals("Só título", e[1].title); assertNull(e[1].artist)
        assertEquals("Rádio", e[2].display)
    }

    @Test fun decodificaUtf8ComBomEWindows1252() {
        val bom = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "Ação/é.m4a".toByteArray(Charsets.UTF_8)
        assertEquals("Ação/é.m4a", M3u.decode(bom))
        val cp1252 = "Café/Não.m4a".toByteArray(charset("windows-1252"))
        assertEquals("Café/Não.m4a", M3u.decode(cp1252))
        assertEquals("Café/Não.m4a", M3u.decode("Café/Não.m4a".toByteArray(Charsets.UTF_8)))
    }

    @Test fun caminhosRelativos() {
        assertEquals(listOf("A/B/c.m4a"), M3u.candidates("A/B/c.m4a", ""))
        assertEquals(listOf("A/B/c.m4a"), M3u.candidates("./A\\B\\c.m4a", ""))
        assertEquals(listOf("Playlists/A/c.m4a", "A/c.m4a"), M3u.candidates("A/c.m4a", "Playlists"))
        assertEquals(listOf("A/c.m4a"), M3u.candidates("../A/c.m4a", "Playlists"))
        assertEquals(emptyList<String>(), M3u.candidates("../../c.m4a", "Playlists"))
    }

    @Test fun caminhosAbsolutosViramSufixos() {
        assertEquals(
            listOf("storage/1234-ABCD/A/B/c.m4a", "1234-ABCD/A/B/c.m4a", "A/B/c.m4a", "B/c.m4a"),
            M3u.candidates("/storage/1234-ABCD/A/B/c.m4a", "qualquer"),
        )
        assertEquals(listOf("Musica/A/c.m4a", "A/c.m4a"), M3u.candidates("E:\\Musica\\A\\c.m4a", ""))
        assertEquals(listOf("storage/X/A b/c d.m4a", "X/A b/c d.m4a", "A b/c d.m4a"), M3u.candidates("file:///storage/X/A%20b/c%20d.m4a", ""))
        assertEquals(listOf("mnt/Ação/c.m4a", "Ação/c.m4a"), M3u.candidates("file:///mnt/A%C3%A7%C3%A3o/c.m4a", ""))
    }

    @Test fun chaveDeComparacaoIgnoraNfdECaixa() {
        val nfd = java.text.Normalizer.normalize("Ação", java.text.Normalizer.Form.NFD)
        assertEquals(M3u.matchKey("AÇÃO"), M3u.matchKey(nfd))
    }

    @Test fun escreveEReleIgual() {
        val entries = listOf(M3uEntry("A/1.m4a", 200, "X - Um"), M3uEntry("B/2.m4a", null, null))
        val back = M3u.parse(M3u.write(entries))
        assertEquals(entries[0], back[0])
        assertEquals("B/2.m4a", back[1].path)
    }

    /** Com `PLAYLISTS_DIR` (ex.: /Volumes/MUSICAS), confere que toda entrada das playlists existe. */
    @Test fun playlistsReaisResolvem() {
        val dir = System.getProperty("playlistsDir")?.let(::File)?.takeIf { it.isDirectory } ?: return
        val files = dir.listFiles { f -> f.extension.lowercase() in setOf("m3u", "m3u8") && !f.name.startsWith("._") }!!
        var total = 0
        val missing = ArrayList<String>()
        for (pl in files) for (e in M3u.parse(M3u.decode(pl.readBytes()))) {
            total++
            if (M3u.candidates(e.path, "").none { File(dir, it).isFile }) missing += "${pl.name}: ${e.path}"
        }
        println("playlists=${files.size} entradas=$total ausentes=${missing.size}")
        missing.take(20).forEach { println("  ausente: $it") }
        assertEquals(emptyList<String>(), missing)
    }
}
