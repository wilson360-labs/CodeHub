package com.codehub.assistant

import android.content.Context
import android.graphics.Bitmap
import android.util.Base64
import com.google.firebase.appcheck.FirebaseAppCheck
import com.google.firebase.installations.FirebaseInstallations
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

internal data class AssistantCloudResult(val answer: String?, val toolName: String?, val args: JSONObject?)

internal object AssistantCloudClient {
    private const val ENDPOINT = "https://codehub-backend.tail3316ae.ts.net/api/assistant/resolve"
    private val client = OkHttpClient.Builder().callTimeout(35, TimeUnit.SECONDS).build()

    suspend fun resolve(context: Context, request: String, screenText: String, screenshot: Bitmap?): AssistantCloudResult = withContext(Dispatchers.IO) {
        val checkToken = FirebaseAppCheck.getInstance().getAppCheckToken(false).await().token
        val installationId = FirebaseInstallations.getInstance().id.await()
        // Server-side declarations remain authoritative; this version tags the client's compatible registry.
        val body = JSONObject().put("request", request.take(4000)).put("screenText", screenText.take(6000))
            .put("toolRegistryVersion", 1)
        screenshot?.let { bitmap ->
            val bytes = ByteArrayOutputStream().use { output ->
                bitmap.compress(Bitmap.CompressFormat.JPEG, 78, output)
                output.toByteArray()
            }
            if (bytes.size <= 4 * 1024 * 1024) body.put("image", Base64.encodeToString(bytes, Base64.NO_WRAP))
        }
        val httpRequest = Request.Builder().url(ENDPOINT)
            .header("X-Firebase-AppCheck", checkToken)
            .header("X-CodeHub-Install", installationId)
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()
        client.newCall(httpRequest).execute().use { response ->
            val json = JSONObject(response.body?.string().orEmpty())
            check(response.isSuccessful) { json.optString("error").ifBlank { "El servicio de ayuda en la nube rechazó la petición." } }
            if (json.optString("kind") == "tool_proposal") {
                val name = json.optString("name")
                val args = json.optJSONObject("args") ?: JSONObject()
                check(AssistantToolRegistry.validate(AssistantToolCall(name, args)) != null) {
                    "El servidor propuso una herramienta desconocida o argumentos inválidos. No ejecuté nada."
                }
                AssistantCloudResult(null, name, args)
            } else AssistantCloudResult(json.optString("answer"), null, null)
        }
    }
}
