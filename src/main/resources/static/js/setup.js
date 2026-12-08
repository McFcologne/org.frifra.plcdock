let adapters = [];
let selected = null;   // adapter object being edited, null = new folder

const $ = id => document.getElementById(id);

function say(id, text, kind) {
  const el = $(id);
  el.textContent = text;
  el.className = 'toast ' + (kind || '');
}

async function request(method, url, body) {
  const r = await apiFetch(url, {
    method,
    headers: body ? { 'Content-Type': 'application/json' } : {},
    body: body ? JSON.stringify(body) : undefined,
    signal: AbortSignal.timeout(8000)
  });
  if (r.status === 401) {
    location.href = '/login.html';
    throw new Error(t('Sign-in required'));
  }
  const data = await r.json().catch(() => ({}));
  if (!r.ok || data.ok === false) throw new Error(data.error || 'HTTP ' + r.status);
  return data;
}

function isDefault(a) { return a && a.name === 'default'; }

function folderPath(a) {
  return a.folder ? '/' + a.folder + '/' : '/';
}

function renderList() {
  const ul = $('folders');
  ul.replaceChildren();
  adapters.forEach(a => {
    const li = document.createElement('li');
    li.className = 'folder' + (selected && selected.name === a.name ? ' active' : '');
    li.onclick = () => select(a);
    const path = document.createElement('span');
    path.className = 'path';
    path.textContent = a.folder ? '/' + a.folder + '/' : '/';
    const meta = document.createElement('span');
    meta.className = 'meta';
    meta.textContent = a.host ? 'COM' + a.com + '  ·  ' + a.host + ':' + a.port : t('not set up');
    const dot = document.createElement('span');
    dot.className = 'dot' + (a.connected ? ' on' : '');
    dot.title = a.connected ? t('connected') : t('disconnected');
    li.append(path, meta, dot);
    ul.appendChild(li);
  });
  if (!selected) {
    const li = document.createElement('li');
    li.className = 'folder active';
    li.innerHTML = '<span class="path"></span>';
    li.firstChild.textContent = t('New PLC');
    ul.appendChild(li);
  }
}

function previewUrl() {
  const folder = $('f-folder').value.trim().toLowerCase();
  $('url-preview').textContent = location.origin + (folder ? '/' + folder : '') + '/easy.cmd?show%20server';
}

function fill() {
  const a = selected;
  const def = isDefault(a);
  $('form-title').textContent = a ? (def ? (a.folder ? t('PLC /{0}/', a.folder) + ' · ' : '') + t('Default PLC') : t('PLC /{0}/', a.folder)) : t('New PLC');
  $('folder-label').textContent = def ? t('Additional name (optional)') : t('Name (URL path)');
  $('folder-hint').textContent = def
    ? t('Default PLC: always answers at the root /. Optionally it also answers at /name/ (leave empty for the root only).')
    : t('Lower-case letters, digits, - and _. Saving renames the PLC when the name was changed.');
  $('f-folder').value = a ? a.folder : '';
  $('f-type').value = a && a.type ? a.type : 'easy-serial';
  $('f-host').value = a ? a.host : '';
  $('f-port').value = a ? a.port : (adapters.length ? 1 + Math.max(...adapters.map(x => x.port)) : 100);
  $('f-com').value = a ? a.com : 1 + Math.max(0, ...adapters.map(x => x.com));
  const baud = $('f-baud');
  const value = a ? String(a.baudRate) : '9600';
  if (![...baud.options].some(o => o.value === value)) baud.add(new Option(value, value));
  baud.value = value;
  $('f-idle').value = a ? a.idleTimeoutSeconds : 300;
  $('f-wait').value = a ? a.waitingTimeMs : 1500;
  $('btn-delete').disabled = !a || def;
  $('btn-test').disabled = !a || !a.host;
  say('toast', '');
  previewUrl();
}

function select(a) {
  selected = a;
  renderList();
  fill();
}

function newFolder() {
  selected = null;
  renderList();
  fill();
  $('f-folder').focus();
}

async function load(keepName) {
  const data = await request('GET', '/api/v1/instances');
  adapters = data.instances || [];
  selected = adapters.find(a => a.name === keepName) || adapters.find(isDefault) || null;
  renderList();
  fill();
}

async function saveFolder() {
  const folder = $('f-folder').value.trim().toLowerCase();
  const def = isDefault(selected);
  const name = def ? 'default' : folder;
  const num = id => Number($(id).value);
  const host = $('f-host').value.trim();
  if (!def && !folder) { say('toast', t('Name is missing'), 'err'); return; }
  if (!host && !(def && !selected.host)) { say('toast', t('IP address is missing'), 'err'); return; }
  try {
    const current = selected && !def ? selected.name : name;
    await request('PUT', '/internal/adapters/' + encodeURIComponent(current), {
      rename: !def && selected && folder !== selected.name ? folder : '',
      folder: def ? folder : '',
      type: $('f-type').value,
      com: num('f-com'), host, port: num('f-port'), mode: 'auto',
      baudRate: num('f-baud'), idleTimeoutSeconds: num('f-idle'), waitingTimeMs: num('f-wait')
    });
    await load(name);
    say('toast', t('Saved'), 'ok');
  } catch (e) {
    say('toast', e.message, 'err');
  }
}

