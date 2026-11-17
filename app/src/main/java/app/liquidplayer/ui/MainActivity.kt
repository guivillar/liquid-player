package app.liquidplayer.ui

import android.app.Activity
import android.os.Build
import android.os.Bundle
import android.widget.TextView
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import app.liquidplayer.BuildConfig

/** Tela provisória da Etapa 2: confirma que o projeto, o Media3 e o FFmpeg foram empacotados. */
class MainActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val ffmpeg = if (FfmpegLibrary.isAvailable()) {
            "FFmpeg ${FfmpegLibrary.getVersion()} carregado; ALAC: " +
                (if (FfmpegLibrary.supportsFormat("audio/alac")) "sim" else "não")
        } else {
            "FFmpeg não carregado"
        }
        setContentView(TextView(this).apply {
            textSize = 22f
            setPadding(48, 48, 48, 48)
            text = buildString {
                appendLine("Liquid Glass Player ${BuildConfig.VERSION_NAME}")
                appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})")
                appendLine("ABIs do aparelho: ${Build.SUPPORTED_ABIS.joinToString()}")
                appendLine(ffmpeg)
            }
        })
    }
}
