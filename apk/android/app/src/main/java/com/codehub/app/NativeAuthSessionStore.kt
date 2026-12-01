package com.codehub.app

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import java.util.concurrent.TimeUnit

internal fun interface NativeTokenCallback {
    fun onToken(token: String?)
}

/** Encrypts the Supabase session with an AES key held by Android Keystore. */
internal object NativeAuthSessionStore {
    private const val PREFS = "codehub_native_auth"
    private const val SESSION = "encrypted_session"
    private const val DIRECT_PREFS = "codehub_direct_account"
    private const val KEY_ALIAS = "codehub_native_session_key_v1"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"

    fun save(context: Context, session: JSONObject, user: JSONObject? = null) {
        val stored = JSONObject(session.toString())
        val previous = read(context)
        val profile = user ?: previous?.optJSONObject("user")
        if (profile != null) stored.put("user", profile)
        val id = user?.optString("id")?.takeIf { it.isNotBlank() } ?: previous?.optString("id").orEmpty()
        if (id.isNotBlank()) stored.put("id", id)
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey())
        val encrypted = cipher.doFinal(stored.toString().toByteArray(StandardCharsets.UTF_8))
        val value = Base64.encodeToString(cipher.iv, Base64.NO_WRAP) + "." +
            Base64.encodeToString(encrypted, Base64.NO_WRAP)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(SESSION, value).apply()
    }

    @JvmStatic
    fun saveWebSession(context: Context, webSession: JSONObject) {
        val access = webSession.optString("token")
        if (access.isBlank()) { clear(context); return }
        val direct = webSession.optBoolean("direct")
        val directSecret = webSession.optString("direct_secret")
        val session = JSONObject()
            .put("access_token", access)
            .put("refresh_token", webSession.optString("refresh_token"))
            // Perfil directo: token de larga duración, sin refresh OAuth.
            .put("expires_at", if (direct) 4102444800L else System.currentTimeMillis() / 1000 + 3600)
            .put("direct", direct)
        if (directSecret.isNotBlank()) session.put("direct_secret", directSecret)
        val webUser = webSession.optJSONObject("user")
        val user = webUser?.let { raw ->
            JSONObject(raw.toString()).apply {
                if (optString("id").isBlank()) put("id", webSession.optString("id"))
            }
        }
        save(context, session, user)
        if (direct && directSecret.isNotBlank()) {
            context.getSharedPreferences(DIRECT_PREFS, Context.MODE_PRIVATE).edit()
                .putString("id", webSession.optString("id"))
                .putString("secret", directSecret)
                .putString("name", webUser?.optString("name").orEmpty())
                .putString("created_at", webUser?.optString("created_at").orEmpty())
                .apply()
        }
    }

    @JvmStatic
    fun read(context: Context): JSONObject? {
        val encoded = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(SESSION, null) ?: return null
        return runCatching {
            val parts = encoded.split('.', limit = 2)
            require(parts.size == 2)
            val iv = Base64.decode(parts[0], Base64.NO_WRAP)
            val encrypted = Base64.decode(parts[1], Base64.NO_WRAP)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, secretKey(), GCMParameterSpec(128, iv))
            JSONObject(String(cipher.doFinal(encrypted), StandardCharsets.UTF_8))
        }.getOrElse {
            clear(context)
            null
        }
    }

    fun accessToken(context: Context): String = read(context)?.optString("access_token").orEmpty()

    /** Stable account key used to isolate local, account-owned data such as chat history. */
    @JvmStatic
    fun accountId(context: Context): String {
        val session = read(context) ?: return ""
        val userId = session.optJSONObject("user")?.optString("id").orEmpty()
            .ifBlank { session.optString("id") }
        return userId.ifBlank { accountIdForToken(session.optString("access_token")) }
    }

    /** Uses the signed access token subject only as a local key fallback, never as server-side auth. */
    @JvmStatic
    fun accountIdForToken(accessToken: String): String {
        val payload = accessToken.split('.').getOrNull(1).orEmpty()
        if (payload.isBlank()) return ""
        return runCatching {
            val decoded = Base64.decode(payload, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
            JSONObject(String(decoded, StandardCharsets.UTF_8)).optString("sub")
        }.getOrDefault("")
    }

    @JvmStatic
    fun webSession(context: Context): String? {
        val stored = read(context) ?: return null
        val access = stored.optString("access_token").takeIf { it.isNotBlank() } ?: return null
        val user = stored.optJSONObject("user") ?: JSONObject()
        val direct = stored.optBoolean("direct")
        val id = stored.optString("id").ifBlank { user.optString("id") }
        val web = JSONObject()
            .put("id", id)
            .put("user", user)
            .put("token", access)
            .put("refresh_token", stored.optString("refresh_token"))
        if (direct) {
            // Sin esto, el WebView trata el token directo como sesión OAuth y
            // pierde el dashboard, la clave de recuperación y el handle.
            web.put("direct", true)
            .put("provider", "direct")
            .put("handle", id)
            .put("direct_secret", stored.optString("direct_secret"))
        }
        return web.toString()
    }

    @JvmStatic
    fun refreshIfNeeded(context: Context, callback: NativeTokenCallback) {
        val session = read(context)
        val access = session?.optString("access_token").orEmpty()
        if (access.isBlank()) { callback.onToken(null); return }
        // El perfil directo usa un token HMAC de larga duración: no hay refresh_token.
        if (session?.optBoolean("direct") == true) { callback.onToken(access); return }
        val expiresAt = session?.optLong("expires_at") ?: 0L
        if (expiresAt == 0L || expiresAt > System.currentTimeMillis() / 1000 + 90) {
            callback.onToken(access)
            return
        }
        val refresh = session?.optString("refresh_token").orEmpty()
        if (refresh.isBlank()) { clear(context); callback.onToken(null); return }
        val body = JSONObject().put("refresh_token", refresh).toString()
            .toRequestBody("application/json; charset=utf-8".toMediaType())
        val request = Request.Builder().url("${CodeHubApiRepository.BASE_URL}/api/auth/refresh").post(body).build()
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).build()
            .newCall(request).enqueue(object : okhttp3.Callback {
                override fun onFailure(call: okhttp3.Call, e: java.io.IOException) = callback.onToken(access)

                override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                    var unauthorized = false
                    val result = response.use { res ->
                        unauthorized = res.code == 401
                        if (!res.isSuccessful) null else runCatching {
                            JSONObject(res.body?.string().orEmpty()).optJSONObject("session")
                        }.getOrNull()
                    }
                    if (result == null && !unauthorized) {
                        callback.onToken(access)
                    } else if (result == null || result.optString("access_token").isBlank()) {
                        clear(context)
                        callback.onToken(null)
                    } else {
                        save(context, result)
                        callback.onToken(result.optString("access_token"))
                    }
                }
            })
    }

    @JvmStatic
    fun clear(context: Context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().remove(SESSION).apply()
    }

    private fun secretKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true)
            .build())
        return generator.generateKey()
    }
}
