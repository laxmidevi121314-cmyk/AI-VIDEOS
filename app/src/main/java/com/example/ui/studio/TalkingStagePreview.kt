package com.example.ui.studio

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoFixHigh
import androidx.compose.material.icons.filled.CenterFocusStrong
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SmallFloatingActionButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.media.PromoBranding
import com.example.media.TalkingPhotoRenderer
import com.example.ui.theme.CoralPrimary
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioOutline
import kotlinx.coroutines.delay
import kotlin.math.max

@Composable
fun TalkingStagePreview(
    state: StudioEditorState,
    onUploadPhotoClick: () -> Unit,
    onUploadProductClick: () -> Unit,
    onCalibrateClick: () -> Unit,
    onToggleManualAnchor: () -> Unit,
    onMouthTapped: (Float, Float) -> Unit,
    modifier: Modifier = Modifier
) {
    var idleTimeSec by remember { mutableFloatStateOf(0f) }
    LaunchedEffect(state.isSpeakingPreview) {
        if (!state.isSpeakingPreview) {
            while (true) {
                delay(50L)
                idleTimeSec += 0.05f
            }
        }
    }

    val skinTone = remember(state.portraitBitmap, state.calibration) {
        state.portraitBitmap?.let {
            TalkingPhotoRenderer.sampleMouthSkinTone(it, state.calibration)
        }
    }
    val meshBuffer = remember { TalkingPhotoRenderer.createMeshBuffer() }

    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.fillMaxWidth()
    ) {
        Surface(
            shape = RoundedCornerShape(26.dp),
            border = BorderStroke(
                width = if (state.isSpeakingPreview) 2.dp else 1.dp,
                color = if (state.isSpeakingPreview) CoralPrimary else StudioOutline
            ),
            color = StudioObsidian,
            tonalElevation = 4.dp,
            modifier = Modifier
                .heightIn(max = 420.dp)
                .aspectRatio(state.videoAspect.previewRatio, matchHeightConstraintsFirst = true)
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
                val portrait = state.portraitBitmap
                if (portrait != null) {
                    Canvas(
                        modifier = Modifier
                            .fillMaxSize()
                            .clip(RoundedCornerShape(26.dp))
                            .pointerInput(state.isCalibrateMode, portrait.width, portrait.height) {
                                detectTapGestures { offset ->
                                    if (!state.isCalibrateMode) return@detectTapGestures
                                    val w = size.width.toFloat()
                                    val h = size.height.toFloat()
                                    val bmpW = portrait.width.toFloat()
                                    val bmpH = portrait.height.toFloat()
                                    val scale = max(w / bmpW, h / bmpH)
                                    val drawW = bmpW * scale
                                    val drawH = bmpH * scale
                                    val offX = (w - drawW) / 2f
                                    val offY = (h - drawH) / 2f
                                    val normX = ((offset.x - offX) / drawW).coerceIn(0.15f, 0.85f)
                                    val normY = ((offset.y - offY) / drawH).coerceIn(0.15f, 0.88f)
                                    onMouthTapped(normX, normY)
                                }
                            }
                    ) {
                        val activeTime = if (state.isSpeakingPreview) state.previewTimeSec else idleTimeSec
                        drawIntoCanvas { canvas ->
                            TalkingPhotoRenderer.drawTalkingFrame(
                                canvas = canvas.nativeCanvas,
                                portrait = portrait,
                                calibration = state.calibration,
                                mouthOpenness = if (state.isSpeakingPreview) state.previewOpenness else 0f,
                                timeSec = activeTime,
                                progress = if (state.isSpeakingPreview) state.previewProgress else 0f,
                                scriptText = if (state.isSpeakingPreview) state.scriptText else "",
                                frameStyle = state.frameStyle,
                                captionStyle = state.captionStyle,
                                headMotionIntensity = state.headMotionIntensity,
                                cachedSkinColor = skinTone,
                                branding = PromoBranding(
                                    businessName = state.businessName,
                                    offerBadge = state.offerBadge,
                                    contactPhone = state.contactPhone,
                                    productBitmap = state.productBitmap
                                ),
                                meshBuffer = meshBuffer
                            )
                        }

                        if (state.isCalibrateMode) {
                            val w = size.width
                            val h = size.height
                            val bmpW = portrait.width.toFloat()
                            val bmpH = portrait.height.toFloat()
                            val scale = max(w / bmpW, h / bmpH)
                            val drawW = bmpW * scale
                            val drawH = bmpH * scale
                            val offX = (w - drawW) / 2f
                            val offY = (h - drawH) / 2f

                            val mx = offX + state.calibration.mouthX * drawW
                            val my = offY + state.calibration.mouthY * drawH
                            val mw = state.calibration.mouthWidth * drawW

                            drawOval(
                                color = CyanAccent,
                                topLeft = Offset(mx - mw / 2f, my - mw * 0.28f),
                                size = Size(mw, mw * 0.56f),
                                style = Stroke(width = 3.dp.toPx())
                            )
                            drawCircle(
                                color = CoralPrimary,
                                radius = 5.dp.toPx(),
                                center = Offset(mx, my)
                            )
                        }
                    }
                }

                // Bottom-top floating controls positioned cleanly
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .align(Alignment.TopCenter)
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = StudioObsidian.copy(alpha = 0.78f),
                        border = BorderStroke(1.dp, StudioOutline)
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 5.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(
                                        if (state.isSpeakingPreview) CoralPrimary else CyanAccent
                                    )
                            )
                            Spacer(modifier = Modifier.width(5.dp))
                            Text(
                                text = when {
                                    state.isCalibrateMode -> "Tap mouth"
                                    state.isSpeakingPreview -> "Speaking Live"
                                    else -> state.videoAspect.label.substringBefore(" ")
                                },
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onBackground
                            )
                        }
                    }

                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        SmallFloatingActionButton(
                            onClick = onToggleManualAnchor,
                            containerColor = if (state.isCalibrateMode) CyanAccent else StudioObsidian.copy(alpha = 0.85f),
                            contentColor = if (state.isCalibrateMode) StudioObsidian else Color.White,
                            modifier = Modifier.testTag("toggle_mouth_anchor_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.CenterFocusStrong,
                                contentDescription = "Adjust mouth target"
                            )
                        }
                        SmallFloatingActionButton(
                            onClick = onCalibrateClick,
                            containerColor = StudioObsidian.copy(alpha = 0.85f),
                            contentColor = CyanAccent,
                            modifier = Modifier.testTag("ai_calibrate_button")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AutoFixHigh,
                                contentDescription = "AI calibrate face"
                            )
                        }
                        SmallFloatingActionButton(
                            onClick = onUploadProductClick,
                            containerColor = if (state.productBitmap != null) CyanAccent else StudioObsidian.copy(alpha = 0.85f),
                            contentColor = if (state.productBitmap != null) StudioObsidian else Color.White,
                            modifier = Modifier.testTag("upload_product_fab")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Inventory2,
                                contentDescription = "Upload product photo"
                            )
                        }
                        SmallFloatingActionButton(
                            onClick = onUploadPhotoClick,
                            containerColor = CoralPrimary,
                            contentColor = Color.White,
                            modifier = Modifier.testTag("upload_photo_fab")
                        ) {
                            Icon(
                                imageVector = Icons.Filled.AddPhotoAlternate,
                                contentDescription = "Upload presenter photo"
                            )
                        }
                    }
                }

                if (state.isAnalyzingPhoto || state.isSynthesizingPreview) {
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .background(StudioObsidian.copy(alpha = 0.58f)),
                        contentAlignment = Alignment.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(18.dp),
                            color = StudioObsidian.copy(alpha = 0.92f),
                            border = BorderStroke(1.dp, CyanAccent.copy(alpha = 0.5f))
                        ) {
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier.padding(horizontal = 24.dp, vertical = 18.dp)
                            ) {
                                CircularProgressIndicator(
                                    color = CyanAccent,
                                    strokeWidth = 3.dp,
                                    modifier = Modifier.size(32.dp)
                                )
                                Spacer(modifier = Modifier.size(10.dp))
                                Text(
                                    text = if (state.isAnalyzingPhoto) {
                                        "Gemini AI calibrating..."
                                    } else {
                                        "Mixing voice & BGM..."
                                    },
                                    style = MaterialTheme.typography.labelLarge,
                                    color = Color.White
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
