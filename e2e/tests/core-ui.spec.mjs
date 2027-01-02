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

  // T01 is still used by its contact, so the stored mode (on-delayed) is kept: another mode is refused at placement
  await page.locator('.ed-pop select').last().selectOption({label: 'flashing'});
  await page.locator('.ed-pop input[type=number]').fill('1');
  await page.locator('.ed-pop button[type=submit]').click();
  await expect(page.locator('#ed-status')).toContainText('another mode');
  await page.locator('.ed-el[data-type="40"]').click();
  await page.locator('.ed-hit-slot[data-row="1"][data-col="6"]').click({force: true});
  await page.locator('.ed-pop input[type=number]').fill('1');
  await page.locator('.ed-pop button[type=submit]').click();
  await expect(page.locator('#ed-status')).toContainText('Function block placed');
  await page.locator('.ed-hit-cell[data-row="1"][data-col="6"]').click({force: true});
  const popup = page.locator('.ed-pop');
  // the placed relay gets its mode and time range changed and a set value entered in the parameter popup
  await popup.locator('label', {hasText: /^Mode/}).locator('select').selectOption({label: 'flashing'});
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

test('editor reads and writes the operands of easy800 timing relays and counters', async ({page, app}) => {
  await page.goto(app.baseURL + '/index.html');
  await page.getByRole('button', {name: 'E60 Editor'}).click();
  await page.locator('#ed-file').setInputFiles(path.join(root, 'examples/e60/easy800-block-operands.e60'));
  await expect(page.locator('#ed-status')).toContainText('Project loaded');
  // the operands entered in easySoft are read back, and writing them unchanged does not change the file
  expect(await page.evaluate(() => {
    const net = editorSelectedNet(), read = number => readTimerParameters(editorBuffer, net, number);
    return [1, 2, 5, 9, 10].map(number => [read(number).i1Operand, read(number).i2Operand]);
  })).toEqual([
    [{operand: 'T', number: 1}, {operand: 'C', number: 2}],
    [{operand: 'AR', number: 1}, {operand: 'BV', number: 2}],
    [{operand: 'DC', number: 1}, {operand: 'FT', number: 2}],
    [{operand: 'MD', number: 3}, {operand: 'MB', number: 17}],
    [{operand: 'PO', number: 1}, {operand: 'TB', number: 2}]
  ]);
  expect(await page.evaluate(() => {
    const net = editorSelectedNet(), before = new Uint8Array(editorBuffer);
    let buf = editorBuffer;
    for (let number = 1; number <= 10; number++) {
      const current = readTimerParameters(buf, net, number);
      buf = setTimerParameters(buf, net, number, {i1: current.i1Operand, i2: current.i2Operand});
    }
    for (let number = 1; number <= 5; number++) buf = setCounterParameters(buf, net, number, readCounterParameters(buf, net, number));
    const after = new Uint8Array(buf);
    return after.length === before.length && after.every((value, index) => value === before[index]);
  })).toBe(true);
  expect(await page.evaluate(() => readCounterParameters(editorBuffer, editorSelectedNet(), 5))).toEqual({
    family: 'easy800', display: true, sh: {operand: 'C', number: 3}, sl: {operand: 'T', number: 4}, sv: {operand: 'MB', number: 1}, qv: {operand: 'MB', number: 20}
  });

  // the popup of a timing relay switches a set value to an operand, the popup of a counter sets its operands
  const popup = page.locator('.ed-pop');
  await page.locator('.ed-hit-cell[data-row="1"][data-col="8"]').click({force: true});
  await popup.locator('label', {hasText: /^Source I1/}).locator('select').selectOption('MW');
  await popup.locator('label', {hasText: /^Set value I1/}).locator('input').fill('12');
  await popup.locator('button[type=submit]').click();
  await expect(page.locator('#ed-status')).toContainText('Parameters changed');
  await page.locator('.ed-hit-cell[data-row="33"][data-col="8"]').click({force: true});
  await popup.locator('select').nth(3).selectOption('MD');
  await popup.locator('input[type=text]').nth(3).fill('30');
  await popup.locator('button[type=submit]').click();
  await expect(page.locator('#ed-status')).toContainText('Parameters changed');
  expect(await page.evaluate(() => [readTimerParameters(editorBuffer, editorSelectedNet(), 1).i1Operand, readCounterParameters(editorBuffer, editorSelectedNet(), 5).qv]))
    .toEqual([{operand: 'MW', number: 12}, {operand: 'MD', number: 30}]);
});

