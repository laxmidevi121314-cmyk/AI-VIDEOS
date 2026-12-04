package com.example.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import com.example.data.model.CaptionStyle
import com.example.data.model.FaceCalibration
import com.example.data.model.FrameStyle
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

object TalkingPhotoRenderer {

    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    fun sampleMouthSkinTone(bitmap: Bitmap, calibration: FaceCalibration): Int {
        val sx = (calibration.mouthX * bitmap.width).toInt().coerceIn(0, bitmap.width - 1)
        val sy = ((calibration.mouthY + 0.06f) * bitmap.height).toInt().coerceIn(0, bitmap.height - 1)
        return runCatching { bitmap.getPixel(sx, sy) }.getOrDefault(Color.rgb(190, 145, 125))
    }

    fun drawTalkingFrame(
        canvas: Canvas,
        portrait: Bitmap,
        calibration: FaceCalibration,
        mouthOpenness: Float,
        timeSec: Float,
        progress: Float,
        scriptText: String,
        frameStyle: FrameStyle,
        captionStyle: CaptionStyle,
        headMotionIntensity: Float,
        cachedSkinColor: Int? = null
    ) {
        val w = canvas.width.toFloat()
        val h = canvas.height.toFloat()
        if (w <= 1f || h <= 1f) return

        canvas.drawColor(Color.rgb(11, 13, 20))

        // Compute crop rect of portrait filling the canvas (CENTER_CROP)
        val bmpW = portrait.width.toFloat()
        val bmpH = portrait.height.toFloat()
        val scale = max(w / bmpW, h / bmpH)
        val drawW = bmpW * scale
        val drawH = bmpH * scale
        val offsetX = (w - drawW) / 2f
        val offsetY = (h - drawH) / 2f

        // Subtle lifelike breathing + head bob synced to speech
        val clampedOpen = mouthOpenness.coerceIn(0f, 1f)
        val breathScale = 1.015f + 0.012f * sin(timeSec * 1.9f)
        val speechBobY = -clampedOpen * 5f * headMotionIntensity + sin(timeSec * 3.1f) * 2.2f * headMotionIntensity
        val speechTiltDeg = sin(timeSec * 2.4f) * (0.7f + clampedOpen * 1.4f) * headMotionIntensity

        val mouthCenterX = offsetX + calibration.mouthX * drawW
        val mouthCenterY = offsetY + calibration.mouthY * drawH
        val mouthW = (calibration.mouthWidth * drawW).coerceIn(w * 0.07f, w * 0.42f)

        canvas.save()
        canvas.translate(w / 2f, h / 2f + speechBobY)
        canvas.rotate(speechTiltDeg)
        canvas.scale(breathScale, breathScale)
        canvas.translate(-w / 2f, -h / 2f)

        // 1. Base portrait
        val dstRect = RectF(offsetX, offsetY, offsetX + drawW, offsetY + drawH)
        canvas.drawBitmap(portrait, null, dstRect, imagePaint)

        // 2. Natural articulated jaw + oral cavity animation when speaking
        if (clampedOpen > 0.02f) {
            val jawDrop = clampedOpen * mouthW * 0.56f
            val lipHalfW = mouthW * 0.52f
            val skinColor = cachedSkinColor ?: sampleMouthSkinTone(portrait, calibration)

            // Sample chin patch right below the mouth on the source bitmap and shift downward
            val srcMouthX = (calibration.mouthX * bmpW).toInt()
            val srcMouthY = (calibration.mouthY * bmpH).toInt()
            val srcPatchHalfW = ((calibration.mouthWidth * bmpW) * 0.72f).toInt().coerceAtLeast(8)
            val srcPatchH = (bmpH * 0.13f).toInt().coerceAtLeast(8)

            val srcLeft = (srcMouthX - srcPatchHalfW).coerceIn(0, portrait.width - 2)
            val srcTop = (srcMouthY + 2).coerceIn(0, portrait.height - 2)
            val srcRight = (srcMouthX + srcPatchHalfW).coerceIn(srcLeft + 1, portrait.width)
            val srcBottom = (srcTop + srcPatchH).coerceIn(srcTop + 1, portrait.height)

            val srcJawRect = Rect(srcLeft, srcTop, srcRight, srcBottom)
            val dstJawRect = RectF(
                mouthCenterX - lipHalfW * 1.25f,
                mouthCenterY + jawDrop * 0.45f,
                mouthCenterX + lipHalfW * 1.25f,
                mouthCenterY + jawDrop * 0.45f + (srcBottom - srcTop) * scale
            )

            // Draw subtle dark interior mouth cavity
            val cavityPath = Path().apply {
                val topY = mouthCenterY - jawDrop * 0.14f
                val botY = mouthCenterY + jawDrop * 0.92f
                moveTo(mouthCenterX - lipHalfW, mouthCenterY)
                quadTo(mouthCenterX, topY, mouthCenterX + lipHalfW, mouthCenterY)
                quadTo(mouthCenterX, botY, mouthCenterX - lipHalfW, mouthCenterY)
                close()
            }

            // Soft feathered jaw shift overlay below cavity
            canvas.save()
            val jawClip = Path().apply {
                addOval(
                    RectF(
                        dstJawRect.left,
                        dstJawRect.top - jawDrop * 0.25f,
                        dstJawRect.right,
                        dstJawRect.bottom
                    ),
                    Path.Direction.CW
                )
            }
            canvas.clipPath(jawClip)
            imagePaint.alpha = (185 + (clampedOpen * 50)).toInt().coerceIn(0, 235)
            canvas.drawBitmap(portrait, srcJawRect, dstJawRect, imagePaint)
            imagePaint.alpha = 255
            canvas.restore()

            // Oral cavity shading
            shapePaint.shader = null
            shapePaint.color = Color.argb((215 * clampedOpen).toInt().coerceIn(40, 225), 28, 12, 16)
            canvas.drawPath(cavityPath, shapePaint)

            // Subtle upper teeth hint on wider openings
            if (clampedOpen > 0.28f) {
                canvas.save()
                canvas.clipPath(cavityPath)
                shapePaint.color = Color.argb((170 * clampedOpen).toInt().coerceIn(0, 185), 242, 236, 230)
                canvas.drawRoundRect(
                    RectF(
                        mouthCenterX - lipHalfW * 0.62f,
                        mouthCenterY - jawDrop * 0.12f,
                        mouthCenterX + lipHalfW * 0.62f,
                        mouthCenterY + jawDrop * 0.26f
                    ),
                    6f,
                    6f,
                    shapePaint
                )
                canvas.restore()
            }

            // Subtle lower lip rim blended with skin tone
            val darkerSkin = Color.rgb(
                (Color.red(skinColor) * 0.72f).toInt().coerceIn(0, 255),
                (Color.green(skinColor) * 0.56f).toInt().coerceIn(0, 255),
                (Color.blue(skinColor) * 0.58f).toInt().coerceIn(0, 255)
            )
            strokePaint.color = Color.argb((150 * clampedOpen).toInt().coerceIn(0, 175), Color.red(darkerSkin), Color.green(darkerSkin), Color.blue(darkerSkin))
            strokePaint.strokeWidth = max(2.5f, mouthW * 0.045f)
            val lipArc = Path().apply {
                moveTo(mouthCenterX - lipHalfW * 0.92f, mouthCenterY + jawDrop * 0.08f)
                quadTo(mouthCenterX, mouthCenterY + jawDrop * 1.02f, mouthCenterX + lipHalfW * 0.92f, mouthCenterY + jawDrop * 0.08f)
            }
            canvas.drawPath(lipArc, strokePaint)
        }

        // 3. Natural periodic eye blink (~every 3.4s, 150ms blink window)
        val blinkCycle = timeSec % 3.4f
        val blinkFactor = when {
            blinkCycle < 0.08f -> blinkCycle / 0.08f
            blinkCycle < 0.16f -> (0.16f - blinkCycle) / 0.08f
            else -> 0f
        }.coerceIn(0f, 1f)

        if (blinkFactor > 0.05f && headMotionIntensity > 0.05f) {
            val eyeRadiusW = mouthW * 0.36f
            val eyeRadiusH = eyeRadiusW * 0.34f * blinkFactor
            val skin = cachedSkinColor ?: sampleMouthSkinTone(portrait, calibration)
            val lidColor = Color.argb(
                (215 * blinkFactor).toInt().coerceIn(0, 225),
                (Color.red(skin) * 0.85f).toInt(),
                (Color.green(skin) * 0.82f).toInt(),
                (Color.blue(skin) * 0.80f).toInt()
            )
            shapePaint.shader = null
            shapePaint.color = lidColor
            val lx = offsetX + calibration.leftEyeX * drawW
            val ly = offsetY + calibration.leftEyeY * drawH
            val rx = offsetX + calibration.rightEyeX * drawW
            val ry = offsetY + calibration.rightEyeY * drawH
            canvas.drawOval(RectF(lx - eyeRadiusW, ly - eyeRadiusH, lx + eyeRadiusW, ly + eyeRadiusH), shapePaint)
            canvas.drawOval(RectF(rx - eyeRadiusW, ry - eyeRadiusH, rx + eyeRadiusW, ry + eyeRadiusH), shapePaint)
        }

        canvas.restore()

        // 4. Studio frame vignette & overlays (locked to frame, not head tilt)
        drawFrameOverlay(canvas, w, h, frameStyle, clampedOpen, timeSec)

        // 5. Audio-reactive equalizer waveform near bottom
        if (frameStyle != FrameStyle.Clean) {
            drawAudioWaveBars(canvas, w, h, clampedOpen, timeSec)
        }

        // 6. Synchronized dynamic captions
        if (captionStyle != CaptionStyle.None && scriptText.isNotBlank()) {
            drawSynchronizedCaption(canvas, w, h, scriptText, progress, captionStyle)
        }
    }

