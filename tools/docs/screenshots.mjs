// Takes the pictures of the user manual from a demo server (see scripts/docs.sh). Only demo data is shown:
// two simulated PLCs and a synthetic example project from examples/e60.
//   BASE=http://127.0.0.1:18083 OUT=docs/manual/images USER_NAME=admin PASSWORD=... node tools/docs/screenshots.mjs
import { chromium } from 'playwright';
import { resolve } from 'node:path';

const base = process.env.BASE || 'http://127.0.0.1:18083';
const out = resolve(process.env.OUT || 'docs/manual/images');
const user = process.env.USER_NAME || 'admin';
const password = process.env.PASSWORD || 'demo-password';
const project = resolve('examples/e60/net5-coils-comments.e60');
const chrome = process.env.CHROME || undefined;

const browser = await chromium.launch({ executablePath: chrome, args: ['--no-sandbox'] });
const context = await browser.newContext({ viewport: { width: 1600, height: 1000 }, deviceScaleFactor: 2 });
await context.addInitScript(() => {
  try { localStorage.setItem('lang', 'en'); localStorage.setItem('theme', 'light'); } catch (e) { /* none */ }
});
const page = await context.newPage();
const shot = async (name, options = {}) => {
  await page.waitForTimeout(600);
  await page.screenshot({ path: `${out}/${name}.png`, ...options });
  console.log('picture', name);
};

// Explorer pictures show the inner part only, the frame of the panel itself. With `compact` the panel shrinks to its
// content, so the frame is closed right below it and there is no empty area.
const panelShot = async (name, compact = false) => {
  const panel = page.locator('#explorer-panel');
  if (compact) await panel.evaluate(el => { el.style.flex = 'none'; el.style.height = 'auto'; el.style.overflow = 'visible'; });
  await page.waitForTimeout(300);
  await shot(name, { clip: await panel.boundingBox() });
  if (compact) await panel.evaluate(el => { el.style.flex = ''; el.style.height = ''; el.style.overflow = ''; });
};

// Sign-in page (before signing in)
await page.goto(`${base}/login.html`);
await shot('login');
await page.fill('#username', user);
await page.fill('#password', password);
await Promise.all([page.waitForURL(url => !url.pathname.includes('login')), page.click('button[type=submit]')]);

// Console
await page.goto(`${base}/index.html`);
await page.waitForTimeout(1500);
await page.evaluate(() => { localStorage.setItem('plcdock-folder', 'heizung'); });
await page.goto(`${base}/index.html`);
await page.waitForTimeout(1200);
await page.evaluate(() => runCmd('show server'));
await page.evaluate(() => runCmd('getlastsystemerror'));
await shot('console');

// PLC Explorer: import the example project, then the objects and the circuit diagram
await page.evaluate(() => setMode('explorer'));
await page.setInputFiles('#mk-file', project);
await page.waitForTimeout(1500);
await page.locator('#mk-device-rows tr[data-net="5"]').click();
await page.waitForTimeout(800);
await page.setViewportSize({ width: 1600, height: 1500 });
await page.evaluate(() => setExplorerView('plan'));
await page.waitForTimeout(1500);
await panelShot('explorer-circuit');
await page.setViewportSize({ width: 1600, height: 1000 });

// The operands of a station with saved names
await page.evaluate(() => setExplorerView('markers'));
await page.waitForTimeout(1500);
await page.locator('#mk-device-rows tr[data-net="5"]').click();
await page.waitForTimeout(800);
const operands = async (object, name) => {
  await page.evaluate(value => { const e = document.getElementById('mk-obj'); e.value = value; e.dispatchEvent(new Event('change', { bubbles: true })); }, object);
  await page.waitForTimeout(1000);
  await panelShot(name, true);
};
await operands('1', 'explorer-objects');
await operands('0', 'explorer-inputs');
await page.evaluate(() => { const e = document.getElementById('mk-obj'); e.value = '4'; e.dispatchEvent(new Event('change', { bubbles: true })); });

// The popup of a clicked command in the explorer
await page.evaluate(() => runCmd('show connections', false, true));
await page.waitForTimeout(1200);
await shot('popup-connections');
await page.evaluate(() => document.getElementById('result-dialog').close());

