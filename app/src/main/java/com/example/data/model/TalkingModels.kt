package com.example.data.model

import androidx.annotation.Keep
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentId
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.IgnoreExtraProperties

enum class VoiceLanguage(val tag: String, val label: String, val samplePromptHint: String) {
    HI_IN("hi-IN", "Hindi", "Namaste! Aaj ka din bahut hi shandaar hai."),
    EN_IN("en-IN", "Hinglish / IN", "Hello dosto! Welcome to my AI talking photo video."),
    EN_US("en-US", "English", "Hey everyone! Watch this photo come alive with AI.");

    companion object {
        fun fromTag(tag: String): VoiceLanguage =
            entries.firstOrNull { it.tag == tag } ?: HI_IN
    }
}

enum class DeliveryMood(val value: String, val label: String) {
    Natural("Natural", "Natural"),
    Energetic("Energetic", "Energetic"),
    Calm("Calm", "Calm"),
    Dramatic("Dramatic", "Dramatic"),
    NewsAnchor("NewsAnchor", "News Anchor"),
    Shayari("Shayari", "Shayari / Poetic");

    companion object {
        fun fromValue(raw: String): DeliveryMood =
            entries.firstOrNull { it.value == raw } ?: Natural
    }
}

enum class CaptionStyle(val value: String, val label: String) {
    Neon("Neon", "Neon Glow"),
    Classic("Classic", "Cinema Subtitle"),
    Minimal("Minimal", "Minimal Pill"),
    None("None", "No Captions");

    companion object {
        fun fromValue(raw: String): CaptionStyle =
            entries.firstOrNull { it.value == raw } ?: Neon
    }
}

enum class FrameStyle(val value: String, val label: String) {
    Cinema("Cinema", "Cinema Frame"),
    Podcast("Podcast", "Podcast Mic"),
    NeonPulse("NeonPulse", "Neon Pulse"),
    Clean("Clean", "Clean Full");

    companion object {
        fun fromValue(raw: String): FrameStyle =
            entries.firstOrNull { it.value == raw } ?: Cinema
    }
}

data class FaceCalibration(
    val mouthX: Float = 0.50f,
    val mouthY: Float = 0.54f,
    val mouthWidth: Float = 0.16f,
    val leftEyeX: Float = 0.42f,
    val leftEyeY: Float = 0.40f,
    val rightEyeX: Float = 0.58f,
    val rightEyeY: Float = 0.40f,
    val photoLabel: String = "Studio Portrait",
    val suggestedTitle: String = "My Talking Photo",
    val suggestedScript: String = ""
)

@Keep
@IgnoreExtraProperties
data class UserProfile(
    @DocumentId val id: String = "",
    val userId: String = "",
    val displayName: String = "",
    val preferredLanguage: String = VoiceLanguage.HI_IN.tag,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
)

@Keep
@IgnoreExtraProperties
data class TalkingProject(
    @DocumentId val id: String = "",
    val userId: String = "",
    val title: String = "New Talking Video",
    val scriptText: String = VoiceLanguage.HI_IN.samplePromptHint,
    val languageTag: String = VoiceLanguage.HI_IN.tag,
    val mood: String = DeliveryMood.Natural.value,
    val voicePitch: Double = 1.0,
    val voiceSpeed: Double = 1.0,
    val mouthX: Double = 0.50,
    val mouthY: Double = 0.54,
    val mouthWidth: Double = 0.16,
    val headTiltScale: Double = 1.0,
    val captionStyle: String = CaptionStyle.Neon.value,
    val frameStyle: String = FrameStyle.Cinema.value,
    val photoLabel: String = "Studio Portrait",
    val durationSec: Double = 0.0,
    val exportedVideo: Boolean = false,
    val localPhotoFile: String? = null,
    val localVideoFile: String? = null,
    val createdAt: Timestamp? = null,
    val updatedAt: Timestamp? = null
) {
    fun toCreateMap(ownerUid: String): Map<String, Any> {
        val raw = mutableMapOf<String, Any?>(
            "userId" to ownerUid,
            "title" to title.trim().ifEmpty { "Talking Photo" }.take(80),
            "scriptText" to scriptText.trim().ifEmpty { VoiceLanguage.HI_IN.samplePromptHint }.take(2000),
            "languageTag" to VoiceLanguage.fromTag(languageTag).tag,
            "mood" to DeliveryMood.fromValue(mood).value,
            "voicePitch" to voicePitch.coerceIn(0.6, 1.5),
            "voiceSpeed" to voiceSpeed.coerceIn(0.6, 1.5),
            "mouthX" to mouthX.coerceIn(0.1, 0.9),
            "mouthY" to mouthY.coerceIn(0.1, 0.9),
            "mouthWidth" to mouthWidth.coerceIn(0.05, 0.5),
            "headTiltScale" to headTiltScale.coerceIn(0.0, 2.0),
            "captionStyle" to CaptionStyle.fromValue(captionStyle).value,
            "frameStyle" to FrameStyle.fromValue(frameStyle).value,
            "photoLabel" to photoLabel.trim().take(100),
            "durationSec" to durationSec.coerceIn(0.0, 300.0),
            "exportedVideo" to exportedVideo,
            "localPhotoFile" to localPhotoFile?.take(200),
            "localVideoFile" to localVideoFile?.take(200),
            "createdAt" to FieldValue.serverTimestamp(),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        @Suppress("UNCHECKED_CAST")
        return raw.filterValues { it != null } as Map<String, Any>
    }

    fun toUpdateMap(): Map<String, Any> {
        val raw = mutableMapOf<String, Any?>(
            "title" to title.trim().ifEmpty { "Talking Photo" }.take(80),
            "scriptText" to scriptText.trim().ifEmpty { VoiceLanguage.HI_IN.samplePromptHint }.take(2000),
            "languageTag" to VoiceLanguage.fromTag(languageTag).tag,
            "mood" to DeliveryMood.fromValue(mood).value,
            "voicePitch" to voicePitch.coerceIn(0.6, 1.5),
            "voiceSpeed" to voiceSpeed.coerceIn(0.6, 1.5),
            "mouthX" to mouthX.coerceIn(0.1, 0.9),
            "mouthY" to mouthY.coerceIn(0.1, 0.9),
            "mouthWidth" to mouthWidth.coerceIn(0.05, 0.5),
            "headTiltScale" to headTiltScale.coerceIn(0.0, 2.0),
            "captionStyle" to CaptionStyle.fromValue(captionStyle).value,
            "frameStyle" to FrameStyle.fromValue(frameStyle).value,
            "photoLabel" to photoLabel.trim().take(100),
            "durationSec" to durationSec.coerceIn(0.0, 300.0),
            "exportedVideo" to exportedVideo,
            "localPhotoFile" to localPhotoFile?.take(200),
            "localVideoFile" to localVideoFile?.take(200),
            "updatedAt" to FieldValue.serverTimestamp()
        )
        @Suppress("UNCHECKED_CAST")
        return raw.filterValues { it != null } as Map<String, Any>
    }
}
