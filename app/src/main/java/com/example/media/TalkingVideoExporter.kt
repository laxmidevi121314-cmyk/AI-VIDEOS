package com.example.media

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.Image
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaMuxer
import android.util.Log
import com.example.data.model.CaptionStyle
import com.example.data.model.FaceCalibration
import com.example.data.model.FrameStyle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.coroutines.coroutineContext
import kotlin.math.max
import kotlin.math.min

private const val TAG = "TalkingVideoExporter"

object TalkingVideoExporter {

    private const val VIDEO_BITRATE = 2_800_000

    suspend fun exportMp4(
        context: Context,
        projectId: String,
        portrait: Bitmap,
        calibration: FaceCalibration,
        speech: SynthesizedSpeech,
        scriptText: String,
        frameStyle: FrameStyle,
        captionStyle: CaptionStyle,
        headMotionIntensity: Float,
        videoAspect: com.example.data.model.VideoAspect = com.example.data.model.VideoAspect.Reels916,
        branding: PromoBranding = PromoBranding(),
        onProgress: (Float) -> Unit
    ): File = withContext(Dispatchers.Default) {
        val videoWidth = videoAspect.exportWidth
        val videoHeight = videoAspect.exportHeight
        val videoDir = File(context.filesDir, "videos").apply { mkdirs() }
        val safeId = projectId.ifBlank { "bolti_${System.currentTimeMillis()}" }
        val outFile = File(videoDir, "$safeId.mp4")
        if (outFile.exists()) outFile.delete()

        val fps = speech.fps.coerceIn(15, 30)
        val totalFrames = max(24, speech.amplitudeEnvelope.size)
        val skinColor = TalkingPhotoRenderer.sampleMouthSkinTone(portrait, calibration)
        val meshBuffer = TalkingPhotoRenderer.createMeshBuffer()

        val frameBitmap = Bitmap.createBitmap(videoWidth, videoHeight, Bitmap.Config.ARGB_8888)
        val frameCanvas = Canvas(frameBitmap)
        val argbPixels = IntArray(videoWidth * videoHeight)

        val videoFormat = MediaFormat.createVideoFormat(
            MediaFormat.MIMETYPE_VIDEO_AVC,
            videoWidth,
            videoHeight
        ).apply {
            setInteger(
                MediaFormat.KEY_COLOR_FORMAT,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible
            )
            setInteger(MediaFormat.KEY_BIT_RATE, VIDEO_BITRATE)
            setInteger(MediaFormat.KEY_FRAME_RATE, fps)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
        }

        val wavMeta = speech.wavFile?.let { readWavMeta(it) }
        val hasAudio = wavMeta != null && wavMeta.dataSize > 0

        val videoEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
        var audioEncoder: MediaCodec? = null
        var muxer: MediaMuxer? = null

        try {
            videoEncoder.configure(videoFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            videoEncoder.start()

            if (hasAudio && wavMeta != null) {
                val audioFormat = MediaFormat.createAudioFormat(
                    MediaFormat.MIMETYPE_AUDIO_AAC,
                    wavMeta.sampleRate,
                    wavMeta.channels
                ).apply {
                    setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                    setInteger(MediaFormat.KEY_BIT_RATE, 96_000)
                    setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 32_768)
                }
                audioEncoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC).apply {
                    configure(audioFormat, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
                    start()
                }
            }

            muxer = MediaMuxer(outFile.absolutePath, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            var videoTrackIdx = -1
            var audioTrackIdx = -1
            var muxerStarted = false

            val videoBufferInfo = MediaCodec.BufferInfo()
            val audioBufferInfo = MediaCodec.BufferInfo()

            var videoInputDone = false
            var videoOutputDone = false
            var audioInputDone = audioEncoder == null
            var audioOutputDone = audioEncoder == null
            var frameIndex = 0

            val audioRaf = if (hasAudio && wavMeta != null) RandomAccessFile(speech.wavFile!!, "r") else null
            if (audioRaf != null && wavMeta != null) {
                audioRaf.seek(wavMeta.dataOffset)
            }
            var audioBytesReadTotal = 0L
            val audioReadBuf = ByteArray(4096)

            try {
                while (!videoOutputDone || !audioOutputDone) {
                    coroutineContext.ensureActive()

                    // 1. Feed video frame
                    if (!videoInputDone) {
                        val inIdx = videoEncoder.dequeueInputBuffer(5_000L)
                        if (inIdx >= 0) {
                            if (frameIndex >= totalFrames) {
                                videoEncoder.queueInputBuffer(
                                    inIdx,
                                    0,
                                    0,
                                    frameIndex * 1_000_000L / fps,
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                videoInputDone = true
                            } else {
                                val openness = speech.amplitudeEnvelope.getOrElse(frameIndex) { 0f }
                                val timeSec = frameIndex.toFloat() / fps.toFloat()
                                val progress = frameIndex.toFloat() / totalFrames.toFloat()

                                TalkingPhotoRenderer.drawTalkingFrame(
                                    canvas = frameCanvas,
                                    portrait = portrait,
                                    calibration = calibration,
                                    mouthOpenness = openness,
                                    timeSec = timeSec,
                                    progress = progress,
                                    scriptText = scriptText,
                                    frameStyle = frameStyle,
                                    captionStyle = captionStyle,
                                    headMotionIntensity = headMotionIntensity,
                                    cachedSkinColor = skinColor,
                                    branding = branding,
                                    meshBuffer = meshBuffer
                                )

                                frameBitmap.getPixels(
                                    argbPixels,
                                    0,
                                    videoWidth,
                                    0,
                                    0,
                                    videoWidth,
                                    videoHeight
                                )

                                val inputImage = videoEncoder.getInputImage(inIdx)
                                val ptsUs = frameIndex * 1_000_000L / fps
                                if (inputImage != null) {
                                    fillYuv420Image(inputImage, argbPixels, videoWidth, videoHeight)
                                    videoEncoder.queueInputBuffer(
                                        inIdx,
                                        0,
                                        videoWidth * videoHeight * 3 / 2,
                                        ptsUs,
                                        0
                                    )
                                } else {
                                    val inBuf = videoEncoder.getInputBuffer(inIdx)
                                    if (inBuf != null) {
                                        val written = fillYuv420Buffer(inBuf, argbPixels, videoWidth, videoHeight)
                                        videoEncoder.queueInputBuffer(inIdx, 0, written, ptsUs, 0)
                                    }
                                }
                                frameIndex++
                                onProgress((frameIndex.toFloat() / totalFrames.toFloat()) * 0.92f)
                            }
                        }
                    }

                    // 2. Feed audio samples
                    val aEnc = audioEncoder
                    if (aEnc != null && !audioInputDone && audioRaf != null && wavMeta != null) {
                        val inIdx = aEnc.dequeueInputBuffer(5_000L)
                        if (inIdx >= 0) {
                            val remaining = wavMeta.dataSize - audioBytesReadTotal
                            if (remaining <= 0L) {
                                val ptsUs = (audioBytesReadTotal * 1_000_000L) /
                                    (wavMeta.sampleRate.toLong() * wavMeta.channels * wavMeta.bytesPerSample)
                                aEnc.queueInputBuffer(inIdx, 0, 0, ptsUs, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                audioInputDone = true
                            } else {
                                val inBuf = aEnc.getInputBuffer(inIdx)
                                if (inBuf != null) {
                                    inBuf.clear()
                                    val maxRead = min(inBuf.remaining(), min(audioReadBuf.size.toLong(), remaining).toInt())
                                    val read = audioRaf.read(audioReadBuf, 0, maxRead)
                                    if (read <= 0) {
                                        aEnc.queueInputBuffer(inIdx, 0, 0, 0L, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                                        audioInputDone = true
                                    } else {
                                        val ptsUs = (audioBytesReadTotal * 1_000_000L) /
                                            (wavMeta.sampleRate.toLong() * wavMeta.channels * wavMeta.bytesPerSample)
                                        inBuf.put(audioReadBuf, 0, read)
                                        audioBytesReadTotal += read
                                        aEnc.queueInputBuffer(inIdx, 0, read, ptsUs, 0)
                                    }
                                }
                            }
                        }
                    }

                    // 3. Drain video encoder
                    if (!videoOutputDone) {
                        val outIdx = videoEncoder.dequeueOutputBuffer(videoBufferInfo, 5_000L)
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                if (videoTrackIdx < 0) {
                                    videoTrackIdx = muxer.addTrack(videoEncoder.outputFormat)
                                    if (videoTrackIdx >= 0 && (audioEncoder == null || audioTrackIdx >= 0) && !muxerStarted) {
                                        muxer.start()
                                        muxerStarted = true
                                    }
                                }
                            }
                            outIdx >= 0 -> {
                                val outBuf = videoEncoder.getOutputBuffer(outIdx)
                                if (outBuf != null && (videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && videoBufferInfo.size > 0 && muxerStarted) {
                                    outBuf.position(videoBufferInfo.offset)
                                    outBuf.limit(videoBufferInfo.offset + videoBufferInfo.size)
                                    muxer.writeSampleData(videoTrackIdx, outBuf, videoBufferInfo)
                                }
                                videoEncoder.releaseOutputBuffer(outIdx, false)
                                if ((videoBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    videoOutputDone = true
                                }
                            }
                        }
                    }

                    // 4. Drain audio encoder
                    if (aEnc != null && !audioOutputDone) {
                        val outIdx = aEnc.dequeueOutputBuffer(audioBufferInfo, 5_000L)
                        when {
                            outIdx == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                                if (audioTrackIdx < 0) {
                                    audioTrackIdx = muxer.addTrack(aEnc.outputFormat)
                                    if (videoTrackIdx >= 0 && audioTrackIdx >= 0 && !muxerStarted) {
                                        muxer.start()
                                        muxerStarted = true
                                    }
                                }
                            }
                            outIdx >= 0 -> {
                                val outBuf = aEnc.getOutputBuffer(outIdx)
                                if (outBuf != null && (audioBufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) == 0 && audioBufferInfo.size > 0 && muxerStarted) {
                                    outBuf.position(audioBufferInfo.offset)
                                    outBuf.limit(audioBufferInfo.offset + audioBufferInfo.size)
                                    muxer.writeSampleData(audioTrackIdx, outBuf, audioBufferInfo)
                                }
                                aEnc.releaseOutputBuffer(outIdx, false)
                                if ((audioBufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                                    audioOutputDone = true
                                }
                            }
                        }
                    }
                }
            } finally {
                runCatching { audioRaf?.close() }
            }

            if (muxerStarted) {
                runCatching { muxer.stop() }
            }
            onProgress(1.0f)
            outFile
        } catch (e: Exception) {
            Log.e(TAG, "MP4 export failed", e)
            runCatching { outFile.delete() }
            throw e
        } finally {
            frameBitmap.recycle()
            runCatching { videoEncoder.stop() }
            runCatching { videoEncoder.release() }
            runCatching { audioEncoder?.stop() }
            runCatching { audioEncoder?.release() }
            runCatching { muxer?.release() }
        }
    }

    private fun fillYuv420Image(image: Image, argb: IntArray, width: Int, height: Int) {
        val planes = image.planes
        val yPlane = planes[0]
        val uPlane = planes[1]
        val vPlane = planes[2]

        val yBuf = yPlane.buffer
        val uBuf = uPlane.buffer
        val vBuf = vPlane.buffer

        val yRowStride = yPlane.rowStride
        val yPixStride = yPlane.pixelStride
        val uRowStride = uPlane.rowStride
        val uPixStride = uPlane.pixelStride
        val vRowStride = vPlane.rowStride
        val vPixStride = vPlane.pixelStride

        for (j in 0 until height) {
            val rowOffset = j * width
            val yRowBase = j * yRowStride
            val uvRowBaseU = (j / 2) * uRowStride
            val uvRowBaseV = (j / 2) * vRowStride

            for (i in 0 until width) {
                val c = argb[rowOffset + i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF

                val yVal = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(0, 255)
                yBuf.put(yRowBase + i * yPixStride, yVal.toByte())

                if ((j and 1) == 0 && (i and 1) == 0) {
                    val uVal = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(0, 255)
                    val vVal = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(0, 255)
                    val uvCol = i / 2
                    uBuf.put(uvRowBaseU + uvCol * uPixStride, uVal.toByte())
                    vBuf.put(uvRowBaseV + uvCol * vPixStride, vVal.toByte())
                }
            }
        }
    }

    private fun fillYuv420Buffer(buffer: ByteBuffer, argb: IntArray, width: Int, height: Int): Int {
        buffer.clear()
        val ySize = width * height
        val uvSize = ySize / 4
        var yIdx = 0
        var uIdx = ySize
        var vIdx = ySize + uvSize

        for (j in 0 until height) {
            for (i in 0 until width) {
                val c = argb[j * width + i]
                val r = (c shr 16) and 0xFF
                val g = (c shr 8) and 0xFF
                val b = c and 0xFF

                val yVal = (((66 * r + 129 * g + 25 * b + 128) shr 8) + 16).coerceIn(0, 255)
                buffer.put(yIdx++, yVal.toByte())

                if ((j and 1) == 0 && (i and 1) == 0) {
                    val uVal = (((-38 * r - 74 * g + 112 * b + 128) shr 8) + 128).coerceIn(0, 255)
                    val vVal = (((112 * r - 94 * g - 18 * b + 128) shr 8) + 128).coerceIn(0, 255)
                    buffer.put(uIdx++, uVal.toByte())
                    buffer.put(vIdx++, vVal.toByte())
                }
            }
        }
        return ySize + uvSize * 2
    }

    private data class WavMeta(
        val sampleRate: Int,
        val channels: Int,
        val bytesPerSample: Int,
        val dataOffset: Long,
        val dataSize: Long
    )

    private fun readWavMeta(file: File): WavMeta? {
        if (!file.exists() || file.length() < 44) return null
        return RandomAccessFile(file, "r").use { raf ->
            val header = ByteArray(12)
            raf.readFully(header)
            if (String(header, 0, 4) != "RIFF" || String(header, 8, 4) != "WAVE") return null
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
            if (dataOffset < 0 || dataSize <= 0) null
            else WavMeta(sampleRate, channels, max(1, bitsPerSample / 8), dataOffset, dataSize)
        }
    }
}
