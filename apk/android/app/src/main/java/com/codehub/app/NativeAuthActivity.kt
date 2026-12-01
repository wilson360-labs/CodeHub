package com.codehub.app

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Bundle
import android.os.Build
import android.view.Gravity
import android.view.View
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import okhttp3.Call
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import android.util.Base64

/** Native email authentication. Turnstile and Google OAuth use the system browser, never an embedded WebView. */
class NativeAuthActivity : Activity() {
    companion object {
        private const val API = CodeHubApiRepository.BASE_URL
        private const val TURNSTILE_URL = "https://wilson360-labs.vercel.app/native-auth-check"
    }

        private enum class Action { LOGIN, REGISTER, GOOGLE, OTP_SEND }
    private var action: Action? = null
    private var pendingState = ""
    private var pkceVerifier = ""
    private var challengeVerifier = ""
    private var activeCall: Call? = null
    private lateinit var emailInput: EditText
    private lateinit var passwordInput: EditText
    private lateinit var otpInput: EditText
    private lateinit var passwordLabel: TextView
    private lateinit var otpLabel: TextView
    private lateinit var loginTab: TextView
    private lateinit var registerTab: TextView
    private lateinit var otpTab: TextView
    private lateinit var status: TextView
    private lateinit var submit: TextView
    private lateinit var otpSendButton: TextView
    private lateinit var root: LinearLayout
    private lateinit var loading: ProgressBar
    private lateinit var googleButton: TextView
    private val repository by lazy { CodeHubApiRepository("") }
    private var mode = 0 // 0 login, 1 register, 2 otp
    private var otpSent = false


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
        buildUi()
        SystemBars.applyInsets(this)
        if (savedInstanceState != null) {
            action = Action.entries.firstOrNull { it.name == savedInstanceState.getString("auth_action") }
            pendingState = savedInstanceState.getString("auth_state").orEmpty()
            val verifier = savedInstanceState.getString("auth_verifier").orEmpty()
            if (action == Action.GOOGLE) pkceVerifier = verifier
            else challengeVerifier = verifier
        }
        consumeCallback(intent)
    }

    override fun onSaveInstanceState(outState: Bundle) {
        if (action != null && pendingState.isNotBlank()) {
            outState.putString("auth_action", action?.name)
            outState.putString("auth_state", pendingState)
            outState.putString("auth_verifier", if (action == Action.GOOGLE) pkceVerifier else challengeVerifier)
        }
        super.onSaveInstanceState(outState)
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density + .5f).toInt()

    private fun buildUi() {
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(0xFF090D16.toInt())
            setPadding(dp(22), dp(12), dp(22), dp(20))
        }
        val top = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        top.addView(text("‹", 30f, Color.WHITE, true).apply {
            gravity = Gravity.CENTER
            setOnClickListener { finish() }
        }, LinearLayout.LayoutParams(dp(42), dp(48)))
        top.addView(text("Cuenta CodeHub", 18f, Color.WHITE, true))
        root.addView(top)

        val scroll = ScrollView(this).apply { isFillViewport = true; clipToPadding = false }
        val form = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(0, dp(20), 0, dp(12)) }
        form.addView(text("Tu cuenta, en todos tus espacios", 28f, Color.WHITE, true),
            LinearLayout.LayoutParams(-1, -2))
        form.addView(text("Inicia sesión para sincronizar tu perfil y progreso de CodeHub.", 14f, 0xFFAAB3C6.toInt()).apply {
            setLineSpacing(dp(3).toFloat(), 1f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })

        googleButton = actionButton("G  Continuar con Google") { beginGoogle() }.apply {
            background = rounded(0xFFF4F7FC.toInt(), dp(15), 0xFF7483E0.toInt())
            setTextColor(0xFF0F172A.toInt())
        }
        form.addView(googleButton, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(22) })
        form.addView(text("Acceso rápido y seguro a CodeHub.", 12f, 0xFF8995AA.toInt()).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
        form.addView(text("o usa tu correo", 12f, 0xFF8995AA.toInt()).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })

        val tabs = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(dp(4), dp(4), dp(4), dp(4))
            background = rounded(0xFF151B29.toInt(), dp(15), 0xFF303A50.toInt())
        }
        loginTab = text("Iniciar sesión", 12f, Color.WHITE, true).apply { gravity = Gravity.CENTER; setOnClickListener { setMode(0) } }
        registerTab = text("Crear cuenta", 12f, 0xFFAAB3C6.toInt(), true).apply { gravity = Gravity.CENTER; setOnClickListener { setMode(1) } }
        otpTab = text("Código", 12f, 0xFFAAB3C6.toInt(), true).apply { gravity = Gravity.CENTER; setOnClickListener { setMode(2) } }
        tabs.addView(loginTab, LinearLayout.LayoutParams(0, dp(42), 1f))
        tabs.addView(registerTab, LinearLayout.LayoutParams(0, dp(42), 1f))
        tabs.addView(otpTab, LinearLayout.LayoutParams(0, dp(42), 1f))
        form.addView(tabs, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })

        form.addView(fieldLabel("Correo electrónico"), topMargin(22))
        emailInput = input("tu@correo.com", false).apply { inputType = 0x00000021; imeOptions = EditorInfo.IME_ACTION_NEXT }
        form.addView(emailInput, fieldParams())
        passwordLabel = fieldLabel("Contraseña")
        form.addView(passwordLabel, topMargin(15))
        passwordInput = input("Mínimo 8 caracteres", true).apply { imeOptions = EditorInfo.IME_ACTION_DONE }
        form.addView(passwordInput, fieldParams())
        otpLabel = fieldLabel("Código de 6 dígitos").apply { visibility = View.GONE }
        otpInput = input("123456", false).apply { visibility = View.GONE; inputType = android.text.InputType.TYPE_CLASS_NUMBER; imeOptions = EditorInfo.IME_ACTION_DONE }
        form.addView(otpLabel, topMargin(15))
        form.addView(otpInput, fieldParams())

        submit = actionButton("Iniciar sesión") { submitCredentials() }
        form.addView(submit, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(22) })
        otpSendButton = actionButton("Enviar código") { submitOtpSend() }.apply { visibility = View.GONE }
        form.addView(otpSendButton, LinearLayout.LayoutParams(-1, dp(52)).apply { topMargin = dp(22) })
        status = text("Google es lo más rápido. Con correo puedes usar contraseña o código.", 12f, 0xFF8995AA.toInt()).apply {
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1f)
        }
        form.addView(status, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(18) })
        loading = ProgressBar(this).apply { visibility = View.GONE }
        form.addView(loading, LinearLayout.LayoutParams(dp(28), dp(28)).apply { topMargin = dp(14); gravity = Gravity.CENTER_HORIZONTAL })

        // ── Perfil directo permanente (sin correo) ──────────────────
        form.addView(text("o sin correo", 12f, 0xFF8995AA.toInt()).apply { gravity = Gravity.CENTER },
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(20) })
        form.addView(actionButton("Crear perfil directo permanente") { createDirectProfile() }.apply {
            background = rounded(0xFF123039.toInt(), dp(15), 0xFF27606A.toInt())
            setTextColor(0xFFEaffFF.toInt())
        }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(12) })
        form.addView(text("Recibes un ID único y una clave de recuperación. Tus favoritos y ajustes quedan ligados a ese ID.",
            11f, 0xFF8995AA.toInt()).apply {
            gravity = Gravity.CENTER
            setLineSpacing(dp(3).toFloat(), 1f)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        val savedDirectId = DirectAccountStore.savedId(this)
        if (savedDirectId.isNotBlank()) {
            form.addView(actionButton("Continuar como $savedDirectId") { resumeDirectProfile(savedDirectId) }.apply {
                background = rounded(0xFF1B2A45.toInt(), dp(15), 0xFF465574.toInt())
            }, LinearLayout.LayoutParams(-1, dp(50)).apply { topMargin = dp(12) })
            form.addView(text("Entrar con otro ID y clave", 12f, 0xFFA9B6D6.toInt(), true).apply {
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(10), dp(12), dp(10))
                isClickable = true
                isFocusable = true
                setOnClickListener { showDirectRestoreDialog() }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        scroll.addView(form)
        root.addView(scroll, LinearLayout.LayoutParams(-1, 0, 1f))
        setContentView(root)
        setMode(0)
    }

    private fun setMode(nextMode: Int) {
        mode = nextMode
        val tabs = listOf(loginTab to 0, registerTab to 1, otpTab to 2)
        tabs.forEach { (tab, idx) ->
            val active = idx == mode
            tab.setTextColor(if (active) Color.WHITE else 0xFFAAB3C6.toInt())
            tab.background = rounded(if (active) 0xFF303B55.toInt() else Color.TRANSPARENT, dp(12),
                if (active) 0xFF465574.toInt() else Color.TRANSPARENT)
        }
        val isOtp = mode == 2
        passwordLabel.visibility = if (isOtp) View.GONE else View.VISIBLE
        passwordInput.visibility = if (isOtp) View.GONE else View.VISIBLE
        otpLabel.visibility = if (isOtp && otpSent) View.VISIBLE else View.GONE
        otpInput.visibility = if (isOtp && otpSent) View.VISIBLE else View.GONE
        submit.visibility = if (isOtp) View.GONE else View.VISIBLE
        otpSendButton.visibility = if (isOtp) View.VISIBLE else View.GONE
        submit.text = if (mode == 1) "Crear cuenta" else "Iniciar sesión"
        otpSendButton.text = if (otpSent) "Verificar e ingresar" else "Enviar código"
        status.text = when (mode) {
            1 -> "Crea tu cuenta CodeHub con correo y contraseña."
            2 -> if (otpSent) "Ingresa el código que enviamos a tu correo." else "Te enviaremos un código para entrar sin contraseña."
            else -> "Google es lo más rápido. Con correo puedes usar contraseña o código."
        }
    }

    private fun submitCredentials() {
        val email = emailInput.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val password = passwordInput.text?.toString().orEmpty()
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) { status.text = "Escribe un correo válido."; return }
        if (password.length < 8) { status.text = "La contraseña debe tener al menos 8 caracteres."; return }
        action = if (mode == 1) Action.REGISTER else Action.LOGIN
        pendingState = randomUrlSafe(24)
        challengeVerifier = randomUrlSafe(32)
        val challenge = sha256UrlSafe(challengeVerifier)
        status.text = "Preparando una verificación segura…"
        activeCall = repository.post("$API/api/auth/mobile-challenge/start",
            JSONObject().put("state", pendingState).put("challenge", challenge)
                .put("intent", if (action == Action.REGISTER) "register" else "login")) { json, error -> runOnUiThread {
            activeCall = null
            if (json?.optBoolean("ok") != true) {
                status.text = error ?: json?.optString("error").orEmpty().ifBlank { "No se pudo iniciar la verificación." }
                return@runOnUiThread
            }
            status.text = "Completa la comprobación en el navegador para continuar…"
            val challengeUrl = Uri.parse(TURNSTILE_URL).buildUpon().appendQueryParameter("state", pendingState).build()
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, challengeUrl)) }
                .onFailure { status.text = "No encontré un navegador para verificar la solicitud." }
        } }
    }

    private fun submitOtpSend() {
        if (otpSent) { submitOtpVerify(); return }
        val email = emailInput.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) { status.text = "Escribe un correo válido."; return }
        action = Action.OTP_SEND
        pendingState = randomUrlSafe(24)
        challengeVerifier = randomUrlSafe(32)
        val challenge = sha256UrlSafe(challengeVerifier)
        setBusy(true, "Preparando una verificación segura…")
        activeCall = repository.post("$API/api/auth/mobile-challenge/start",
            JSONObject().put("state", pendingState).put("challenge", challenge).put("intent", "otp")) { json, error -> runOnUiThread {
            activeCall = null
            setBusy(false, "")
            if (json?.optBoolean("ok") != true) {
                status.text = error ?: json?.optString("error").orEmpty().ifBlank { "No se pudo iniciar la verificación." }
                return@runOnUiThread
            }
            status.text = "Completa la comprobación en el navegador para continuar…"
            val challengeUrl = Uri.parse(TURNSTILE_URL).buildUpon().appendQueryParameter("state", pendingState).build()
            runCatching { startActivity(Intent(Intent.ACTION_VIEW, challengeUrl)) }
                .onFailure { status.text = "No encontré un navegador para verificar la solicitud." }
        } }
    }

    private fun submitOtpVerify() {
        val email = emailInput.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val token = otpInput.text?.toString()?.trim().orEmpty()
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) { status.text = "Escribe un correo válido."; return }
        if (!Regex("^\\d{6,8}$").matches(token)) { status.text = "Ingresa el código de 6 dígitos."; return }
        setBusy(true, "Verificando código…")
        activeCall = repository.post("$API/api/auth/otp/verify",
            JSONObject().put("email", email).put("token", token)) { json, error -> runOnUiThread {
            activeCall = null
            setBusy(false, "")
            if (json == null || json.optBoolean("ok") != true) {
                status.text = error ?: json?.optString("error").orEmpty().ifBlank { "Código inválido o expirado." }
                return@runOnUiThread
            }
            val session = json.optJSONObject("session")
            if (session == null || session.optString("access_token").isBlank()) {
                status.text = "No se pudo crear la sesión."
                return@runOnUiThread
            }
            finishAuthenticated(session, json.optJSONObject("user"))
        } }
    }

    // ── Perfil directo permanente (sin correo) ──────────────────────
    private fun createDirectProfile() {
        if (loading.visibility == View.VISIBLE) return
        setBusy(true, "Creando tu perfil permanente…")
        val secret = DirectAccountStore.newRecoveryKey()
        val body = JSONObject().put("secret", secret).put("name", "Usuario CodeHub").put("platform", "android")
        activeCall = repository.post("$API/api/auth/direct/register", body) { json, error -> runOnUiThread {
            activeCall = null
            setBusy(false, "")
            val account = json?.optJSONObject("account")
            val token = json?.optString("token").orEmpty()
            if (json?.optBoolean("ok") != true || account == null || token.isBlank()) {
                status.text = error ?: json?.optString("error").orEmpty().ifBlank { "No se pudo crear el perfil directo." }
                return@runOnUiThread
            }
            DirectAccountStore.save(this, account, token, secret)
            setResult(RESULT_OK)
            finish()
        } }
    }

    private fun resumeDirectProfile(id: String) {
        val secret = DirectAccountStore.savedSecret(this)
        if (secret.isBlank()) {
            status.text = "No encontramos la clave de este perfil en el dispositivo."
            return
        }
        restoreDirectProfile(id, secret)
    }

    private fun restoreDirectProfile(id: String, secret: String) {
        if (loading.visibility == View.VISIBLE) return
        setBusy(true, "Verificando tu ID…")
        val body = JSONObject().put("id", id).put("secret", secret)
        activeCall = repository.post("$API/api/auth/direct/session", body) { json, error -> runOnUiThread {
            activeCall = null
            setBusy(false, "")
            val account = json?.optJSONObject("account")
            val token = json?.optString("token").orEmpty()
            if (json?.optBoolean("ok") != true || account == null || token.isBlank()) {
                status.text = error ?: json?.optString("error").orEmpty().ifBlank { "ID o clave incorrectos." }
                return@runOnUiThread
            }
            DirectAccountStore.save(this, account, token, secret)
            setResult(RESULT_OK)
            finish()
        } }
    }

    private fun showDirectRestoreDialog() {
        val idInput = input("CH-XXXX-XXXX-XXXX", false)
        val keyInput = input("Clave de recuperación", true)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(8), dp(20), 0)
            addView(fieldLabel("ID permanente"))
            addView(idInput, fieldParams().apply { topMargin = dp(6) })
            addView(fieldLabel("Clave de recuperación"), topMargin(12))
            addView(keyInput, fieldParams().apply { topMargin = dp(6) })
        }
        val dialog = AlertDialog.Builder(this)
            .setTitle("Entrar con mi ID")
            .setView(box)
            .setNegativeButton("Cancelar", null)
            .setPositiveButton("Entrar", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
                val id = idInput.text?.toString()?.trim()?.uppercase(Locale.ROOT).orEmpty()
                val secret = keyInput.text?.toString()?.trim().orEmpty()
                if (!Regex("^CH-[A-Z0-9]{4}-[A-Z0-9]{4}-[A-Z0-9]{4}$").matches(id)) {
                    idInput.error = "Formato: CH-XXXX-XXXX-XXXX"
                    return@setOnClickListener
                }
                if (secret.isBlank()) {
                    keyInput.error = "Escribe tu clave"
                    return@setOnClickListener
                }
                dialog.dismiss()
                restoreDirectProfile(id, secret)
            }
        }
        dialog.show()
    }

    private fun beginGoogle() {
        action = Action.GOOGLE
        pendingState = randomUrlSafe(24)
        pkceVerifier = randomUrlSafe(32)
        val challenge = Base64.encodeToString(
            MessageDigest.getInstance("SHA-256").digest(pkceVerifier.toByteArray(Charsets.US_ASCII)),
            Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
        )
        status.text = "Continuando con Google en el navegador…"
        val url = Uri.parse("$API/api/auth/google").buildUpon()
            .appendQueryParameter("native_state", pendingState)
            .appendQueryParameter("native_challenge", challenge)
            .build()
        runCatching { startActivity(Intent(Intent.ACTION_VIEW, url)) }
            .onFailure { status.text = "No encontré un navegador para iniciar sesión con Google." }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        consumeCallback(intent)
    }

    private fun consumeCallback(intent: Intent?) {
        val uri = intent?.data ?: return
        if (uri.scheme != "codehub" || uri.host != "auth") return
        val returnedState = uri.getQueryParameter("state").orEmpty()
        if (pendingState.isBlank() || returnedState != pendingState) {
            status.text = "La verificación expiró o no coincide. Intenta de nuevo."
            return
        }
        when (uri.path) {
            "/turnstile" -> {
                val code = uri.getQueryParameter("code").orEmpty()
                if (code.isBlank()) { status.text = "La verificación no se completó. ${uri.getQueryParameter("error").orEmpty()}"; return }
                val pending = action
                if (pending != Action.LOGIN && pending != Action.REGISTER && pending != Action.OTP_SEND) return
                if (emailInput.text.isNullOrBlank() || (pending != Action.OTP_SEND && passwordInput.text.isNullOrBlank())) {
                    action = null
                    pendingState = ""
                    challengeVerifier = ""
                    status.text = "El formulario se reinició mientras verificabas. Vuelve a intentarlo."
                    return
                }
                exchangeTurnstileCode(pending, code)
            }
            "/google" -> {
                val oneTimeCode = uri.getQueryParameter("token").orEmpty()
                if (oneTimeCode.isBlank()) { status.text = "Google no completó el inicio de sesión. ${uri.getQueryParameter("error").orEmpty()}"; return }
                exchangeGoogleCode(oneTimeCode)
            }
        }
    }

    private fun exchangeTurnstileCode(pending: Action, code: String) {
        setBusy(true, "Confirmando la verificación…")
        val body = JSONObject().put("state", pendingState).put("code", code).put("verifier", challengeVerifier)
        activeCall = repository.post("$API/api/auth/mobile-challenge/exchange", body) { json, error -> runOnUiThread {
            activeCall = null
            val authGrant = json?.optString("authGrant").orEmpty()
            val expectedIntent = when (pending) { Action.REGISTER -> "register"; Action.OTP_SEND -> "otp"; else -> "login" }
            if (json?.optBoolean("ok") != true || authGrant.isBlank()
                || json.optString("intent") != expectedIntent) {
                setBusy(false, "")
                status.text = error ?: json?.optString("error").orEmpty().ifBlank { "La verificación expiró. Inténtalo de nuevo." }
                challengeVerifier = ""
                pendingState = ""
                return@runOnUiThread
            }
            challengeVerifier = ""
            if (pending == Action.OTP_SEND) sendOtpCode(authGrant) else sendCredentials(pending, authGrant)
        } }
    }

    private fun sendOtpCode(authGrant: String) {
        val email = emailInput.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
        if (!android.util.Patterns.EMAIL_ADDRESS.matcher(email).matches()) {
            setBusy(false, "Escribe un correo válido.")
            return
        }
        setBusy(true, "Enviando código…")
        activeCall = repository.post("$API/api/auth/otp/send",
            JSONObject().put("email", email).put("mobileGrant", authGrant)) { json, error -> runOnUiThread {
            activeCall = null
            setBusy(false, "")
            if (json == null || json.optBoolean("ok") != true) {
                status.text = error ?: json?.optString("error").orEmpty().ifBlank { "No se pudo enviar el código." }
                return@runOnUiThread
            }
            otpSent = true
            setMode(2)
            otpInput.requestFocus()
            status.text = json.optString("message").ifBlank { "Código enviado. Revisa tu correo." }
        } }
    }

    private fun sendCredentials(currentAction: Action, authGrant: String) {
        setBusy(true, "Verificando tu cuenta…")
        val payload = JSONObject()
            .put("email", emailInput.text?.toString()?.trim()?.lowercase(Locale.ROOT))
            .put("password", passwordInput.text?.toString())
            .put("mobileGrant", authGrant)
        val path = if (currentAction == Action.REGISTER) "/api/auth/register" else "/api/auth/login"
        activeCall = repository.post("$API$path", payload) { json, error -> runOnUiThread {
            activeCall = null
            setBusy(false, "")
            if (json == null || json.optBoolean("ok") != true) {
                status.text = error ?: json?.optString("error").orEmpty().ifBlank { "No se pudo completar la autenticación." }
                return@runOnUiThread
            }
            if (json.optBoolean("needsConfirmation")) {
                action = null
                pendingState = ""
                passwordInput.setText("")
                otpInput.setText("")
                otpSent = false
                status.text = "Cuenta creada. Confirma el correo y después inicia sesión."
                return@runOnUiThread
            }
            val session = json.optJSONObject("session")
            if (session == null || session.optString("access_token").isBlank()) {
                status.text = "La cuenta se creó; confirma el correo para iniciar sesión."
                return@runOnUiThread
            }
            finishAuthenticated(session, json.optJSONObject("user"))
        } }
    }

    private fun exchangeGoogleCode(code: String) {
        setBusy(true, "Conectando con tu cuenta…")
        val body = JSONObject().put("token", code).put("code_verifier", pkceVerifier)
        activeCall = repository.post("$API/api/auth/google/session", body) { json, error -> runOnUiThread {
            activeCall = null
            setBusy(false, "")
            val session = json?.optJSONObject("session")
            if (session == null || session.optString("access_token").isBlank()) {
                status.text = error ?: json?.optString("error").orEmpty().ifBlank { "No se pudo completar el inicio de sesión con Google." }
            } else finishAuthenticated(session, json?.optJSONObject("user"))
        } }
    }

    private fun finishAuthenticated(session: JSONObject, user: JSONObject?) {
        val email = user?.optString("email").orEmpty()
        val normalizedUser = JSONObject()
            .put("id", user?.optString("id").orEmpty())
            .put("email", email)
            .put("name", user?.optString("name").orEmpty().ifBlank { email.substringBefore('@').ifBlank { "Usuario" } })
        NativeAuthSessionStore.save(this, session, normalizedUser)
        action = null
        pendingState = ""
        pkceVerifier = ""
        challengeVerifier = ""
        setResult(RESULT_OK)
        finish()
    }

    private fun setBusy(busy: Boolean, message: String) {
        loading.visibility = if (busy) View.VISIBLE else View.GONE
        googleButton.isEnabled = !busy
        submit.isEnabled = !busy
        otpSendButton.isEnabled = !busy
        emailInput.isEnabled = !busy
        passwordInput.isEnabled = !busy
        otpInput.isEnabled = !busy
        loginTab.isEnabled = !busy
        registerTab.isEnabled = !busy
        otpTab.isEnabled = !busy
        submit.alpha = if (busy) .65f else 1f
        otpSendButton.alpha = if (busy) .65f else 1f
        if (message.isNotBlank()) status.text = message
    }

    private fun input(hintText: String, password: Boolean) = EditText(this).apply {
        hint = hintText
        textSize = 15f
        setTextColor(Color.WHITE)
        setHintTextColor(0xFF78849A.toInt())
        setPadding(dp(15), 0, dp(15), 0)
        background = rounded(0xFF141B29.toInt(), dp(14), 0xFF303A50.toInt())
        inputType = if (password) 0x00000081 else 0x00000021
        isSingleLine = true
    }

    private fun fieldLabel(label: String) = text(label, 12f, 0xFFD9E0ED.toInt(), true)
    private fun fieldParams() = LinearLayout.LayoutParams(-1, dp(50))
    private fun topMargin(value: Int) = LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(value) }

    private fun actionButton(label: String, onClick: () -> Unit) = TextView(this).apply {
        text = label
        textSize = 14f
        gravity = Gravity.CENTER
        typeface = Typeface.DEFAULT_BOLD
        setTextColor(Color.WHITE)
        background = rounded(0xFF4653A4.toInt(), dp(15), 0xFF7483E0.toInt())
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

    private fun randomUrlSafe(bytes: Int): String = Base64.encodeToString(
        ByteArray(bytes).also { SecureRandom().nextBytes(it) },
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
    )

    private fun sha256UrlSafe(value: String): String = Base64.encodeToString(
        MessageDigest.getInstance("SHA-256").digest(value.toByteArray(Charsets.US_ASCII)),
        Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING,
    )

    override fun onDestroy() {
        activeCall?.cancel()
        super.onDestroy()
    }
}