async function deleteFolder() {
  if (!selected || isDefault(selected) || !(await confirmDialog(t('Delete PLC /{0}/?', selected.name), { ok: t('Delete'), danger: true }))) return;
  try {
    await request('DELETE', '/internal/adapters/' + encodeURIComponent(selected.name));
    await load('default');
    say('toast', t('Deleted'), 'ok');
  } catch (e) {
    say('toast', e.message, 'err');
  }
}

async function testFolder() {
  if (!selected) return;
  say('toast', t('Testing …'));
  try {
    const r = await apiFetch((selected.folder ? '/' + selected.folder : '') + '/easy.cmd?test_tcp%20&poll=1', { signal: AbortSignal.timeout(8000) });
    const text = (await r.text()).trim().replace(/\r?\n/g, ' ');
    say('toast', text, text.startsWith('OK') ? 'ok' : 'err');
  } catch (e) {
    say('toast', e.message, 'err');
  }
}

// ── Administrator ───────────────────────────────────────────────────────────
async function loadAdmin() {
  const s = await request('GET', '/internal/security');
  $('a-user').value = s.adminUser || '';
  $('a-pass').value = '';
  $('a-api').checked = s.apiAuth;
  $('a-api-user').value = s.apiUser || '';
  $('a-api-pass').value = '';
  $('a-api-pass-label').textContent = s.apiUser ? t('New API password (empty = unchanged)') : t('API password');
  $('n-allowed').value = (s.allowedIps || []).join('\n');
  $('n-trust-forwarded').checked = !!s.trustForwardedFor;
  $('a-pass-label').textContent = s.adminConfigured ? t('New password') : t('Password');
  $('a-pass').placeholder = s.adminConfigured ? t('empty = unchanged') : '';
  $('a-remove').disabled = !s.adminConfigured;
  [['settings-path', 'Settings file', s.settingsFile], ['log-path', 'Log folder', s.logFolder]].forEach(([id, label, path]) => {
    const row = $(id);
    row.textContent = '';
    const name = document.createElement('span');
    name.textContent = t(label);
    const value = document.createElement('code');
    value.textContent = path || '';
    row.append(name, value);
  });
  $('admin-note').textContent = s.adminConfigured
    ? t('Administrator "{0}" is set up. The setup is protected.', s.adminUser)
    : t('No administrator yet. The setup is only reachable on this computer (127.0.0.1), the API is open.');
}

async function saveAdmin() {
  try {
    const body = { user: $('a-user').value, password: $('a-pass').value };
    const first = $('a-remove').disabled;
    await request('PUT', '/internal/security', body);
    say('a-toast', t('Saved'), 'ok');
    await loadAdmin();
    await loadSession();
    if (first) setTimeout(() => { location.href = '/login.html'; }, 600);
  } catch (e) {
    say('a-toast', e.message, 'err');
  }
}

async function saveApi() {
  const lines = id => $(id).value.split(/\r?\n/).map(l => l.trim()).filter(Boolean);
  try {
    await request('PUT', '/internal/api-credentials', { user: $('a-api-user').value, password: $('a-api-pass').value });
    await request('PUT', '/internal/api-auth', { enabled: $('a-api').checked });
    await request('PUT', '/internal/network', { allowedIps: lines('n-allowed'), trustForwardedFor: $('n-trust-forwarded').checked });
    say('n-toast', t('Saved'), 'ok');
    await loadAdmin();
  } catch (e) {
    say('n-toast', e.message, 'err');
  }
}

async function removeAdmin() {
  if (!(await confirmDialog(t('Remove the administrator? Afterwards the setup is only reachable on 127.0.0.1 again and the API is open.'), { ok: t('Remove'), danger: true }))) return;
  try {
    await request('DELETE', '/internal/security');
    say('a-toast', t('Removed'), 'ok');
    await loadAdmin();
    await loadSession();
  } catch (e) {
    say('a-toast', e.message, 'err');
  }
}

$('f-folder').addEventListener('input', previewUrl);

(async function init() {
  try {
    await loadSession();
    await load('default');
    await loadAdmin();
  } catch (e) {
    say('toast', e.message, 'err');
  }
})();

// ── Tabs ────────────────────────────────────────────────────────────────────
function showTab(name) {
  document.querySelectorAll('.tab').forEach(b => b.classList.toggle('active', b.dataset.tab === name));
  document.querySelectorAll('.panel').forEach(p => { p.hidden = p.id !== 'tab-' + name; });
  try { history.replaceState(null, '', '#' + name); } catch (e) { /* ignore */ }
  try { localStorage.setItem('plcdock-settings-tab', name); } catch (e) { /* a convenience only */ }
}

// ── Settings file ───────────────────────────────────────────────────────────
// The export is encrypted with a password chosen here; the import needs the same password
const MIN_BACKUP_PASSWORD = 8;

