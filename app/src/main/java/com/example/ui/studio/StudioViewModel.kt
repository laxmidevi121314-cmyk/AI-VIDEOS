package com.example.ui.studio

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.example.R
import com.example.ai.TalkingPhotoAiService
import com.example.data.firebase.ProjectRepository
import com.example.data.model.BgmStyle
import com.example.data.model.CaptionStyle
import com.example.data.model.DeliveryMood
import com.example.data.model.FaceCalibration
import com.example.data.model.FrameStyle
import com.example.data.model.PromoTemplate
import com.example.data.model.TalkingProject
import com.example.data.model.UserProfile
import com.example.data.model.VideoAspect
import com.example.data.model.VoiceLanguage
import com.example.media.PromoBranding
import com.example.media.SynthesizedSpeech
import com.example.media.TalkingVideoExporter
import com.example.media.VoiceSynthesisEngine
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.firestore.FirebaseFirestoreException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.util.UUID
import kotlin.math.max
import kotlin.math.roundToInt

private const val TAG = "StudioViewModel"

sealed interface ProjectsUiState {
    data object Loading : ProjectsUiState
    data class Success(val projects: List<TalkingProject>) : ProjectsUiState
    data class Error(val message: String) : ProjectsUiState
}

data class StudioEditorState(
    val projectId: String? = null,
    val title: String = "Distributor Promo",
    val scriptText: String = VoiceLanguage.HI_IN.samplePromptHint,
    val topicPrompt: String = PromoTemplate.WholesaleOffer.defaultTopicHint,
    val language: VoiceLanguage = VoiceLanguage.HI_IN,
    val mood: DeliveryMood = DeliveryMood.Energetic,
    val promoTemplate: PromoTemplate = PromoTemplate.WholesaleOffer,
    val videoAspect: VideoAspect = VideoAspect.Reels916,
    val bgmStyle: BgmStyle = BgmStyle.Corporate,
    val businessName: String = "",
    val offerBadge: String = PromoTemplate.WholesaleOffer.defaultBadgeHint,
    val contactPhone: String = "",
    val voicePitch: Float = 1.0f,
    val voiceSpeed: Float = 1.04f,
    val calibration: FaceCalibration = FaceCalibration(
        mouthX = 0.50f,
        mouthY = 0.50f,
        mouthWidth = 0.16f,
        leftEyeX = 0.43f,
        leftEyeY = 0.37f,
        rightEyeX = 0.57f,
        rightEyeY = 0.37f,
        photoLabel = "Studio Presenter"
    ),
    val headMotionIntensity: Float = 1.0f,
    val captionStyle: CaptionStyle = CaptionStyle.Neon,
    val frameStyle: FrameStyle = FrameStyle.Cinema,
    val portraitBitmap: Bitmap? = null,
    val productBitmap: Bitmap? = null,
    val localPhotoFile: String? = null,
    val localProductFile: String? = null,
    val localVideoFile: String? = null,
    val isCalibrateMode: Boolean = false,
    val isAnalyzingPhoto: Boolean = false,
    val isGeneratingScript: Boolean = false,
    val isSynthesizingPreview: Boolean = false,
    val isSpeakingPreview: Boolean = false,
    val previewOpenness: Float = 0f,
    val previewProgress: Float = 0f,
    val previewTimeSec: Float = 0f,
    val isSavingProject: Boolean = false,
    val isExportingVideo: Boolean = false,
    val exportProgress: Float = 0f,
    val lastExportedVideoPath: String? = null,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)

