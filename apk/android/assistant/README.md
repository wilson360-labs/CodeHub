# Code Assistant

Módulo Android local `:assistant`. No contiene autenticación ni historial de conversación. Las órdenes cortas se resuelven con reglas; las explicaciones y solicitudes abiertas usan Gemini Nano solo cuando `checkStatus()` informa `AVAILABLE`. La opción de nube requiere un toque explícito y usa App Check, un ID de instalación aleatorio de Firebase Installations y límites por instalación/IP. El limitador actual es local al proceso; si Render escala a varias instancias, deberá conectarse a Redis para compartir el contador.

## Arquitectura

- `VoiceInteractionService`, `VoiceInteractionSessionService` y `VoiceInteractionSession` entregan el panel inferior del asistente de Android.
- `RecognitionService` delega en un recognizer del sistema. El micrófono se abre únicamente al tocar el botón. El reconocimiento en dispositivo se prefiere; el reconocimiento del sistema puede procesar audio fuera del teléfono y se muestra un aviso antes de usarlo.
- Jetpack Compose implementa el panel, fases visuales y estados de error. El modo claro/oscuro sigue al sistema.
- Room guarda comandos y rutinas en `code_assistant.db` dentro del almacenamiento privado. No se sincronizan con una cuenta.
- `AssistantCommandParser` y `safeCloudCommand` son la lista cerrada de acciones Android. El modelo nunca genera shell ni ejecuta efectos directamente.
- El contexto de pantalla se recibe solo al invocar el asistente y si Android permite compartirlo. El recorte/captura queda en memoria; el usuario debe tocar el botón de nube antes de enviarlo a CodeHub/Gemini.

## Permisos

`RECORD_AUDIO` se pide al iniciar voz. `READ_CONTACTS` solo se pide al resolver un contacto; se permite usar un número en su lugar. `CALL_PHONE` solo se pide tras pulsar “Sí, llamar”; emergencias o permiso denegado abren el marcador. `CAMERA` solo se solicita para la linterna. SMS usa `ACTION_SENDTO` y nunca envía el texto. Calendario, alarmas, navegación, cámara y paneles Bluetooth/Wi-Fi abren las apps de sistema con los datos preparados.

## Prueba manual en teléfono

1. Instala el APK y abre Inicio → Code Assistant. Comprueba que no activa el micrófono sin tocarlo.
2. Prueba dictado en español, transcripción parcial, escribir una orden y lectura TTS.
3. En Ajustes del teléfono, elige Code Assistant como asistente. Prueba el gesto o botón asignado por el fabricante y confirma que aparece como panel inferior.
4. Prueba `abre YouTube`, temporizador, alarma, evento, navegación, ajustes Wi-Fi/Bluetooth, cámara, volumen y multimedia.
5. Prueba llamada a número y contacto con varios teléfonos; confirma que siempre pide una acción deliberada. Deniega permisos y verifica que ofrece marcador o explica la limitación.
6. Prepara un SMS y comprueba que solo abre el compositor. Activa y apaga la linterna; cierra el panel y verifica que se apaga.
7. Guarda, edita, repite y borra una rutina; fuerza cierre y verifica que se conserva localmente.
8. Invoca contexto de pantalla en una app normal y en una pantalla `FLAG_SECURE`. Comprueba que la segunda no entrega texto ni captura.
9. En un equipo compatible, prueba Gemini Nano con datos móviles e internet apagados. En otro equipo, confirma que indica que no está disponible y no envía contenido automáticamente.
10. Toca deliberadamente “Enviar petición a la nube”. Prueba APK instalado fuera de Play con App Check: si el proveedor no emite/verifica el token, la solicitud debe fallar sin ejecutar una herramienta.

## Versiones y límites

El módulo conserva minSdk 24. ML Kit GenAI Prompt 1.0.0 declara API 26+, así que el manifiesto permite esa biblioteca opcional y el código verifica API 26 antes de invocarla; en Android 24–25 las órdenes locales y la voz siguen disponibles y Gemini Nano se omite. ML Kit requiere Kotlin 2.0+; Gemini Nano depende del hardware/AICore y no es compatible con bootloader desbloqueado. La generación multimodal principal es GA; function calling, caché de prefijo y salida estructurada de ML Kit son experimentales. El endpoint del servidor usa function calling de Gemini y valida sus nombres; la app vuelve a validar todos los argumentos.

Jetpack AppFunctions se evaluó como integración opcional, pero permanece fuera del flujo: su disponibilidad está ligada a Android 16+ y el acceso a herramientas por GenAI está en evolución. El asistente no depende de ella.

## Compatibilidad de servidor pendiente de autorización

Se mantienen intencionalmente las rutas/código anteriores para clientes ya distribuidos: `backend/wil-e/routes`, `backend/wil-e/tts`, `/api/wil-e/*`, `/api/tts/*`, `/api/chat`, `/api/chat/stream`, `/api/chat/usage`, y el almacenamiento/límites de uso relacionados. No se borraron porque APK antiguos podrían seguir llamándolos. Para eliminarlos hace falta una autorización separada y una auditoría de versiones activas.
