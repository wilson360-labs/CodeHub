const { test, expect } = require('@playwright/test');
const { isolatePage } = require('./isolate');

test.describe('Home — shell PWA', () => {
  test.beforeEach(async ({ page }) => { await isolatePage(page); });

  test('carga con título correcto y portada visible', async ({ page }) => {
    await page.goto('/', { waitUntil: 'domcontentloaded' });
    await expect(page).toHaveTitle(/CodeHub/);
    await expect(page.locator('main.product-main')).toBeVisible();
    await expect(page.locator('header')).toBeVisible();
    await expect(page.locator('#hero')).toBeVisible();
  });

  test('el tema es siempre oscuro via CodeHubTheme', async ({ page }) => {
    await page.goto('/', { waitUntil: 'domcontentloaded' });
    await page.evaluate(() => {
      if (!window.CodeHubTheme) throw new Error('CodeHubTheme no expuesto por theme-switcher.js');
      window.CodeHubTheme.toggle();
    });
    const dataTheme = await page.evaluate(() => document.documentElement.getAttribute('data-theme'));
    expect(dataTheme).toBe('dark');
  });

  test('manifest PWA servido correctamente', async ({ page }) => {
    await page.goto('/manifest.json');
    const text = await page.evaluate(() => document.body.innerText || '');
    expect(text).toContain('"name"');
  });
});