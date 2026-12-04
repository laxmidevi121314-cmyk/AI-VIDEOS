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
    Cinema("Cinema", "Business Pro"),
    Podcast("Podcast", "Live Studio"),
    NeonPulse("NeonPulse", "Glow Ad"),
    Clean("Clean", "Clean Full");

    companion object {
        fun fromValue(raw: String): FrameStyle =
            entries.firstOrNull { it.value == raw } ?: Cinema
    }
}

enum class PromoTemplate(
    val value: String,
    val label: String,
    val defaultTopicHint: String,
    val defaultBadgeHint: String
) {
    WholesaleOffer(
        value = "WholesaleOffer",
        label = "Wholesale Offer",
        defaultTopicHint = "Retailers ke liye 15% extra wholesale margin aur bulk scheme",
        defaultBadgeHint = "15% MARGIN"
    ),
    NewStock(
        value = "NewStock",
        label = "New Stock",
        defaultTopicHint = "Naya fast-moving stock ab godown mein ready hai, aaj hi order book karein",
        defaultBadgeHint = "NEW STOCK"
    ),
    FestivalScheme(
        value = "FestivalScheme",
        label = "Festival Scheme",
        defaultTopicHint = "Festive dhamaka scheme: har 10 peti par 1 peti bilkul free",
        defaultBadgeHint = "BUY 10 GET 1"
    ),
    DealerInvite(
        value = "DealerInvite",
        label = "Dealer Invite",
        defaultTopicHint = "Apne area ke dealership aur distributor partnership ke liye aaj hi judiye",
        defaultBadgeHint = "DEALERSHIP"
    ),
    Personal(
        value = "Personal",
        label = "Personal / Reel",
        defaultTopicHint = "Namaste dosto, aaj ka ek khaas sandesh",
        defaultBadgeHint = ""
    );

    companion object {
        fun fromValue(raw: String): PromoTemplate =
            entries.firstOrNull { it.value == raw } ?: WholesaleOffer
    }
}

enum class VideoAspect(
    val value: String,
    val label: String,
    val exportWidth: Int,
    val exportHeight: Int,
    val previewRatio: Float
) {
    Reels916("Reels916", "9:16 Reels / Status", 544, 960, 9f / 16f),
    Portrait34("Portrait34", "3:4 Classic", 544, 720, 3f / 4f),
    Square11("Square11", "1:1 Post", 640, 640, 1f);

    companion object {
        fun fromValue(raw: String): VideoAspect =
            entries.firstOrNull { it.value == raw } ?: Reels916
    }
}

enum class BgmStyle(val value: String, val label: String) {
    Off("Off", "Voice Only"),
    Corporate("Corporate", "Business Groove"),
    Energetic("Energetic", "Upbeat Promo");

    companion object {
        fun fromValue(raw: String): BgmStyle =
            entries.firstOrNull { it.value == raw } ?: Corporate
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
    val photoLabel: String = "Studio Presenter",
    val suggestedTitle: String = "Distributor Promo",
    val suggestedScript: String = "",
    val suggestedOfferBadge: String = ""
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
    val promoTemplate: String = PromoTemplate.WholesaleOffer.value,
    val videoAspect: String = VideoAspect.Reels916.value,
    val bgmStyle: String = BgmStyle.Corporate.value,
    val businessName: String = "",
    val offerBadge: String = "",
    val contactPhone: String = "",
    val localProductFile: String? = null,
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
            "promoTemplate" to PromoTemplate.fromValue(promoTemplate).value,
            "videoAspect" to VideoAspect.fromValue(videoAspect).value,
            "bgmStyle" to BgmStyle.fromValue(bgmStyle).value,
            "businessName" to businessName.trim().take(60),
            "offerBadge" to offerBadge.trim().take(32),
            "contactPhone" to contactPhone.trim().take(24),
            "localProductFile" to localProductFile?.take(200),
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
            "promoTemplate" to PromoTemplate.fromValue(promoTemplate).value,
            "videoAspect" to VideoAspect.fromValue(videoAspect).value,
            "bgmStyle" to BgmStyle.fromValue(bgmStyle).value,
            "businessName" to businessName.trim().take(60),
            "offerBadge" to offerBadge.trim().take(32),
            "contactPhone" to contactPhone.trim().take(24),
            "localProductFile" to localProductFile?.take(200),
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
