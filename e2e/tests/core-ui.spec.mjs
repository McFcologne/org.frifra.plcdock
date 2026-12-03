import path from 'node:path';
import {test, expect, root} from './fixtures.mjs';

test('administrator can navigate the protected core pages', async ({page, app}) => {
  await expect(page.getByRole('button', {name: 'Console'})).toHaveAttribute('aria-pressed', 'true');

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
