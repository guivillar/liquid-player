package app.liquidplayer.diagnostics

import android.app.ActivityManager
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodecList
import android.os.Build
import android.util.DisplayMetrics
import android.view.WindowManager
import androidx.media3.decoder.ffmpeg.FfmpegLibrary
import app.liquidplayer.BuildConfig
import app.liquidplayer.usb.StorageVolumes
import java.io.File

/** Coleta, dentro do próprio aparelho, o que não dá para descobrir sem ADB. */
object DeviceDiagnostics {

    fun report(context: Context): String = buildString {
        appendLine("== Aplicativo")
        appendLine("versão ${BuildConfig.VERSION_NAME} (${BuildConfig.BUILD_TYPE})")
        appendLine("FFmpeg: " + if (FfmpegLibrary.isAvailable()) "${FfmpegLibrary.getVersion()} carregado" else "NÃO carregado")

        appendLine("\n== Aparelho")
        appendLine("fabricante=${Build.MANUFACTURER} modelo=${Build.MODEL} placa=${Build.BOARD} hardware=${Build.HARDWARE}")
        if (Build.VERSION.SDK_INT >= 31) appendLine("SoC=${Build.SOC_MANUFACTURER} ${Build.SOC_MODEL}")
        appendLine("Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) build=${Build.DISPLAY}")
        appendLine("ABIs=${Build.SUPPORTED_ABIS.joinToString()} (32 bits: ${Build.SUPPORTED_32_BIT_ABIS.joinToString()}; 64 bits: ${Build.SUPPORTED_64_BIT_ABIS.joinToString().ifEmpty { "nenhuma" }})")
        appendLine("CPU: ${Runtime.getRuntime().availableProcessors()} núcleos; " + cpuFreqs())
        File("/proc/cpuinfo").takeIf { it.canRead() }?.readLines()
            ?.filter { it.startsWith("Hardware") || it.startsWith("model name") || it.startsWith("Processor") }
            ?.distinct()?.forEach { appendLine("  $it") }
        val mi = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        appendLine("RAM total=${mi.totalMem / 1_048_576} MB livre=${mi.availMem / 1_048_576} MB; limite do app=${context.getSystemService(ActivityManager::class.java).memoryClass} MB")

        appendLine("\n== Tela")
        val dm = DisplayMetrics()
        @Suppress("DEPRECATION")
        context.getSystemService(WindowManager::class.java).defaultDisplay.getRealMetrics(dm)
        appendLine("${dm.widthPixels}×${dm.heightPixels} px, densidade ${dm.densityDpi} dpi (fator ${dm.density}), ${(dm.widthPixels / dm.density).toInt()}×${(dm.heightPixels / dm.density).toInt()} dp")

        appendLine("\n== Saída de áudio do sistema")
        val am = context.getSystemService(AudioManager::class.java)
        appendLine("taxa nativa=${am.getProperty(AudioManager.PROPERTY_OUTPUT_SAMPLE_RATE)} Hz; frames por buffer=${am.getProperty(AudioManager.PROPERTY_OUTPUT_FRAMES_PER_BUFFER)}")
        appendLine("AudioTrack.getNativeOutputSampleRate=${AudioTrack.getNativeOutputSampleRate(AudioManager.STREAM_MUSIC)} Hz")
        am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).forEach { d ->
            appendLine("  saída tipo=${deviceType(d.type)} nome=${d.productName} taxas=${d.sampleRates.joinToString().ifEmpty { "qualquer" }} codificações=${d.encodings.joinToString().ifEmpty { "qualquer" }} canais=${d.channelCounts.joinToString().ifEmpty { "qualquer" }}")
        }

        appendLine("\n== Decodificadores de áudio (MediaCodecList)")
        val alac = mutableListOf<String>()
        MediaCodecList(MediaCodecList.ALL_CODECS).codecInfos.filter { !it.isEncoder }.forEach { ci ->
            ci.supportedTypes.filter { it.startsWith("audio/") }.forEach { type ->
                val caps = try { ci.getCapabilitiesForType(type).audioCapabilities } catch (e: Exception) { null }
                val rates = caps?.supportedSampleRateRanges?.joinToString { "${it.lower}-${it.upper}" } ?: "?"
                appendLine("  ${ci.name}: $type taxas=$rates canais≤${caps?.maxInputChannelCount ?: "?"}")
                if (type.contains("alac", true)) alac += ci.name
            }
        }
        appendLine("ALAC no sistema: " + if (alac.isEmpty()) "NENHUM decodificador declarado" else alac.joinToString())

        appendLine("\n== Armazenamento")
        appendLine("acesso a arquivos concedido: ${StorageVolumes.hasFileAccess(context)}")
        StorageVolumes.list(context).forEach { v ->
            appendLine("  volume \"${v.description}\" removível=${v.removable} principal=${v.primary} estado=${v.state} uuid=${v.uuid} raiz=${v.root}")
        }
        appendLine("pontos de montagem:")
        StorageVolumes.mountPoints().forEach { appendLine("  $it") }
    }

    private fun cpuFreqs(): String = (0 until Runtime.getRuntime().availableProcessors()).joinToString { i ->
        val base = "/sys/devices/system/cpu/cpu$i/cpufreq"
        val max = read("$base/cpuinfo_max_freq")?.toLongOrNull()?.div(1000)
        val cur = read("$base/scaling_cur_freq")?.toLongOrNull()?.div(1000)
        "cpu$i máx=${max ?: "?"} MHz atual=${cur ?: "?"} MHz"
    }

    private fun read(path: String) = try { File(path).readText().trim() } catch (e: Exception) { null }

    private fun deviceType(t: Int) = when (t) {
        AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "alto-falante"
        AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "fone com fio"
        AudioDeviceInfo.TYPE_LINE_ANALOG -> "linha analógica"
        AudioDeviceInfo.TYPE_LINE_DIGITAL -> "linha digital"
        AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "bluetooth A2DP"
        AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET -> "USB"
        AudioDeviceInfo.TYPE_BUS -> "barramento (automotivo)"
        AudioDeviceInfo.TYPE_TELEPHONY -> "telefonia"
        else -> "tipo $t"
    }
}
