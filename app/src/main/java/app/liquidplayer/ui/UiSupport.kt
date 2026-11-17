package app.liquidplayer.ui

import android.content.ComponentName
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Outline
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.TransitionDrawable
import android.net.Uri
import android.util.AttributeSet
import android.util.LruCache
import android.view.View
import android.view.ViewOutlineProvider
import android.widget.ImageView
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.AppCompatImageView
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import app.liquidplayer.background.PlaybackService
import app.liquidplayer.library.PfdSource
import app.liquidplayer.metadata.AudioFileInfo
import app.liquidplayer.metadata.Mp4Reader
import app.liquidplayer.player.Engine
import com.google.common.util.concurrent.ListenableFuture
import java.util.Collections
import java.util.Locale

/** Capa quadrada: a largura acompanha a altura disponível (a tela tem alturas diferentes por densidade). */
class SquareImageView @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : AppCompatImageView(context, attrs) {
    init { roundCorners(this, 18f) }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val size = View.MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(size, size)
    }
}

fun roundCorners(v: View, radiusDp: Float) {
    val r = radiusDp * v.resources.displayMetrics.density
    v.outlineProvider = object : ViewOutlineProvider() {
        override fun getOutline(view: View, outline: Outline) = outline.setRoundRect(0, 0, view.width, view.height, r)
    }
    v.clipToOutline = true
}

/**
 * Conexão de uma tela com o serviço de reprodução (MediaController), presa ao ciclo de vida:
 * conecta em onStart e solta em onStop.
 */
class PlayerConnection(private val activity: AppCompatActivity, private val onConnected: (MediaController) -> Unit) : DefaultLifecycleObserver {
    var controller: MediaController? = null
        private set
    private var future: ListenableFuture<MediaController>? = null

    init { activity.lifecycle.addObserver(this) }

    override fun onStart(owner: LifecycleOwner) {
        val token = SessionToken(activity, ComponentName(activity, PlaybackService::class.java))
        val f = MediaController.Builder(activity, token).buildAsync()
        future = f
        f.addListener({
            if (future === f) {
                val c = try { f.get() } catch (e: Exception) { null }
                if (c != null) { controller = c; onConnected(c) }
            }
        }, ContextCompat.getMainExecutor(activity))
    }

    override fun onStop(owner: LifecycleOwner) {
        future?.let { MediaController.releaseFuture(it) }
        future = null
        controller = null
    }
}

/** Ações comuns dos botões, tolerantes a player parado ou em erro. */
object Controls {
    fun playPause(p: Player) {
        if (p.isPlaying) { p.pause(); return }
        if (p.playbackState == Player.STATE_IDLE) p.prepare()
        if (p.playbackState == Player.STATE_ENDED) p.seekToDefaultPosition()
        p.play()
    }

    fun next(p: Player) { p.seekToNext(); if (p.playbackState == Player.STATE_IDLE) p.prepare() }
    fun previous(p: Player) { p.seekToPrevious(); if (p.playbackState == Player.STATE_IDLE) p.prepare() }
}

/** Tags e capas lidas do próprio arquivo, com cache em memória. */
object TagCache {
    private val infos = LruCache<String, AudioFileInfo>(5_000)
    private val failed = Collections.synchronizedSet(HashSet<String>())
    private val covers = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }

    fun peek(uri: Uri): AudioFileInfo? = infos.get(uri.toString())

    /** Lê as tags (bloqueante; chamar fora da thread principal). Nulo se não for MP4/M4A legível. */
    fun info(context: Context, uri: Uri): AudioFileInfo? {
        val key = uri.toString()
        infos.get(key)?.let { return it }
        if (key in failed) return null
        return try {
            PfdSource.open(context, uri).use { Mp4Reader.read(it) }.also { infos.put(key, it) }
        } catch (e: Exception) { failed += key; null }
    }

    /** Capa reduzida para pelo menos [minSidePx] (bloqueante). */
    fun cover(context: Context, uri: Uri, minSidePx: Int): Bitmap? {
        val key = "$uri@$minSidePx"
        covers.get(key)?.let { return it }
        val info = info(context, uri) ?: return null
        val pic = info.picture ?: return null
        return try {
            val bytes = PfdSource.open(context, uri).use { Mp4Reader.readPicture(it, pic) }
            val o = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, o)
            var sample = 1
            while (o.outWidth / (sample * 2) >= minSidePx && o.outHeight / (sample * 2) >= minSidePx) sample *= 2
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
                ?.also { covers.put(key, it) }
        } catch (e: Exception) { null }
    }
}

