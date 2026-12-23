package com.codehub.assistant

import android.graphics.Bitmap
import android.os.Build
import androidx.annotation.RequiresApi
import com.google.mlkit.genai.common.FeatureStatus
import com.google.mlkit.genai.prompt.Generation
import com.google.mlkit.genai.prompt.ImagePart
import com.google.mlkit.genai.prompt.TextPart
import com.google.mlkit.genai.prompt.generateContentRequest

/** Local Gemini Nano only. This class has no network fallback and never uploads input. */
internal object OnDeviceAssistant {
    @RequiresApi(26)
    suspend fun answer(prompt: String, image: Bitmap? = null): String? {
        if (Build.VERSION.SDK_INT < 26) return null
        val model = runCatching { Generation.getClient() }.getOrNull() ?: return null
        return try {
            if (model.checkStatus() != FeatureStatus.AVAILABLE) return null
            val request = if (image == null) {
                generateContentRequest(TextPart(prompt)) { maxOutputTokens = 512 }
            } else {
                generateContentRequest(ImagePart(image), TextPart(prompt)) { maxOutputTokens = 512 }
            }
            model.generateContent(request).candidates.firstOrNull()?.text?.trim()?.takeIf { it.isNotBlank() }
        } catch (_: Exception) {
            null
        } finally {
            runCatching { model.close() }
        }
    }
}
