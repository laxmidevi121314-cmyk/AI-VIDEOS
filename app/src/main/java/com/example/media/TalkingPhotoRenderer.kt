package com.example.media

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RadialGradient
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
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

data class PromoBranding(
    val businessName: String = "",
    val offerBadge: String = "",
    val contactPhone: String = "",
    val productBitmap: Bitmap? = null
)

object TalkingPhotoRenderer {

    private const val MESH_COLS = 26
    private const val MESH_ROWS = 32
    private const val VERTEX_COUNT = (MESH_COLS + 1) * (MESH_ROWS + 1)

    private val imagePaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val shapePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

    fun createMeshBuffer(): FloatArray = FloatArray(VERTEX_COUNT * 2)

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
        cachedSkinColor: Int? = null,
        branding: PromoBranding = PromoBranding(),
        meshBuffer: FloatArray? = null
    ) {
        val w = canvas.width.toFloat()
        val h = canvas.height.toFloat()
        if (w <= 1f || h <= 1f) return

        canvas.drawColor(Color.rgb(11, 13, 20))

        val clampedOpen = mouthOpenness.coerceIn(0f, 1f)
        val productBmp = branding.productBitmap
        val verts = meshBuffer?.takeIf { it.size >= VERTEX_COUNT * 2 } ?: createMeshBuffer()

        // Smooth periodic blink (~every 3.4s, 160ms blink window)
        val blinkCycle = timeSec % 3.4f
        val blinkFactor = when {
            blinkCycle < 0.08f -> blinkCycle / 0.08f
            blinkCycle < 0.16f -> (0.16f - blinkCycle) / 0.08f
            else -> 0f
        }.coerceIn(0f, 1f) * headMotionIntensity.coerceIn(0f, 1.4f).coerceAtMost(1f)

        // Multi-scene orchestration when a product showcase image is attached
        if (productBmp != null) {
            val spotlightWeight = computeSpotlightWeight(progress)
            if (spotlightWeight <= 0.02f) {
                drawMeshWarpedPresenter(
                    canvas = canvas,
                    w = w,
                    h = h,
                    portrait = portrait,
                    calibration = calibration,
                    openness = clampedOpen,
                    blinkFactor = blinkFactor,
                    timeSec = timeSec,
                    progress = progress,
                    headMotionIntensity = headMotionIntensity,
                    cachedSkinColor = cachedSkinColor,
                    verts = verts
                )
                drawFloatingProductPip(canvas, w, h, productBmp, branding.offerBadge, timeSec, 1f)
            } else if (spotlightWeight >= 0.98f) {
                drawProductSpotlightStage(
                    canvas = canvas,
                    w = w,
                    h = h,
                    productBmp = productBmp,
                    offerBadge = branding.offerBadge,
                    timeSec = timeSec,
                    progress = progress
                )
                drawPresenterCornerBubble(
                    canvas = canvas,
                    w = w,
                    h = h,
                    portrait = portrait,
                    calibration = calibration,
                    openness = clampedOpen,
                    blinkFactor = blinkFactor,
                    timeSec = timeSec,
                    headMotionIntensity = headMotionIntensity,
                    cachedSkinColor = cachedSkinColor,
                    verts = verts
                )
            } else {
                // Smooth crossfade between Presenter Fullscreen and Product Spotlight
                drawMeshWarpedPresenter(
                    canvas = canvas,
                    w = w,
                    h = h,
                    portrait = portrait,
                    calibration = calibration,
                    openness = clampedOpen,
                    blinkFactor = blinkFactor,
                    timeSec = timeSec,
                    progress = progress,
                    headMotionIntensity = headMotionIntensity,
                    cachedSkinColor = cachedSkinColor,
                    verts = verts
                )
                val savedLayer = canvas.saveLayerAlpha(0f, 0f, w, h, (spotlightWeight * 255f).toInt().coerceIn(0, 255))
                drawProductSpotlightStage(
                    canvas = canvas,
                    w = w,
                    h = h,
                    productBmp = productBmp,
                    offerBadge = branding.offerBadge,
                    timeSec = timeSec,
                    progress = progress
                )
                drawPresenterCornerBubble(
                    canvas = canvas,
                    w = w,
                    h = h,
                    portrait = portrait,
                    calibration = calibration,
                    openness = clampedOpen,
                    blinkFactor = blinkFactor,
                    timeSec = timeSec,
                    headMotionIntensity = headMotionIntensity,
                    cachedSkinColor = cachedSkinColor,
                    verts = verts
                )
                canvas.restoreToCount(savedLayer)
            }
        } else {
            drawMeshWarpedPresenter(
                canvas = canvas,
                w = w,
                h = h,
                portrait = portrait,
                calibration = calibration,
                openness = clampedOpen,
                blinkFactor = blinkFactor,
                timeSec = timeSec,
                progress = progress,
                headMotionIntensity = headMotionIntensity,
                cachedSkinColor = cachedSkinColor,
                verts = verts
            )
        }

        // Studio vignette & frame style
        drawFrameOverlay(canvas, w, h, frameStyle, clampedOpen, timeSec)

        // Distributor Business Brand Header + Offer Callout Badge
        drawBusinessHeaderAndBadge(
            canvas = canvas,
            w = w,
            h = h,
            branding = branding,
            showTopRightBadge = (productBmp == null || computeSpotlightWeight(progress) < 0.45f),
            openness = clampedOpen
        )

        val hasContactStrip = branding.contactPhone.isNotBlank()

        // Audio-reactive equalizer bars (kept clean above CTA / caption zone)
        if (frameStyle != FrameStyle.Clean) {
            drawAudioWaveBars(
                canvas = canvas,
                w = w,
                h = h,
                openness = clampedOpen,
                timeSec = timeSec,
                yRatio = if (hasContactStrip) 0.855f else 0.905f
            )
        }

        // Synchronized dynamic captions
        if (captionStyle != CaptionStyle.None && scriptText.isNotBlank()) {
            drawSynchronizedCaption(
                canvas = canvas,
                w = w,
                h = h,
                scriptText = scriptText,
                progress = progress,
                captionStyle = captionStyle,
                yRatio = if (hasContactStrip) 0.755f else 0.79f
            )
        }

        // WhatsApp / Order Contact Strip at bottom
        if (hasContactStrip) {
            drawContactCtaStrip(canvas, w, h, branding.contactPhone)
        }
    }

    private fun computeSpotlightWeight(progress: Float): Float {
        return when {
            progress < 0.30f -> 0f
            progress < 0.36f -> (progress - 0.30f) / 0.06f
            progress <= 0.68f -> 1f
            progress < 0.74f -> (0.74f - progress) / 0.06f
            else -> 0f
        }.coerceIn(0f, 1f)
    }

    private fun drawMeshWarpedPresenter(
        canvas: Canvas,
        w: Float,
        h: Float,
        portrait: Bitmap,
        calibration: FaceCalibration,
        openness: Float,
        blinkFactor: Float,
        timeSec: Float,
        progress: Float,
        headMotionIntensity: Float,
        cachedSkinColor: Int?,
        verts: FloatArray
    ) {
        val bmpW = portrait.width.toFloat()
        val bmpH = portrait.height.toFloat()
        val scale = max(w / bmpW, h / bmpH)
        val drawW = bmpW * scale
        val drawH = bmpH * scale
        val offsetX = (w - drawW) / 2f
        val offsetY = (h - drawH) / 2f

        // Smooth studio push-in + natural breathing + speech-synced head tilt
        val kenBurnsScale = 1.02f + progress * 0.055f + 0.008f * sin(timeSec * 1.7f)
        val speechBobY = -openness * 4.5f * headMotionIntensity + sin(timeSec * 2.8f) * 2.0f * headMotionIntensity
        val speechTiltDeg = sin(timeSec * 2.1f) * (0.55f + openness * 1.1f) * headMotionIntensity

        val mouthCenterX = offsetX + calibration.mouthX * drawW
        val mouthCenterY = offsetY + calibration.mouthY * drawH
        val mouthW = (calibration.mouthWidth * drawW).coerceIn(w * 0.07f, w * 0.42f)
        val jawDrop = openness * mouthW * 0.42f

        val lx = offsetX + calibration.leftEyeX * drawW
        val ly = offsetY + calibration.leftEyeY * drawH
        val rx = offsetX + calibration.rightEyeX * drawW
        val ry = offsetY + calibration.rightEyeY * drawH
        val eyeRadius = mouthW * 0.44f

        // Build elastic 2D mesh vertices so real pixels of lips, chin, cheeks, and eyelids deform
        var vIdx = 0
        for (r in 0..MESH_ROWS) {
            val ny = r.toFloat() / MESH_ROWS.toFloat()
            val baseY = offsetY + ny * drawH
            val isEdgeY = (r == 0 || r == MESH_ROWS)

            for (c in 0..MESH_COLS) {
                val nx = c.toFloat() / MESH_COLS.toFloat()
                val baseX = offsetX + nx * drawW
                val isEdgeX = (c == 0 || c == MESH_COLS)

                var dx = 0f
                var dy = 0f

                if (!isEdgeX && !isEdgeY) {
                    // 1. Mouth + jaw + cheek elastic warp
                    if (openness > 0.01f) {
                        val relX = (baseX - mouthCenterX) / (mouthW * 0.92f)
                        val relY = (baseY - mouthCenterY) / (mouthW * 0.98f)
                        val distSq = relX * relX + relY * relY
                        if (distSq < 4.5f) {
                            val radialFalloff = exp(-distSq * 0.78f)
                            if (baseY >= mouthCenterY - mouthW * 0.06f) {
                                // Pull lower lip & chin pixels down naturally
                                val lowerBias = ((baseY - mouthCenterY) / (mouthW * 0.45f) + 0.15f).coerceIn(0f, 1.25f)
                                dy += jawDrop * radialFalloff * lowerBias
                                // Subtle inward cheek narrowing as jaw drops
                                dx -= (baseX - mouthCenterX) * 0.065f * openness * radialFalloff
                            } else {
                                // Lift upper lip subtly for natural vowel articulation
                                val upperBias = ((mouthCenterY - baseY) / (mouthW * 0.35f)).coerceIn(0f, 1f)
                                dy -= jawDrop * 0.16f * radialFalloff * upperBias
                            }
                        }
                    }

                    // 2. Eyelid blink mesh warp (pulls upper lid down smoothly)
                    if (blinkFactor > 0.03f) {
                        val lDistX = (baseX - lx) / (eyeRadius * 1.15f)
                        val lDistY = (baseY - (ly - eyeRadius * 0.25f)) / (eyeRadius * 0.85f)
                        val lDistSq = lDistX * lDistX + lDistY * lDistY
                        if (lDistSq < 3.0f && baseY <= ly + eyeRadius * 0.25f) {
                            dy += eyeRadius * 0.58f * blinkFactor * exp(-lDistSq * 1.1f)
                        }

                        val rDistX = (baseX - rx) / (eyeRadius * 1.15f)
                        val rDistY = (baseY - (ry - eyeRadius * 0.25f)) / (eyeRadius * 0.85f)
                        val rDistSq = rDistX * rDistX + rDistY * rDistY
                        if (rDistSq < 3.0f && baseY <= ry + eyeRadius * 0.25f) {
                            dy += eyeRadius * 0.58f * blinkFactor * exp(-rDistSq * 1.1f)
                        }
                    }
                }

                verts[vIdx++] = baseX + dx
                verts[vIdx++] = baseY + dy
            }
        }

        canvas.save()
        canvas.translate(w / 2f, h / 2f + speechBobY)
        canvas.rotate(speechTiltDeg)
        canvas.scale(kenBurnsScale, kenBurnsScale)
        canvas.translate(-w / 2f, -h / 2f)

        imagePaint.alpha = 255
        canvas.drawBitmapMesh(portrait, MESH_COLS, MESH_ROWS, verts, 0, null, 0, imagePaint)

        // Subtle feathered interior mouth shadow inside the parted lip gap (no fake teeth blocks)
        if (openness > 0.09f) {
            val lipHalfW = mouthW * 0.44f
            val slitTop = mouthCenterY - jawDrop * 0.08f
            val slitBottom = mouthCenterY + jawDrop * 0.72f
            val slitCenterY = (slitTop + slitBottom) * 0.5f
            val slitRadius = max(4f, (slitBottom - slitTop) * 0.65f)

            val skin = cachedSkinColor ?: sampleMouthSkinTone(portrait, calibration)
            val deepShade = Color.argb(
                (175 * openness).toInt().coerceIn(0, 185),
                (Color.red(skin) * 0.18f).toInt().coerceIn(10, 45),
                (Color.green(skin) * 0.10f).toInt().coerceIn(5, 25),
                (Color.blue(skin) * 0.12f).toInt().coerceIn(8, 30)
            )
            shapePaint.shader = RadialGradient(
                mouthCenterX,
                slitCenterY,
                max(lipHalfW, slitRadius),
                intArrayOf(deepShade, Color.argb((70 * openness).toInt(), 25, 10, 14), Color.TRANSPARENT),
                floatArrayOf(0f, 0.62f, 1f),
                Shader.TileMode.CLAMP
            )
            val cavityOval = RectF(
                mouthCenterX - lipHalfW,
                slitTop,
                mouthCenterX + lipHalfW,
                slitBottom
            )
            canvas.drawOval(cavityOval, shapePaint)
            shapePaint.shader = null
        }

        // Ultra-subtle lash crease accent during blink peak
        if (blinkFactor > 0.25f) {
            strokePaint.shader = null
            strokePaint.color = Color.argb((85 * blinkFactor).toInt().coerceIn(0, 95), 25, 18, 18)
            strokePaint.strokeWidth = max(2f, eyeRadius * 0.11f)
            canvas.drawLine(lx - eyeRadius * 0.65f, ly + eyeRadius * 0.1f, lx + eyeRadius * 0.65f, ly + eyeRadius * 0.1f, strokePaint)
            canvas.drawLine(rx - eyeRadius * 0.65f, ry + eyeRadius * 0.1f, rx + eyeRadius * 0.65f, ry + eyeRadius * 0.1f, strokePaint)
        }

        canvas.restore()
    }

    private fun drawFloatingProductPip(
        canvas: Canvas,
        w: Float,
        h: Float,
        productBmp: Bitmap,
        offerBadge: String,
        timeSec: Float,
        alphaScale: Float
    ) {
        val cardW = w * 0.30f
        val cardH = cardW * 1.05f
        val right = w - w * 0.045f
        val left = right - cardW
        val top = h * 0.11f + sin(timeSec * 2.2f) * 4f
        val rect = RectF(left, top, right, top + cardH)

        shapePaint.shader = null
        shapePaint.color = Color.argb((170 * alphaScale).toInt(), 12, 16, 28)
        canvas.drawRoundRect(RectF(left - 3f, top - 3f, right + 3f, top + cardH + 3f), 22f, 22f, shapePaint)

        canvas.save()
        val clip = Path().apply { addRoundRect(rect, 20f, 20f, Path.Direction.CW) }
        canvas.clipPath(clip)
        drawCenterCroppedBitmap(canvas, productBmp, rect)
        canvas.restore()

        strokePaint.shader = LinearGradient(
            left, top, right, top + cardH,
            Color.rgb(255, 77, 109),
            Color.rgb(56, 189, 248),
            Shader.TileMode.CLAMP
        )
        strokePaint.strokeWidth = 3.5f
        canvas.drawRoundRect(rect, 20f, 20f, strokePaint)
        strokePaint.shader = null

        if (offerBadge.isNotBlank()) {
            drawPillBadge(
                canvas = canvas,
                text = offerBadge.uppercase(),
                centerX = rect.centerX(),
                centerY = rect.bottom + 4f,
                maxWidth = cardW * 1.05f,
                bgColor = Color.rgb(255, 77, 109),
                textColor = Color.WHITE,
                textSizePx = (w * 0.028f).coerceIn(13f, 22f)
            )
        }
    }

    private fun drawProductSpotlightStage(
        canvas: Canvas,
        w: Float,
        h: Float,
        productBmp: Bitmap,
        offerBadge: String,
        timeSec: Float,
        progress: Float
    ) {
        // Darkened ambient product backdrop
        val fullRect = RectF(0f, 0f, w, h)
        drawCenterCroppedBitmap(canvas, productBmp, fullRect)
        shapePaint.shader = LinearGradient(
            0f, 0f, 0f, h,
            Color.argb(215, 11, 14, 24),
            Color.argb(235, 10, 12, 20),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(fullRect, shapePaint)
        shapePaint.shader = null

        // Hero product card in upper-middle commercial stage
        val heroW = w * 0.80f
        val heroH = min(h * 0.44f, heroW * 1.02f)
        val zoom = 1.0f + ((progress - 0.30f).coerceIn(0f, 0.45f) * 0.14f)
        val floatY = sin(timeSec * 2.5f) * 5f
        val heroLeft = (w - heroW) / 2f
        val heroTop = h * 0.15f + floatY
        val heroRect = RectF(heroLeft, heroTop, heroLeft + heroW, heroTop + heroH)

        // Subtle studio radial spotlight glow behind card
        shapePaint.shader = RadialGradient(
            heroRect.centerX(),
            heroRect.centerY(),
            heroW * 0.72f,
            intArrayOf(Color.argb(105, 56, 189, 248), Color.TRANSPARENT),
            floatArrayOf(0f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(heroRect.centerX(), heroRect.centerY(), heroW * 0.72f, shapePaint)
        shapePaint.shader = null

        canvas.save()
        val clip = Path().apply { addRoundRect(heroRect, 28f, 28f, Path.Direction.CW) }
        canvas.clipPath(clip)
        canvas.scale(zoom, zoom, heroRect.centerX(), heroRect.centerY())
        drawCenterCroppedBitmap(canvas, productBmp, heroRect)
        canvas.restore()

        strokePaint.shader = LinearGradient(
            heroLeft, heroTop, heroLeft + heroW, heroTop + heroH,
            Color.rgb(56, 189, 248),
            Color.rgb(255, 77, 109),
            Shader.TileMode.CLAMP
        )
        strokePaint.strokeWidth = 4.5f
        canvas.drawRoundRect(heroRect, 28f, 28f, strokePaint)
        strokePaint.shader = null

        if (offerBadge.isNotBlank()) {
            drawPillBadge(
                canvas = canvas,
                text = offerBadge.uppercase(),
                centerX = heroRect.centerX(),
                centerY = heroRect.bottom,
                maxWidth = heroW * 0.88f,
                bgColor = Color.rgb(255, 77, 109),
                textColor = Color.WHITE,
                textSizePx = (w * 0.042f).coerceIn(18f, 34f)
            )
        }
    }

    private fun drawPresenterCornerBubble(
        canvas: Canvas,
        w: Float,
        h: Float,
        portrait: Bitmap,
        calibration: FaceCalibration,
        openness: Float,
        blinkFactor: Float,
        timeSec: Float,
        headMotionIntensity: Float,
        cachedSkinColor: Int?,
        verts: FloatArray
    ) {
        val diameter = w * 0.25f
        val cx = w * 0.16f
        val cy = h * 0.56f
        val radius = diameter / 2f

        canvas.save()
        val circlePath = Path().apply { addCircle(cx, cy, radius, Path.Direction.CW) }
        canvas.clipPath(circlePath)

        // Frame the portrait zoomed onto the presenter's face inside the circle
        val bmpW = portrait.width.toFloat()
        val bmpH = portrait.height.toFloat()
        val faceFocusScale = max(diameter / (bmpW * 0.52f), diameter / (bmpH * 0.52f))
        val drawW = bmpW * faceFocusScale
        val drawH = bmpH * faceFocusScale
        val faceCenterX = (calibration.leftEyeX + calibration.rightEyeX) * 0.5f
        val faceCenterY = (calibration.mouthY + calibration.leftEyeY) * 0.5f
        val offsetX = cx - faceCenterX * drawW
        val offsetY = cy - faceCenterY * drawH

        val mouthX = offsetX + calibration.mouthX * drawW
        val mouthY = offsetY + calibration.mouthY * drawH
        val mouthW = (calibration.mouthWidth * drawW).coerceIn(diameter * 0.15f, diameter * 0.45f)
        val jawDrop = openness * mouthW * 0.42f

        var vIdx = 0
        for (r in 0..MESH_ROWS) {
            val ny = r.toFloat() / MESH_ROWS.toFloat()
            val baseY = offsetY + ny * drawH
            val isEdgeY = (r == 0 || r == MESH_ROWS)
            for (c in 0..MESH_COLS) {
                val nx = c.toFloat() / MESH_COLS.toFloat()
                val baseX = offsetX + nx * drawW
                val isEdgeX = (c == 0 || c == MESH_COLS)
                var dy = 0f
                if (!isEdgeX && !isEdgeY && openness > 0.01f) {
                    val relX = (baseX - mouthX) / (mouthW * 0.9f)
                    val relY = (baseY - mouthY) / (mouthW * 0.95f)
                    val distSq = relX * relX + relY * relY
                    if (distSq < 4.0f && baseY >= mouthY - mouthW * 0.05f) {
                        dy += jawDrop * exp(-distSq * 0.8f)
                    }
                }
                verts[vIdx++] = baseX
                verts[vIdx++] = baseY + dy
            }
        }
        imagePaint.alpha = 255
        canvas.drawBitmapMesh(portrait, MESH_COLS, MESH_ROWS, verts, 0, null, 0, imagePaint)

        if (openness > 0.12f) {
            val skin = cachedSkinColor ?: sampleMouthSkinTone(portrait, calibration)
            shapePaint.color = Color.argb(
                (165 * openness).toInt().coerceIn(0, 175),
                (Color.red(skin) * 0.18f).toInt(),
                (Color.green(skin) * 0.10f).toInt(),
                (Color.blue(skin) * 0.12f).toInt()
            )
            canvas.drawOval(
                RectF(mouthX - mouthW * 0.42f, mouthY, mouthX + mouthW * 0.42f, mouthY + jawDrop * 0.72f),
                shapePaint
            )
        }
        canvas.restore()

        // Speaking pulse ring around presenter avatar bubble
        strokePaint.shader = null
        strokePaint.color = if (openness > 0.1f) {
            Color.rgb(255, 77, 109)
        } else {
            Color.rgb(56, 189, 248)
        }
        strokePaint.strokeWidth = 4f + openness * 4f
        canvas.drawCircle(cx, cy, radius, strokePaint)
    }

    private fun drawCenterCroppedBitmap(canvas: Canvas, bmp: Bitmap, dst: RectF) {
        val bw = bmp.width.toFloat()
        val bh = bmp.height.toFloat()
        val scale = max(dst.width() / bw, dst.height() / bh)
        val drawW = bw * scale
        val drawH = bh * scale
        val left = dst.left + (dst.width() - drawW) / 2f
        val top = dst.top + (dst.height() - drawH) / 2f
        imagePaint.alpha = 255
        canvas.drawBitmap(bmp, null, RectF(left, top, left + drawW, top + drawH), imagePaint)
    }

    private fun drawBusinessHeaderAndBadge(
        canvas: Canvas,
        w: Float,
        h: Float,
        branding: PromoBranding,
        showTopRightBadge: Boolean,
        openness: Float
    ) {
        val padX = w * 0.045f
        val topY = h * 0.038f

        if (branding.businessName.isNotBlank()) {
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                textSize = (w * 0.036f).coerceIn(15f, 28f)
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val label = branding.businessName.trim().take(28)
            val textW = tp.measureText(label)
            val pillH = tp.textSize * 2.0f
            val pillW = min(w * 0.62f, textW + pillH * 1.1f)
            val pillRect = RectF(padX, topY, padX + pillW, topY + pillH)

            shapePaint.shader = null
            shapePaint.color = Color.argb(205, 15, 19, 32)
            canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, shapePaint)

            strokePaint.shader = null
            strokePaint.color = Color.argb(140, 56, 189, 248)
            strokePaint.strokeWidth = 2f
            canvas.drawRoundRect(pillRect, pillH / 2f, pillH / 2f, strokePaint)

            shapePaint.color = Color.rgb(52, 211, 153)
            canvas.drawCircle(padX + pillH * 0.45f, pillRect.centerY(), pillH * 0.16f, shapePaint)

            canvas.drawText(label, padX + pillH * 0.78f, pillRect.centerY() + tp.textSize * 0.34f, tp)
        }

        if (showTopRightBadge && branding.offerBadge.isNotBlank()) {
            val textSize = (w * 0.032f).coerceIn(14f, 25f)
            val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.WHITE
                this.textSize = textSize
                typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
            }
            val badgeText = branding.offerBadge.trim().uppercase().take(18)
            val tw = tp.measureText(badgeText)
            val pillH = textSize * 1.9f
            val pillW = min(w * 0.42f, tw + pillH * 0.9f)
            val right = w - padX
            val left = right - pillW
            val badgeRect = RectF(left, topY, right, topY + pillH)

            shapePaint.shader = LinearGradient(
                left, topY, right, topY + pillH,
                Color.rgb(255, 77, 109),
                Color.rgb(245, 158, 11),
                Shader.TileMode.CLAMP
            )
            canvas.drawRoundRect(badgeRect, pillH / 2f, pillH / 2f, shapePaint)
            shapePaint.shader = null

            canvas.drawText(
                badgeText,
                badgeRect.centerX() - min(tw, pillW - 16f) / 2f,
                badgeRect.centerY() + textSize * 0.34f,
                tp
            )
        }
    }

    private fun drawPillBadge(
        canvas: Canvas,
        text: String,
        centerX: Float,
        centerY: Float,
        maxWidth: Float,
        bgColor: Int,
        textColor: Int,
        textSizePx: Float
    ) {
        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = textColor
            textSize = textSizePx
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val clipped = text.take(20)
        val tw = min(tp.measureText(clipped), maxWidth - 28f)
        val pillW = tw + 32f
        val pillH = textSizePx * 1.85f
        val rect = RectF(centerX - pillW / 2f, centerY - pillH / 2f, centerX + pillW / 2f, centerY + pillH / 2f)

        shapePaint.shader = null
        shapePaint.color = bgColor
        canvas.drawRoundRect(rect, pillH / 2f, pillH / 2f, shapePaint)

        canvas.drawText(clipped, rect.centerX() - tw / 2f, rect.centerY() + textSizePx * 0.34f, tp)
    }

    private fun drawContactCtaStrip(canvas: Canvas, w: Float, h: Float, contactPhone: String) {
        val stripH = (h * 0.064f).coerceIn(36f, 64f)
        val marginX = w * 0.045f
        val bottom = h - h * 0.025f
        val rect = RectF(marginX, bottom - stripH, w - marginX, bottom)

        shapePaint.shader = LinearGradient(
            rect.left, rect.top, rect.right, rect.bottom,
            Color.rgb(16, 185, 129),
            Color.rgb(5, 150, 105),
            Shader.TileMode.CLAMP
        )
        canvas.drawRoundRect(rect, stripH / 2f, stripH / 2f, shapePaint)
        shapePaint.shader = null

        val tp = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = (stripH * 0.42f).coerceIn(14f, 26f)
            typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        }
        val ctaText = "ORDER / WHATSAPP: ${contactPhone.trim()}"
        val tw = tp.measureText(ctaText)
        canvas.drawText(ctaText, rect.centerX() - min(tw, rect.width() - 24f) / 2f, rect.centerY() + tp.textSize * 0.35f, tp)
    }

    private fun drawFrameOverlay(
        canvas: Canvas,
        w: Float,
        h: Float,
        frameStyle: FrameStyle,
        openness: Float,
        timeSec: Float
    ) {
        shapePaint.shader = LinearGradient(
            0f, h * 0.62f, 0f, h,
            Color.TRANSPARENT, Color.argb(225, 9, 11, 18),
            Shader.TileMode.CLAMP
        )
        canvas.drawRect(0f, h * 0.62f, w, h, shapePaint)
        shapePaint.shader = null

        when (frameStyle) {
            FrameStyle.Cinema -> {
                val barH = h * 0.025f
                shapePaint.color = Color.argb(215, 8, 10, 16)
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
                strokePaint.strokeWidth = 6f + openness * 5f
                canvas.drawRoundRect(RectF(8f, 8f, w - 8f, h - 8f), 26f, 26f, strokePaint)
                strokePaint.shader = null
            }
            FrameStyle.Podcast -> {
                val pillW = w * 0.24f
                val pillH = h * 0.036f
                val left = w * 0.045f
                val top = h * 0.105f
                shapePaint.color = Color.argb(200, 15, 18, 30)
                canvas.drawRoundRect(RectF(left, top, left + pillW, top + pillH), pillH / 2f, pillH / 2f, shapePaint)
                val dotAlpha = (150 + 105 * abs(sin(timeSec * 4f))).toInt()
                shapePaint.color = Color.argb(dotAlpha, 255, 77, 109)
                canvas.drawCircle(left + pillH * 0.55f, top + pillH * 0.5f, pillH * 0.2f, shapePaint)

                val textPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
                    color = Color.WHITE
                    textSize = pillH * 0.44f
                    typeface = Typeface.DEFAULT_BOLD
                }
                canvas.drawText("STUDIO", left + pillH * 0.95f, top + pillH * 0.66f, textPaint)
            }
            FrameStyle.Clean -> Unit
        }
    }

    private fun drawAudioWaveBars(
        canvas: Canvas,
        w: Float,
        h: Float,
        openness: Float,
        timeSec: Float,
        yRatio: Float
    ) {
        val barCount = 15
        val totalWidth = w * 0.42f
        val barWidth = totalWidth / (barCount * 1.8f)
        val gap = barWidth * 0.8f
        val startX = (w - (barCount * barWidth + (barCount - 1) * gap)) / 2f
        val baseY = h * yRatio

        for (i in 0 until barCount) {
            val centerFactor = 1f - abs(i - barCount / 2f) / (barCount / 2f + 0.5f)
            val wave = 0.25f + 0.75f * abs(sin(timeSec * 9f + i * 0.75f))
            val barH = max(5f, (7f + openness * 30f * wave) * (0.45f + centerFactor * 0.65f))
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
        captionStyle: CaptionStyle,
        yRatio: Float
    ) {
        val words = scriptText.trim().split(Regex("\\s+")).filter { it.isNotBlank() }
        if (words.isEmpty()) return

        val chunkSize = 6
        val currentWordIdx = (progress.coerceIn(0f, 0.999f) * words.size).toInt()
        val chunkStart = (currentWordIdx / chunkSize) * chunkSize
        val chunkEnd = min(words.size, chunkStart + chunkSize)
        val lineText = words.subList(chunkStart, chunkEnd).joinToString(" ")

        val textSizePx = (w * 0.044f).coerceIn(18f, 36f)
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

        val captionTop = h * yRatio - layout.height / 2f
        val captionLeft = (w - maxTextW) / 2f

        if (captionStyle == CaptionStyle.Minimal || captionStyle == CaptionStyle.Neon) {
            val pillRect = RectF(
                captionLeft - 14f,
                captionTop - 10f,
                captionLeft + maxTextW + 14f,
                captionTop + layout.height + 10f
            )
            shapePaint.color = if (captionStyle == CaptionStyle.Neon) {
                Color.argb(175, 16, 22, 38)
            } else {
                Color.argb(155, 0, 0, 0)
            }
            canvas.drawRoundRect(pillRect, 18f, 18f, shapePaint)
        }

        canvas.save()
        canvas.translate(captionLeft, captionTop)
        layout.draw(canvas)
        canvas.restore()
    }
}
