package com.codehub.assistant

import android.content.Context
import android.content.Intent
import android.os.Build
import android.speech.RecognitionSupport
import android.speech.RecognitionSupportCallback
import android.speech.ModelDownloadListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

/** Inspects and requests Android's own offline Spanish model; it never calls Gemini or a server. */
internal object OfflineSpeechModels {
    fun prepare(context: Context, report: (String) -> Unit) {
        if (Build.VERSION.SDK_INT < 33) {
            report("Android no expone la lista de paquetes de voz desde esta versión. Entra en Ajustes → Administración general → Ajustes de teclado Samsung → Entrada de voz → Entrada de voz sin conexión e instala Español. También puedes buscar ‘reconocimiento de voz sin conexión’ en Ajustes.")
            return
        }
        if (!SpeechRecognizer.isOnDeviceRecognitionAvailable(context)) {
            report("Este teléfono no ofrece un servicio de reconocimiento sin conexión. Revisa Ajustes → Administración general → Entrada de voz y descarga Español para Samsung Voice Input o Google Voice Typing.")
            return
        }

        val recognizer = runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrElse {
            report("Android no pudo abrir el reconocedor local. Revisa el servicio de voz y sus paquetes en Ajustes.")
            return
        }
        val request = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "es-ES")
            .putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)

        runCatching {
            recognizer.checkRecognitionSupport(request, context.mainExecutor, object : RecognitionSupportCallback {
                override fun onSupportResult(support: RecognitionSupport) {
                    val installed = support.installedOnDeviceLanguages.any(::isSpanish)
                    val downloadable = support.supportedOnDeviceLanguages.any(::isSpanish)
                    val pending = support.pendingOnDeviceLanguages.any(::isSpanish)
                    if (installed) {
                        recognizer.destroy()
                        report("Español sin conexión está instalado y listo. Las órdenes compatibles se ejecutan localmente; Gemini Nano no es necesario para ellas.")
                    } else if (pending) {
                        recognizer.destroy()
                        report("Android ya programó la descarga de español sin conexión. Conéctate a Wi‑Fi y vuelve a comprobar más tarde.")
                    } else if (!downloadable) {
                        recognizer.destroy()
                        report("El proveedor no anuncia un modelo local de español. En Samsung: Ajustes → Administración general → Ajustes de teclado Samsung → Entrada de voz → Entrada de voz sin conexión → instalar Español. Si usas Google Voice Typing, abre sus ajustes de idiomas y paquetes sin conexión.")
                    } else {
                        report("Solicitando el paquete local de español…")
                        if (Build.VERSION.SDK_INT >= 34) {
                            recognizer.triggerModelDownload(request, context.mainExecutor, object : ModelDownloadListener {
                                override fun onProgress(progress: Int) { report("Descargando español para voz sin conexión: $progress%.") }
                                override fun onSuccess() {
                                    recognizer.destroy()
                                    report("Paquete de español descargado. Ya puedes dictar órdenes sin Gemini Nano.")
                                }
                                override fun onScheduled() {
                                    recognizer.destroy()
                                    report("Android programó la descarga. Déjala terminar y vuelve a comprobar el paquete.")
                                }
                                override fun onError(error: Int) {
                                    recognizer.destroy()
                                    report("Android no pudo descargar el paquete (código $error). Revisa Wi‑Fi, espacio libre y los ajustes del proveedor de voz.")
                                }
                            })
                        } else {
                            recognizer.triggerModelDownload(request)
                            recognizer.destroy()
                            report("Android recibió la solicitud del paquete local. La descarga puede tardar; vuelve a comprobar el estado después.")
                        }
                    }
                }

                override fun onError(error: Int) {
                    recognizer.destroy()
                    report("El proveedor no pudo consultar los paquetes locales (código $error). Abre Ajustes → Administración general → Entrada de voz y revisa los idiomas sin conexión.")
                }
            })
        }.onFailure {
            recognizer.destroy()
            report("No pude consultar los paquetes locales. Abre Ajustes → Administración general → Entrada de voz y revisa los idiomas sin conexión.")
        }
    }

    private fun isSpanish(tag: String): Boolean = tag.equals("es", true) || tag.startsWith("es-", true)
}