// E60 editor
await page.evaluate(() => setMode('editor'));
await page.setInputFiles('#ed-file', project);
await page.waitForTimeout(1200);
await shot('editor');
await page.evaluate(() => setMode('console'));

// Macros: one demo macro on the PLC "heizung": when the output is off, give a marker a short pulse (the PLC program
// switches the light on that marker), opened with a test run
await page.evaluate(async () => {
  const response = await apiFetch(base() + '/api/v1/macros/stairs-light-on', {
    method: 'PUT', headers: { 'Content-Type': 'application/json' },
    body: JSON.stringify({ name: 'Stairs light on', steps: [
      { type: 'if', match: 'all', conditions: [{ net: 5, object: 1, index: 2, op: '==', value: 0 }], otherwise: 'Already on' },
      { type: 'then', actions: [{ net: 5, object: 4, index: 2, mode: 'pulse', ms: 10 }] }] }) });
  if (!response.ok) throw new Error('macro not saved: ' + response.status);
});
await page.evaluate(() => setMode('macros'));
await page.evaluate(async () => { await macroLoad(); macroOpen(macroList[0]); await macroExecute(true); });
await shot('macros', { clip: await page.locator('#macro-panel').boundingBox() });
await page.evaluate(() => setMode('console'));

// Display and keys per device family: the simulated PLCs report an easy800 (heizung), an MFD (keller), an easy700 (lager) and an easy400 (werkstatt)
for (const [folder, name] of [['heizung', 'easy800'], ['keller', 'mfd'], ['lager', 'easy700'], ['werkstatt', 'easy400']]) {
  await page.goto(`${base}/index.html`);
  await page.evaluate(f => { localStorage.setItem('plcdock-folder', f); }, folder);
  await page.goto(`${base}/index.html`);
  await page.waitForTimeout(1000);
  // fold in the command list and the log so that the display view has the room of a normal window
  await page.evaluate(() => { setMode('explorer'); setExplorerView('display'); setSide('left', true); setSide('right', true); });
  await page.waitForTimeout(2500);
  // always the page "Display & keys" (the page last shown is remembered)
  await page.locator('#display-view').getByText('Display & keys', { exact: true }).first().click();
  await page.waitForTimeout(2500);
  await panelShot(`display-${name}`, true);
  if (name === 'easy800') {
    // the page beside the display with the device information
    for (const [picture, label] of [['display-device', 'Device information'], ['display-inputs-i', 'Inputs I'], ['display-inputs-r', 'Inputs R'], ['display-outputs-q', 'Outputs Q'], ['display-outputs-s', 'Outputs S'], ['display-markers-m', 'Markers M']]) {
      await page.locator('#display-view').getByText(label, { exact: true }).first().click();
      await page.waitForTimeout(2500);
      await panelShot(picture, true);
    }
  }
}

// Settings, one picture per tab: the content of the tab only (the cards of the open panel)
const tabShot = async (tab, name) => {
  await page.click(`[data-tab=${tab}]`);
  await page.waitForTimeout(800);
  await shot(name, { fullPage: true, clip: await page.locator(`#tab-${tab}`).boundingBox() });
};
await page.goto(`${base}/settings.html`);
await page.waitForTimeout(1200);
for (const tab of ['plcs', 'access', 'monitoring', 'capture', 'settings']) {
  await tabShot(tab, `settings-${tab === 'capture' ? 'developer' : tab}`);
}

// The export dialog of the settings file: the areas to choose from
await page.click('[data-tab=settings]');
await page.evaluate(() => { exportSettings(); });
await page.waitForTimeout(800);
await shot('settings-export', { clip: await page.locator('dialog[open]').boundingBox() });
await page.evaluate(() => document.querySelector('dialog[open]').close());

// The test setup of the Developer area: the diagram of the transparent mode as the application draws it
await page.click('[data-tab=package]');
await page.waitForTimeout(800);
await shot('transparent-mode', { clip: await page.locator('#tp-flow').boundingBox() });
await tabShot('package', 'settings-package');

await browser.close();
