package com.codehub.app

import java.io.IOException
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** Shared authenticated HTTP repository for native account and profile actions. */
internal class CodeHubApiRepository(private val accessToken: String) {
    companion object {
        const val BASE_URL = "https://codehub-backend.tail3316ae.ts.net"
    }

    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(0, TimeUnit.MILLISECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    fun get(url: String, callback: (JSONObject?, String?) -> Unit): Call = request(url, null, callback)

    fun post(url: String, payload: JSONObject, callback: (JSONObject?, String?) -> Unit): Call =
        request(url, payload, callback)

    private fun request(url: String, payload: JSONObject?, callback: (JSONObject?, String?) -> Unit): Call {
        val builder = apiRequest(url)
        if (payload != null) builder.post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
        val call = client.newCall(builder.build())
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) callback(null, "No se pudo completar la solicitud. Revisa tu conexión e inténtalo otra vez.")
            }

            override fun onResponse(call: Call, response: okhttp3.Response) {
                val parsed = response.use { res ->
                    val value = runCatching { JSONObject(res.body?.string().orEmpty()) }.getOrElse {
                        JSONObject().put("error", "Error HTTP ${res.code}")
                    }
                    if (res.isSuccessful) value to null
                    else null to value.optString("error").ifBlank { "Error HTTP ${res.code}" }
                }
                if (!call.isCanceled()) callback(parsed.first, parsed.second)
            }
        })
        return call
    }

    private fun apiRequest(url: String) = Request.Builder().url(url).apply {
        if (accessToken.isNotBlank()) header("Authorization", "Bearer $accessToken")
    }
}
