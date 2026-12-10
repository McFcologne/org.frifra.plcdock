import path from 'node:path';
import {test, expect, root} from './fixtures.mjs';

test('administrator can navigate the protected core pages', async ({page, app}) => {
  await expect(page.getByRole('button', {name: 'Console', exact: true})).toHaveAttribute('aria-pressed', 'true');

  await page.getByRole('link', {name: 'Settings'}).click();
  await expect(page).toHaveURL(app.baseURL + '/settings.html');
  await expect(page.getByRole('button', {name: 'PLCs'})).toHaveClass(/active/);

  await page.getByRole('link', {name: 'API'}).click();
  await expect(page).toHaveURL(app.baseURL + '/swagger.html');
  await expect(page.locator('#swagger-ui')).toBeVisible();
});

test('console executes a safe server command and records it', async ({page, app}) => {
  await page.goto(app.baseURL + '/index.html');
  const command = page.locator('#cmd-input');
  await command.fill('show server');
  await command.press('Enter');
  await expect(page.locator('#output')).toContainText('PlcDock (Spring Boot)');
  await expect(page.locator('#history-list')).toContainText('show server');
});

test('viewer imports an E60 project without opening the experimental editor', async ({page, app}) => {
  await page.goto(app.baseURL + '/index.html');
  await page.getByRole('button', {name: 'PLC Explorer'}).click();
  await expect(page.locator('#explorer-panel')).toBeVisible();

  await page.locator('#mk-file').setInputFiles(path.join(root, 'examples/e60/net5-names.e60'));
  await expect(page.locator('#mk-hint')).toContainText(/operand names imported/);
  await expect(page.locator('#mk-export')).toBeVisible();
  await expect(page.locator('#editor-panel')).toBeHidden();
});

test('macro export asks only for a password, the settings export also for the areas', async ({page, app}) => {
  await page.goto(app.baseURL + '/index.html');
  await page.getByRole('button', {name: 'Macros'}).click();
  await expect(page.locator('#macro-panel')).toBeVisible();
  await page.getByRole('button', {name: 'Export'}).click();
  const macroDialog = page.locator('dialog.app-dialog');
  await expect(macroDialog).toContainText('Export macros');
  await expect(macroDialog.locator('input[type=password]')).toBeVisible();
  await expect(macroDialog.locator('input[type=checkbox]')).toHaveCount(0);
  await macroDialog.getByRole('button', {name: 'Cancel'}).click();

  await page.goto(app.baseURL + '/settings.html#settings');
  await page.locator('.tab[data-tab="settings"]').click();
  await page.getByRole('button', {name: 'Export'}).click();
  const settingsDialog = page.locator('dialog.app-dialog');
  await expect(settingsDialog.locator('input[type=checkbox]')).toHaveCount(7);
  await settingsDialog.getByRole('button', {name: 'Cancel'}).click();
});