object Formats {
    fun khz(rate: Int): String {
        val k = rate / 1000.0
        return if (k == Math.floor(k)) k.toInt().toString() else String.format(Locale("pt", "BR"), "%.1f", k)
    }

    /** "ALAC 24-bit / 96 kHz", "AAC 44,1 kHz". */
    fun quality(i: AudioFileInfo): String =
        if (i.codec == "alac") "ALAC ${i.bitsPerSample ?: 16}-bit / ${khz(i.sampleRate)} kHz"
        else "${i.codec.uppercase()} ${khz(i.sampleRate)} kHz"

    fun badge(i: AudioFileInfo): String? = when {
        i.isHiRes -> "Hi-Res Lossless"
        i.isLossless -> "Lossless"
        else -> null
    }

    fun time(ms: Long): String {
        val s = (ms / 1000).coerceAtLeast(0)
        return if (s >= 3600) "%d:%02d:%02d".format(s / 3600, s / 60 % 60, s % 60) else "%d:%02d".format(s / 60, s % 60)
    }

    fun totalTime(ms: Long): String {
        val min = ms / 60_000
        return if (min >= 60) "${min / 60} h ${min % 60} min" else "$min min"
    }

    /** O que o motor está fazendo de fato: decodificador e formato entregue ao Android. */
    fun engineLine(): String {
        val s = Engine.status
        val dec = s.decoderName?.let { n -> if (n.startsWith("ffmpeg", true)) "FFmpeg" else n } ?: return ""
        val out = s.output?.let { o ->
            val enc = if (o.encoding == android.media.AudioFormat.ENCODING_PCM_FLOAT) "float" else "16-bit"
            " → saída $enc ${khz(o.sampleRate)} kHz"
        } ?: ""
        return "decodificador $dec$out"
    }

    fun fileTitle(relPath: String?): String =
        relPath?.substringAfterLast('/')?.substringBeforeLast('.')?.ifEmpty { null } ?: "Música"
}

/** Fundo "vidro": capa reduzida a poucos pixels e desfocada; ampliada com filtro fica suave. */
object Backdrop {
    fun make(src: Bitmap): Bitmap {
        val w = 64; val h = 24
        // Recorte central com a proporção da tela (8:3).
        val cropH = (src.width * h / w).coerceAtMost(src.height)
        val top = (src.height - cropH) / 2
        val small = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        Canvas(small).drawBitmap(src, Rect(0, top, src.width, top + cropH), Rect(0, 0, w, h), Paint(Paint.FILTER_BITMAP_FLAG))
        val px = IntArray(w * h)
        small.getPixels(px, 0, w, 0, 0, w, h)
        repeat(3) { boxBlur(px, w, h, 3) }
        small.setPixels(px, 0, w, 0, 0, w, h)
        return small
    }

    private fun boxBlur(px: IntArray, w: Int, h: Int, r: Int) {
        val tmp = IntArray(px.size)
        for (y in 0 until h) for (x in 0 until w) tmp[y * w + x] = avg(px, w, h, x, y, r, 0)
        for (y in 0 until h) for (x in 0 until w) px[y * w + x] = avg(tmp, w, h, x, y, 0, r)
    }

    private fun avg(px: IntArray, w: Int, h: Int, x: Int, y: Int, rx: Int, ry: Int): Int {
        var a = 0; var rr = 0; var g = 0; var b = 0; var n = 0
        for (dy in -ry..ry) for (dx in -rx..rx) {
            val c = px[(y + dy).coerceIn(0, h - 1) * w + (x + dx).coerceIn(0, w - 1)]
            a += c ushr 24; rr += (c shr 16) and 0xff; g += (c shr 8) and 0xff; b += c and 0xff; n++
        }
        return ((a / n) shl 24) or ((rr / n) shl 16) or ((g / n) shl 8) or (b / n)
    }

    /** Troca a imagem com transição suave. */
    fun crossfade(view: ImageView, next: Drawable?) {
        val target = next ?: ColorDrawable(0)
        val current = view.drawable
        if (current == null) { view.setImageDrawable(target); return }
        val from = if (current is TransitionDrawable) current.getDrawable(1) else current
        view.setImageDrawable(TransitionDrawable(arrayOf(from, target)).apply { isCrossFadeEnabled = true; startTransition(350) })
    }

    fun drawable(view: View, bmp: Bitmap?): Drawable? = bmp?.let { BitmapDrawable(view.resources, it).apply { isFilterBitmap = true } }
}
