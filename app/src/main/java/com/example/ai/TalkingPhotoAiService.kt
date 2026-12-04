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
            "suggestedTitle" to Schema.string(description = "Catchy short video title under 40 chars"),
            "suggestedScript" to Schema.string(description = "A natural 2-sentence talking script for this photo in the requested language and mood")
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
            VoiceLanguage.HI_IN -> "natural Hindi written in Hinglish/Devanagari-friendly spoken style (Roman or simple Hindi)"
            VoiceLanguage.EN_IN -> "warm conversational Hinglish (Indian English + Hindi mix)"
            VoiceLanguage.EN_US -> "crisp expressive English"
        }
        val promptContent = content {
            image(scaled)
            text(
                """
                Analyze this portrait/character photo for a talking-photo video generator.
                Estimate normalized coordinates (0.0 to 1.0 from top-left) for the mouth center (mouthX, mouthY),
                mouthWidth, and both eyes (leftEyeX, leftEyeY, rightEyeX, rightEyeY).
                If no clear human face exists, place landmarks on the main subject's face or center.
                Also write a short 2-sentence spoken script in $langInstruction with a ${mood.label} tone
                as if the subject in the photo is speaking directly to the viewer.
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
            photoLabel = json.optString("photoLabel", "Portrait Subject").take(100).ifBlank { "Portrait Subject" },
            suggestedTitle = json.optString("suggestedTitle", "AI Talking Video").take(80).ifBlank { "AI Talking Video" },
            suggestedScript = json.optString("suggestedScript", language.samplePromptHint).take(2000).ifBlank { language.samplePromptHint }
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