async function exportSettings() {
  try {
    let message = t('The file is encrypted with this password. Without it the settings cannot be restored.');
    let password = null;
    while (password === null) {
      const values = await appDialog({
        title: t('Export settings'), message,
        fields: [{ label: t('Password'), type: 'password', required: true }],
        ok: t('Export')
      });
      if (!values) return;
      if (values[0].length < MIN_BACKUP_PASSWORD) message = t('The password needs at least {0} characters', MIN_BACKUP_PASSWORD);
      else password = values[0];
    }
    const r = await apiFetch('/internal/settings/export', {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ password })
    });
    if (!r.ok) throw new Error((await r.json().catch(() => ({}))).error || 'HTTP ' + r.status);
    const url = URL.createObjectURL(await r.blob());
    const link = document.createElement('a');
    link.href = url;
    link.download = 'plcdock-settings-backup.json';
    link.click();
    URL.revokeObjectURL(url);
    say('s-toast', t('Exported'), 'ok');
  } catch (e) {
    say('s-toast', e.message, 'err');
  }
}

async function importSettings(file) {
  if (!file) return;
  try {
    let envelope;
    try { envelope = JSON.parse(await file.text()); } catch (e) { throw new Error(t('This is not an encrypted PlcDock settings file')); }
    if (!envelope || envelope.format !== 'plcdock-settings') throw new Error(t('This is not an encrypted PlcDock settings file'));
    const values = await appDialog({
      title: t('Import settings'),
      message: t('Replace all settings with the content of "{0}"?', file.name),
      fields: [{ label: t('Password of the file'), type: 'password', required: true }],
      ok: t('Replace'), danger: true
    });
    if (!values) return;
    await request('PUT', '/internal/settings/import', { password: values[0], file: envelope });
    say('s-toast', t('Imported'), 'ok');
    await load('default');
    await loadAdmin();
    await loadSession();
  } catch (e) {
    say('s-toast', e.message, 'err');
  } finally {
    $('import-file').value = '';
  }
}

// ── Monitoring (InfluxDB v2) ────────────────────────────────────────────────
// Object types as the explorer lists them (EASY serial protocol)
const INFLUX_OBJECTS = [[4, 'Markers'], [0, 'Digital inputs'], [1, 'Digital outputs'], [2, 'Expansion inputs'], [3, 'Expansion outputs'],
  [5, 'Cursor buttons'], [6, 'Network input image'], [7, 'Network output image'], [8, 'Analog inputs'], [9, 'Analog output'],
  [10, 'Marker double words'], [11, 'Network receive bits'], [12, 'Network send bits'], [13, 'Diagnostic bits'],
  [14, 'Extended diagnostic bits'], [15, 'Programmable LEDs'], [16, 'Additional markers'], [17, 'Marker bytes'], [18, 'SWD inputs'], [19, 'SWD outputs']];

// "1,3,5-8" <-> [1, 3, 5, 6, 7, 8]; empty = every element
function parseIndices(text) {
  const indices = new Set();
  for (const part of text.split(/[,\s;]+/).filter(Boolean)) {
    const range = /^(\d+)-(\d+)$/.exec(part);
    const [from, to] = range ? [Number(range[1]), Number(range[2])] : /^\d+$/.test(part) ? [Number(part), Number(part)] : [NaN, NaN];
    if (!(from <= to) || to - from > 4096) throw new Error(t('Elements') + ': ' + part);
    for (let i = from; i <= to; i++) indices.add(i);
  }
  return [...indices].sort((a, b) => a - b);
}

function formatIndices(indices) {
  const parts = [];
  for (let i = 0; i < indices.length; i++) {
    let j = i;
    while (j + 1 < indices.length && indices[j + 1] === indices[j] + 1) j++;
    parts.push(j > i + 1 ? indices[i] + '-' + indices[j] : indices.slice(i, j + 1).join(','));
    i = j;
  }
  return parts.join(',');
}

function addInfluxRule(rule = {}) {
  if (rule instanceof Event) rule = { read: true };
  const row = document.createElement('tr');
  const cell = child => { const td = document.createElement('td'); td.appendChild(child); row.appendChild(td); return child; };
  const net = cell(Object.assign(document.createElement('input'), { type: 'number', min: 0, max: 255, placeholder: t('all'), value: rule.net ?? '' }));
  net.className = 'rule-net';
  const object = cell(document.createElement('select'));
  object.appendChild(Object.assign(document.createElement('option'), { value: '', textContent: t('all') }));
  for (const [value, label] of INFLUX_OBJECTS) object.appendChild(Object.assign(document.createElement('option'), { value, textContent: t(label) + ' (' + value + ')' }));
  object.value = rule.object ?? '';
  const indices = cell(Object.assign(document.createElement('input'), { type: 'text', placeholder: t('all') + ' · 1,3,5-8', value: formatIndices(rule.indices || []), spellcheck: false }));
  const read = cell(Object.assign(document.createElement('input'), { type: 'checkbox', checked: !!rule.read }));
  const write = cell(Object.assign(document.createElement('input'), { type: 'checkbox', checked: !!rule.write }));
  cell(iconButton('close', t('Remove'), () => row.remove()));
  row.rule = { net, object, indices, read, write };
  $('i-rules').appendChild(row);
}

function readInfluxRules() {
  return [...$('i-rules').children].map(row => {
    const { net, object, indices, read, write } = row.rule;
    return { net: net.value === '' ? null : Number(net.value), object: object.value === '' ? null : Number(object.value),
      indices: parseIndices(indices.value), read: read.checked, write: write.checked };
  }).filter(rule => rule.read || rule.write);
}

