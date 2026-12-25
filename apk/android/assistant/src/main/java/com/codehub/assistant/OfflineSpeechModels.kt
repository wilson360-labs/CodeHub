package com.codehub.assistant

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.speech.ModelDownloadListener
import android.speech.RecognitionService
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import java.util.Locale
import java.util.concurrent.Executors

internal data class OfflineSpeechSupport(
    val component: ComponentName?,
    val installed: List<String>,
    val supported: List<String>,
    val pending: List<String>,
    val activeLanguage: String?,
    val exactMatch: Boolean,
    val fallbackMatch: Boolean,
    val message: String,
)

/** Finds a real system RecognitionService and inspects its on-device language support. */
internal object OfflineSpeechModels {
    private val preferredPackages = listOf(
        "com.google.android.tts",
        "com.google.android.googlequicksearchbox",
        "com.samsung.android.bixby.agent",
        "com.samsung.android.honeyboard",
    )

    fun systemRecognitionServices(context: Context): List<ComponentName> {
        val pm = context.packageManager
        val intent = Intent(RecognitionService.SERVICE_INTERFACE)
        val resolved = pm.queryIntentServices(intent, PackageManager.MATCH_DEFAULT_ONLY)
        return resolved.mapNotNull { info ->
            val service = info.serviceInfo ?: return@mapNotNull null
            ComponentName(service.packageName, service.name)
        }.sortedWith(compareBy({ preferredPackages.indexOf(it.packageName).let { i -> if (i == -1) 99 else i } }, { it.packageName }))
    }

    fun preferredRecognitionService(context: Context): ComponentName? = systemRecognitionServices(context).firstOrNull()

    fun createSpeechRecognizer(context: Context, preferOnDevice: Boolean): SpeechRecognizer {
        val component = preferredRecognitionService(context)
        return runCatching {
            when {
                preferOnDevice && Build.VERSION.SDK_INT >= 31 -> {
                    if (component != null && Build.VERSION.SDK_INT >= 33) SpeechRecognizer.createOnDeviceSpeechRecognizer(context, component)
                    else SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
                }
                component != null -> SpeechRecognizer.createSpeechRecognizer(context, component)
                else -> SpeechRecognizer.createSpeechRecognizer(context)
            }
        }.getOrElse {
            when {
                preferOnDevice && Build.VERSION.SDK_INT >= 31 -> runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrElse { SpeechRecognizer.createSpeechRecognizer(context) }
                else -> SpeechRecognizer.createSpeechRecognizer(context)
            }
        }
    }

