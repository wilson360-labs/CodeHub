const { test, expect } = require('@playwright/test');
const { isolatePage } = require('./isolate');

test.describe('Tools — grid de herramientas', () => {
  test.beforeEach(async ({ page }) => { await isolatePage(page); });

  test('tools carga y muestra el grid principal', async ({ page }) => {
    await page.goto('/pages/tools.html', { waitUntil: 'domcontentloaded' });
    await expect(page.locator('#grid')).toBeVisible();
    await expect.poll(async () => page.locator('#grid > *').count()).toBeGreaterThan(0);
  });

  test('el campo de búsqueda de tools filtra resultado', async ({ page }) => {
    await page.goto('/pages/tools.html', { waitUntil: 'domcontentloaded' });
    const search = page.locator('input[placeholder^="Buscar"], input[type="search"]').first();
    await expect(search).toBeVisible();
    const all = page.locator('#grid .card');
    await expect.poll(async () => all.count()).toBeGreaterThan(5);
    const total = await all.count();
    await search.fill('qr');
    const visible = page.locator('#grid .card:not(.hidden)');
    await expect(visible.first()).toBeVisible();
    await expect.poll(async () => visible.count()).toBeLessThan(total);
    const shown = await visible.count();
    expect(shown).toBeGreaterThan(0);
    expect(shown).toBeLessThan(total);
  });
});