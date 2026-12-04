package com.example.ai

import android.graphics.Bitmap
import android.util.Log
import com.example.data.model.DeliveryMood
import com.example.data.model.FaceCalibration
import com.example.data.model.VoiceLanguage
import com.google.firebase.Firebase
import com.google.firebase.ai.GenerativeModel
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.QuotaExceededException
import com.google.firebase.ai.type.RequestTimeoutException
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.ServerException
import com.google.firebase.ai.type.ThinkingLevel
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import com.google.firebase.ai.type.thinkingConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import kotlin.math.max
import kotlin.math.roundToInt

private const val TAG = "TalkingPhotoAiService"
private const val PRIMARY_MODEL = "gemini-4-hydrogen"
private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
private const val PRIMARY_TIMEOUT_MS = 25_000L
private const val FALLBACK_TIMEOUT_MS = 35_000L

private val TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:429|503|504)\\b")
private val NON_TRANSIENT_HTTP_STATUS_REGEX = Regex("\\b(?:400|401|403)\\b")
private val TRANSIENT_SERVER_ERROR_PHRASES = listOf(
    "unavailable",
    "overloaded",
    "high demand",
    "resource exhausted",
    "resource_exhausted",
    "quota",
    "rate limit",
    "too many requests",
    "deadline exceeded",
)

data class PromoScriptPlan(
    val title: String,
    val script: String,
    val offerBadge: String
)

class TalkingPhotoAiService {

    private val analysisSchema = Schema.obj(
        properties = mapOf(
            "mouthX" to Schema.double(description = "Normalized horizontal center of mouth (0.1 to 0.9)"),
            "mouthY" to Schema.double(description = "Normalized vertical center of mouth (0.1 to 0.9)"),
            "mouthWidth" to Schema.double(description = "Normalized mouth width relative to image width (0.06 to 0.35)"),
            "leftEyeX" to Schema.double(description = "Normalized X coordinate of viewer-left eye (0.1 to 0.9)"),
            "leftEyeY" to Schema.double(description = "Normalized Y coordinate of viewer-left eye (0.1 to 0.9)"),
            "rightEyeX" to Schema.double(description = "Normalized X coordinate of viewer-right eye (0.1 to 0.9)"),
            "rightEyeY" to Schema.double(description = "Normalized Y coordinate of viewer-right eye (0.1 to 0.9)"),
            "photoLabel" to Schema.string(description = "Short 2-5 word description of the subject in the photo"),
            "suggestedTitle" to Schema.string(description = "Catchy short promo video title under 40 chars"),
            "suggestedScript" to Schema.string(description = "A punchy 2-3 sentence business or presenter spoken script in the requested language and mood"),
            "suggestedOfferBadge" to Schema.string(description = "Short 2-3 word callout badge like '15% MARGIN' or 'NEW STOCK'")
        )
    )

    private val promoPlanSchema = Schema.obj(
        properties = mapOf(
            "suggestedTitle" to Schema.string(description = "Short catchy video title under 40 chars"),
            "suggestedScript" to Schema.string(description = "High-converting 2-4 sentence spoken promo script under 460 chars"),
            "suggestedOfferBadge" to Schema.string(description = "Punchy 2-3 word badge text in CAPS like '15% MARGIN' or 'BULK OFFER'")
        )
    )