function showInflux(s) {
  $('i-enabled').checked = s.enabled;
  $('i-heartbeat').value = s.heartbeatMinutes || 5;
  $('i-rules').replaceChildren();
  (s.track || []).forEach(addInfluxRule);
  $('i-url').value = s.url || '';
  $('i-org').value = s.org || '';
  $('i-bucket').value = s.bucket || '';
  $('i-token').value = '';
  $('i-token-label').textContent = s.tokenSet ? t('New API token (empty = unchanged)') : t('API token');
  $('i-interval').value = s.intervalMinutes || 60;
  const list = $('i-results');
  list.replaceChildren();
  (s.results || []).forEach(r => {
    const li = document.createElement('li');
    li.textContent = (r.ok ? '\u2713 ' : '\u2717 ') + '/' + (r.plc === 'default' ? '' : r.plc + '/') + ' · ' + r.state
      + ' · ' + r.latencyMs + ' ms' + (r.error ? ' · ' + r.error : '');
    li.style.color = r.ok ? 'var(--ok)' : 'var(--err)';
    list.appendChild(li);
  });
  const d = s.delivery;
  $('i-delivery').textContent = d ? t('Last report') + ': ' + new Date(d.time).toLocaleString() + ' · '
    + (d.ok ? t('sent') + ' · ' + d.points + ' ' + t('points') + (d.status ? ' · HTTP ' + d.status : '') : t('failed') + ': ' + d.error) : '';
}

async function loadInflux() {
  try { showInflux(await request('GET', '/internal/influx')); } catch (e) { say('i-toast', e.message, 'err'); }
}

async function saveInflux() {
  try {
    showInflux(await request('PUT', '/internal/influx', {
      enabled: $('i-enabled').checked, url: $('i-url').value, org: $('i-org').value, bucket: $('i-bucket').value,
      token: $('i-token').value, intervalMinutes: Number($('i-interval').value) || 60,
      heartbeatMinutes: Number($('i-heartbeat').value) || 5, track: readInfluxRules()
    }));
    say('i-toast', t('Saved'), 'ok');
  } catch (e) {
    say('i-toast', e.message, 'err');
  }
}

async function runInflux() {
  say('i-toast', t('Checking ...'));
  try {
    const r = await apiFetch('/internal/influx/run', { method: 'POST', signal: AbortSignal.timeout(60000) });
    const s = await r.json();
    if (!r.ok || s.ok === false) throw new Error(s.error || 'HTTP ' + r.status);
    showInflux(s);
    say('i-toast', '', '');
  } catch (e) {
    say('i-toast', e.message, 'err');
  }
}

loadInflux();

(() => {
  // The tab of the address wins, else the one used last (the reload keeps the tab)
  const tabs = Array.from(document.querySelectorAll('.tab'), b => b.dataset.tab);
  let remembered = null;
  try { remembered = localStorage.getItem('plcdock-settings-tab'); } catch (e) { /* none */ }
  const wanted = (location.hash.replace('#', '') || remembered) === 'developer' ? 'capture' : (location.hash.replace('#', '') || remembered);
  if (tabs.includes(wanted)) showTab(wanted);
})();

// ── Developer mode (capture endpoint) ───────────────────────────────────────
let devEntries = [];   // the rows of the table as edited
let devState = null;
let hostControl = null;     // the combo box of the server address
let hostAddresses = [];
let devDirty = false;  // edited and not saved yet: a refresh does not replace the rows
// Save is only active while there is something to save
function setDevDirty(value) {
  devDirty = value;
  $('d-save').disabled = !value;
}

function showDeveloper(s) {
  devState = s;
  if (!devDirty) {
    $('d-enabled').checked = !!s.enabled;
    $('d-network').checked = !!s.network;
    $('d-parallel').checked = !!s.parallel;
    $('d-allowed').value = (s.allowedIps || []).join('\n');
    devEntries = (s.entries || []).map(e => ({ name: e.name, enabled: e.enabled, port: e.port, mode: e.mode, device: e.device, virtual: e.virtual }));
    renderEntries();
  }
  refreshStatus(s);
  const dll = s.dll || {};
  $('d-dll').textContent = dll.present ? t('DLL present') + ' (' + dll.size + ' bytes): ' + dll.path : t('DLL missing: fetch it or upload it') + ' (' + dll.path + ')';
  $('d-dll-fetch').disabled = !dll.canFetch;
  $('d-dll-fetch').title = dll.canFetch ? '' : 'plcdock.probe-dll-url is not set';
  $('d-zip').disabled = !dll.present;
  // The address of this server: a drop-down of the addresses of this machine that also takes a typed address
  const addresses = (s.addresses || []).map(a => ({ value: a, label: a }));
  if (!hostControl) {
    hostControl = searchableField({ value: '', other: true }, $('d-host').parentElement, $('d-host'), []);
    hostControl.onChange(refreshDiagram);
  }
  if (JSON.stringify(addresses) !== JSON.stringify(hostAddresses)) {
    const typed = $('d-host').value.trim();
    hostAddresses = addresses;
    hostControl.setOptions(addresses);
    $('d-host').value = typed || (addresses[0] ? addresses[0].label : '');
  }
  refreshDiagram(); // the preselected address shows up in the diagram at once
  const ul = $('d-logs');
  ul.textContent = '';
  const logs = (s.logs || []).slice().sort().reverse();
  if (!logs.length) {
    const li = document.createElement('li');
    li.className = 'empty';
    li.textContent = t('No recordings yet');
    ul.appendChild(li);
  }
  logs.forEach(name => {
    const li = document.createElement('li');
    const a = document.createElement('a');
    a.href = '/internal/developer/logs/' + encodeURIComponent(name);
    a.textContent = name;
    li.appendChild(a);
    ul.appendChild(li);
  });
}