test('editor reads and writes the counters of easy500, easy600 and easy700', async ({page, app}) => {
  await page.goto(app.baseURL + '/index.html');
  await page.getByRole('button', {name: 'E60 Editor'}).click();
  const load = async file => {
    await page.locator('#ed-file').setInputFiles(path.join(root, 'examples/e60', file));
    await expect(page.locator('#ed-status')).toContainText('Project loaded');
  };
  const read = () => page.evaluate(() => [1, 2].map(number => readCounterParameters(editorBuffer, editorSelectedNet(), number)));
  await load('easy700-counters.e60');
  expect(await read()).toEqual([{family: 'compact', value: 9999, source: null, display: false}, {family: 'compact', value: 7, source: null, display: true}]);
  await load('easy600-counters.e60');
  expect(await read()).toEqual([{family: 'easy600', value: 250, source: null, display: true}, {family: 'easy600', value: 9999, source: null, display: true}]);
  // a counter without a stored record has the defaults; writing a value stores a record in the order of the numbers
  await load('easy500-counters-unedited.e60');
  expect(await read()).toEqual([{family: 'compact', value: 0, source: null, display: true}, {family: 'compact', value: 0, source: null, display: true}]);
  expect(await page.evaluate(() => {
    const net = editorSelectedNet();
    let buf = setCounterParameters(editorBuffer, net, 2, {value: 7});
    buf = setCounterParameters(buf, net, 1, {value: 9999, display: false});
    return [1, 2].map(number => readCounterParameters(buf, net, number));
  })).toEqual([{family: 'compact', value: 9999, source: null, display: false}, {family: 'compact', value: 7, source: null, display: true}]);
  expect(await page.evaluate(() => { try { setCounterParameters(editorBuffer, editorSelectedNet(), 1, {value: 10000}); return 'accepted'; } catch (error) { return 'refused'; } })).toBe('refused');
});

test('editor reads and writes the time switches of easy500/600/700 and easy800', async ({page, app}) => {
  await page.goto(app.baseURL + '/index.html');
  await page.getByRole('button', {name: 'E60 Editor'}).click();
  const load = async file => {
    await page.goto(app.baseURL + '/index.html');
    await page.getByRole('button', {name: 'E60 Editor'}).click();
    await page.locator('#ed-file').setInputFiles(path.join(root, 'examples/e60', file));
    await expect(page.locator('#ed-status')).toContainText('Project loaded');
  };
  const read = (kind, number) => page.evaluate(([k, n]) => readSwitchParameters(editorBuffer, editorSelectedNet(), k, n), [kind, number]);
  // weekly switch H03 with four channels (days: Mon 0 … Sun 6), the same values in easy600 and easy700
  const week = {
    channels: [{days: [0, 0], on: [9, 11], off: [11, 0]}, {days: [1, 2], on: [21, 20], off: [22, 26]}, {days: [0, 5], on: [8, 30], off: [9, 30]}, {days: [5, 6], on: [16, 15], off: [16, 45]}],
    display: [true, true, true, true]
  };
  for (const file of ['easy700-timeswitches.e60', 'easy600-timeswitches.e60', 'easy500-timeswitches.e60']) {
    await load(file);
    expect(await read('H', 3)).toMatchObject(week);
    expect((await read('H', 2)).display).toEqual([false, false, true, true]);
  }
  await load('easy800-timeswitches.e60');
  expect(await read('HW', 2)).toMatchObject({channels: [{days: [5, 6], on: [8, 0], off: [23, 59]}, {days: [0, 2], on: [12, 0], off: [13, 15]}, null, null], display: [false, false, true, true]});
  expect(await read('HY', 1)).toMatchObject({channels: [
    {on: {year: null, month: 4, day: 1}, off: {year: null, month: 9, day: 30}}, {on: {year: 2027, month: 9, day: 3}, off: {year: 2027, month: 10, day: 8}}, null, null], display: [true, false, true, true]});
  // easy500/700: the weekly switches stand in front of the timing relays, so timing relays and counters are found behind them
  await load('easy700-timeswitches.e60');
  expect(await page.evaluate(() => {
    const net = editorSelectedNet(), before = JSON.stringify([1, 2, 3].map(number => readSwitchParameters(editorBuffer, net, 'H', number)));
    let buf = addProjectBlockEntry(editorBuffer, net, 1, true, 'on-delayed', 'timer').buffer;
    buf = setTimerParameters(buf, net, 1, {i1: 12000});
    buf = setCounterParameters(buf, net, 1, {value: 123});
    return before === JSON.stringify([1, 2, 3].map(number => readSwitchParameters(buf, net, 'H', number))) && readTimerParameters(buf, net, 1).i1 === 12000 && readCounterParameters(buf, net, 1).value === 123;
  })).toBe(true);
  // the weekly switches of easy600 follow the counters and timing relays: with stored parameters of both they are found and read correctly
  await load('easy600-timers-counters-switches.e60');
  expect(await read('H', 3)).toMatchObject(week);
  expect(await page.evaluate(() => {
    const net = editorSelectedNet();
    return [readTimerParameters(editorBuffer, net, 1).i1, readTimerParameters(editorBuffer, net, 2).i1, readCounterParameters(editorBuffer, net, 1).value, readCounterParameters(editorBuffer, net, 2).value];
  })).toEqual([12000, 3500, 123, 9]);
  await load('easy800-timeswitches.e60');
  // the popup changes channel A of the weekly switch; unused channels stay unused
  await page.locator('.ed-hit-cell[data-row="2"][data-col="0"]').click({force: true});
  const popup = page.locator('.ed-pop');
  await popup.locator('select').nth(0).selectOption('1');
  await popup.locator('select').nth(1).selectOption('3');
  await popup.locator('input[type=text]').nth(0).fill('7:05');
  await popup.locator('input[type=text]').nth(1).fill('22:10');
  await popup.locator('button[type=submit]').click();
  await expect(page.locator('#ed-status')).toContainText('Parameters changed');
  expect(await read('HW', 2)).toMatchObject({channels: [{days: [1, 3], on: [7, 5], off: [22, 10]}, {days: [0, 2], on: [12, 0], off: [13, 15]}, null, null]});
  // a wrong time is refused
  await page.locator('.ed-hit-cell[data-row="2"][data-col="0"]').click({force: true});
  await popup.locator('input[type=text]').nth(0).fill('25:00');
  await popup.locator('button[type=submit]').click();
  await expect(page.locator('#ed-status')).toContainText('HH:MM');
  // an easy800 switch without a stored record gets one with its registry entry; a year without a value stays empty
  await load('easy800-timeswitches-unedited.e60');
  expect(await read('HY', 2)).toMatchObject({channels: [null, null, null, null], display: [true, true, true, true]});
  expect(await page.evaluate(() => {
    const net = editorSelectedNet();
    const buf = setSwitchParameters(editorBuffer, net, 'HY', 2, {channels: [{on: {year: null, month: 5, day: 2}, off: {year: 2031, month: 10, day: 31}}, null, null, null]});
    return readSwitchParameters(buf, net, 'HY', 2).channels[0];
  })).toEqual({on: {year: null, month: 5, day: 2}, off: {year: 2031, month: 10, day: 31}});
});

