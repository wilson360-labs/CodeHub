# Code Assistant

Módulo Android local `:assistant`. No contiene autenticación. Las órdenes cortas se resuelven localmente, el historial conversacional vive solo en memoria durante la sesión y conserva hasta seis turnos. `LocalLlmEngine` permite conectar un runtime on-device opcional sin elevar el minSdk del APK base; hoy el respaldo determinista cubre resumen corto y extracción de números, y no se incluye un runtime generativo local. La opción de nube requiere un toque explícito y usa App Check, un ID de instalación aleatorio de Firebase Installations y límites por instalación/IP. El limitador actual es local al proceso; si Render escala a varias instancias, deberá conectarse a Redis para compartir el contador.

## Arquitectura

- `VoiceInteractionService`, `VoiceInteractionSessionService` y `VoiceInteractionSession` entregan el panel inferior del asistente de Android.
- `RecognitionService` delega en un recognizer del sistema. Al invocar el asistente se abre el micrófono; después de tareas o preguntas, TTS puede reactivar la escucha mientras el panel siga visible. Se configuran resultados parciales, 3.5 s de silencio final y 5 s mínimos. El recognizer local se prefiere y cualquier proveedor que pueda transmitir requiere aceptación explícita.
- Jetpack Compose implementa el panel, fases visuales y estados de error. El modo claro/oscuro sigue al sistema.
- Room guarda comandos y rutinas en `code_assistant.db` dentro del almacenamiento privado. No se sincronizan con una cuenta.
- `AssistantCommandParser` y `safeCloudCommand` son la lista cerrada de acciones Android. El modelo nunca genera shell ni ejecuta efectos directamente.
- El contexto de pantalla se recibe solo al invocar el asistente y si Android permite compartirlo. El recorte/captura queda en memoria; el usuario debe tocar el botón de nube antes de enviarlo a CodeHub/Gemini.

## Permisos

`RECORD_AUDIO` se pide al iniciar voz. `READ_CONTACTS` y `CALL_PHONE` solo se usan al resolver o llamar; una llamada por voz solicita “sí” antes de marcar. Un permiso de llamada denegado y los números de emergencia abren el marcador. La orden “envía SMS” también pide “sí” por voz; si `SEND_SMS` está concedido, Android acepta el envío directo y la entrega queda a cargo de la red; si falla, se abre el borrador. WhatsApp no se automatiza aún. `CAMERA` se solicita solo para controlar la linterna. Android gestiona las restricciones de Wi-Fi/Bluetooth desde paneles de sistema; CodeService no recibe comandos shell libres.

## Prueba manual en teléfono

1. Instala el APK y abre Inicio → Code Assistant. Comprueba que no activa el micrófono sin tocarlo.
2. Prueba dictado en español, transcripción parcial, escribir una orden y lectura TTS.
3. En Ajustes del teléfono, elige Code Assistant como asistente. Prueba el gesto o botón asignado por el fabricante y confirma que aparece como panel inferior.
4. Prueba `abre YouTube`, temporizador, alarma, evento, navegación, ajustes Wi-Fi/Bluetooth, cámara, volumen y multimedia.
5. Di “llama a…” y confirma o cancela por voz. Prueba contactos con varios números; el asistente pide una opción y solo llama después de confirmar.
6. Di “envía un mensaje a… diciendo…” y confirma por voz. Revoca `SEND_SMS` para comprobar que abre un borrador. Activa y apaga la linterna con voz.
7. Guarda, edita, repite y borra una rutina; fuerza cierre y verifica que se conserva localmente.
8. Invoca contexto de pantalla en una app normal y en una pantalla `FLAG_SECURE`. Comprueba que la segunda no entrega texto ni captura.
9. Prueba resumen y extracción de números con datos e internet apagados. Traducción generativa local queda pendiente de conectar un runtime LLM compatible; la nube solo se usa tras pulsar su botón.
10. Toca deliberadamente “Enviar petición a la nube”. Prueba APK instalado fuera de Play con App Check: si el proveedor no emite/verifica el token, la solicitud debe fallar sin ejecutar una herramienta.

## Versiones y límites

El módulo conserva minSdk 24 y no empaqueta ML Kit GenAI, cuya dependencia declara API 26 y bloqueaba `processReleaseMainManifest`. El contrato `LocalLlmEngine` queda listo para una integración modular compatible; no se fuerza un `overrideLibrary` inseguro. El endpoint del servidor usa function calling de Gemini con una lista permitida y la app vuelve a validar herramienta y argumentos.

Jetpack AppFunctions se evaluó como integración opcional, pero permanece fuera del flujo: su disponibilidad está ligada a Android 16+ y el acceso a herramientas por GenAI está en evolución. El asistente no depende de ella.

## Compatibilidad de servidor pendiente de autorización

Se mantienen intencionalmente las rutas/código anteriores para clientes ya distribuidos: `backend/wil-e/routes`, `backend/wil-e/tts`, `/api/wil-e/*`, `/api/tts/*`, `/api/chat`, `/api/chat/stream`, `/api/chat/usage`, y el almacenamiento/límites de uso relacionados. No se borraron porque APK antiguos podrían seguir llamándolos. Para eliminarlos hace falta una autorización separada y una auditoría de versiones activas.
