# Integraciones — Estado actual
> CodeHub by Wilson.E · Actualizado: Agosto 2026

---

## Code Assistant Android

El asistente del sistema vive en `apk/android/assistant` y se documenta en
[`apk/android/assistant/README.md`](apk/android/assistant/README.md). Usa voz
bajo demanda, acciones Android con confirmación y rutinas locales Room. El
cliente web conserva sus herramientas de IA generales, sin integrarse con el
servicio de voz retirado del asistente móvil.

---

## 🗑️ Blog estático y autoposter — ELIMINADOS (Agosto 2026)

`pages/blog.html`, `blog/`, `js/admin-blog-static.js`, `autoposter/` y
`autoposter-workflow.yml` fueron removidos. La sección frontal fue reemplazada
por `#news-section` en `index.html` (feed RSS de BBC Mundo).

---

## Verificación rápida

| Test | Resultado esperado |
|------|-------------------|
| Abrir Code Assistant → clic micrófono | Botón rojo pulsante, placeholder "Habla ahora…" |
| Hablar algo | El texto aparece en el textarea |
| Activar "Voz Code Assistant" → enviar mensaje | Code Assistant responde en voz alta |
| Preguntar a Code Assistant "¿qué lenguajes dominas?" | Lista actualizada (TypeScript, SQL, Shell/Bash, Java/Kotlin) |
| admin-hub → tabs | Ya NO aparece el tab "Blog" |
