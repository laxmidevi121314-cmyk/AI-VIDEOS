package com.example.ui.studio

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddPhotoAlternate
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.MovieCreation
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.VideoFile
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.R
import com.example.data.model.CaptionStyle
import com.example.data.model.DeliveryMood
import com.example.data.model.FrameStyle
import com.example.data.model.VoiceLanguage
import com.example.ui.theme.CoralPrimary
import com.example.ui.theme.CyanAccent
import com.example.ui.theme.StudioObsidian
import com.example.ui.theme.StudioOutline
import com.example.ui.theme.StudioSurface
import com.example.ui.theme.StudioSurfaceElevated
import com.example.ui.theme.SuccessGreen
import com.example.ui.theme.VioletSecondary
import java.io.File

@Composable
fun StudioScreen(
    viewModel: StudioViewModel,
    onPlayExportedVideo: (File, String) -> Unit,
    modifier: Modifier = Modifier
) {
    val state by viewModel.editorState.collectAsStateWithLifecycle()
    val context = LocalContext.current
    var selectedTab by remember { mutableIntStateOf(0) }

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.PickVisualMedia(),
        onResult = { uri ->
            if (uri != null) {
                viewModel.onPhotoPicked(uri)
            }
        }
    )

    val launchPhotoPicker = {
        photoPickerLauncher.launch(
            PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly)
        )
    }

    Box(
        modifier = modifier.fillMaxSize()
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 12.dp)
                .widthIn(max = 640.dp)
                .align(Alignment.TopCenter)
        ) {
            // Top Studio Header
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.app_name),
                        style = MaterialTheme.typography.headlineMedium,
                        color = MaterialTheme.colorScheme.onBackground
                    )
                    Text(
                        text = "Upload photo, write script & export AI video",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    IconButton(
                        onClick = { viewModel.startNewProject() },
                        modifier = Modifier.testTag("new_project_button")
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Refresh,
                            contentDescription = "New draft",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    OutlinedButton(
                        onClick = { viewModel.saveDraftProject() },
                        enabled = !state.isSavingProject && !state.isExportingVideo,
                        shape = RoundedCornerShape(12.dp),
                        border = BorderStroke(1.dp, StudioOutline),
                        modifier = Modifier.testTag("save_project_button")
                    ) {
                        if (state.isSavingProject) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Filled.Bookmark,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Save", style = MaterialTheme.typography.labelLarge)
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Status / Error Banner
            AnimatedVisibility(visible = state.errorMessage != null || state.statusMessage != null) {
                val isError = state.errorMessage != null
                val bannerText = state.errorMessage ?: state.statusMessage.orEmpty()
                val bannerColor = if (isError) MaterialTheme.colorScheme.error else CyanAccent
                Surface(
                    shape = RoundedCornerShape(14.dp),
                    color = bannerColor.copy(alpha = 0.14f),
                    border = BorderStroke(1.dp, bannerColor.copy(alpha = 0.45f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(bottom = 12.dp)
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = bannerText,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { viewModel.dismissBanner() },
                            modifier = Modifier.size(32.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Filled.Close,
                                contentDescription = "Dismiss message",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp)
                            )
                        }
                    }
                }
            }

            // Live Talking Photo Stage
            TalkingStagePreview(
                state = state,
                onUploadPhotoClick = launchPhotoPicker,
                onCalibrateClick = { viewModel.recalibrateWithAi() },
                onToggleManualAnchor = { viewModel.toggleCalibrateMode() },
                onMouthTapped = { nx, ny -> viewModel.updateMouthPosition(nx, ny) }
            )

            Spacer(modifier = Modifier.height(12.dp))

            // Primary Playback & Export Action Row
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                OutlinedButton(
                    onClick = { viewModel.previewSpeaking() },
                    enabled = !state.isExportingVideo && !state.isSynthesizingPreview,
                    shape = RoundedCornerShape(16.dp),
                    border = BorderStroke(
                        1.5.dp,
                        if (state.isSpeakingPreview) CoralPrimary else CyanAccent
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .testTag("preview_speaking_button")
                ) {
                    Icon(
                        imageVector = if (state.isSpeakingPreview) Icons.Filled.Stop else Icons.Filled.PlayArrow,
                        contentDescription = null,
                        tint = if (state.isSpeakingPreview) CoralPrimary else CyanAccent
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = if (state.isSpeakingPreview) {
                            stringResource(R.string.stop_preview)
                        } else {
                            stringResource(R.string.preview_speaking)
                        },
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White
                    )
                }

                Button(
                    onClick = { viewModel.exportAndSaveVideo() },
                    enabled = !state.isExportingVideo && !state.isAnalyzingPhoto,
                    shape = RoundedCornerShape(16.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = CoralPrimary,
                        contentColor = Color.White
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .height(52.dp)
                        .testTag("export_mp4_button")
                ) {
                    if (state.isExportingVideo) {
                        CircularProgressIndicator(
                            color = Color.White,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = "${(state.exportProgress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelLarge
                        )
                    } else {
                        Icon(
                            imageVector = Icons.Filled.MovieCreation,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = stringResource(R.string.export_mp4),
                            style = MaterialTheme.typography.labelLarge
                        )
                    }
                }
            }

            // Export Progress Bar
            AnimatedVisibility(visible = state.isExportingVideo) {
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    LinearProgressIndicator(
                        progress = { state.exportProgress.coerceIn(0f, 1f) },
                        color = CoralPrimary,
                        trackColor = StudioSurfaceElevated,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(6.dp)
                    )
                }
            }

            // Ready MP4 Card
            val exportedFile = remember(state.lastExportedVideoPath) {
                state.lastExportedVideoPath?.let { File(it) }?.takeIf { it.exists() }
            }
            AnimatedVisibility(visible = exportedFile != null && !state.isExportingVideo) {
                if (exportedFile != null) {
                    Card(
                        shape = RoundedCornerShape(18.dp),
                        colors = CardDefaults.cardColors(containerColor = SuccessGreen.copy(alpha = 0.12f)),
                        border = BorderStroke(1.dp, SuccessGreen.copy(alpha = 0.45f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Filled.VideoFile,
                                contentDescription = null,
                                tint = SuccessGreen,
                                modifier = Modifier.size(28.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "MP4 Talking Video Ready",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = Color.White
                                )
                                Text(
                                    text = "${exportedFile.name} • ${(exportedFile.length() / 1024)} KB",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            TextButton(
                                onClick = { onPlayExportedVideo(exportedFile, state.title) },
                                modifier = Modifier.testTag("play_exported_mp4_button")
                            ) {
                                Text("Watch", color = CyanAccent)
                            }
                            IconButton(
                                onClick = {
                                    val shareIntent = viewModel.createShareVideoIntent(exportedFile)
                                    context.startActivity(Intent.createChooser(shareIntent, "Share Talking Video"))
                                },
                                modifier = Modifier.testTag("share_exported_mp4_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Filled.Share,
                                    contentDescription = "Share MP4 video",
                                    tint = SuccessGreen
                                )
                            }
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            // Studio Controls Card
            Card(
                shape = RoundedCornerShape(22.dp),
                colors = CardDefaults.cardColors(containerColor = StudioSurface),
                border = BorderStroke(1.dp, StudioOutline),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column {
                    TabRow(
                        selectedTabIndex = selectedTab,
                        containerColor = StudioSurfaceElevated,
                        contentColor = CoralPrimary
                    ) {
                        Tab(
                            selected = selectedTab == 0,
                            onClick = { selectedTab = 0 },
                            text = { Text("Script & AI", style = MaterialTheme.typography.labelLarge) }
                        )
                        Tab(
                            selected = selectedTab == 1,
                            onClick = { selectedTab = 1 },
                            text = { Text("Voice & Motion", style = MaterialTheme.typography.labelLarge) }
                        )
                        Tab(
                            selected = selectedTab == 2,
                            onClick = { selectedTab = 2 },
                            text = { Text("Style & Face", style = MaterialTheme.typography.labelLarge) }
                        )
                    }

                    Column(modifier = Modifier.padding(16.dp)) {
                        when (selectedTab) {
                            0 -> ScriptAndAiTab(
                                state = state,
                                onTitleChange = viewModel::updateTitle,
                                onTopicChange = viewModel::updateTopicPrompt,
                                onScriptChange = viewModel::updateScriptText,
                                onLanguageSelect = viewModel::updateLanguage,
                                onMoodSelect = viewModel::updateMood,
                                onGenerateScript = viewModel::generateAiScript
                            )
                            1 -> VoiceAndMotionTab(
                                state = state,
                                onPitchChange = viewModel::updateVoicePitch,
                                onSpeedChange = viewModel::updateVoiceSpeed,
                                onHeadMotionChange = viewModel::updateHeadMotion
                            )
                            else -> StyleAndFaceTab(
                                state = state,
                                onFrameStyleSelect = viewModel::updateFrameStyle,
                                onCaptionStyleSelect = viewModel::updateCaptionStyle,
                                onMouthWidthChange = viewModel::updateMouthWidth,
                                onUploadPhoto = launchPhotoPicker,
                                onUseSamplePortrait = { viewModel.loadSamplePortrait(runAiCalibration = false) }
                            )
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))
        }
    }
}

@Composable
private fun ScriptAndAiTab(
    state: StudioEditorState,
    onTitleChange: (String) -> Unit,
    onTopicChange: (String) -> Unit,
    onScriptChange: (String) -> Unit,
    onLanguageSelect: (VoiceLanguage) -> Unit,
    onMoodSelect: (DeliveryMood) -> Unit,
    onGenerateScript: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedTextField(
            value = state.title,
            onValueChange = onTitleChange,
            label = { Text("Video Title") },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = CyanAccent,
                unfocusedBorderColor = StudioOutline
            ),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("video_title_input")
        )

        Text(
            text = "Voice Language",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            VoiceLanguage.entries.forEach { lang ->
                FilterChip(
                    selected = state.language == lang,
                    onClick = { onLanguageSelect(lang) },
                    label = { Text(lang.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = CoralPrimary.copy(alpha = 0.22f),
                        selectedLabelColor = CoralPrimary
                    )
                )
            }
        }

        Text(
            text = "Delivery Mood",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurface
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DeliveryMood.entries.forEach { mood ->
                FilterChip(
                    selected = state.mood == mood,
                    onClick = { onMoodSelect(mood) },
                    label = { Text(mood.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = CyanAccent.copy(alpha = 0.22f),
                        selectedLabelColor = CyanAccent
                    )
                )
            }
        }

        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            OutlinedTextField(
                value = state.topicPrompt,
                onValueChange = onTopicChange,
                label = { Text("AI Topic (e.g., Diwali wish, Tech reel)") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = VioletSecondary,
                    unfocusedBorderColor = StudioOutline
                ),
                modifier = Modifier
                    .weight(1f)
                    .testTag("ai_topic_input")
            )
            Button(
                onClick = onGenerateScript,
                enabled = !state.isGeneratingScript,
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = VioletSecondary,
                    contentColor = StudioObsidian
                ),
                modifier = Modifier
                    .height(54.dp)
                    .testTag("ai_write_script_button")
            ) {
                if (state.isGeneratingScript) {
                    CircularProgressIndicator(
                        color = StudioObsidian,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(18.dp)
                    )
                } else {
                    Icon(
                        imageVector = Icons.Filled.AutoAwesome,
                        contentDescription = "Generate AI script"
                    )
                }
            }
        }

        OutlinedTextField(
            value = state.scriptText,
            onValueChange = onScriptChange,
            label = { Text("What should the photo say?") },
            minLines = 3,
            maxLines = 6,
            shape = RoundedCornerShape(14.dp),
            colors = OutlinedTextFieldDefaults.colors(
                focusedBorderColor = CoralPrimary,
                unfocusedBorderColor = StudioOutline
            ),
            supportingText = {
                Text("${state.scriptText.length}/2000 chars")
            },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("dialogue_script_input")
        )
    }
}

@Composable
private fun VoiceAndMotionTab(
    state: StudioEditorState,
    onPitchChange: (Float) -> Unit,
    onSpeedChange: (Float) -> Unit,
    onHeadMotionChange: (Float) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        SliderControlRow(
            label = "Voice Pitch",
            valueText = String.format("%.2fx", state.voicePitch),
            value = state.voicePitch,
            range = 0.6f..1.5f,
            accent = CoralPrimary,
            onValueChange = onPitchChange
        )
        SliderControlRow(
            label = "Speaking Speed",
            valueText = String.format("%.2fx", state.voiceSpeed),
            value = state.voiceSpeed,
            range = 0.6f..1.5f,
            accent = CyanAccent,
            onValueChange = onSpeedChange
        )
        SliderControlRow(
            label = "Head Nod & Blink Intensity",
            valueText = String.format("%.1fx", state.headMotionIntensity),
            value = state.headMotionIntensity,
            range = 0f..2f,
            accent = VioletSecondary,
            onValueChange = onHeadMotionChange
        )
    }
}

@Composable
private fun StyleAndFaceTab(
    state: StudioEditorState,
    onFrameStyleSelect: (FrameStyle) -> Unit,
    onCaptionStyleSelect: (CaptionStyle) -> Unit,
    onMouthWidthChange: (Float) -> Unit,
    onUploadPhoto: () -> Unit,
    onUseSamplePortrait: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Text(
            text = "Video Frame Style",
            style = MaterialTheme.typography.labelLarge
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            FrameStyle.entries.forEach { frame ->
                FilterChip(
                    selected = state.frameStyle == frame,
                    onClick = { onFrameStyleSelect(frame) },
                    label = { Text(frame.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = CoralPrimary.copy(alpha = 0.22f),
                        selectedLabelColor = CoralPrimary
                    )
                )
            }
        }

        Text(
            text = "Caption Overlay",
            style = MaterialTheme.typography.labelLarge
        )
        Row(
            modifier = Modifier.horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            CaptionStyle.entries.forEach { cap ->
                FilterChip(
                    selected = state.captionStyle == cap,
                    onClick = { onCaptionStyleSelect(cap) },
                    label = { Text(cap.label) },
                    colors = FilterChipDefaults.filterChipColors(
                        selectedContainerColor = CyanAccent.copy(alpha = 0.22f),
                        selectedLabelColor = CyanAccent
                    )
                )
            }
        }

        SliderControlRow(
            label = "Mouth Width Calibration",
            valueText = "${(state.calibration.mouthWidth * 100).toInt()}%",
            value = state.calibration.mouthWidth,
            range = 0.06f..0.38f,
            accent = CyanAccent,
            onValueChange = onMouthWidthChange
        )

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            OutlinedButton(
                onClick = onUploadPhoto,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("style_upload_photo_button")
            ) {
                Icon(
                    imageVector = Icons.Filled.AddPhotoAlternate,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Upload Photo")
            }
            OutlinedButton(
                onClick = onUseSamplePortrait,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .weight(1f)
                    .testTag("use_demo_portrait_button")
            ) {
                Text("Demo Portrait")
            }
        }
    }
}

@Composable
private fun SliderControlRow(
    label: String,
    valueText: String,
    value: Float,
    range: ClosedFloatingPointRange<Float>,
    accent: Color,
    onValueChange: (Float) -> Unit
) {
    Column {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text(text = label, style = MaterialTheme.typography.labelLarge)
            Text(text = valueText, style = MaterialTheme.typography.labelLarge, color = accent)
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = range,
            colors = SliderDefaults.colors(
                thumbColor = accent,
                activeTrackColor = accent
            )
        )
    }
}