test('editor places and removes counters and timing relays of easy500/600/700', async ({page, app}) => {
  await page.goto(app.baseURL + '/index.html');
  await page.getByRole('button', {name: 'E60 Editor'}).click();
  await page.locator('#ed-file').setInputFiles(path.join(root, 'examples/e60/easy600-timers-counters-switches.e60'));
  await expect(page.locator('#ed-status')).toContainText('Project loaded');
  const state = () => page.evaluate(() => {
    const net = editorSelectedNet(), value = fn => { try { return fn(); } catch (error) { return null; } };
    return {
      switches: [1, 2, 3].map(number => readSwitchParameters(editorBuffer, net, 'H', number).channels.filter(Boolean).length),
      counters: [1, 2, 3].map(number => value(() => readCounterParameters(editorBuffer, net, number).value)),
      timers: [1, 2].map(number => value(() => readTimerParameters(editorBuffer, net, number).i1))
    };
  });
  expect(await state()).toEqual({switches: [1, 2, 4], counters: [123, 9, 0], timers: [12000, 3500]});
  // a block is removed with its cells and its stored parameters; the other blocks and the time switches stay
  await page.locator('.ed-hit-cell[data-row="4"][data-col="6"]').click({force: true});
  await page.getByRole('button', {name: 'Remove function block'}).click();
  await expect(page.locator('#ed-status')).toContainText('Function block removed');
  await page.locator('.ed-hit-cell[data-row="6"][data-col="6"]').click({force: true});
  await page.getByRole('button', {name: 'Remove function block'}).click();
  expect(await state()).toEqual({switches: [1, 2, 4], counters: [0, 9, 0], timers: [null, 3500]});
  // a counter is placed from the palette and gets the next free number (C03, as C02 exists); its set value is stored on the first change
  await page.locator('.ed-el[data-type="100"]').click();
  await page.locator('.ed-hit-slot[data-row="6"][data-col="6"]').click({force: true});
  await page.locator('.ed-pop button[type=submit]').click();
  await expect(page.locator('#ed-status')).toContainText('Function block placed');
  await page.locator('.ed-hit-cell[data-row="6"][data-col="6"]').click({force: true});
  await page.locator('.ed-pop input[type=text]').first().fill('42');
  await page.locator('.ed-pop button[type=submit]').click();
  await expect(page.locator('#ed-status')).toContainText('Parameters changed');
  expect((await state()).counters).toEqual([0, 9, 42]);
  // a relay that exists keeps its mode: asking for another mode is refused
  expect(await page.evaluate(() => {
    const net = editorSelectedNet();
    const place = mode => { try { placeProjectBlock(editorBuffer, net, 12, 6, {number: 2, part: 'EN', mode}); return 'placed'; } catch (error) { return error.message; } };
    return [place('flashing'), place('on-delayed'), place('off-delayed')]; // T02 is stored as on-delayed
  })).toEqual([expect.stringContaining('another mode'), 'placed', expect.stringContaining('another mode')]);
});