class StudioViewModel(
    private val projectRepository: ProjectRepository,
    private val aiService: TalkingPhotoAiService,
    private val voiceEngine: VoiceSynthesisEngine,
    private val appContext: Context,
    private val currentUserId: String
) : ViewModel() {

    val projectsState: StateFlow<ProjectsUiState> = projectRepository.observeProjects(currentUserId)
        .map<List<TalkingProject>, ProjectsUiState> { ProjectsUiState.Success(it) }
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            val rootError = firestoreError ?: error
            Log.w(TAG, "Error observing projects", rootError)
            emit(ProjectsUiState.Error(rootError.localizedMessage ?: "Failed to load projects"))
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = ProjectsUiState.Loading
        )

    val userProfile: StateFlow<UserProfile?> = projectRepository.observeUserProfile(currentUserId)
        .catch { error ->
            val firestoreError = generateSequence(error) { it.cause }
                .filterIsInstance<FirebaseFirestoreException>()
                .firstOrNull()
            if (firestoreError == null && error is CancellationException) throw error
            Log.w(TAG, "Error observing user profile", firestoreError ?: error)
            emit(null)
        }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5_000L),
            initialValue = null
        )

    private val _editorState = MutableStateFlow(StudioEditorState())
    val editorState: StateFlow<StudioEditorState> = _editorState.asStateFlow()

    private var previewJob: Job? = null
    private var activeSpeechCache: SynthesizedSpeech? = null

    init {
        loadSamplePortrait(runAiCalibration = false)
    }

    fun syncUserProfile(user: FirebaseUser) {
        viewModelScope.launch {
            projectRepository.ensureUserProfile(user)
        }
    }

    fun loadSamplePortrait(runAiCalibration: Boolean = false) {
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                BitmapFactory.decodeResource(appContext.resources, R.drawable.img_sample_avatar)
            }
            if (bmp != null) {
                _editorState.update {
                    it.copy(
                        portraitBitmap = bmp,
                        localPhotoFile = null,
                        calibration = FaceCalibration(
                            mouthX = 0.50f,
                            mouthY = 0.49f,
                            mouthWidth = 0.16f,
                            leftEyeX = 0.43f,
                            leftEyeY = 0.36f,
                            rightEyeX = 0.57f,
                            rightEyeY = 0.36f,
                            photoLabel = "Studio Portrait"
                        ),
                        statusMessage = if (runAiCalibration) "Analyzing studio portrait..." else null,
                        errorMessage = null
                    )
                }
                if (runAiCalibration) {
                    recalibrateWithAi()
                }
            }
        }
    }

    fun onPhotoPicked(uri: Uri) {
        stopPreview()
        viewModelScope.launch {
            _editorState.update {
                it.copy(
                    isAnalyzingPhoto = true,
                    errorMessage = null,
                    statusMessage = "Photo loaded! AI is detecting face & mouth..."
                )
            }
            try {
                val (bmp, fileName) = withContext(Dispatchers.IO) {
                    val decoded = decodeScaledBitmap(uri, maxDim = 1024)
                        ?: throw IllegalStateException("Could not decode the selected photo.")
                    val photosDir = File(appContext.filesDir, "photos").apply { mkdirs() }
                    val fileName = "photo_${UUID.randomUUID().toString().take(10)}.jpg"
                    val outFile = File(photosDir, fileName)
                    FileOutputStream(outFile).use { fos ->
                        decoded.compress(Bitmap.CompressFormat.JPEG, 90, fos)
                    }
                    decoded to fileName
                }

                _editorState.update {
                    it.copy(
                        portraitBitmap = bmp,
                        localPhotoFile = fileName,
                        lastExportedVideoPath = null,
                        localVideoFile = null
                    )
                }
                activeSpeechCache = null

                val state = _editorState.value
                val calibration = aiService.analyzePhotoAndSuggest(bmp, state.language, state.mood)
                _editorState.update {
                    it.copy(
                        isAnalyzingPhoto = false,
                        calibration = calibration,
                        title = calibration.suggestedTitle,
                        scriptText = calibration.suggestedScript,
                        offerBadge = calibration.suggestedOfferBadge.ifBlank { it.offerBadge },
                        statusMessage = "Face calibrated (${calibration.photoLabel}) & promo ready!"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Photo upload/calibration failed", e)
                _editorState.update {
                    it.copy(
                        isAnalyzingPhoto = false,
                        statusMessage = null,
                        errorMessage = e.localizedMessage ?: "AI photo analysis failed. You can still tap the mouth position manually."
                    )
                }
            }
        }
    }

    fun onProductPhotoPicked(uri: Uri) {
        stopPreview()
        viewModelScope.launch {
            try {
                val (bmp, fileName) = withContext(Dispatchers.IO) {
                    val decoded = decodeScaledBitmap(uri, maxDim = 1024)
                        ?: throw IllegalStateException("Could not decode the selected product photo.")
                    val photosDir = File(appContext.filesDir, "photos").apply { mkdirs() }
                    val fileName = "product_${UUID.randomUUID().toString().take(10)}.jpg"
                    val outFile = File(photosDir, fileName)
                    FileOutputStream(outFile).use { fos ->
                        decoded.compress(Bitmap.CompressFormat.JPEG, 92, fos)
                    }
                    decoded to fileName
                }
                _editorState.update {
                    it.copy(
                        productBitmap = bmp,
                        localProductFile = fileName,
                        lastExportedVideoPath = null,
                        localVideoFile = null,
                        statusMessage = "Product showcase photo added! Middle scene activated."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Product photo pick failed", e)
                _editorState.update {
                    it.copy(errorMessage = e.localizedMessage ?: "Could not load product image.")
                }
            }
        }
    }

    fun clearProductPhoto() {
        _editorState.update {
            it.copy(
                productBitmap = null,
                localProductFile = null,
                statusMessage = "Product showcase removed."
            )
        }
    }

    fun recalibrateWithAi() {
        val bmp = _editorState.value.portraitBitmap ?: return
        viewModelScope.launch {
            _editorState.update {
                it.copy(
                    isAnalyzingPhoto = true,
                    errorMessage = null,
                    statusMessage = "AI calibrating face landmarks..."
                )
            }
            try {
                val state = _editorState.value
                val calibration = aiService.analyzePhotoAndSuggest(bmp, state.language, state.mood)
                _editorState.update {
                    it.copy(
                        isAnalyzingPhoto = false,
                        calibration = calibration,
                        statusMessage = "Detected ${calibration.photoLabel}. Landmarks updated!"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI calibration failed", e)
                _editorState.update {
                    it.copy(
                        isAnalyzingPhoto = false,
                        statusMessage = null,
                        errorMessage = e.localizedMessage ?: "AI face calibration failed."
                    )
                }
            }
        }
    }

    fun generateAiScript() {
        val state = _editorState.value
        if (state.isGeneratingScript) return
        viewModelScope.launch {
            _editorState.update {
                it.copy(
                    isGeneratingScript = true,
                    errorMessage = null,
                    statusMessage = "Gemini is creating your distributor promo..."
                )
            }
            try {
                val plan = aiService.generateDistributorPromoPlan(
                    topic = state.topicPrompt,
                    photoLabel = state.calibration.photoLabel,
                    promoTemplateLabel = state.promoTemplate.label,
                    businessName = state.businessName,
                    offerBadge = state.offerBadge,
                    contactPhone = state.contactPhone,
                    language = state.language,
                    mood = state.mood
                )
                activeSpeechCache = null
                _editorState.update {
                    it.copy(
                        isGeneratingScript = false,
                        title = plan.title,
                        scriptText = plan.script,
                        offerBadge = it.offerBadge.ifBlank { plan.offerBadge },
                        statusMessage = "Promo script ready! Tap Preview Speaking to watch."
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "AI promo generation failed", e)
                _editorState.update {
                    it.copy(
                        isGeneratingScript = false,
                        statusMessage = null,
                        errorMessage = e.localizedMessage ?: "Failed to generate AI promo."
                    )
                }
            }
        }
    }

    fun previewSpeaking() {
        val state = _editorState.value
        if (state.scriptText.isBlank()) {
            _editorState.update { it.copy(errorMessage = "Please enter or generate dialogue text first.") }
            return
        }
        if (state.isSpeakingPreview) {
            stopPreview()
            return
        }

        previewJob?.cancel()
        previewJob = viewModelScope.launch {
            _editorState.update {
                it.copy(
                    isSynthesizingPreview = true,
                    errorMessage = null,
                    statusMessage = "Preparing voice synthesis..."
                )
            }
            try {
                val speech = voiceEngine.synthesizeSpeech(
                    projectId = state.projectId ?: "preview",
                    scriptText = state.scriptText,
                    language = state.language,
                    pitch = state.voicePitch,
                    speed = state.voiceSpeed,
                    bgmStyle = state.bgmStyle,
                    fps = 24
                )
                activeSpeechCache = speech

                _editorState.update {
                    it.copy(
                        isSynthesizingPreview = false,
                        isSpeakingPreview = true,
                        statusMessage = if (speech.usedLiveTtsFallback) {
                            "Speaking with live voice preview..."
                        } else {
                            "Playing lip-synced speech..."
                        }
                    )
                }

                var playbackFinished = false
                if (!speech.usedLiveTtsFallback && speech.wavFile != null) {
                    voiceEngine.playWavFile(
                        wavFile = speech.wavFile,
                        onCompletion = { playbackFinished = true },
                        onError = { err ->
                            playbackFinished = true
                            _editorState.update { it.copy(errorMessage = err) }
                        }
                    )
                } else {
                    voiceEngine.speakLiveFallback(
                        scriptText = state.scriptText,
                        language = state.language,
                        pitch = state.voicePitch,
                        speed = state.voiceSpeed
                    )
                }

                val startMs = System.currentTimeMillis()
                val durationMs = speech.durationMs.coerceAtLeast(1000L)
                val envelope = speech.amplitudeEnvelope

                while (isActive && !playbackFinished) {
                    val elapsedMs = if (!speech.usedLiveTtsFallback && speech.wavFile != null) {
                        val pos = voiceEngine.currentPlaybackPositionMs()
                        if (pos > 0L) pos else System.currentTimeMillis() - startMs
                    } else {
                        System.currentTimeMillis() - startMs
                    }

                    if (elapsedMs >= durationMs + 120L) {
                        playbackFinished = true
                        break
                    }

                    val progress = (elapsedMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f)
                    val frameIdx = ((elapsedMs * speech.fps) / 1000L).toInt()
                        .coerceIn(0, max(0, envelope.lastIndex))
                    val openness = envelope.getOrElse(frameIdx) { 0f }

                    _editorState.update {
                        it.copy(
                            previewOpenness = openness,
                            previewProgress = progress,
                            previewTimeSec = elapsedMs / 1000f
                        )
                    }
                    delay(33L)
                }

                _editorState.update {
                    it.copy(
                        isSpeakingPreview = false,
                        previewOpenness = 0f,
                        previewProgress = 0f,
                        statusMessage = null
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Voice preview failed", e)
                _editorState.update {
                    it.copy(
                        isSynthesizingPreview = false,
                        isSpeakingPreview = false,
                        previewOpenness = 0f,
                        statusMessage = null,
                        errorMessage = e.localizedMessage ?: "Voice synthesis failed."
                    )
                }
            }
        }
    }

    fun stopPreview() {
        previewJob?.cancel()
        previewJob = null
        voiceEngine.stopPlayback()
        _editorState.update {
            it.copy(
                isSynthesizingPreview = false,
                isSpeakingPreview = false,
                previewOpenness = 0f,
                previewProgress = 0f,
                statusMessage = null
            )
        }
    }

    fun saveDraftProject() {
        val state = _editorState.value
        if (state.scriptText.isBlank()) {
            _editorState.update { it.copy(errorMessage = "Write a dialogue script before saving.") }
            return
        }
        viewModelScope.launch {
            _editorState.update { it.copy(isSavingProject = true, errorMessage = null) }
            val result = projectRepository.saveProject(buildProjectModel(state), state.projectId)
            result.onSuccess { id ->
                _editorState.update {
                    it.copy(
                        projectId = id,
                        isSavingProject = false,
                        statusMessage = "Project saved to your cloud library!"
                    )
                }
            }.onFailure { err ->
                _editorState.update {
                    it.copy(
                        isSavingProject = false,
                        errorMessage = err.localizedMessage ?: "Failed to save project."
                    )
                }
            }
        }
    }

    fun exportAndSaveVideo() {
        val state = _editorState.value
        val portrait = state.portraitBitmap
        if (portrait == null) {
            _editorState.update { it.copy(errorMessage = "Please upload or select a photo first.") }
            return
        }
        if (state.scriptText.isBlank()) {
            _editorState.update { it.copy(errorMessage = "Please enter or generate dialogue text first.") }
            return
        }
        stopPreview()

        viewModelScope.launch {
            _editorState.update {
                it.copy(
                    isExportingVideo = true,
                    exportProgress = 0.05f,
                    errorMessage = null,
                    statusMessage = "Synthesizing speech & rendering MP4 video..."
                )
            }
            try {
                // 1. Save project metadata in Firestore first so we have a stable ID
                val savedId = projectRepository.saveProject(buildProjectModel(state), state.projectId)
                    .getOrElse { throw it }

                _editorState.update { it.copy(projectId = savedId) }

                // 2. Synthesize speech WAV + optional auto-ducked BGM + lip-sync envelope
                val speech = voiceEngine.synthesizeSpeech(
                    projectId = savedId,
                    scriptText = state.scriptText,
                    language = state.language,
                    pitch = state.voicePitch,
                    speed = state.voiceSpeed,
                    bgmStyle = state.bgmStyle,
                    fps = 24
                )
                activeSpeechCache = speech

                // 3. Render & mux MP4 video
                val outFile = TalkingVideoExporter.exportMp4(
                    context = appContext,
                    projectId = savedId,
                    portrait = portrait,
                    calibration = state.calibration,
                    speech = speech,
                    scriptText = state.scriptText,
                    frameStyle = state.frameStyle,
                    captionStyle = state.captionStyle,
                    headMotionIntensity = state.headMotionIntensity,
                    videoAspect = state.videoAspect,
                    branding = PromoBranding(
                        businessName = state.businessName,
                        offerBadge = state.offerBadge,
                        contactPhone = state.contactPhone,
                        productBitmap = state.productBitmap
                    ),
                    onProgress = { progress ->
                        _editorState.update { it.copy(exportProgress = progress.coerceIn(0f, 1f)) }
                    }
                )

                val durationSec = speech.durationMs / 1000.0
                projectRepository.markExported(
                    projectId = savedId,
                    localVideoFile = outFile.name,
                    durationSec = durationSec
                )

                _editorState.update {
                    it.copy(
                        isExportingVideo = false,
                        exportProgress = 1f,
                        localVideoFile = outFile.name,
                        lastExportedVideoPath = outFile.absolutePath,
                        statusMessage = "Talking MP4 video ready (${String.format("%.1fs", durationSec)})!"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Export failed", e)
                _editorState.update {
                    it.copy(
                        isExportingVideo = false,
                        exportProgress = 0f,
                        statusMessage = null,
                        errorMessage = e.localizedMessage ?: "Failed to export talking MP4 video."
                    )
                }
            }
        }
    }

    fun loadProjectIntoStudio(project: TalkingProject) {
        stopPreview()
        viewModelScope.launch {
            val bmp = withContext(Dispatchers.IO) {
                val photoName = project.localPhotoFile
                val photoFile = if (!photoName.isNullOrBlank()) {
                    File(File(appContext.filesDir, "photos"), photoName)
                } else null
                if (photoFile != null && photoFile.exists()) {
                    BitmapFactory.decodeFile(photoFile.absolutePath)
                } else {
                    BitmapFactory.decodeResource(appContext.resources, R.drawable.img_sample_avatar)
                }
            }
            val productBmp = withContext(Dispatchers.IO) {
                val prodName = project.localProductFile
                val prodFile = if (!prodName.isNullOrBlank()) {
                    File(File(appContext.filesDir, "photos"), prodName)
                } else null
                if (prodFile != null && prodFile.exists()) {
                    BitmapFactory.decodeFile(prodFile.absolutePath)
                } else null
            }
            val videoFile = project.localVideoFile?.let {
                File(File(appContext.filesDir, "videos"), it).takeIf { f -> f.exists() }
            }
            _editorState.update {
                it.copy(
                    projectId = project.id,
                    title = project.title,
                    scriptText = project.scriptText,
                    language = VoiceLanguage.fromTag(project.languageTag),
                    mood = DeliveryMood.fromValue(project.mood),
                    promoTemplate = PromoTemplate.fromValue(project.promoTemplate),
                    videoAspect = VideoAspect.fromValue(project.videoAspect),
                    bgmStyle = BgmStyle.fromValue(project.bgmStyle),
                    businessName = project.businessName,
                    offerBadge = project.offerBadge,
                    contactPhone = project.contactPhone,
                    voicePitch = project.voicePitch.toFloat().coerceIn(0.6f, 1.5f),
                    voiceSpeed = project.voiceSpeed.toFloat().coerceIn(0.6f, 1.5f),
                    calibration = FaceCalibration(
                        mouthX = project.mouthX.toFloat().coerceIn(0.1f, 0.9f),
                        mouthY = project.mouthY.toFloat().coerceIn(0.1f, 0.9f),
                        mouthWidth = project.mouthWidth.toFloat().coerceIn(0.05f, 0.5f),
                        photoLabel = project.photoLabel
                    ),
                    headMotionIntensity = project.headTiltScale.toFloat().coerceIn(0f, 2f),
                    captionStyle = CaptionStyle.fromValue(project.captionStyle),
                    frameStyle = FrameStyle.fromValue(project.frameStyle),
                    portraitBitmap = bmp,
                    productBitmap = productBmp,
                    localPhotoFile = project.localPhotoFile,
                    localProductFile = project.localProductFile,
                    localVideoFile = project.localVideoFile,
                    lastExportedVideoPath = videoFile?.absolutePath,
                    statusMessage = "Loaded \"${project.title}\" into Studio",
                    errorMessage = null
                )
            }
        }
    }

    fun startNewProject() {
        stopPreview()
        activeSpeechCache = null
        _editorState.update { current ->
            StudioEditorState(
                language = current.language,
                businessName = current.businessName,
                contactPhone = current.contactPhone,
                portraitBitmap = current.portraitBitmap,
                localPhotoFile = current.localPhotoFile,
                calibration = current.calibration
            )
        }
    }

    fun deleteProject(project: TalkingProject) {
        viewModelScope.launch {
            val res = projectRepository.deleteProject(project.id)
            res.onSuccess {
                withContext(Dispatchers.IO) {
                    project.localVideoFile?.let {
                        File(File(appContext.filesDir, "videos"), it).delete()
                    }
                }
                if (_editorState.value.projectId == project.id) {
                    _editorState.update { it.copy(projectId = null, localVideoFile = null, lastExportedVideoPath = null) }
                }
            }.onFailure { err ->
                _editorState.update {
                    it.copy(errorMessage = err.localizedMessage ?: "Failed to delete project.")
                }
            }
        }
    }

    fun deleteAccountAndCloudData(
        user: FirebaseUser,
        onComplete: () -> Unit,
        onError: (String) -> Unit
    ) {
        stopPreview()
        viewModelScope.launch {
            try {
                projectRepository.deleteAllUserData(user.uid).getOrElse { throw it }
                withContext(Dispatchers.IO) {
                    listOf("photos", "videos", "audio").forEach { dirName ->
                        File(appContext.filesDir, dirName).deleteRecursively()
                    }
                }
                user.delete().await()
                onComplete()
            } catch (e: CancellationException) {
                throw e
            } catch (e: com.google.firebase.auth.FirebaseAuthRecentLoginRequiredException) {
                onError("For security, please Sign Out and Sign In again before deleting your account.")
            } catch (e: Exception) {
                Log.e(TAG, "Account deletion failed", e)
                onError(e.localizedMessage ?: "Could not delete account. Please try again.")
            }
        }
    }

    fun updatePreferredLanguage(language: VoiceLanguage) {
        viewModelScope.launch {
            projectRepository.updatePreferredLanguage(language.tag)
        }
    }

    fun resolveLocalVideoFile(fileName: String?): File? {
        if (fileName.isNullOrBlank()) return null
        val file = File(File(appContext.filesDir, "videos"), fileName)
        return file.takeIf { it.exists() && it.length() > 0L }
    }

    fun resolveLocalPhotoFile(fileName: String?): File? {
        if (fileName.isNullOrBlank()) return null
        val file = File(File(appContext.filesDir, "photos"), fileName)
        return file.takeIf { it.exists() && it.length() > 0L }
    }

    fun createShareVideoIntent(videoFile: File): Intent {
        val uri = FileProvider.getUriForFile(
            appContext,
            "${appContext.packageName}.fileprovider",
            videoFile
        )
        return Intent(Intent.ACTION_SEND).apply {
            type = "video/mp4"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_TEXT, "Made with BoltiPhoto AI Talking Video Studio")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    }

    fun updateTitle(value: String) {
        _editorState.update { it.copy(title = value.take(80)) }
    }

    fun updateScriptText(value: String) {
        activeSpeechCache = null
        _editorState.update { it.copy(scriptText = value.take(2000)) }
    }

    fun updateTopicPrompt(value: String) {
        _editorState.update { it.copy(topicPrompt = value.take(200)) }
    }

    fun updateLanguage(language: VoiceLanguage) {
        activeSpeechCache = null
        _editorState.update { it.copy(language = language) }
    }

    fun updateMood(mood: DeliveryMood) {
        _editorState.update { it.copy(mood = mood) }
    }

    fun updateVoicePitch(pitch: Float) {
        activeSpeechCache = null
        _editorState.update { it.copy(voicePitch = pitch.coerceIn(0.6f, 1.5f)) }
    }

    fun updateVoiceSpeed(speed: Float) {
        activeSpeechCache = null
        _editorState.update { it.copy(voiceSpeed = speed.coerceIn(0.6f, 1.5f)) }
    }

    fun updateHeadMotion(intensity: Float) {
        _editorState.update { it.copy(headMotionIntensity = intensity.coerceIn(0f, 2f)) }
    }

    fun selectPromoTemplate(template: PromoTemplate) {
        _editorState.update { current ->
            val shouldUpdateTopic = current.topicPrompt.isBlank() ||
                PromoTemplate.entries.any { it.defaultTopicHint == current.topicPrompt }
            val shouldUpdateBadge = current.offerBadge.isBlank() ||
                PromoTemplate.entries.any { it.defaultBadgeHint == current.offerBadge }
            current.copy(
                promoTemplate = template,
                topicPrompt = if (shouldUpdateTopic) template.defaultTopicHint else current.topicPrompt,
                offerBadge = if (shouldUpdateBadge) template.defaultBadgeHint else current.offerBadge,
                mood = if (template == PromoTemplate.Personal) DeliveryMood.Natural else DeliveryMood.Energetic
            )
        }
    }

    fun updateVideoAspect(aspect: VideoAspect) {
        _editorState.update { it.copy(videoAspect = aspect) }
    }

    fun updateBgmStyle(bgmStyle: BgmStyle) {
        activeSpeechCache = null
        _editorState.update { it.copy(bgmStyle = bgmStyle) }
    }

    fun updateBusinessName(value: String) {
        _editorState.update { it.copy(businessName = value.take(60)) }
    }

    fun updateOfferBadge(value: String) {
        _editorState.update { it.copy(offerBadge = value.take(32)) }
    }

    fun updateContactPhone(value: String) {
        _editorState.update { it.copy(contactPhone = value.take(24)) }
    }

    fun updateFrameStyle(style: FrameStyle) {
        _editorState.update { it.copy(frameStyle = style) }
    }

    fun updateCaptionStyle(style: CaptionStyle) {
        _editorState.update { it.copy(captionStyle = style) }
    }

    fun toggleCalibrateMode() {
        _editorState.update { it.copy(isCalibrateMode = !it.isCalibrateMode) }
    }

    fun updateMouthPosition(normX: Float, normY: Float) {
        _editorState.update { state ->
            state.copy(
                calibration = state.calibration.copy(
                    mouthX = normX.coerceIn(0.15f, 0.85f),
                    mouthY = normY.coerceIn(0.15f, 0.88f)
                )
            )
        }
    }

    fun updateMouthWidth(width: Float) {
        _editorState.update { state ->
            state.copy(
                calibration = state.calibration.copy(
                    mouthWidth = width.coerceIn(0.06f, 0.38f)
                )
            )
        }
    }

    fun dismissBanner() {
        _editorState.update { it.copy(statusMessage = null, errorMessage = null) }
    }

    private fun buildProjectModel(state: StudioEditorState): TalkingProject {
        val duration = (activeSpeechCache?.durationMs ?: 0L) / 1000.0
        return TalkingProject(
            id = state.projectId.orEmpty(),
            userId = currentUserId,
            title = state.title,
            scriptText = state.scriptText,
            languageTag = state.language.tag,
            mood = state.mood.value,
            voicePitch = state.voicePitch.toDouble(),
            voiceSpeed = state.voiceSpeed.toDouble(),
            mouthX = state.calibration.mouthX.toDouble(),
            mouthY = state.calibration.mouthY.toDouble(),
            mouthWidth = state.calibration.mouthWidth.toDouble(),
            headTiltScale = state.headMotionIntensity.toDouble(),
            captionStyle = state.captionStyle.value,
            frameStyle = state.frameStyle.value,
            photoLabel = state.calibration.photoLabel,
            promoTemplate = state.promoTemplate.value,
            videoAspect = state.videoAspect.value,
            bgmStyle = state.bgmStyle.value,
            businessName = state.businessName,
            offerBadge = state.offerBadge,
            contactPhone = state.contactPhone,
            localProductFile = state.localProductFile,
            durationSec = duration,
            exportedVideo = !state.localVideoFile.isNullOrBlank(),
            localPhotoFile = state.localPhotoFile,
            localVideoFile = state.localVideoFile
        )
    }

    private fun decodeScaledBitmap(uri: Uri, maxDim: Int): Bitmap? {
        val raw = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val source = ImageDecoder.createSource(appContext.contentResolver, uri)
            ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
                decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
                val w = info.size.width
                val h = info.size.height
                val largest = max(w, h)
                if (largest > maxDim) {
                    val scale = maxDim.toFloat() / largest.toFloat()
                    decoder.setTargetSize(
                        (w * scale).roundToInt().coerceAtLeast(1),
                        (h * scale).roundToInt().coerceAtLeast(1)
                    )
                }
            }
        } else {
            @Suppress("DEPRECATION")
            appContext.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream)
            }
        } ?: return null

        val largest = max(raw.width, raw.height)
        val scaled = if (largest > maxDim) {
            val scale = maxDim.toFloat() / largest.toFloat()
            Bitmap.createScaledBitmap(
                raw,
                (raw.width * scale).roundToInt().coerceAtLeast(1),
                (raw.height * scale).roundToInt().coerceAtLeast(1),
                true
            )
        } else {
            raw
        }
        return if (scaled.config != Bitmap.Config.ARGB_8888) {
            scaled.copy(Bitmap.Config.ARGB_8888, false)
        } else {
            scaled
        }
    }

    override fun onCleared() {
        super.onCleared()
        previewJob?.cancel()
        voiceEngine.release()
    }
}
