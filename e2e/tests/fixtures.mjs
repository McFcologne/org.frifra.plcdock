import {test as base, expect} from '@playwright/test';
import {mkdtemp, rm} from 'node:fs/promises';
import {tmpdir} from 'node:os';
import path from 'node:path';
import {fileURLToPath} from 'node:url';
import {spawn} from 'node:child_process';
import {createServer} from 'node:net';
import {once} from 'node:events';

const root = fileURLToPath(new URL('../../', import.meta.url));
const jar = path.join(root, 'target/plcdock-server.jar');
const password = 'local-browser-tests-only';

async function freePort() {
  const socket = createServer();
  socket.listen(0, '127.0.0.1');
  await once(socket, 'listening');
  const {port} = socket.address();
  await new Promise(resolve => socket.close(resolve));
  return port;
}

export const test = base.extend({
  app: async ({}, use, testInfo) => {
    const dataDir = await mkdtemp(path.join(tmpdir(), 'plcdock-browser-'));
    const port = await freePort();
    const processHandle = spawn('java', [
      `-Dplcdock.config-dir=${dataDir}`, '-jar', jar,
      '--server.address=127.0.0.1', `--server.port=${port}`,
      '--plcdock.admin-user=admin', `--plcdock.admin-password=${password}`,
      '--plcdock.mock=true'
    ], {stdio: ['ignore', 'pipe', 'pipe']});
    let output = '';
    let startupError;
    processHandle.stdout.on('data', chunk => { output += chunk; });
    processHandle.stderr.on('data', chunk => { output += chunk; });
    processHandle.on('error', error => { startupError = error; });
    const baseURL = `http://127.0.0.1:${port}`;
    try {
      await expect.poll(async () => {
        if (startupError) throw startupError;
        if (processHandle.exitCode !== null) throw new Error(`Test server exited: ${output}`);
        try { return (await fetch(baseURL + '/login.html')).status; } catch { return 0; }
      }, {timeout: 25_000, message: 'Isolated PlcDock starts from the packaged JAR'}).toBe(200);
      await use({baseURL, dataDir});
    } finally {
      const exited = once(processHandle, 'exit').catch(() => {});
      if (processHandle.exitCode === null) processHandle.kill('SIGTERM');
      await Promise.race([exited, new Promise(resolve => setTimeout(resolve, 4_000))]);
      if (processHandle.exitCode === null) {
        processHandle.kill('SIGKILL');
        await exited;
      }
      if (testInfo.status !== testInfo.expectedStatus) {
        await testInfo.attach('isolated-server.log', {body: output, contentType: 'text/plain'});
      }
      await rm(dataDir, {recursive: true, force: true});
    }
  },
  page: async ({page, app}, use) => {
    await page.context().route('**/*', route => {
      const url = new URL(route.request().url());
      return url.origin === app.baseURL || ['data:', 'blob:'].includes(url.protocol) ? route.continue() : route.abort();
    });
    await page.goto(app.baseURL + '/login.html');
    await page.getByLabel('Username', {exact: true}).fill('admin');
    await page.getByLabel('Password', {exact: true}).fill(password);
    await page.getByRole('button', {name: 'Sign in', exact: true}).click();
    await expect(page).toHaveURL(new RegExp(`${app.baseURL.replace(/[.*+?^${}()|[\]\\]/g, '\\$&')}/(?:index|settings)\\.html$`));
    await use(page);
  }
});

export {expect, root};
