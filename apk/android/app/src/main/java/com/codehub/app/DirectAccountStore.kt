package com.codehub.app

import android.content.Context
import android.util.Base64
import org.json.JSONObject
import java.security.SecureRandom

/**
 * Perfil directo permanente de Android (sin correo ni contraseña).
 *
 *  · ID público: CH-XXXX-XXXX-XXXX (lo genera el servidor).
 *  · Clave de recuperación privada: 32 bytes aleatorios en base64url.
 *  · La sesión se guarda cifrada en NativeAuthSessionStore (AES + Keystore)
 *    con una vigencia de 10 años, así que no hace falta refresh OAuth.
 *  · La clave se conserva en prefs para poder volver a entrar más tarde
 *    o recuperar el perfil en otro dispositivo.
 */
internal object DirectAccountStore {
    private const val PREFS = "codehub_direct_account"

    fun newRecoveryKey(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun savedId(context: Context): String = prefs(context).getString("id", "").orEmpty()

    fun savedSecret(context: Context): String = prefs(context).getString("secret", "").orEmpty()

    fun savedName(context: Context): String = prefs(context).getString("name", "").orEmpty()

    /** Guarda la sesión cifrada y las prefs del perfil directo. */
    fun save(context: Context, account: JSONObject, token: String, secret: String) {
        val id = account.optString("id")
        val name = account.optString("name").ifBlank { "Usuario CodeHub" }
        val session = JSONObject()
            .put("access_token", token)
            .put("refresh_token", "")
            .put("expires_at", 4102444800L)
            .put("direct", true)
            .put("direct_secret", secret)
        val user = JSONObject().put("id", id).put("name", name).put("email", "")
        NativeAuthSessionStore.save(context, session, user)
        prefs(context).edit()
            .putString("id", id)
            .putString("secret", secret)
            .putString("name", name)
            .putString("created_at", account.optString("createdAt"))
            .apply()
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
}
