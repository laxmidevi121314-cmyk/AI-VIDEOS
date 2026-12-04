package com.example.media

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.data.model.VoiceLanguage
import kotlinx.coroutines.CancellableContinuation
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

private const val TAG = "VoiceSynthesisEngine"

data class SynthesizedSpeech(
    val wavFile: File?,
    val durationMs: Long,
    val fps: Int,
    val amplitudeEnvelope: List<Float>,
    val usedLiveTtsFallback: Boolean
)

class VoiceSynthesisEngine(context: Context) {

    private val appContext = context.applicationContext
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var mediaPlayer: MediaPlayer? = null

    private suspend fun ensureTts(): TextToSpeech = suspendCancellableCoroutine { cont ->
        val existing = tts
        if (existing != null && ttsReady) {
            cont.resume(existing)
            return@suspendCancellableCoroutine
        }
        var instance: TextToSpeech? = null
        instance = TextToSpeech(appContext) { status ->
            if (status == TextToSpeech.SUCCESS) {
                tts = instance
                ttsReady = true
                if (cont.isActive) {
                    cont.resume(instance!!)
                }
            } else {
                Log.e(TAG, "TextToSpeech initialization failed with status=$status")
                ttsReady = false
                if (cont.isActive) {
                    cont.cancel(IllegalStateException("TextToSpeech engine unavailable (status=$status)."))
                }
            }
        }
    }

