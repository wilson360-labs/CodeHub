# Servidor integrado de CodeSu

## Qué incluye este port

- CodeHub empaqueta el servidor Shizuku compatible, su API/provider, AIDL, `starter`, compatibilidad de APIs ocultas y Rish nativo. No necesita instalar la app administradora Shizuku.
- CodeSu puede iniciar el mismo servidor con `su` y solo muestra conexión cuando el Binder responde.
- Para ADB, CodeSu copia un comando `adb shell` que inicia el servidor del APK instalado. Requiere que el dispositivo ya esté emparejado y autorizado por las herramientas ADB de Android.
- El servidor reconoce `com.codehub.app` como su administrador y autoriza únicamente a ese paquete en esa función. Las llamadas de otros paquetes mantienen el mecanismo normal de permisos.
- El servidor no fuerza la detención de CodeHub para reintentar entregar el Binder.
- Las tareas de CodeSu siguen usando el UserService/AIDL acotado existente. No se entrega una consola de comandos arbitrarios a la interfaz ni al WebView.

## Límites actuales

- El emparejamiento ADB con código temporal aún lo realiza la interfaz oficial de Depuración inalámbrica y una sesión ADB autorizada. Esta implementación no intercepta ni automatiza ese diálogo.
- El reinicio directo por TCP, el descubrimiento mDNS dentro de la app y la administración de claves ADB desde Android no están implementados. El botón de CodeSu abre los ajustes y copia el comando; no declara esas funciones como listas.
- ADB y Root no eluden el consentimiento del sistema. Root solo funciona si un gestor `su` instalado concede la solicitud. ADB usa la identidad `shell` y sus límites de Android.
- Un proceso iniciado manualmente puede detenerse si el usuario revoca el permiso, reinicia el dispositivo o el sistema interrumpe la depuración inalámbrica.

## Build

El servidor y Rish se compilan como módulos locales de `apk/android`. CI instala NDK `29.0.14206865` y CMake `3.31.0` para construir `librish.so` junto con el APK.

El cliente/API local está bajo MIT (`LICENSE-API`); el servidor/starter está bajo Apache-2.0 (`LICENSE-SERVER`). Se conservan ambos avisos.
