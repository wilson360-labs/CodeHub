const { test, expect, devices } = require('@playwright/test');
const { isolatePage } = require('./isolate');

/* Matriz móvil: detección de arquitectura + descarga del APK correcto.
 *
 * Reglas que fija:
 *   - La descarga va directo a GitHub Releases (/releases/latest/download/<asset>),
 *     sin pasar por el backend: funciona aunque el PC esté apagado.
 *   - El navegador NUNCA llama a api.github.com.
 *   - El usuario puede corregir la ABI a mano (select).
 */

const BACKEND = 'https://codehub-backend.tail3316ae.ts.net';

// La matriz móvil arranca navegador + contexto por dispositivo y la home
// carga varios fetches externos: 30s (default) es justo. 60s evita flakes
// del primer test de la suite sin relajar ninguna aserción.
test.describe.configure({ timeout: 60000 });

const META = {
  ok: true,
  version: '7.98',
  tag: 'apk-codehub-7.98',
  assets: [
    { abi: 'arm64-v8a', name: 'app-release-arm64-v8a.apk', size: 39678031 },
    { abi: 'armeabi-v7a', name: 'app-release-armeabi-v7a.apk', size: 39508487 },
    { abi: 'x86_64', name: 'app-release-x86_64.apk', size: 39785977 },
    { abi: 'x86', name: 'app-release-x86.apk', size: 39777663 },
    { abi: 'universal', name: 'app-release-signed.apk', size: 43851504 }
  ]
};

async function prepare(page) {
  const hits = { download: [], asset: [], github: [] };

  await isolatePage(page);

  await page.addInitScript(() => {
    localStorage.setItem('ch_tour_seen_index', '1');
    localStorage.setItem('ch_install_dismissed', '1');
    localStorage.removeItem('ch_apk_abi');
  });

  await page.route('**/api/apk/latest', route => route.fulfill({
    status: 200,
    contentType: 'application/json',
    body: JSON.stringify(META)
  }).catch(() => {}));

  await page.route('**/api/download/**', route => {
    hits.download.push(route.request().url());
    return route.fulfill({
      status: 200,
      headers: {
        'Content-Type': 'application/vnd.android.package-archive',
        'Content-Disposition': 'attachment; filename="app.apk"'
      },
      body: 'PKfake-apk'
    }).catch(() => {});
  });

  // Descarga directa al asset de GitHub Releases (sin backend).
  await page.route('https://github.com/**', route => {
    hits.asset.push(route.request().url());
    return route.fulfill({
      status: 200,
      headers: {
        'Content-Type': 'application/vnd.android.package-archive',
        'Content-Disposition': 'attachment; filename="app.apk"'
      },
      body: 'PKfake-apk'
    }).catch(() => {});
  });

  // Si el cliente intenta hablar con la API de GitHub, queda registrado y se corta.
  await page.route('https://api.github.com/**', route => {
    hits.github.push(route.request().url());
    return route.fulfill({ status: 403, contentType: 'application/json', body: '{"message":"forbidden"}' }).catch(() => {});
  });

  return hits;
}

async function detect(page) {
  return page.evaluate(() => window.CodeHubApk.detect());
}

async function statusText(page) {
  return (await page.locator('[data-apk-status]').first().innerText()).trim();
}