    private fun analysisConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = analysisSchema
        maxOutputTokens = 4096
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun promoPlanConfig(level: ThinkingLevel) = generationConfig {
        responseMimeType = "application/json"
        responseSchema = promoPlanSchema
        maxOutputTokens = 2048
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private fun scriptConfig(level: ThinkingLevel) = generationConfig {
        maxOutputTokens = 1024
        thinkingConfig = thinkingConfig {
            thinkingLevel = level
        }
    }

    private val primaryAnalysisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = analysisConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackAnalysisModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = analysisConfig(ThinkingLevel.MINIMAL)
        )
    }

    private val primaryPromoModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = promoPlanConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackPromoModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = promoPlanConfig(ThinkingLevel.MINIMAL)
        )
    }

    private val primaryScriptModel by lazy {
        Firebase.ai.generativeModel(
            modelName = PRIMARY_MODEL,
            generationConfig = scriptConfig(ThinkingLevel.LOW)
        )
    }

    private val fallbackScriptModel by lazy {
        Firebase.ai.generativeModel(
            modelName = FALLBACK_MODEL,
            generationConfig = scriptConfig(ThinkingLevel.MINIMAL)
        )
    }

    private fun isTransientAiFailure(e: Exception): Boolean {
        if (e is RequestTimeoutException || e is QuotaExceededException) {
            return true
        }
        if (e is ServerException) {
            val message = e.message.orEmpty().lowercase()
            if ("app check" in message || NON_TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message)) {
                return false
            }
            return TRANSIENT_HTTP_STATUS_REGEX.containsMatchIn(message) ||
                TRANSIENT_SERVER_ERROR_PHRASES.any { phrase -> phrase in message }
        }
        return false
    }

    private suspend fun <T> runWithFallback(
        primary: GenerativeModel,
        fallback: GenerativeModel,
        block: suspend (GenerativeModel) -> T
    ): T {
        try {
            return withTimeout(PRIMARY_TIMEOUT_MS) { block(primary) }
        } catch (e: TimeoutCancellationException) {
            currentCoroutineContext().ensureActive()
            Log.w(TAG, "Primary model timed out after ${PRIMARY_TIMEOUT_MS}ms; falling back", e)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (!isTransientAiFailure(e)) {
                throw e
            }
            Log.w(TAG, "Primary model hit transient error; falling back", e)
        }
        return withTimeout(FALLBACK_TIMEOUT_MS) { block(fallback) }
    }

    suspend fun analyzePhotoAndSuggest(
        bitmap: Bitmap,
        language: VoiceLanguage,
        mood: DeliveryMood
    ): FaceCalibration {
        val scaled = scaleForVision(bitmap, maxDim = 768)
        val langInstruction = when (language) {
            VoiceLanguage.HI_IN -> "natural Hindi/Hinglish spoken style that sounds clear on Indian Text-to-Speech"
            VoiceLanguage.EN_IN -> "warm conversational Indian English + Hinglish mix"
            VoiceLanguage.EN_US -> "crisp expressive commercial English"
        }
        val promptContent = content {
            image(scaled)
            text(
                """
                Analyze this portrait/presenter photo for a professional talking-photo business promo generator.
                Estimate precise normalized coordinates (0.0 to 1.0 from top-left) for the mouth center (mouthX, mouthY),
                mouthWidth, and both eye centers (leftEyeX, leftEyeY, rightEyeX, rightEyeY).
                If no clear human face exists, place landmarks on the main subject's face or center.
                Also write a short, high-energy 2-sentence spoken business promo greeting in $langInstruction with a ${mood.label} tone.
                Keep suggestedScript clean spoken words only (no stage directions, emojis, or quotes).
                """.trimIndent()
            )
        }

        val jsonString = runWithFallback(
            primary = primaryAnalysisModel,
            fallback = fallbackAnalysisModel
        ) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(promptContent).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("AI returned an empty analysis response.")
        }

        val json = JSONObject(jsonString)
        return FaceCalibration(
            mouthX = json.optDouble("mouthX", 0.50).toFloat().coerceIn(0.15f, 0.85f),
            mouthY = json.optDouble("mouthY", 0.54).toFloat().coerceIn(0.15f, 0.88f),
            mouthWidth = json.optDouble("mouthWidth", 0.16).toFloat().coerceIn(0.06f, 0.38f),
            leftEyeX = json.optDouble("leftEyeX", 0.42).toFloat().coerceIn(0.15f, 0.85f),
            leftEyeY = json.optDouble("leftEyeY", 0.40).toFloat().coerceIn(0.12f, 0.80f),
            rightEyeX = json.optDouble("rightEyeX", 0.58).toFloat().coerceIn(0.15f, 0.85f),
            rightEyeY = json.optDouble("rightEyeY", 0.40).toFloat().coerceIn(0.12f, 0.80f),
            photoLabel = json.optString("photoLabel", "Studio Presenter").take(100).ifBlank { "Studio Presenter" },
            suggestedTitle = json.optString("suggestedTitle", "Distributor Promo").take(80).ifBlank { "Distributor Promo" },
            suggestedScript = json.optString("suggestedScript", language.samplePromptHint).take(2000).ifBlank { language.samplePromptHint },
            suggestedOfferBadge = json.optString("suggestedOfferBadge", "").take(28)
        )
    }

    suspend fun generateDistributorPromoPlan(
        topic: String,
        photoLabel: String,
        promoTemplateLabel: String,
        businessName: String,
        offerBadge: String,
        contactPhone: String,
        language: VoiceLanguage,
        mood: DeliveryMood
    ): PromoScriptPlan {
        val langInstruction = when (language) {
            VoiceLanguage.HI_IN -> "natural Hindi spoken style using clear phonetic Hindi/Hinglish words so Android Text-to-Speech pronounces them cleanly"
            VoiceLanguage.EN_IN -> "persuasive Indian business Hinglish (English + crisp Hindi phrases)"
            VoiceLanguage.EN_US -> "crisp, confident commercial English"
        }
        val cleanTopic = topic.trim().ifEmpty { "Wholesale distributor offer and fast delivery for retailers" }
        val prompt = """
            You are an expert commercial ad scriptwriter for Indian wholesalers, FMCG/pharma distributors, and retail dealers.
            Create a high-converting 15-second video promo script with Hook -> Value/Margin Offer -> Call-to-Action.
            Template Category: $promoTemplateLabel
            Presenter in photo: $photoLabel
            Business / Agency Name: ${businessName.ifBlank { "Our Distribution Agency" }}
            Existing Offer Highlight: ${offerBadge.ifBlank { "Special wholesale margin" }}
            Contact Phone: ${contactPhone.ifBlank { "WhatsApp number shown on screen" }}
            User Prompt / Product Details: $cleanTopic
            Language: $langInstruction
            Tone: ${mood.label}
            Rules:
            - suggestedScript must contain ONLY clean spoken words (no brackets, stage cues, hashtags, emojis, or labels).
            - Keep suggestedScript under 460 characters so it plays briskly as a WhatsApp Status / Reels video.
            - If user did not specify an offer badge, suggest a punchy 2-3 word badge in CAPS (e.g. "15% MARGIN", "BULK DEAL", "NEW STOCK").
        """.trimIndent()

        val jsonString = runWithFallback(
            primary = primaryPromoModel,
            fallback = fallbackPromoModel
        ) { model ->
            val buffer = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    buffer.append(delta)
                }
            }
            buffer.toString()
        }

        if (jsonString.isBlank()) {
            throw IllegalStateException("AI returned an empty promo plan.")
        }

        val json = JSONObject(jsonString)
        return PromoScriptPlan(
            title = json.optString("suggestedTitle", "Business Promo").take(80).ifBlank { "Business Promo" },
            script = json.optString("suggestedScript", cleanTopic).take(2000).ifBlank { cleanTopic },
            offerBadge = json.optString("suggestedOfferBadge", offerBadge).take(32)
        )
    }

    fun generateTalkingScriptStream(
        topic: String,
        photoLabel: String,
        language: VoiceLanguage,
        mood: DeliveryMood
    ): Flow<String> = flow {
        val langInstruction = when (language) {
            VoiceLanguage.HI_IN -> "conversational Hindi / Hinglish (clear spoken Hindi words that sound natural on text-to-speech)"
            VoiceLanguage.EN_IN -> "conversational Hinglish (warm Indian English mixed with natural Hindi phrases)"
            VoiceLanguage.EN_US -> "clear, expressive conversational English"
        }
        val cleanTopic = topic.trim().ifEmpty { "Introduce yourself and greet viewers warmly" }
        val prompt = """
            Write a short, punchy 2-to-4 sentence spoken dialogue for a talking-photo video.
            Subject in photo: $photoLabel
            Topic / Idea: $cleanTopic
            Language: $langInstruction
            Tone / Style: ${mood.label}
            Rules:
            - Output ONLY the spoken words the photo character says aloud.
            - Do NOT include stage directions, brackets, emojis, hashtags, or speaker labels.
            - Keep it under 450 characters so it makes an engaging short video clip.
        """.trimIndent()

        val result = runWithFallback(
            primary = primaryScriptModel,
            fallback = fallbackScriptModel
        ) { model ->
            val accumulated = StringBuilder()
            model.generateContentStream(prompt).collect { chunk ->
                val delta = chunk.text
                if (!delta.isNullOrEmpty()) {
                    accumulated.append(delta)
                }
            }
            accumulated.toString().trim()
        }
        if (result.isBlank()) {
            throw IllegalStateException("AI returned an empty script.")
        }
        emit(result)
    }

    private fun scaleForVision(source: Bitmap, maxDim: Int): Bitmap {
        val w = source.width
        val h = source.height
        val largest = max(w, h)
        if (largest <= maxDim) return source
        val scale = maxDim.toFloat() / largest.toFloat()
        val newW = (w * scale).roundToInt().coerceAtLeast(1)
        val newH = (h * scale).roundToInt().coerceAtLeast(1)
        return Bitmap.createScaledBitmap(source, newW, newH, true)
    }
}