function entryStatus(name) {
  const row = (devState?.entries || []).find(e => e.name === name);
  if (!devState?.enabled || !row) return { text: devState?.enabled ? '—' : t('Off'), kind: '' };
  if (!row.enabled) return { text: t('Off'), kind: '' };
  if (row.error) return { text: row.error, kind: 'err' };
  if (row.clientConnected) return { text: t('Listening on port') + ' ' + row.port + ' – ' + t('client connected'), kind: 'ok' };
  if (row.listening) return { text: t('Listening on port') + ' ' + row.port, kind: '' };
  return { text: t('Not listening'), kind: '' };
}

// A status LED with its label; the title says what the colour means
function led(kind, label, title) {
  const wrap = document.createElement('span');
  wrap.className = 'led';
  wrap.title = title;
  const dot = document.createElement('span');
  dot.className = 'dot ' + kind;
  wrap.append(dot, label);
  return wrap;
}

// The status cells and the line below the table follow the state of the server without touching the rows
function refreshStatus(s) {
  devState = s;
  document.querySelectorAll('#d-entries .d-status').forEach(cell => {
    const status = entryStatus(cell.dataset.name);
    const row = (s.entries || []).find(e => e.name === cell.dataset.name);
    cell.textContent = '';
    cell.className = 'd-status ' + status.kind;
    if (!s.enabled || !row || !row.enabled) { cell.textContent = status.text; return; }
    // First LED: the PLC behind the entry (its adapter connection) or the simulated controller
    if (row.mode === 'mock') cell.append(led('ok', t('Mock'), t('A simulated controller answers')));
    else {
      const plc = (s.plcs || []).find(p => p.name === row.name);
      cell.append(led(plc && plc.connected ? 'ok' : '', 'PLC', plc && plc.connected ? t('connected') : t('disconnected')));
    }
    // Second LED: the client at the capture port
    cell.append(led(row.error ? 'err' : row.clientConnected ? 'ok' : '', t('Client'), status.text));
    if (row.error) cell.append(Object.assign(document.createElement('span'), { className: 'd-error', textContent: row.error }));
  });
  const listening = (s.entries || []).filter(e => e.listening).length;
  $('d-status').textContent = (!s.enabled ? t('Off') : listening + ' / ' + (s.entries || []).filter(e => e.enabled).length + ' ' + t('listening')) + '  |  ' + s.directory;
}

// Readable names for the simulated device types (MockPlc.Device); the models are examples, not a promise
const MOCK_DEVICES = {
  CLASSIC_16: 'EASY 8xx, 16 marker bytes (e.g. 819)',
  CLASSIC_12: 'EASY 8xx, 12 marker bytes',
  OLD_NODE: 'Old easyNet station (no identification)',
  FAMILY_3000: 'EASY 500/700 (NET-ID 0 only)',
};

// The device behind a PLC: the model from the imported project of that PLC, if there is one
const plcModels = new Map();
async function plcModel(plc) {
  if (!plcModels.has(plc.name)) {
    plcModels.set(plc.name, (async () => {
      try {
        const folder = plc.folder || (plc.name === 'default' ? '' : plc.name);
        const r = await request('GET', '/internal/markers/names?folder=' + encodeURIComponent(folder));
        const device = (r.devices || []).find(d => d.model) || null;
        return device ? device.model : '';
      } catch (e) { return ''; }
    })());
  }
  return plcModels.get(plc.name);
}

function makeSelect(options, value, onchange) {
  const select = document.createElement('select');
  options.forEach(o => select.add(new Option(o.label, o.value)));
  select.value = value;
  select.addEventListener('change', () => onchange(select.value));
  return select;
}

// A select in a table cell: the searchable field replaces it once it is in the page
function putSelect(cell, select) {
  cell.append(select);
  enhanceSelect(select);
}