test.describe('APK — matriz móvil', () => {
  test('Pixel 5 (Android) detecta arm64-v8a y descarga ese APK', async ({ browser }) => {
    const context = await browser.newContext({ ...devices['Pixel 5'] });
    const page = await context.newPage();
    const hits = await prepare(page);

    await page.goto('/', { waitUntil: 'domcontentloaded' });
    await page.waitForFunction(() => !!window.CodeHubApk);

    const device = await detect(page);
    expect(device.abi).toBe('arm64-v8a');
    expect(device.isAndroid).toBe(true);
    expect(await statusText(page)).toContain('arm64-v8a');

    await page.locator('#hero-install-apk').click({ noWaitAfter: true });
    await page.waitForFunction(() => document.querySelector('[data-apk-status]').textContent.includes('listo'), null, { timeout: 15000 });

    await expect.poll(
      () => hits.asset.some(url => url.endsWith('/releases/latest/download/app-release-arm64-v8a.apk')),
      { timeout: 15000 }
    ).toBe(true);
    expect(hits.download).toEqual([]);
    expect(hits.github).toEqual([]);
    await context.close();
  });

  test('Galaxy S9+ (Android) detecta arm64-v8a', async ({ browser }) => {
    const context = await browser.newContext({ ...devices['Galaxy S9+'] });
    const page = await context.newPage();
    const hits = await prepare(page);

    await page.goto('/', { waitUntil: 'domcontentloaded' });
    await page.waitForFunction(() => !!window.CodeHubApk);

    const device = await detect(page);
    expect(device.abi).toBe('arm64-v8a');
    expect(hits.github).toEqual([]);
    await context.close();
  });

  test('iPhone no ofrece APK: muestra la guía PWA', async ({ browser }) => {
    const context = await browser.newContext({ ...devices['iPhone 13'] });
    const page = await context.newPage();
    const hits = await prepare(page);

    await page.goto('/', { waitUntil: 'domcontentloaded' });
    await page.waitForFunction(() => !!window.CodeHubApk);

    const device = await detect(page);
    expect(device.isIOS).toBe(true);
    expect(await statusText(page)).toMatch(/iOS/i);
    expect(hits.download).toEqual([]);
    expect(hits.asset).toEqual([]);
    await context.close();
  });

  test('el selector manual cambia el asset descargado', async ({ browser }) => {
    const context = await browser.newContext({ ...devices['Pixel 5'] });
    const page = await context.newPage();
    const hits = await prepare(page);

    await page.goto('/', { waitUntil: 'domcontentloaded' });
    await page.waitForFunction(() => !!window.CodeHubApk);
    await page.waitForSelector('[data-apk-abi-select]');

    await page.selectOption('[data-apk-abi-select]', 'armeabi-v7a');
    await expect(page.locator('[data-apk-status]').first()).toContainText('armeabi-v7a');

    await page.locator('#hero-install-apk').click({ noWaitAfter: true });
    await page.waitForFunction(() => document.querySelector('[data-apk-status]').textContent.includes('listo'), null, { timeout: 15000 });

    await expect.poll(
      () => hits.asset.some(url => url.endsWith('/releases/latest/download/app-release-armeabi-v7a.apk')),
      { timeout: 15000 }
    ).toBe(true);
    expect(hits.download).toEqual([]);
    expect(hits.github).toEqual([]);
    await context.close();
  });

  test('escritorio usa el APK universal', async ({ browser }) => {
    const context = await browser.newContext({ viewport: { width: 1280, height: 800 } });
    const page = await context.newPage();
    const hits = await prepare(page);

    await page.goto('/', { waitUntil: 'domcontentloaded' });
    await page.waitForFunction(() => !!window.CodeHubApk);

    const device = await detect(page);
    expect(device.abi).toBe('universal');

    await page.locator('#hero-install-apk').click({ noWaitAfter: true });
    await page.waitForFunction(() => document.querySelector('[data-apk-status]').textContent.includes('listo'), null, { timeout: 15000 });

    await expect.poll(
      () => hits.asset.some(url => url.endsWith('/releases/latest/download/app-release-signed.apk')),
      { timeout: 15000 }
    ).toBe(true);
    expect(hits.download).toEqual([]);
    expect(hits.github).toEqual([]);
    await context.close();
  });

  test('la página no repite enlaces de descarga ni depende del backend', async ({ page }) => {
    await isolatePage(page);
    await page.goto('/', { waitUntil: 'domcontentloaded' });
    const html = await page.content();
    expect(html).not.toContain('/api/download/');
    expect(await page.locator('[data-apk-manual]').count()).toBe(0);
    const hero = await page.locator('.product-hero').innerText();
    expect(hero).not.toContain('Descarga directa del APK');
    expect(hero).not.toContain('Diseñada y desarrollada');
  });
});