    private fun drawFrameOverlay(
        canvas: Canvas,
        w: Float,
        h: Float,
        frameStyle: FrameStyle,
        openness: Float,
        timeSec: Float
    ) {
        // Bottom gradient legibility scrim
        shapePaint.shader = LinearGradient(
            0f, h * 0.65f, 0f, h,
            Color.TRANSPARENT, Color.argb(215, 9, 11, 18),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, h * 0.65f, w, h, shapePaint)
        shapePaint.shader = null

        when (frameStyle) {
            FrameStyle.Cinema -> {
                val barH = h * 0.045f
                shapePaint.color = Color.argb(230, 8, 10, 16)
                canvas.drawRect(0f, 0f, w, barH, shapePaint)
                canvas.drawRect(0f, h - barH, w, h, shapePaint)
            }
            FrameStyle.NeonPulse -> {
                val glowAlpha = (145 + openness * 110).toInt().coerceIn(0, 255)
                strokePaint.shader = LinearGradient(
                    0f, 0f, w, h,
                    Color.argb(glowAlpha, 255, 77, 109),
                    Color.argb(glowAlpha, 56, 189, 248),
                    Shader.TileMode.CLAMP
                )
                strokePaint.strokeWidth = 6f + openness * 6f
                canvas.drawRoundRect(RectF(8f, 8f, w - 8f, h - 8f), 26f, 26f, strokePaint)
                strokePaint.shader = null
            }
            FrameStyle.Podcast -> {
                val pillW = w * 0.25f
                val pillH = h * 0.042f
                val left = w * 0.05f
                val top = h * 0.04f
                shapePaint.color = Color.argb(200, 15, 18, 30)
                canvas.drawRoundRect(RectF(left, top, left + pillW, top + pillH), pillH / 2f, pillH / 2f, shapePaint)
                val dotAlpha = (150 + 105 * abs(sin(timeSec * 4f))).toInt()
                shapePaint.color = Color.argb(dotAlpha, 255, 77, 109)
                canvas.drawCircle(left + pillH * 0.55f, top + pillH * 0.5f, pillH * 0.2f, shapePaint)

                val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = pillH * 0.45f
                    typeface = Typeface.DEFAULT_BOLD
                }
                canvas.drawText("AI VOICE", left + pillH * 0.95f, top + pillH * 0.66f, textPaint)
            }
            FrameStyle.Clean -> Unit
        }
    }

    private fun drawAudioWaveBars(
        canvas: Canvas,
        w: Float,
        h: Float,
        openness: Float,
        timeSec: Float
    ) {
        val barCount = 15
        val totalWidth = w * 0.44f
        val barWidth = totalWidth / (barCount * 1.8f)
        val gap = barWidth * 0.8f
        val startX = (w - (barCount * barWidth + (barCount - 1) * gap)) / 2f
        val baseY = h * 0.905f

        for (i in 0 until barCount) {
            val centerFactor = 1f - abs(i - barCount / 2f) / (barCount / 2f + 0.5f)
            val wave = 0.25f + 0.75f * abs(sin(timeSec * 9f + i * 0.75f))
            val barH = max(5f, (8f + openness * 34f * wave) * (0.45f + centerFactor * 0.65f))
            val x = startX + i * (barWidth + gap)
            shapePaint.color = if (i % 2 == 0) {
                Color.argb(220, 255, 77, 109)
            } else {
                Color.argb(220, 56, 189, 248)
            }
            canvas.drawRoundRect(
                RectF(x, baseY - barH / 2f, x + barWidth, baseY + barH / 2f),
                barWidth / 2f,
                barWidth / 2f,
                shapePaint
            )
        }
    }

    private fun drawSynchronizedCaption(
        canvas: Canvas,
        w: Float,
        h: Float,
        scriptText: String,
        progress: Float,
        captionStyle: CaptionStyle
    ) {
        val words = scriptText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return

        val chunkSize = 6
        val currentWordIdx = (progress.coerceIn(0f, 0.999f) * words.size).toInt()
        val chunkStart = (currentWordIdx / chunkSize) * chunkSize
        val chunkEnd = min(words.size, chunkStart + chunkSize)
        val lineText = words.subList(chunkStart, chunkEnd).joinToString(" ")

        val textSizePx = (w * 0.046f).coerceIn(18f, 38f)
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = textSizePx
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            textAlign = Paint.Align.LEFT
            color = when (captionStyle) {
                CaptionStyle.Neon -> Color.rgb(255, 255, 255)
                CaptionStyle.Classic -> Color.rgb(255, 235, 130)
                CaptionStyle.Minimal -> Color.WHITE
                CaptionStyle.None -> Color.TRANSPARENT
            }
            if (captionStyle == CaptionStyle.Neon) {
                setShadowLayer(12f, 0f, 0f, Color.rgb(56, 189, 248))
            } else if (captionStyle == CaptionStyle.Classic) {
                setShadowLayer(6f, 2f, 2f, Color.BLACK)
            }
        }

        val maxTextW = (w * 0.84f).toInt().coerceAtLeast(100)
        val layout = StaticLayout.Builder.obtain(lineText, 0, lineText.length, tp, maxTextW)
            .setAlignment(Layout.Alignment.ALIGN_CENTER)
            .setLineSpacing(4f, 1.1f)
            .build()

        val captionTop = h * 0.77f - layout.height / 2f
        val captionLeft = (w - maxTextW) / 2f

        if (captionStyle == CaptionStyle.Minimal || captionStyle == CaptionStyle.Neon) {
            val pillRect = RectF(
                captionLeft - 14f,
                captionTop - 10f,
                captionLeft + maxTextW + 14f,
                captionTop + layout.height + 10f
            )
            shapePaint.color = if (captionStyle == CaptionStyle.Neon) {
                Color.argb(170, 16, 22, 38)
            } else {
                Color.argb(150, 0, 0, 0)
            }
            canvas.drawRoundRect(pillRect, 18f, 18f, shapePaint)
        }

        canvas.save()
        canvas.translate(captionLeft, captionTop)
        layout.draw(canvas)
        canvas.restore()
    }
}