function renderEntries() {
  const body = $('d-entries');
  body.textContent = '';
  const devices = (devState?.devices || []).map(d => ({ value: d.name, label: MOCK_DEVICES[d.name] ? t(MOCK_DEVICES[d.name]) : d.label }));
  const screens = (devState?.screens || []).map(d => ({ value: d.name, label: t(d.label) }));
  devEntries.forEach((entry, i) => {
    const row = body.insertRow();
    const edited = () => { setDevDirty(true); refreshPackageEntry(); };
    const on = document.createElement('input');
    on.type = 'checkbox';
    on.checked = entry.enabled;
    on.addEventListener('change', () => { entry.enabled = on.checked; edited(); });
    row.insertCell().append(on);
    const name = row.insertCell();
    if (entry.virtual) {
      const input = document.createElement('input');
      input.type = 'text';
      input.value = entry.name;
      input.autocomplete = 'off';
      input.spellcheck = false;
      input.addEventListener('input', () => { entry.name = input.value.trim(); edited(); });
      name.append(input);
    } else {
      const plc = (devState?.plcs || []).find(p => p.name === entry.name);
      name.textContent = entry.name + (plc && plc.com ? ' (COM' + plc.com + ')' : '');
    }
    const port = document.createElement('input');
    port.type = 'number';
    port.min = 1;
    port.max = 65535;
    port.value = entry.port;
    port.addEventListener('input', () => { entry.port = Number(port.value); edited(); });
    row.insertCell().append(port);
    const mode = row.insertCell();
    const device = row.insertCell();
    const showDevice = () => {
      device.textContent = '';
      if (entry.mode === 'mock') {
        // a device of the table "code" (official model name) with a screen "code:screen"; the older entries are types without a screen
        const parts = String(entry.device || '').split(':');
        let kind = parts[0];
        let screen = parts[1] || '';
        const isTable = /^\d+$/.test(kind);
        const change = () => { entry.device = kind + (screen && /^\d+$/.test(kind) ? ':' + screen : ''); edited(); saveDeveloper(); renderEntries(); };
        putSelect(device, makeSelect(devices, kind, v => { kind = v; change(); }));
        if (isTable) putSelect(device, makeSelect(screens, screen, v => { screen = v; change(); }));
      }
      else {
        device.textContent = '—';
        const plc = (devState?.plcs || []).find(p => p.name === entry.name);
        if (plc) plcModel(plc).then(model => { if (entry.mode !== 'mock') device.textContent = model || '—'; });
      }
    };
    if (entry.virtual) mode.textContent = t('Mock');
    else putSelect(mode, makeSelect([{ value: 'forward', label: t('Forward') }, { value: 'mock', label: t('Mock') }], entry.mode,
      v => { entry.mode = v; edited(); showDevice(); saveDeveloper(); }));
    showDevice();
    const status = row.insertCell();
    status.className = 'd-status';
    status.dataset.name = entry.name;
    const remove = row.insertCell();
    if (entry.virtual) {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = 'btn';
      button.textContent = t('Remove');
      button.addEventListener('click', () => { devEntries.splice(i, 1); setDevDirty(true); renderEntries(); });
      remove.append(button);
    }
  });
  refreshPackageEntry();
  if (devState) refreshStatus(devState);
}

// The test package and the live view each name one of the entries
function refreshPackageEntry() {
  const fill = (select, entries, withAll) => {
    const wanted = select.value;
    select.textContent = '';
    if (withAll) select.add(new Option(t('All PLCs'), ''));
    entries.forEach(e => select.add(new Option(e.name + ' · ' + e.port + (e.mode === 'mock' ? ' (' + t('Mock') + ')' : ''), e.name)));
    select.value = [...select.options].some(o => o.value === wanted) ? wanted : (select.options[0]?.value ?? '');
  };
  fill($('d-entry'), devEntries.filter(e => e.enabled), false);
  fill($('d-live-filter'), devEntries, true);
  // write commands may only be fired at the simulator
  const chosen = devEntries.find(e => e.name === $('d-entry').value);
  const mock = !!chosen && (chosen.virtual || chosen.mode === 'mock');
  $('d-writes').disabled = !mock;
  if (!mock) $('d-writes').checked = false;
  refreshDiagram();
}

// A click on a number in the diagram jumps to that step
document.querySelectorAll('.df-badge g').forEach(badge => badge.addEventListener('click', () => {
  const step = $('tp-step-' + badge.dataset.step);
  if (!step) return;
  step.scrollIntoView({ behavior: 'smooth', block: 'start' });
  step.classList.remove('flash');
  void step.offsetWidth;
  step.classList.add('flash');
}));

// The diagram of the test setup shows the chosen listener: its path (adapter or mock), address, port, COM number and
// the device behind it
function refreshDiagram() {
  const svg = $('tp-flow');
  if (!svg) return;
  fitDiagram();
  const entry = devEntries.find(e => e.name === $('d-entry').value);
  const mock = !!entry && (entry.virtual || entry.mode === 'mock');
  svg.classList.toggle('is-mock', mock);
  svg.classList.toggle('is-forward', !mock);
  const com = $('d-com').value.trim();
  $('tp-com').textContent = com ? 'COM' + com : 'COMn';
  const host = $('d-host').value.trim();
  $('tp-host').textContent = (host || '?') + (entry ? ':' + entry.port : '');
  const cut = text => text.length > 20 ? text.slice(0, 19) + '…' : text;
  // The adapter model cannot be read from the adapter; its address is known
  const plc = entry && !entry.virtual ? (devState?.plcs || []).find(p => p.name === entry.name) : null;
  $('tp-adapter').textContent = plc && plc.host ? plc.host + ':' + plc.port : '—';
  $('tp-plc').textContent = plc ? cut(plc.name === 'default' ? t('default') : plc.name) : '—';
  if (plc) plcModel(plc).then(model => { if (model && $('d-entry').value === entry.name) $('tp-plc').textContent = cut(model); });
  const device = entry ? (devState?.devices || []).find(d => d.name === entry.device) : null;
  $('tp-mock').textContent = entry && device ? (MOCK_DEVICES[device.name] ? t(MOCK_DEVICES[device.name]) : device.label) : t('simulated controller, no hardware needed');
}