    suspend fun synthesizeSpeech(
        projectId: String,
        scriptText: String,
        language: VoiceLanguage,
        pitch: Float,
        speed: Float,
        bgmStyle: com.example.data.model.BgmStyle = com.example.data.model.BgmStyle.Off,
        fps: Int = 24
    ): SynthesizedSpeech = withContext(Dispatchers.IO) {
        val engine = ensureTts()
        val locale = Locale.forLanguageTag(language.tag)
        val langResult = engine.setLanguage(locale)
        if (langResult == TextToSpeech.LANG_MISSING_DATA || langResult == TextToSpeech.LANG_NOT_SUPPORTED) {
            Log.w(TAG, "Locale ${language.tag} not fully supported (code=$langResult), falling back to default")
            engine.setLanguage(Locale.US)
        } else {
            // Prefer a high-quality local/network neural voice matching the locale if installed
            runCatching {
                val bestVoice = engine.voices
                    ?.filter { it.locale.language == locale.language && !it.isNetworkConnectionRequired }
                    ?.maxByOrNull { it.quality }
                if (bestVoice != null) {
                    engine.voice = bestVoice
                }
            }
        }
        engine.setPitch(pitch.coerceIn(0.6f, 1.5f))
        engine.setSpeechRate(speed.coerceIn(0.6f, 1.5f))

        val audioDir = File(appContext.filesDir, "audio").apply { mkdirs() }
        val safeId = projectId.ifBlank { "draft_${UUID.randomUUID().toString().take(8)}" }
        val rawFile = File(audioDir, "${safeId}_voice.wav")
        val mixedFile = File(audioDir, "$safeId.wav")
        if (rawFile.exists()) rawFile.delete()
        if (mixedFile.exists()) mixedFile.delete()

        val synthSucceeded = try {
            synthesizeToWavFile(engine, scriptText, rawFile)
        } catch (e: Exception) {
            Log.w(TAG, "synthesizeToFile failed, using live TTS fallback envelope", e)
            false
        }

        if (synthSucceeded && rawFile.exists() && rawFile.length() > 64L) {
            val wavInfo = parseWavEnvelope(rawFile, fps)
            if (wavInfo.durationMs > 200L && wavInfo.envelope.isNotEmpty()) {
                val finalFile = if (bgmStyle != com.example.data.model.BgmStyle.Off) {
                    val mixedOk = runCatching {
                        mixPromoBgmIntoWav(rawFile, mixedFile, wavInfo.envelope, fps, bgmStyle)
                    }.getOrDefault(false)
                    if (mixedOk && mixedFile.exists()) mixedFile else rawFile
                } else {
                    rawFile
                }
                return@withContext SynthesizedSpeech(
                    wavFile = finalFile,
                    durationMs = wavInfo.durationMs,
                    fps = fps,
                    amplitudeEnvelope = wavInfo.envelope,
                    usedLiveTtsFallback = false
                )
            }
        }

        // Fallback if device lacks offline TTS file writer: build natural syllable-cadence envelope
        val estimatedWords = scriptText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }.size.coerceAtLeast(1)
        val estimatedMs = ((estimatedWords / (2.4f * speed.coerceIn(0.6f, 1.5f))) * 1000f)
            .toLong()
            .coerceIn(1800L, 45_000L)
        val fallbackEnvelope = buildPhoneticFallbackEnvelope(scriptText, estimatedMs, fps)
        SynthesizedSpeech(
            wavFile = null,
            durationMs = estimatedMs,
            fps = fps,
            amplitudeEnvelope = fallbackEnvelope,
            usedLiveTtsFallback = true
        )
    }

    private fun mixPromoBgmIntoWav(
        srcVoiceWav: File,
        dstMixedWav: File,
        voiceEnvelope: List<Float>,
        fps: Int,
        bgmStyle: com.example.data.model.BgmStyle
    ): Boolean {
        RandomAccessFile(srcVoiceWav, "r").use { raf ->
            if (raf.length() < 44) return false
            val header = ByteArray(12)
            raf.readFully(header)
            if (String(header, 0, 4) != "RIFF" || String(header, 8, 4) != "WAVE") return false

            var sampleRate = 22050
            var channels = 1
            var bitsPerSample = 16
            var dataOffset = -1L
            var dataSize = 0L

            val chunkHeader = ByteArray(8)
            while (raf.filePointer + 8 <= raf.length()) {
                raf.readFully(chunkHeader)
                val chunkId = String(chunkHeader, 0, 4)
                val chunkSize = ByteBuffer.wrap(chunkHeader, 4, 4)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .int.toLong() and 0xFFFFFFFFL
                when (chunkId) {
                    "fmt " -> {
                        val fmtBytes = ByteArray(min(chunkSize, 64L).toInt())
                        raf.readFully(fmtBytes)
                        val bb = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                        if (fmtBytes.size >= 16) {
                            bb.short
                            channels = bb.short.toInt().coerceAtLeast(1)
                            sampleRate = bb.int.coerceAtLeast(8000)
                            bb.int
                            bb.short
                            bitsPerSample = bb.short.toInt().coerceAtLeast(8)
                        }
                        if (chunkSize > fmtBytes.size) {
                            raf.seek(raf.filePointer + (chunkSize - fmtBytes.size))
                        }
                    }
                    "data" -> {
                        dataOffset = raf.filePointer
                        dataSize = min(chunkSize, raf.length() - dataOffset)
                        break
                    }
                    else -> {
                        val skip = chunkSize + (chunkSize % 2)
                        raf.seek(min(raf.length(), raf.filePointer + skip))
                    }
                }
            }

            if (dataOffset < 0 || dataSize <= 0 || bitsPerSample != 16) return false

            val pcmBytes = ByteArray(dataSize.toInt())
            raf.seek(dataOffset)
            raf.readFully(pcmBytes)

            val bytesPerSample = 2
            val totalSampleFrames = pcmBytes.size / (bytesPerSample * channels)
            val twoPi = 2.0 * Math.PI
            val tempoBpm = if (bgmStyle == com.example.data.model.BgmStyle.Energetic) 118.0 else 96.0
            val beatSec = 60.0 / tempoBpm
            // Warm major/suspended commercial chord progression (C4-G4-Am-F)
            val rootFreqs = doubleArrayOf(261.63, 196.00, 220.00, 174.61)

            for (frame in 0 until totalSampleFrames) {
                val t = frame.toDouble() / sampleRate.toDouble()
                val envIdx = ((t * fps).toInt()).coerceIn(0, max(0, voiceEnvelope.lastIndex))
                val speechLevel = voiceEnvelope.getOrElse(envIdx) { 0f }
                // Auto-duck BGM cleanly when voice is active
                val duckFactor = (1.0 - (speechLevel * 0.62)).coerceIn(0.32, 1.0)
                val baseGain = if (bgmStyle == com.example.data.model.BgmStyle.Energetic) 0.16 else 0.12

                val barIndex = ((t / (beatSec * 2.0)).toInt()) % rootFreqs.size
                val root = rootFreqs[barIndex]
                val third = root * 1.2599 // major third
                val fifth = root * 1.4983

                val pad = (
                    kotlin.math.sin(twoPi * root * t) * 0.45 +
                        kotlin.math.sin(twoPi * third * t) * 0.30 +
                        kotlin.math.sin(twoPi * fifth * t) * 0.25
                    )

                val beatPos = (t % beatSec) / beatSec
                val pulseEnv = kotlin.math.exp(-beatPos * if (bgmStyle == com.example.data.model.BgmStyle.Energetic) 6.0 else 8.5)
                val subPulse = kotlin.math.sin(twoPi * (root * 0.5) * t) * pulseEnv * 0.48

                val bgmSample = ((pad * 0.65 + subPulse * 0.55) * baseGain * duckFactor * 32767.0).toInt()

                for (ch in 0 until channels) {
                    val byteIdx = (frame * channels + ch) * 2
                    val lo = pcmBytes[byteIdx].toInt() and 0xFF
                    val hi = pcmBytes[byteIdx + 1].toInt()
                    val voiceSample = (hi shl 8) or lo
                    val mixed = (voiceSample + bgmSample).coerceIn(-32767, 32767)
                    pcmBytes[byteIdx] = (mixed and 0xFF).toByte()
                    pcmBytes[byteIdx + 1] = ((mixed shr 8) and 0xFF).toByte()
                }
            }

            java.io.FileOutputStream(dstMixedWav).use { fos ->
                val totalDataLen = pcmBytes.size.toLong()
                val byteRate = sampleRate.toLong() * channels * 2
                val outHeader = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
                    put("RIFF".toByteArray(Charsets.US_ASCII))
                    putInt((36L + totalDataLen).toInt())
                    put("WAVE".toByteArray(Charsets.US_ASCII))
                    put("fmt ".toByteArray(Charsets.US_ASCII))
                    putInt(16)
                    putShort(1) // PCM
                    putShort(channels.toShort())
                    putInt(sampleRate)
                    putInt(byteRate.toInt())
                    putShort((channels * 2).toShort())
                    putShort(16)
                    put("data".toByteArray(Charsets.US_ASCII))
                    putInt(totalDataLen.toInt())
                }
                fos.write(outHeader.array())
                fos.write(pcmBytes)
            }
            return true
        }
    }

    private suspend fun synthesizeToWavFile(
        engine: TextToSpeech,
        text: String,
        outFile: File
    ): Boolean = suspendCancellableCoroutine { cont ->
        val utteranceId = "utt_${UUID.randomUUID()}"
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) {}

            override fun onDone(id: String?) {
                if (id == utteranceId && cont.isActive) {
                    cont.resume(true)
                }
            }

            @Deprecated("Deprecated in Java")
            override fun onError(id: String?) {
                if (id == utteranceId && cont.isActive) {
                    cont.resume(false)
                }
            }

            override fun onError(id: String?, errorCode: Int) {
                if (id == utteranceId && cont.isActive) {
                    Log.w(TAG, "TTS synthesize errorCode=$errorCode")
                    cont.resume(false)
                }
            }
        })
        val params = Bundle().apply {
            putString(TextToSpeech.Engine.KEY_PARAM_UTTERANCE_ID, utteranceId)
        }
        val queued = engine.synthesizeToFile(text, params, outFile, utteranceId)
        if (queued != TextToSpeech.SUCCESS && cont.isActive) {
            cont.resume(false)
        }
        cont.invokeOnCancellation {
            runCatching { engine.stop() }
        }
    }

    suspend fun speakLiveFallback(
        scriptText: String,
        language: VoiceLanguage,
        pitch: Float,
        speed: Float
    ) {
        try {
            val engine = ensureTts()
            val locale = Locale.forLanguageTag(language.tag)
            val res = engine.setLanguage(locale)
            if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
                engine.setLanguage(Locale.US)
            }
            engine.setPitch(pitch.coerceIn(0.6f, 1.5f))
            engine.setSpeechRate(speed.coerceIn(0.6f, 1.5f))
            engine.speak(scriptText, TextToSpeech.QUEUE_FLUSH, null, "live_${System.currentTimeMillis()}")
        } catch (e: Exception) {
            Log.e(TAG, "Live TTS speak failed", e)
        }
    }

    fun playWavFile(
        wavFile: File,
        onCompletion: () -> Unit,
        onError: (String) -> Unit
    ) {
        stopPlayback()
        try {
            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(wavFile.absolutePath)
                setOnCompletionListener {
                    onCompletion()
                }
                setOnErrorListener { _, what, extra ->
                    onError("Audio playback error ($what/$extra)")
                    true
                }
                prepare()
                start()
            }
            mediaPlayer = player
        } catch (e: Exception) {
            Log.e(TAG, "Failed to play synthesized WAV", e)
            onError(e.localizedMessage ?: "Failed to play speech audio")
        }
    }

    fun currentPlaybackPositionMs(): Long {
        val player = mediaPlayer ?: return 0L
        return runCatching {
            if (player.isPlaying) player.currentPosition.toLong() else 0L
        }.getOrDefault(0L)
    }

    fun stopPlayback() {
        runCatching { tts?.stop() }
        runCatching {
            mediaPlayer?.let {
                if (it.isPlaying) it.stop()
                it.release()
            }
        }
        mediaPlayer = null
    }

    fun release() {
        stopPlayback()
        runCatching { tts?.shutdown() }
        tts = null
        ttsReady = false
    }

    private data class WavEnvelope(
        val durationMs: Long,
        val envelope: List<Float>
    )

    private fun parseWavEnvelope(file: File, fps: Int): WavEnvelope {
        RandomAccessFile(file, "r").use { raf ->
            if (raf.length() < 44) return WavEnvelope(0L, emptyList())
            val header = ByteArray(12)
            raf.readFully(header)
            if (String(header, 0, 4) != "RIFF" || String(header, 8, 4) != "WAVE") {
                return WavEnvelope(0L, emptyList())
            }

            var sampleRate = 22050
            var channels = 1
            var bitsPerSample = 16
            var dataOffset = -1L
            var dataSize = 0L

            val chunkHeader = ByteArray(8)
            while (raf.filePointer + 8 <= raf.length()) {
                raf.readFully(chunkHeader)
                val chunkId = String(chunkHeader, 0, 4)
                val chunkSize = ByteBuffer.wrap(chunkHeader, 4, 4)
                    .order(ByteOrder.LITTLE_ENDIAN)
                    .int.toLong() and 0xFFFFFFFFL
                when (chunkId) {
                    "fmt " -> {
                        val fmtBytes = ByteArray(min(chunkSize, 64L).toInt())
                        raf.readFully(fmtBytes)
                        val bb = ByteBuffer.wrap(fmtBytes).order(ByteOrder.LITTLE_ENDIAN)
                        if (fmtBytes.size >= 16) {
                            bb.short // audioFormat
                            channels = bb.short.toInt().coerceAtLeast(1)
                            sampleRate = bb.int.coerceAtLeast(8000)
                            bb.int // byteRate
                            bb.short // blockAlign
                            bitsPerSample = bb.short.toInt().coerceAtLeast(8)
                        }
                        if (chunkSize > fmtBytes.size) {
                            raf.seek(raf.filePointer + (chunkSize - fmtBytes.size))
                        }
                    }
                    "data" -> {
                        dataOffset = raf.filePointer
                        dataSize = min(chunkSize, raf.length() - dataOffset)
                        break
                    }
                    else -> {
                        val skip = chunkSize + (chunkSize % 2)
                        raf.seek(min(raf.length(), raf.filePointer + skip))
                    }
                }
            }

            if (dataOffset < 0 || dataSize <= 0) {
                return WavEnvelope(0L, emptyList())
            }

            val bytesPerSample = max(1, bitsPerSample / 8)
            val totalFrames = dataSize / (bytesPerSample * channels)
            val durationMs = (totalFrames * 1000L) / sampleRate
            val videoFrameCount = max(1, ((durationMs * fps) / 1000L).toInt())
            val samplesPerVideoFrame = max(1, (totalFrames / videoFrameCount).toInt())

            val envelope = ArrayList<Float>(videoFrameCount)
            raf.seek(dataOffset)
            val frameByteCount = samplesPerVideoFrame * bytesPerSample * channels
            val buffer = ByteArray(min(frameByteCount, 65536))

            var rawMax = 0.01f
            val rawValues = FloatArray(videoFrameCount)

            for (i in 0 until videoFrameCount) {
                val toRead = min(buffer.size.toLong(), (dataOffset + dataSize) - raf.filePointer).toInt()
                if (toRead <= 0) break
                raf.readFully(buffer, 0, toRead)
                var sumSq = 0.0
                var count = 0
                if (bitsPerSample == 16) {
                    var idx = 0
                    val step = bytesPerSample * channels
                    while (idx + 1 < toRead) {
                        val lo = buffer[idx].toInt() and 0xFF
                        val hi = buffer[idx + 1].toInt()
                        val sample = ((hi shl 8) or lo).toFloat() / 32768f
                        sumSq += sample * sample
                        count++
                        idx += step
                    }
                } else {
                    var idx = 0
                    val step = bytesPerSample * channels
                    while (idx < toRead) {
                        val sample = ((buffer[idx].toInt() and 0xFF) - 128) / 128f
                        sumSq += sample * sample
                        count++
                        idx += step
                    }
                }
                val rms = if (count > 0) sqrt(sumSq / count).toFloat() else 0f
                rawValues[i] = rms
                if (rms > rawMax) rawMax = rms
            }

            val normFactor = max(0.12f, rawMax * 0.85f)
            var smoothed = 0f
            for (v in rawValues) {
                val target = (v / normFactor).coerceIn(0f, 1f)
                smoothed = smoothed * 0.35f + target * 0.65f
                envelope.add(if (smoothed < 0.06f) 0f else smoothed)
            }
            return WavEnvelope(durationMs, envelope)
        }
    }

    private fun buildPhoneticFallbackEnvelope(
        text: String,
        durationMs: Long,
        fps: Int
    ): List<Float> {
        val totalFrames = max(1, ((durationMs * fps) / 1000L).toInt())
        val chars = text.ifEmpty { "hello" }
        return List(totalFrames) { frame ->
            val progress = frame.toFloat() / totalFrames.toFloat()
            val ch = chars[(progress * chars.length).toInt().coerceIn(0, chars.lastIndex)]
            when {
                ch in listOf('.', '!', '?', ',') -> 0.04f
                ch.isWhitespace() -> 0.12f
                ch.lowercaseChar() in listOf('a', 'e', 'i', 'o', 'u') -> {
                    0.55f + 0.40f * abs(kotlin.math.sin(frame * 0.55f))
                }
                else -> 0.32f + 0.35f * abs(kotlin.math.cos(frame * 0.45f))
            }
        }
    }
}