test('editor removes easy800 timing relays and counters with their parameters', async ({page, app}) => {
  await page.goto(app.baseURL + '/index.html');
  await page.getByRole('button', {name: 'E60 Editor'}).click();
  await page.locator('#ed-file').setInputFiles(path.join(root, 'examples/e60/easy800-block-operands.e60'));
  await expect(page.locator('#ed-status')).toContainText('Project loaded');
  // T01 (first rung) and C01 (first counter rung) are removed, T02 and C02 keep their operands
  for (const row of [1, 21]) {
    await page.locator(`.ed-hit-cell[data-row="${row}"][data-col="8"]`).click({force: true});
    await page.getByRole('button', {name: 'Remove function block'}).click();
  }
  expect(await page.evaluate(() => {
    const net = editorSelectedNet(), read = (fn, number) => { try { return fn(editorBuffer, net, number).i1Operand || fn(editorBuffer, net, number).sh; } catch (error) { return null; } };
    return [read(readTimerParameters, 1), read(readTimerParameters, 2), read(readCounterParameters, 1), read(readCounterParameters, 2)];
  })).toEqual([null, {operand: 'AR', number: 1}, null, {operand: 'MW', number: 5}]);
});

test('editor reads and writes counters and timing relays as set values of easy700 timing relays', async ({page, app}) => {
  await page.goto(app.baseURL + '/index.html');
  await page.getByRole('button', {name: 'E60 Editor'}).click();
  await page.locator('#ed-file').setInputFiles(path.join(root, 'examples/e60/easy700-timer-variants.e60'));
  await expect(page.locator('#ed-status')).toContainText('Project loaded');
  // C01 as set value of T01; T02 is on/off-delayed in minutes and seconds with T01 as I1 and 2:50 as I2
  expect(await page.evaluate(() => {
    const net = editorSelectedNet(), one = readTimerParameters(editorBuffer, net, 1), two = readTimerParameters(editorBuffer, net, 2);
    let buf = setTimerParameters(editorBuffer, net, 1, {i1: {operand: 'T', number: 2}});
    buf = setTimerParameters(buf, net, 1, {i1: {operand: 'C', number: 1}});
    return [one.i1Operand, two.mode, two.base, two.i1Operand, two.i2, new Uint8Array(buf).every((byte, index) => byte === new Uint8Array(editorBuffer)[index])];
  })).toEqual([{operand: 'C', number: 1}, 'on-off-delayed', 'MS', {operand: 'T', number: 1}, 170, true]);
});

test('editor reads and writes the counter or timing relay as set value of an easy700 counter', async ({page, app}) => {
  await page.goto(app.baseURL + '/index.html');
  await page.getByRole('button', {name: 'E60 Editor'}).click();
  await page.locator('#ed-file').setInputFiles(path.join(root, 'examples/e60/easy700-counter-variants.e60'));
  await expect(page.locator('#ed-status')).toContainText('Project loaded');
  // C01 counts up to T02, C02 to C01; a constant replaces the source
  expect(await page.evaluate(() => {
    const net = editorSelectedNet(), read = number => readCounterParameters(editorBuffer, net, number);
    const buf = setCounterParameters(editorBuffer, net, 2, {value: 77});
    return [read(1).source, read(2).source, read(2).display, readCounterParameters(buf, net, 2).value, readCounterParameters(buf, net, 2).source];
  })).toEqual([{operand: 'T', number: 2}, {operand: 'C', number: 1}, false, 77, null]);
  await page.locator('.ed-hit-cell[data-row="4"][data-col="6"]').click({force: true});
  await expect(page.locator('.ed-pop')).toContainText('Source of the set value');
});

test('editor reads the variables of an easy500 written by PlcDock and saved by easySoft', async ({page, app}) => {
  await page.goto(app.baseURL + '/index.html');
  await page.getByRole('button', {name: 'E60 Editor'}).click();
  await page.locator('#ed-file').setInputFiles(path.join(root, 'examples/e60/easy500-variants.e60'));
  await expect(page.locator('#ed-status')).toContainText('Project loaded');
  expect(await page.evaluate(() => {
    const net = editorSelectedNet();
    return [readTimerParameters(editorBuffer, net, 1).i1Operand, readTimerParameters(editorBuffer, net, 2).i2, readCounterParameters(editorBuffer, net, 1).source, readCounterParameters(editorBuffer, net, 2).display];
  })).toEqual([{operand: 'C', number: 1}, 170, {operand: 'T', number: 2}, false]);
});