function addBoard() {
  let n = 1;
  while (devEntries.some(e => e.name === 'board' + n)) n++;
  let port = 100;
  while (devEntries.some(e => e.port === port)) port++;
  devEntries.push({ name: 'board' + n, enabled: true, port, mode: 'mock', device: devState?.devices?.[0]?.name || 'CLASSIC_16', virtual: true });
  setDevDirty(true);
  renderEntries();
}

async function loadDeveloper() {
  try { showDeveloper(await request('GET', '/internal/developer')); } catch (e) { say('d-toast', e.message, 'err'); }
}

async function saveDeveloper() {
  try {
    const firstPlc = devEntries.find(e => !e.virtual);
    const saved = await request('PUT', '/internal/developer', {
      enabled: $('d-enabled').checked, network: $('d-network').checked, parallel: $('d-parallel').checked, allowedIps: $('d-allowed').value.split(/\r?\n/).map(l => l.trim()).filter(Boolean),
      port: devEntries[0]?.port || 0, plc: firstPlc?.name || 'default', mock: false, device: 'CLASSIC_16', entries: devEntries
    });
    setDevDirty(false);
    showDeveloper(saved);
    say('d-toast', t('Saved'), 'ok');
  } catch (e) {
    say('d-toast', e.message, 'err');
  }
}

loadDeveloper();
$('d-enabled').addEventListener('change', () => setDevDirty(true));
$('d-network').addEventListener('change', () => setDevDirty(true));
$('d-parallel').addEventListener('change', () => setDevDirty(true));
$('d-allowed').addEventListener('input', () => setDevDirty(true));
$('d-entry').addEventListener('change', refreshPackageEntry);
$('d-com').addEventListener('input', refreshDiagram);
$('d-host').addEventListener('input', refreshDiagram);
$('d-live-filter').addEventListener('change', () => {
  const name = $('d-live-filter').value;
  $('d-live').childNodes.forEach(span => { span.hidden = !!name && span.dataset.name !== name; });
});
// The COM number of the probe machine is remembered in this browser, so it survives a reload
try {
  const savedCom = localStorage.getItem('plcdock.probeCom');
  if (savedCom) $('d-com').value = savedCom;
  $('d-com').addEventListener('input', () => localStorage.setItem('plcdock.probeCom', $('d-com').value));
} catch (e) { /* storage may be unavailable */ }

// Live view of the capture traffic: polls while the Live tab is open.
let liveNext = 0;
let livePaused = false;
async function pollLive() {
  const tab = document.getElementById('tab-live');
  if (livePaused || !tab || tab.hidden) return;
  try {
    const r = await request('GET', '/internal/developer/live?since=' + liveNext);
    if (r.next < liveNext) $('d-live').textContent = '';
    liveNext = r.next;
    if (r.lines.length) {
      const box = $('d-live');
      const atEnd = box.scrollTop + box.clientHeight >= box.scrollHeight - 20;
      r.lines.forEach(entry => {
        // source|name|text
        const rest = entry.slice(2);
        const bar = rest.indexOf('|');
        const name = rest.slice(0, bar);
        const text = rest.slice(bar + 1);
        const span = document.createElement('span');
        span.className = text.trimStart().startsWith('=') ? 'live-d' : 'live-' + entry[0];
        span.dataset.name = name;
        span.hidden = !!$('d-live-filter').value && name !== $('d-live-filter').value;
        span.textContent = text + '\n';
        box.appendChild(span);
      });
      while (box.childElementCount > 3000) box.removeChild(box.firstElementChild);
      if (atEnd) box.scrollTop = box.scrollHeight;
    }
    loadDeveloperStatusOnly();
  } catch (e) { /* the next poll tries again */ }
}
let statusBusy = false;
async function loadDeveloperStatusOnly() {
  if (statusBusy) return;
  statusBusy = true;
  // the lean status replaces only the LED fields; the rest of the state (devices, screens, addresses) stays
  try { refreshStatus({ ...devState, ...await request('GET', '/internal/developer/status') }); } catch (e) { /* ignore */ }
  finally { statusBusy = false; }
}
// The LEDs of the capture tab follow the connections without a reload
setInterval(() => {
  const tab = document.getElementById('tab-capture');
  if (tab && !tab.hidden && !document.hidden) loadDeveloperStatusOnly();
}, 1000);
function toggleLive() {
  livePaused = !livePaused;
  $('d-pause').textContent = livePaused ? t('Resume') : t('Pause');
}
function clearLive() { $('d-live').textContent = ''; }
// Copies the lines that are shown (the filter hides the others). The Clipboard API only exists on https and
// localhost; PlcDock is often opened over plain http in the local network, so a hidden textarea is the fallback.
async function copyLive() {
  const text = [...$('d-live').children].filter(span => !span.hidden).map(span => span.textContent).join('');
  let ok = false;
  try { await navigator.clipboard.writeText(text); ok = true; } catch (e) { /* try the fallback */ }
  if (!ok) {
    const area = document.createElement('textarea');
    area.value = text;
    area.style.position = 'fixed';
    area.style.opacity = '0';
    document.body.appendChild(area);
    area.select();
    try { ok = document.execCommand('copy'); } catch (e) { /* ignore */ }
    area.remove();
  }
  const button = $('d-copy');
  setLiveIcon(button, ok ? 'check' : 'x', ok ? 'Copied' : 'Copy failed');
  setTimeout(() => setLiveIcon(button, 'copy', 'Copy'), 1500);
}
// Fullscreen for the whole Live card, so Pause, Clear and the filter stay usable
function toggleLiveFullscreen() {
  const card = $('d-live').closest('.card');
  if (document.fullscreenElement) document.exitFullscreen();
  else card.requestFullscreen?.().catch(() => {});
}
document.addEventListener('fullscreenchange', () => {
  setLiveIcon($('d-full'), document.fullscreenElement ? 'shrink' : 'expand', document.fullscreenElement ? 'Exit fullscreen' : 'Fullscreen');
  const box = $('d-live');
  box.scrollTop = box.scrollHeight;
});
// Small icon buttons in the corner of the log: icon by name, tooltip and label translated
const LIVE_ICONS = {
  copy: '<rect x="9" y="9" width="11" height="11" rx="2"/><path d="M5 15V6a2 2 0 0 1 2-2h9"/>',
  check: '<path d="M5 12.5l4.5 4.5L19 7.5"/>',
  x: '<path d="M6 6l12 12M18 6L6 18"/>',
  expand: '<path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"/>',
  shrink: '<path d="M9 4v5H4M15 4v5h5M9 20v-5H4M15 20v-5h5"/>',
};
function setLiveIcon(button, icon, label) {
  button.innerHTML = '<svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + LIVE_ICONS[icon] + '</svg>';
  button.title = t(label);
  button.setAttribute('aria-label', t(label));
}
setLiveIcon($('d-copy'), 'copy', 'Copy');
setLiveIcon($('d-full'), 'expand', 'Fullscreen');
setInterval(pollLive, 1000);