    fun checkOfflineLanguageSupport(
        context: Context,
        desired: Locale = Locale.getDefault(),
        callback: (OfflineSpeechSupport) -> Unit,
    ) {
        val component = preferredRecognitionService(context)
        if (Build.VERSION.SDK_INT < 33) {
            val tag = desired.toLanguageTag()
            callback(OfflineSpeechSupport(component, emptyList(), emptyList(), emptyList(), null, false, false,
                "Android ${Build.VERSION.SDK_INT} no expone consulta de paquetes offline. Instala Español sin conexión para $tag en Ajustes de voz."))
            return
        }
        val recognizer = runCatching {
            if (component != null) SpeechRecognizer.createOnDeviceSpeechRecognizer(context, component)
            else SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        }.getOrElse {
            callback(OfflineSpeechSupport(component, emptyList(), emptyList(), emptyList(), null, false, false,
                "No pude abrir el reconocedor local${component?.let { " (${it.packageName})" } ?: ""}. Revisa el servicio de voz."))
            return
        }
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, desired.toLanguageTag())
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, desired.toLanguageTag())
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        val executor = runCatching { context.mainExecutor }.getOrElse { Executors.newSingleThreadExecutor() }
        runCatching {
            recognizer.checkRecognitionSupport(request, executor, object : RecognitionSupportCallback {
                override fun onSupportResult(support: RecognitionSupport) {
                    val installed = support.installedOnDeviceLanguages.toList()
                    val supported = support.supportedOnDeviceLanguages.toList()
                    val pending = support.pendingOnDeviceLanguages.toList()
                    val desiredTag = normalizeTag(desired.toLanguageTag())
                    val base = desired.language.lowercase(Locale.ROOT)
                    val exact = installed.firstOrNull { normalizeTag(it) == desiredTag }
                    val fallback = exact ?: installed.firstOrNull { sameBaseLanguage(it, base) }
                    val pendingMatch = pending.firstOrNull { normalizeTag(it) == desiredTag || sameBaseLanguage(it, base) }
                    val message = when {
                        exact != null -> "Paquete offline exacto listo: $exact."
                        fallback != null -> "No está $desiredTag; usando variante offline instalada $fallback."
                        pendingMatch != null -> "El paquete $pendingMatch se está descargando/pendiente en Android."
                        supported.any { sameBaseLanguage(it, base) } -> "Hay soporte $base-* pero no está instalado. Descarga Español sin conexión."
                        installed.isEmpty() -> "No hay paquetes offline instalados en ${component?.packageName ?: "el proveedor" }."
                        else -> "No hay paquete offline $base; instalados: ${installed.joinToString()}."
                    }
                    recognizer.destroy()
                    callback(OfflineSpeechSupport(component, installed, supported, pending, exact ?: fallback, exact != null, exact == null && fallback != null, message))
                }

                override fun onError(error: Int) {
                    recognizer.destroy()
                    callback(OfflineSpeechSupport(component, emptyList(), emptyList(), emptyList(), null, false, false,
                        "No pude consultar paquetes offline (código $error)${component?.let { " en ${it.packageName}" } ?: ""}."))
                }
            })
        }.onFailure {
            recognizer.destroy()
            callback(OfflineSpeechSupport(component, emptyList(), emptyList(), emptyList(), null, false, false,
                "No pude consultar idiomas offline: ${it.message ?: "error desconocido"}."))
        }
    }

    fun prepare(context: Context, report: (String) -> Unit) {
        val component = preferredRecognitionService(context)
        if (Build.VERSION.SDK_INT < 33) {
            report("Android ${Build.VERSION.SDK_INT} no expone descarga/consulta completa de paquetes offline. Abre Ajustes de voz y descarga Español (${Locale.getDefault().toLanguageTag()}) sin conexión${component?.let { " para ${it.packageName}" } ?: ""}.")
            return
        }
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            report("No hay reconocimiento on-device disponible. Revisa Entrada de voz y descarga un paquete Español sin conexión.")
            return
        }
        checkOfflineLanguageSupport(context) { support ->
            val base = Locale.getDefault().language.lowercase(Locale.ROOT)
            if (support.activeLanguage != null) {
                report("${support.message} Servicio: ${support.component?.packageName ?: "predeterminado"}.")
                return@checkOfflineLanguageSupport
            }
            if (support.pending.any { sameBaseLanguage(it, base) }) {
                report("${support.message} Servicio: ${support.component?.packageName ?: "predeterminado"}.")
                return@checkOfflineLanguageSupport
            }
            if (!support.supported.any { sameBaseLanguage(it, base) }) {
                report("${support.message} Abre Ajustes de voz y revisa idiomas sin conexión del proveedor ${support.component?.packageName ?: "actual"}.")
                return@checkOfflineLanguageSupport
            }
            val recognizer = runCatching {
                if (support.component != null) SpeechRecognizer.createOnDeviceSpeechRecognizer(context, support.component)
                else SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
            }.getOrElse {
                report("No pude abrir el reconocedor local para descargar idioma.")
                return@checkOfflineLanguageSupport
            }
            val target = support.supported.firstOrNull { normalizeTag(it) == normalizeTag(Locale.getDefault().toLanguageTag()) }
                ?: support.supported.firstOrNull { sameBaseLanguage(it, base) } ?: "es-ES"
            val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE, target)
                .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, target)
                .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            report("Solicitando paquete local $target…")
            if (Build.VERSION.SDK_INT >= 34) {
                recognizer.triggerModelDownload(request, context.mainExecutor, object : ModelDownloadListener {
                    override fun onProgress(progress: Int) { report("Descargando $target sin conexión: $progress%.") }
                    override fun onSuccess() { recognizer.destroy(); report("Paquete $target descargado. Ya puedes dictar órdenes locales.") }
                    override fun onScheduled() { recognizer.destroy(); report("Android programó la descarga de $target. Vuelve a comprobar luego.") }
                    override fun onError(error: Int) { recognizer.destroy(); report("Android no pudo descargar $target (código $error). Revisa Wi-Fi/espacio/ajustes de voz.") }
                })
            } else {
                runCatching { recognizer.triggerModelDownload(request) }
                    .onSuccess { report("Solicitud de descarga enviada para $target. Vuelve a comprobar el estado.") }
                    .onFailure { report("No se pudo solicitar descarga de $target: ${it.message ?: "error"}") }
                recognizer.destroy()
            }
        }
    }

    fun resolveActiveLanguage(context: Context, desired: Locale = Locale.getDefault(), onResult: (String?) -> Unit) {
        checkOfflineLanguageSupport(context, desired) { support -> onResult(support.activeLanguage) }
    }

    fun isSpanish(tag: String): Boolean = sameBaseLanguage(tag, "es")
    fun sameBaseLanguage(tag: String, base: String): Boolean = normalizeTag(tag).lowercase(Locale.ROOT).startsWith(base.lowercase(Locale.ROOT))
    fun normalizeTag(tag: String): String = tag.replace('_', '-').trim()
}
