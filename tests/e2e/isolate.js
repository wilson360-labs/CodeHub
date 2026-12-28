/* Aísla los smoke E2E de red externa (Turnstile, GTM, ipify, imágenes remotas y
 * backend real). Esas peticiones cuelgan `load` y `context.close()` en runners
 * CI; la salud del backend real ya la prueba deploy.yml contra Funnel.
 * Debe llamarse ANTES que los page.route() específicos (Playwright aplica el
 * último route registrado primero).
 */
async function isolatePage(page) {
  await page.route('**/*', (route) => {
    const url = route.request().url();
    const p = (/^https?:\/\/(localhost|127\.0\.0\.1):4173(\/|$)/.test(url) || url.startsWith('data:') || url.startsWith('blob:'))
      ? route.continue()
      : route.abort();
    // Nunca rechazar tras cerrar el contexto (unhandled rejection tumba al worker).
    return p.catch(() => {});
  });

  // WebSocket simulado en proceso: no abre conexiones reales ni lanza reconexiones.
  await page.routeWebSocket(/^wss?:\/\//, () => {});
}

module.exports = { isolatePage };
