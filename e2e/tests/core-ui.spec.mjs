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

test('editor places, branches, removes and joins elements and changes rows', async ({page, app}) => {
  await page.goto(app.baseURL + '/index.html');
  await page.getByRole('button', {name: 'E60 Editor'}).click();
  await page.locator('#ed-file').setInputFiles(path.join(root, 'examples/e60/single-rungs.e60'));
  await expect(page.locator('#ed-status')).toContainText('Project loaded');
  const cell = (row, col) => page.evaluate(([row, col]) => {
    const item = editorProject.circuits[0].rows.find(entry => entry.row === row)?.columns[col];
    return item?.operand ? item.operand.type + '.' + item.operand.number : [item?.up && 'up', item?.down && 'down', item?.left && 'left', item?.right && 'right'].filter(Boolean).join('+');
  }, [row, col]);
  const hit = (kind, row, col) => page.locator(`.ed-hit-${kind}[data-row="${row}"][data-col="${col}"]`).click({force: true});
  const apply = () => page.locator('.ed-pop button[type=submit]').click();

  // a series contact replaces a wire cell
  expect(await cell(3, 2)).toBe('left+right');
  await hit('slot', 3, 2);
  await page.locator('.ed-pop input[type=number]').fill('7');
  await apply();
  await expect(page.locator('#ed-status')).toContainText('Element placed');
  expect(await cell(3, 2)).toBe('1.7');

  // a parallel contact joins the rung below row 3 and the bus runs through the new row
  await hit('cell', 3, 0);
  await page.locator('.ed-pop button', {hasText: 'Parallel contact'}).click();
  await page.locator('.ed-pop input[type=number]').fill('9');
  await apply();
  await expect(page.locator('#ed-status')).toContainText('Branch added');
  expect(await cell(3, 1)).toBe('down+left+right');
  expect(await cell(4, 0)).toBe('1.9');
  expect(await cell(4, 1)).toBe('up+left');

  // the erase tool leaves a wire, the wire tool cuts and joins a connection
  await page.locator('#ed-tool-erase').click();
  await hit('cell', 3, 2);
  expect(await cell(3, 2)).toBe('left+right');
  await page.locator('#ed-tool-wire').click();
  await hit('wireh', 3, 3);
  expect(await cell(3, 3)).toBe('left');
  expect(await cell(3, 4)).toBe('right');
  await hit('wireh', 3, 3);
  expect(await cell(3, 3)).toBe('left+right');
  await page.locator('#ed-tool-select').click();

  // deleting the branch row restores the rung
  await hit('rowhead', 4, -1);
  await page.locator('.ed-pop select').selectOption('row');
  await apply();
  await expect(page.locator('#ed-status')).toContainText('Rows changed');
  expect(await cell(3, 1)).toBe('left+right');
  expect(await cell(4, 0)).toBe('6.1');
});

test('editor reads EASY600 with its compact grid and timer contact', async ({page, app}) => {
  await page.goto(app.baseURL + '/index.html');
  await page.getByRole('button', {name: 'E60 Editor'}).click();
  await page.locator('#ed-file').setInputFiles(path.join(root, 'examples/e60/easy600-timer.e60'));
  await expect(page.locator('#ed-status')).toContainText('Project loaded');
  await expect.poll(() => page.evaluate(() => {
    const circuit = editorProject?.circuits[0];
    const timer = circuit?.rows.find(row => row.row === 1)?.columns[0]?.operand;
    return { columns: circuit?.columnCount, type: timer?.type, number: timer?.number, name: operandName(timer) };
  })).toEqual({columns: 7, type: 8, number: 1, name: 'T01'});

  // the coil of the first rung is removed, then a timing relay is placed there: the EASY600 offers six modes
  await page.evaluate(() => editorCommit(editProjectOperand(editorBuffer, editorSelectedNet(), 1, 6, null), ''));
  await page.locator('.ed-el[data-type="40"]').click();
  await page.locator('.ed-hit-slot[data-row="1"][data-col="6"]').click({force: true});
  await expect(page.locator('.ed-pop select').last().locator('option')).toHaveCount(6);

  // the placed relay gets its mode and time range changed and a set value entered in the parameter popup
  await page.locator('.ed-pop select').last().selectOption({label: 'flashing'});
  await page.locator('.ed-pop button[type=submit]').click();
  await expect(page.locator('#ed-status')).toContainText('Function block placed');
  await page.locator('.ed-hit-cell[data-row="1"][data-col="6"]').click({force: true});
  const popup = page.locator('.ed-pop');
  const i1 = popup.locator('label', {hasText: /^Set value I1/}).locator('input');
  const range = popup.locator('label', {hasText: /^Time range/}).locator('select');
  await i1.fill('90.000');
  // a changed time range converts the time to its unit: 90 s is 1:30 as M:S and 1 min as H:M
  await range.selectOption('MS');
  await expect(i1).toHaveValue('1:30');
  await range.selectOption('HM');
  await expect(i1).toHaveValue('0:01');
  // switching back shows the exact time again
  await range.selectOption('MS');
  await expect(i1).toHaveValue('1:30');
  await popup.locator('button[type=submit]').click();
  await expect(page.locator('#ed-status')).toContainText('Parameters changed');
  expect(await page.evaluate(() => {
    const number = editorProject.circuits[0].rows.find(row => row.row === 1).columns[6].operand.number;
    return readTimerParameters(editorBuffer, editorSelectedNet(), number);
  })).toMatchObject({mode: 'flashing', base: 'MS', i1: 90, display: true, family: 'easy600'});
});