async function downloadProbe() {
  const host = $('d-host').value.trim();
  const url = '/internal/developer/probe.zip?host=' + encodeURIComponent(host) + '&writes=' + $('d-writes').checked + '&safeWrites=' + $('d-safe-writes').checked + '&com=' + encodeURIComponent($('d-com').value || 0) + '&entry=' + encodeURIComponent($('d-entry').value);
  try {
    const r = await apiFetch(url);
    if (!r.ok) throw new Error((await r.json()).error || ('HTTP ' + r.status));
    const link = document.createElement('a');
    link.href = URL.createObjectURL(await r.blob());
    link.download = 'plcdock-dll-probe.zip';
    link.click();
    URL.revokeObjectURL(link.href);
    say('d-probe-toast', '', '');
  } catch (e) {
    say('d-probe-toast', e.message, 'err');
  }
}

async function fetchDll() {
  // The download starts only after the user has seen whose software it is
  if (!(await confirmDialog(t('The DLL is Eaton\'s software, not part of PlcDock. It is fetched from Eaton\'s download server now, because you click here.\n\nEaton\'s terms of that download apply to you. PlcDock only keeps the file on this server for your own test package.\n\nDo not give the DLL or the ZIP to others.'), { title: t('Download the vendor DLL from Eaton'), ok: t('Download') }))) return;
  say('d-dll-toast', t('Downloading ...'));
  try {
    const r = await apiFetch('/internal/developer/probe-dll/fetch', { method: 'POST' });
    const body = await r.json();
    if (!r.ok) throw new Error(body.error || ('HTTP ' + r.status));
    showDeveloper(body);
    say('d-dll-toast', t('Saved'), 'ok');
  } catch (e) {
    say('d-dll-toast', e.message, 'err');
  }
}

async function uploadDll(file) {
  if (!file) return;
  try {
    const r = await apiFetch('/internal/developer/probe-dll', { method: 'PUT', headers: { 'Content-Type': 'application/octet-stream' }, body: await file.arrayBuffer() });
    const body = await r.json();
    if (!r.ok) throw new Error(body.error || ('HTTP ' + r.status));
    showDeveloper(body);
    say('d-dll-toast', t('Saved'), 'ok');
  } catch (e) {
    say('d-dll-toast', e.message, 'err');
  }
  $('d-dll-file').value = '';
}

// Tooltips with the full tab names: on narrow screens the tabs show only icons
window.addEventListener('DOMContentLoaded', () => {
  document.querySelectorAll('.tab').forEach(b => {
    const label = b.querySelector('.lbl-l') || b.querySelector('.lbl');
    if (label) b.title = label.textContent.trim();
  });
});

// The diagram needs about 600 px; on a narrower box it becomes one column
function fitDiagram() {
  const svg = $('tp-flow');
  if (!svg || !svg.parentElement) return;
  const width = svg.parentElement.clientWidth;
  if (!width) return; // hidden tab: decided when it shows
  const column = width < 600;
  svg.classList.toggle('is-column', column);
  svg.setAttribute('viewBox', column ? '-14 -2 350 582' : '-14 -2 784 236');
}
if (window.ResizeObserver && $('tp-flow')) new ResizeObserver(fitDiagram).observe($('tp-flow').parentElement);
