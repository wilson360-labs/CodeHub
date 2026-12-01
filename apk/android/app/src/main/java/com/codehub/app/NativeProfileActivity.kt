package com.codehub.app

import android.app.Activity
import android.app.AlertDialog
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import okhttp3.Call
import org.json.JSONObject
import java.security.SecureRandom
import java.util.Locale
import android.util.Base64

/** Account-scoped profile and real usage summary for the native Android app. */
class NativeProfileActivity : Activity() {
    companion object {
        private const val LOGIN_REQUESTED = Activity.RESULT_FIRST_USER
        const val RESULT_LOGGED_OUT = Activity.RESULT_FIRST_USER + 1
    }

    private val token: String
        get() = NativeAuthSessionStore.accessToken(this)
            .ifBlank { intent.getStringExtra(NativeAiChatActivity.EXTRA_AUTH_TOKEN).orEmpty() }
    private val repository: CodeHubApiRepository
        get() = CodeHubApiRepository(token)
    private val directPrefs by lazy { getSharedPreferences("codehub_direct_account", Context.MODE_PRIVATE) }
    private var activeCall: Call? = null
    private lateinit var root: LinearLayout
    private lateinit var content: LinearLayout
    private val muted = 0xFFAAB3C6.toInt()
    private val cyan = 0xFF50D7E8.toInt()
    private val indigo = 0xFF929BFF.toInt()
    private val gold = 0xFFFFC45C.toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        SystemBars.fit(this)
        window.statusBarColor = 0xFF090D16.toInt()
        window.navigationBarColor = 0xFF090D16.toInt()
        window.decorView.setBackgroundColor(0xFF090D16.toInt())
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isStatusBarContrastEnforced = false
            window.isNavigationBarContrastEnforced = false
        }
        buildScreen()
        SystemBars.applyInsets(this)
        if (token.isBlank()) showSignedOut() else loadProfile()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    /** Android's org.json devuelve "null" para JSONObject.NULL; normalizarlo a "". */
    private fun str(obj: JSONObject, key: String): String {
        if (!obj.has(key) || obj.isNull(key)) return ""
        return obj.optString(key).trim()
    }

    private fun buildScreen() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF090D16.toInt())
        }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(18), dp(8), dp(18), dp(8))
        }
        header.addView(text("‹", 30f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            contentDescription = "Volver"
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(46), dp(48)))
        header.addView(text("Mi perfil", 18f, Color.WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
        root.addView(header, LinearLayout.LayoutParams(-1, dp(58)))

        val scroll = ScrollView(this).apply { clipToPadding = false; overScrollMode = View.OVER_SCROLL_NEVER }
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(18), dp(12), dp(18), dp(28))
        }
        scroll.addView(content)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
    }

    private fun loadProfile() {
        content.removeAllViews()
        content.addView(panel("Cargando tu perfil…"))
        activeCall = repository.get("${CodeHubApiRepository.BASE_URL}/api/user/profile") { json, error ->
            runOnUiThread {
                activeCall = null
                if (isFinishing || isDestroyed) return@runOnUiThread
                if (json == null || json.optBoolean("ok") != true) {
                    val message = error ?: json?.optString("error").orEmpty()
                    // Sesión caducada o revocada: no dejar al usuario atrapado
                    // en "Reintentar"; ofrecer volver a entrar o crear perfil.
                    if (message.contains("sesión", ignoreCase = true) || message.contains("sesion", ignoreCase = true)) {
                        NativeAuthSessionStore.clear(this)
                        intent.removeExtra(NativeAiChatActivity.EXTRA_AUTH_TOKEN)
                        // Avisar a MainActivity para que el WebView no siga
                        // mostrando el dashboard de una sesión ya inválida.
                        setResult(RESULT_LOGGED_OUT)
                        showSignedOut()
                    } else {
                        showError(message)
                    }
                } else {
                    renderProfile(json.optJSONObject("profile") ?: JSONObject())
                }
            }
        }
    }

    private fun renderProfile(profile: JSONObject) {
        content.removeAllViews()
        val rawHandle = str(profile, "handle")
        val handle = rawHandle.ifBlank { if (profile.optString("mode") == "direct") str(profile, "id") else "" }
        val isDirect = profile.optString("mode") == "direct" || handle.startsWith("CH-")
        val displayName = str(profile, "name").ifBlank { "Usuario CodeHub" }
        val email = if (isDirect) "Sin correo · identidad permanente" else str(profile, "email").ifBlank { "Cuenta CodeHub" }
        val initials = displayName.trim().split(Regex("\\s+")).take(2).mapNotNull { it.firstOrNull()?.toString() }
            .joinToString("").uppercase(Locale.ROOT).ifBlank { "C" }
        val hero = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(20), dp(24), dp(20), dp(22))
            background = GradientDrawable(GradientDrawable.Orientation.TL_BR,
                intArrayOf(0xFF252448.toInt(), 0xFF17233A.toInt(), 0xFF10282F.toInt())).apply {
                cornerRadius = dp(25).toFloat()
                setStroke(dp(1), 0xFF3B4963.toInt())
            }
        }
        hero.addView(TextView(this).apply {
            text = initials
            gravity = Gravity.CENTER
            textSize = 25f
            setTextColor(Color.WHITE)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xFF525A9D.toInt()) }
        }, LinearLayout.LayoutParams(dp(72), dp(72)))
        hero.addView(text(displayName, 23f, Color.WHITE, true).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        hero.addView(text(email, 13f, 0xFFC0C9D9.toInt()).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        hero.addView(text(if (isDirect) "PERFIL DIRECTO · ANDROID" else "PERFIL PERSONAL · ANDROID", 9f, cyan, true).apply {
            gravity = Gravity.CENTER
            letterSpacing = .08f
            setPadding(dp(11), dp(7), dp(11), dp(7))
            background = rounded(0xFF123039.toInt(), dp(16), 0xFF27606A.toInt())
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(14) })
        content.addView(hero, LinearLayout.LayoutParams(-1, -2))

        if (handle.isNotBlank()) {
            content.addView(identityCard(handle, isDirect), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(14) })
        }
        val recoverySecret = if (isDirect) {
            NativeAuthSessionStore.read(this)?.optString("direct_secret").orEmpty()
                .ifBlank { directPrefs.getString("secret", "").orEmpty() }
        } else ""
        if (isDirect && recoverySecret.isNotBlank()) {
            content.addView(recoveryCard(recoverySecret), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        }

        content.addView(sectionTitle("Tu progreso", if (isDirect) "Actividad ligada a tu ID permanente" else "Actividad vinculada a tu cuenta"),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(24) })
        val used = profile.optInt("aiMessagesToday").coerceAtLeast(0)
        val limit = profile.optInt("aiDailyLimit").coerceAtLeast(1)
        val usage = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(15), dp(16), dp(15))
            background = rounded(0xFF151B29.toInt(), dp(18), 0xFF303A50.toInt())
        }
        val usageHeader = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL; gravity = Gravity.CENTER_VERTICAL }
        usageHeader.addView(text("✦", 23f, indigo, true), LinearLayout.LayoutParams(dp(38), -2))
        usageHeader.addView(text("JARVIS hoy", 14f, Color.WHITE, true), LinearLayout.LayoutParams(0, -2, 1f))
        usageHeader.addView(text("$used / $limit", 13f, cyan, true))
        usage.addView(usageHeader)
        val bar = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = limit
            progress = used.coerceAtMost(limit)
            progressTintList = android.content.res.ColorStateList.valueOf(cyan)
            progressBackgroundTintList = android.content.res.ColorStateList.valueOf(0xFF30384A.toInt())
        }
        usage.addView(bar, LinearLayout.LayoutParams(-1, dp(7)).apply { topMargin = dp(12) })
        usage.addView(text("Consultas usadas de tu límite diario", 11f, muted),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(7) })
        content.addView(usage, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        val toolsCount = profile.optInt("savedTools").coerceAtLeast(0)
        content.addView(statCard("⌘", "Herramientas guardadas", toolsCount.toString(),
            if (isDirect) "Sincronizadas con tu ID" else "Sincronizadas con tu cuenta"),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        val createdAt = str(profile, "createdAt").take(10).ifBlank { "Disponible al crear tu cuenta" }
        content.addView(statCard("◷", "Miembro desde", createdAt,
            if (isDirect) "Tu ID permanente se creó ese día" else "Tu perfil se crea al registrarte"),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        content.addView(statCard("◈", "Acceso", if (isDirect) "DIRECTO" else "VERIFICADO",
            if (isDirect) "Token propio de larga duración" else "Sesión verificada de Google o correo"),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        content.addView(text("Las métricas de JARVIS se reinician cada día. Tus datos pertenecen a esta cuenta y no se comparten con otros usuarios.", 11f, muted).apply {
            setLineSpacing(dp(3).toFloat(), 1f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })

        content.addView(action("Continuar con JARVIS") { openJarvisChat() },
            LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(20) })
        if (isDirect && recoverySecret.isNotBlank()) {
            content.addView(actionSecondary("Cambiar nombre del perfil") { showRenameDialog(recoverySecret) },
                LinearLayout.LayoutParams(-1, dp(46)).apply { topMargin = dp(10) })
        }
        content.addView(action(if (isDirect) "Cerrar sesión de este dispositivo" else "Cerrar sesión") {
            activeCall = repository.post("${CodeHubApiRepository.BASE_URL}/api/auth/logout", JSONObject()) { _, _ ->
                runOnUiThread {
                    activeCall = null
                    if (!isDirect) {
                        NativeAiChatActivity.clearHistoryForAccount(this, NativeAuthSessionStore.accountId(this))
                    }
                    NativeAuthSessionStore.clear(this)
                    intent.removeExtra(NativeAiChatActivity.EXTRA_AUTH_TOKEN)
                    setResult(RESULT_LOGGED_OUT)
                    showSignedOut()
                }
            }
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(20) })
    }

    private fun identityCard(handle: String, isDirect: Boolean) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(15), dp(13), dp(15), dp(13))
        background = rounded(0xFF122430.toInt(), dp(17), 0xFF2C5C67.toInt())
        val labels = LinearLayout(this@NativeProfileActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(if (isDirect) "ID PERMANENTE" else "ID DE CUENTA", 9f, cyan, true).apply { letterSpacing = .08f })
            addView(text(handle, 15f, Color.WHITE, true).apply { letterSpacing = .04f },
                LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
            addView(text("Toca para copiar", 10f, muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(3) })
        }
        addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        addView(text("⧉", 20f, cyan, true))
        isClickable = true
        isFocusable = true
        setOnClickListener { copyText(if (isDirect) "ID CodeHub" else "ID de cuenta", handle) }
    }

    private fun recoveryCard(secret: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(15), dp(13), dp(15), dp(13))
        background = rounded(0xFF2A2312.toInt(), dp(17), 0xFF6A5522.toInt())
        addView(text("CLAVE DE RECUPERACIÓN", 9f, gold, true).apply { letterSpacing = .08f })
        addView(text(secret, 12f, Color.WHITE).apply {
            typeface = Typeface.MONOSPACE
            setLineSpacing(dp(2).toFloat(), 1f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(5) })
        addView(text("Guárdala. Con tu ID y esta clave recuperas el perfil en otro dispositivo. No la compartas.", 10f, muted).apply {
            setLineSpacing(dp(2).toFloat(), 1f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
        addView(actionSecondary("Copiar clave") { copyText("Clave de recuperación", secret) },
            LinearLayout.LayoutParams(-1, dp(42)).apply { topMargin = dp(8) })
    }

    private fun copyText(label: String, value: String) {
        if (value.isBlank()) return
        val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
        clipboard.setPrimaryClip(ClipData.newPlainText(label, value))
        Toast.makeText(this, "Copiado", Toast.LENGTH_SHORT).show()
    }

    private fun showSignedOut() {
        content.removeAllViews()
        val savedId = directPrefs.getString("id", "").orEmpty()
        content.addView(panel(
            if (savedId.isBlank())
                "Crea un perfil directo permanente sin correo. Recibes un ID único y una clave de recuperación para volver a entrar en este u otro dispositivo."
            else
                "Tu perfil directo $savedId está guardado en este dispositivo. Entra para recuperar tus favoritos, ajustes y progreso."
        ))
        if (savedId.isNotBlank()) {
            content.addView(action("Continuar como perfil guardado") { resumeSavedDirect() },
                LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(14) })
        }
        content.addView(action("Crear perfil directo permanente") { createDirectAccount() },
            LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = if (savedId.isBlank()) dp(14) else dp(10) })
        content.addView(actionSecondary("Entrar con mi ID y clave") { showRestoreDialog() },
            LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(10) })
        content.addView(actionSecondary("Iniciar sesión con Google o correo") {
            setResult(LOGIN_REQUESTED)
            finish()
        }, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(18) })
        content.addView(text("El perfil directo no pide correo. Tu ID es público; tu clave de recuperación es privada y no se comparte.", 11f, muted).apply {
            setLineSpacing(dp(3).toFloat(), 1f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
    }

    private fun newRecoveryKey(): String {
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    private fun storeDirect(account: JSONObject, tokenValue: String, secret: String) {
        // Si veníamos de una sesión inválida (o de un logout), este nuevo
        // perfil es válido: no cerrar la sesión web al volver a MainActivity.
        setResult(Activity.RESULT_OK)
        val id = account.optString("id")
        val name = account.optString("name").ifBlank { "Usuario CodeHub" }
        val session = JSONObject()
            .put("access_token", tokenValue)
            .put("refresh_token", "")
            .put("expires_at", 4102444800L)
            .put("direct", true)
            .put("direct_secret", secret)
        val user = JSONObject().put("id", id).put("name", name).put("email", "")
        NativeAuthSessionStore.save(this, session, user)
        directPrefs.edit()
            .putString("id", id)
            .putString("secret", secret)
            .putString("name", name)
            .putString("created_at", str(account, "createdAt"))
            .apply()
    }

    private fun createDirectAccount() {
        val savedId = directPrefs.getString("id", "").orEmpty()
        if (savedId.isNotBlank()) {
            AlertDialog.Builder(this)
                .setTitle("Crear otro perfil")
                .setMessage("Ya hay un perfil guardado en este dispositivo ($savedId). Si creas uno nuevo, este dispositivo dejará de guardar la clave del anterior. ¿Continuar?")
                .setNegativeButton("Cancelar", null)
                .setPositiveButton("Crear") { _, _ -> startDirectCreation() }
                .show()
            return
        }
        startDirectCreation()
    }

    private fun startDirectCreation() {
        content.removeAllViews()
        content.addView(panel("Creando tu ID permanente…"))
        val secret = newRecoveryKey()
        val body = JSONObject()
            .put("secret", secret)
            .put("name", "Usuario CodeHub")
            .put("platform", "android")
        activeCall = repository.post("${CodeHubApiRepository.BASE_URL}/api/auth/direct/register", body) { json, error ->
            runOnUiThread {
                activeCall = null
                if (isFinishing || isDestroyed) return@runOnUiThread
                val account = json?.optJSONObject("account")
                val issued = json?.optString("token").orEmpty()
                if (json?.optBoolean("ok") != true || account == null || issued.isBlank()) {
                    showError(error ?: json?.optString("error").orEmpty().ifBlank { "No se pudo crear el perfil directo." }, ::showSignedOut)
                } else {
                    storeDirect(account, issued, secret)
                    loadProfile()
                }
            }
        }
    }

    private fun resumeSavedDirect() {
        val id = directPrefs.getString("id", "").orEmpty()
        val secret = directPrefs.getString("secret", "").orEmpty()
        if (id.isBlank() || secret.isBlank()) { showSignedOut(); return }
        restoreDirect(id, secret)
    }

    private fun restoreDirect(id: String, secret: String) {
        content.removeAllViews()
        content.addView(panel("Verificando tu ID…"))
        val body = JSONObject().put("id", id).put("secret", secret)
        activeCall = repository.post("${CodeHubApiRepository.BASE_URL}/api/auth/direct/session", body) { json, error ->
            runOnUiThread {
                activeCall = null
                if (isFinishing || isDestroyed) return@runOnUiThread
                val account = json?.optJSONObject("account")
                val issued = json?.optString("token").orEmpty()
                if (json?.optBoolean("ok") != true || account == null || issued.isBlank()) {
                    showError(error ?: json?.optString("error").orEmpty().ifBlank { "ID o clave incorrectos." }, ::showSignedOut)
                } else {
                    storeDirect(account, issued, secret)
                    loadProfile()
                }
            }
        }
    }

    /** Abre el chat nativo de JARVIS con la misma cuenta (historial ligado al ID). */
    private fun openJarvisChat() {
        val current = token
        if (current.isBlank()) { showSignedOut(); return }
        val accountId = NativeAuthSessionStore.accountId(this)
            .ifBlank { NativeAuthSessionStore.accountIdForToken(current) }
        val intent = Intent(this, NativeAiChatActivity::class.java)
        intent.putExtra(NativeAiChatActivity.EXTRA_AUTH_TOKEN, current)
        if (accountId.isNotBlank()) intent.putExtra(NativeAiChatActivity.EXTRA_AUTH_ACCOUNT_ID, accountId)
        startActivity(intent)
    }

    /** Renombrar el perfil directo: el nombre vive en el ID permanente. */
    private fun showRenameDialog(secret: String) {
        val id = directPrefs.getString("id", "").orEmpty()
        if (id.isBlank()) { showSignedOut(); return }
        val input = dialogInput("Tu nombre", false)
        input.setText(directPrefs.getString("name", "").orEmpty())
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), 0)
            addView(input, LinearLayout.LayoutParams(-1, dp(48)))
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Nombre del perfil")
            .setMessage("El nombre se guarda en tu ID permanente y se ve igual en la app y en la web.")
            .setView(box)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Guardar", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val name = input.text.toString().trim()
                if (name.isBlank()) { input.error = "Escribe un nombre"; return@setOnClickListener }
                dialog.dismiss()
                renameDirect(id, secret, name)
            }
        }
        dialog.show()
    }

    private fun renameDirect(id: String, secret: String, name: String) {
        content.removeAllViews()
        content.addView(panel("Guardando tu nombre…"))
        val body = JSONObject().put("id", id).put("secret", secret).put("name", name)
        activeCall = repository.post("${CodeHubApiRepository.BASE_URL}/api/auth/direct/session", body) { json, error ->
            runOnUiThread {
                activeCall = null
                if (isFinishing || isDestroyed) return@runOnUiThread
                val account = json?.optJSONObject("account")
                val issued = json?.optString("token").orEmpty()
                if (json?.optBoolean("ok") != true || account == null || issued.isBlank()) {
                    showError(error ?: json?.optString("error").orEmpty().ifBlank { "No se pudo cambiar el nombre." })
                } else {
                    storeDirect(account, issued, secret)
                    loadProfile()
                }
            }
        }
    }

    private fun showRestoreDialog() {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(6), dp(20), 0)
        }
        val idInput = dialogInput("CH-XXXX-XXXX-XXXX", false)
        val keyInput = dialogInput("Clave de recuperación", true)
        box.addView(text("ID permanente", 12f, muted, true))
        box.addView(idInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
        box.addView(text("Clave de recuperación", 12f, muted, true), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
        box.addView(keyInput, LinearLayout.LayoutParams(-1, dp(48)).apply { topMargin = dp(6) })
        val dialog = AlertDialog.Builder(this)
            .setTitle("Entrar con mi ID")
            .setView(box)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Entrar", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val id = idInput.text.toString().uppercase(Locale.ROOT).trim()
                val key = keyInput.text.toString().trim()
                if (!Regex("^CH-[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}$").matches(id)) {
                    idInput.error = "Formato: CH-XXXX-XXXX-XXXX"
                    return@setOnClickListener
                }
                if (key.isBlank()) {
                    keyInput.error = "Escribe tu clave"
                    return@setOnClickListener
                }
                dialog.dismiss()
                restoreDirect(id, key)
            }
        }
        dialog.show()
    }

    private fun dialogInput(hintText: String, password: Boolean) = EditText(this).apply {
        hint = hintText
        textSize = 15f
        setTextColor(Color.WHITE)
        setHintTextColor(0xFF78849A.toInt())
        setPadding(dp(14), 0, dp(14), 0)
        setBackgroundColor(0xFF151B29.toInt())
        inputType = if (password) InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            else InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
        isSingleLine = true
    }

    private fun showError(message: String, retry: (() -> Unit)? = null) {
        content.removeAllViews()
        content.addView(panel(message.ifBlank { "No se pudo cargar tu perfil. Revisa tu conexión e inténtalo de nuevo." }))
        content.addView(action("Reintentar") { retry?.invoke() ?: loadProfile() }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(14) })
    }

    private fun sectionTitle(title: String, subtitle: String) = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        addView(text(title, 18f, Color.WHITE, true))
        addView(text(subtitle, 12f, muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
    }

    private fun statCard(icon: String, title: String, value: String, detail: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(dp(15), dp(14), dp(15), dp(14))
        background = rounded(0xFF151B29.toInt(), dp(17), 0xFF303A50.toInt())
        addView(text(icon, 22f, cyan, true), LinearLayout.LayoutParams(dp(42), -2))
        val labels = LinearLayout(this@NativeProfileActivity).apply {
            orientation = LinearLayout.VERTICAL
            addView(text(title, 13f, Color.WHITE, true))
            addView(text(detail, 10f, muted), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        addView(labels, LinearLayout.LayoutParams(0, -2, 1f))
        addView(text(value, 14f, Color.WHITE, true))
    }

    private fun panel(message: String) = TextView(this).apply {
        text = message
        textSize = 14f
        setTextColor(0xFFD6DEEC.toInt())
        setLineSpacing(dp(4).toFloat(), 1f)
        setPadding(dp(17), dp(18), dp(17), dp(18))
        background = rounded(0xFF151B29.toInt(), dp(18), 0xFF303A50.toInt())
    }

    private fun action(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(Color.WHITE)
        background = rounded(0xFF4653A4.toInt(), dp(15), 0xFF7483E0.toInt())
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun actionSecondary(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 13f
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        setTextColor(0xFFD6DEEC.toInt())
        background = rounded(0xFF151B29.toInt(), dp(14), 0xFF303A50.toInt())
        isClickable = true
        isFocusable = true
        setOnClickListener { onClick() }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        textSize = size
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun rounded(fill: Int, radius: Int, stroke: Int) = GradientDrawable().apply {
        setColor(fill)
        cornerRadius = radius.toFloat()
        setStroke(dp(1), stroke)
    }

    override fun onDestroy() {
        activeCall?.cancel()
        super.onDestroy()
    }
}
