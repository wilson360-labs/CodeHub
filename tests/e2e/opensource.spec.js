const { test, expect } = require('@playwright/test');
const { isolatePage } = require('./isolate');

test.describe('OpenSource — catálogo', () => {
  test.beforeEach(async ({ page }) => { await isolatePage(page); });

  test('opensource carga con buscador y contador de catálogo', async ({ page }) => {
    await page.goto('/pages/opensource.html', { waitUntil: 'domcontentloaded' });
    await expect(page.locator('#os-tools')).toBeVisible();
    await expect(page.locator('#os-search-input')).toBeVisible();
    await expect(page.locator('body')).toContainText('Open Source');
  });
});