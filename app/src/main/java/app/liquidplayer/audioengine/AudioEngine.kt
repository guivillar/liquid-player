package app.liquidplayer.audioengine

import android.content.Context
import android.media.AudioFormat
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.PlaybackException
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DecoderReuseEvaluation
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.analytics.AnalyticsListener
import androidx.media3.exoplayer.audio.AudioSink

/**
 * Cria o ExoPlayer com a política de decodificação do projeto:
 * - [DecoderPreference.AUTO]: decodificador do sistema/fabricante primeiro (se declarar ALAC);
 *   FFmpeg como alternativa. É o mesmo caminho que o player original da central pode usar.
 * - [DecoderPreference.FFMPEG]: FFmpeg primeiro, para todos os formatos.
 * Em ambos os casos a saída é em PCM float, para não truncar 24 bits em 16 dentro do app.
 */
object AudioEngine {

    enum class DecoderPreference(val label: String) {
        AUTO("Automático (sistema → FFmpeg)"),
        FFMPEG("Forçar FFmpeg"),
    }

    /** Estado observável do que o motor está fazendo de fato (para a tela e o relatório). */
    class Status {
        @Volatile var decoderName: String? = null
        @Volatile var inputFormat: Format? = null
        @Volatile var output: AudioSink.AudioTrackConfig? = null
        @Volatile var underruns: Int = 0
        @Volatile var lastError: String? = null

        fun reset() { decoderName = null; inputFormat = null; output = null; lastError = null }

        @OptIn(UnstableApi::class)
        fun inputDescription(): String = inputFormat?.let { f ->
            val codec = f.sampleMimeType?.substringAfter('/')?.uppercase() ?: "?"
            "$codec ${f.sampleRate} Hz, ${f.channelCount} canais"
        } ?: "-"

        @OptIn(UnstableApi::class)
        fun outputDescription(): String = output?.let { o ->
            val enc = when (o.encoding) {
                AudioFormat.ENCODING_PCM_FLOAT -> "PCM float"
                AudioFormat.ENCODING_PCM_16BIT -> "PCM 16-bit"
                AudioFormat.ENCODING_PCM_8BIT -> "PCM 8-bit"
                else -> "codificação ${o.encoding}"
            }
            "$enc, ${o.sampleRate} Hz entregue ao Android"
        } ?: "-"
    }

    @OptIn(UnstableApi::class)
    fun createPlayer(context: Context, preference: DecoderPreference, status: Status): ExoPlayer {
        val renderers = DefaultRenderersFactory(context)
            .setEnableAudioFloatOutput(true)
            .setExtensionRendererMode(
                when (preference) {
                    DecoderPreference.AUTO -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_ON
                    DecoderPreference.FFMPEG -> DefaultRenderersFactory.EXTENSION_RENDERER_MODE_PREFER
                },
            )
        val player = ExoPlayer.Builder(context, renderers)
            .setAudioAttributes(
                AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MUSIC).build(),
                /* handleAudioFocus= */ true,
            )
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .build()
        player.addAnalyticsListener(object : AnalyticsListener {
            override fun onAudioDecoderInitialized(
                eventTime: AnalyticsListener.EventTime, decoderName: String,
                initializedTimestampMs: Long, initializationDurationMs: Long,
            ) { status.decoderName = decoderName }

            override fun onAudioInputFormatChanged(
                eventTime: AnalyticsListener.EventTime, format: Format, decoderReuseEvaluation: DecoderReuseEvaluation?,
            ) { status.inputFormat = format }

            override fun onAudioTrackInitialized(
                eventTime: AnalyticsListener.EventTime, audioTrackConfig: AudioSink.AudioTrackConfig,
            ) { status.output = audioTrackConfig }

            override fun onAudioUnderrun(
                eventTime: AnalyticsListener.EventTime, bufferSize: Int, bufferSizeMs: Long, elapsedSinceLastFeedMs: Long,
            ) { status.underruns++ }

            override fun onPlayerError(eventTime: AnalyticsListener.EventTime, error: PlaybackException) {
                status.lastError = "${error.errorCodeName}: ${error.cause ?: error.message}"
            }
        })
        return player
    }
}
