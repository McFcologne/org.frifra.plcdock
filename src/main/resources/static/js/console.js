let cfg = { url: '', folder: rememberedChoice('folder') || '' };
let adapters = [];

// The choices made on this page (PLC, view, explorer view) stay in this browser.
function rememberChoice(key, value) {
  try { localStorage.setItem('plcdock-' + key, String(value)); } catch (error) { /* a convenience only */ }
}
function rememberedChoice(key) {
  try { return localStorage.getItem('plcdock-' + key); } catch (error) { return null; }
}
let cmdHistory = [];
let historyPlcs = null;

let histIdx = -1;
let cmdCount = 0;
let logSeq = 0;
let logDenied = false;

const COMMANDS = [
  'open_comport','close_comport','getcurrent_baudrate',
  'run_macro','list_macros',
  'set_userwaitingtime','get_userwaitingtime',
  'open_ethernetport','close_ethernetport',
  'start_program','stop_program',
  'read_clock','write_clock',
  'read_operand','read_object_value','write_object_value',
  'read_channel_yeartimeswitch','write_channel_yeartimeswitch',
  'read_channel_7daytimeswitch','write_channel_7daytimeswitch',
  'unlock_device','lock_device',
  'mc_open_comport','mc_close_comport','mc_getcurrent_baudrate',
  'mc_set_userwaitingtime','mc_get_userwaitingtime',
  'mc_open_ethernetport','mc_close_ethernetport','mc_closeall',
  'mc_start_program','mc_stop_program',
  'mc_read_clock','mc_write_clock',
  'mc_read_object_value','mc_write_object_value',
  'mc_read_channel_yeartimeswitch','mc_write_channel_yeartimeswitch',
  'mc_read_channel_7daytimeswitch','mc_write_channel_7daytimeswitch',
  'mc_unlock_device','mc_lock_device',
  'getlastsystemerror',
  'show server','show connections','show configuration','show tasks',
  'set configuration','help',
];

// Marker names per PLC folder, used for hover texts of commands
const markerCaches = {};
let savedActions = {};
let projectMeta = null;

// plain words for commands without an address
const VERB_TEXTS = {
  'close_comport': { text: 'Close the COM port' },
  'open_comport': { text: 'Open the COM port' },
  'read_clock': { text: 'Read the clock', net: true },
  'show connections': { text: 'List the connections' },
  'show server': { text: 'Show the server settings' },
  'getlastsystemerror': { text: 'Read the last system error' },
  'help': { text: 'List the commands' },
  'mc_closeall': { text: 'Close all connections' },
};

// What a command does and where it goes, for the card that opens over a console line or a history entry.
function commandInfo(cmd, folder) {
  cmd = String(cmd || '').trim();
  const m = /^\s*(?:read_operand|(?:read|write)_object_value)\s+(\d+)\s+(\d+)\s+(\d+)(?:\s+\d+\s+(\S+))?/i.exec(cmd);
  // without an imported project there are no names; the card then still says what the command addresses
  const cache = markerCaches[folder || ''] || { names: {}, devices: [] };
  // a directly attached controller is NET-ID 0 in the project and is addressed as 1 or 0
  const direct = cache.devices.length === 1 && cache.devices[0].net === 0;
  const projectNet = net => direct && (net === '0' || net === '1') ? '0' : net;
  const deviceOf = net => {
    const key = projectNet(net);
    const name = (cache.devices.find(d => String(d.net) === key) || {}).name || cache.names['d.' + key];
    return name ? name + ' · NET-ID ' + net : 'NET-ID ' + net;
  };
  // device, COM port and PLC the command goes to
  const adapter = adapters.find(a => (a.folder || '') === (folder || ''));
  const rows = net => [
    net ? ['cpu', t('Device'), deviceOf(net)] : null,
    adapter && adapter.com > 0 ? ['plug', t('COM port'), 'COM' + adapter.com] : null,
    ['plc', t('PLC'), folderLabel({ folder })],
  ].filter(Boolean);
  if (!m) {
    // a macro is shown by its name, which the macro list of that PLC knows
    const run = /^\s*run_macro\s+(.+?)(\s+dry)?\s*$/i.exec(cmd);
    if (run) {
      const names = (window.macroNameCache || {})[folder || ''] || {};
      return { title: t('Macro') + ' ' + (names[run[1].toLowerCase()] || run[1]), action: run[2] ? t('Test run') : '', rows: rows('') };
    }
    const verb = /^\s*(\S+(?:\s+(?:connections|server))?)\s*(\d*)/i.exec(cmd);
    const known = verb && VERB_TEXTS[verb[1].toLowerCase()];
    return { title: known ? t(known.text) : cmd, action: '', rows: rows(known && known.net && verb[2] ? verb[2] : '') };
  }
  const [, net, obj, index, data] = m;
  const name = cache.names[projectNet(net) + '.' + obj + '.' + index];
  const title = (obj === '4' ? 'M' + index : obj + '.' + index) + (name ? ' ' + name : '');
  // WRITE_OBJECT_VALUE: 1 or 0, or first|second|ms for a pulse
  const pulse = /^(\d+)\|(\d+)\|(\d+)$/.exec(data || '');
  const action = pulse ? t('Pulse {0} ms', pulse[3]) : data === '1' ? t('On') : data === '0' ? t('Off') : '';
  return { title, action, rows: rows(net) };
}

// The elements with a command (console lines, history entries) open this card on hover. The card sits above the
// element, or below when there is no room, with an arrow to the pointer. It stays while the pointer is on it, so
// its button can be used.
const TIP_ICONS = {
  cpu: '<rect x="6" y="6" width="12" height="12" rx="2"/><path d="M9 2v4M15 2v4M9 18v4M15 18v4M2 9h4M2 15h4M18 9h4M18 15h4"/>',
  plug: '<path d="M9 2v6M15 2v6M7 8h10v4a5 5 0 0 1-10 0zM12 17v5"/>',
  plc: '<rect x="9" y="3" width="6" height="5" rx="1"/><rect x="2" y="16" width="6" height="5" rx="1"/><rect x="16" y="16" width="6" height="5" rx="1"/><path d="M12 8v4M5 16v-4h14v4"/>',
  clock: '<circle cx="12" cy="12" r="9"/><path d="M12 7v5l3 2"/>',
  user: '<circle cx="12" cy="8" r="4"/><path d="M4 21a8 8 0 0 1 16 0"/>',
};
const tipBox = document.createElement('div');
tipBox.id = 'tip';
tipBox.setAttribute('role', 'tooltip');
let tipTarget = null;
let tipTimer = 0;
let tipHide = 0;
let tipX = 0;

function tipInfo(el) {
  const info = commandInfo(el.dataset.cmd, el.dataset.folder);
  if (el.dataset.when) info.rows.push(['clock', t('Sent'), el.dataset.when]);
  if (el.dataset.sender) info.rows.push(['user', t('Sender'), el.dataset.sender]);
  info.note = el.dataset.note || '';
  return info;
}

function tipNode(tag, className, text) {
  const node = document.createElement(tag);
  node.className = className;
  if (text) node.textContent = text;
  return node;
}

function showTip(el) {
  const info = tipInfo(el);
  tipBox.replaceChildren();
  const head = tipNode('div', 'tip-head');
  head.append(tipNode('strong', 'tip-title', info.title));
  if (info.action) head.append(tipNode('span', 'tip-action', info.action));
  const grid = tipNode('div', 'tip-rows');
  info.rows.forEach(([icon, label, value]) => {
    const symbol = tipNode('span', 'tip-icon');
    symbol.innerHTML = '<svg viewBox="0 0 24 24" width="14" height="14" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + TIP_ICONS[icon] + '</svg>';
    grid.append(symbol, tipNode('span', 'tip-label', label), tipNode('span', 'tip-value', value));
  });
  tipBox.append(head, grid);
  const foot = tipNode('div', 'tip-foot');
  foot.append(tipNode('span', 'tip-note', info.note));
  const actions = tipNode('div', 'tip-actions');
  const entry = el._entry;
  if (entry) {
    const run = tipNode('button', 'tip-curl', '\u25b6 ' + t('Run'));
    run.type = 'button';
    const gone = entry.folder == null ? t('Original connection unknown')
      : entryGone(entry) ? t('Connection {0} is no longer set up', folderLabel(entry)) : '';
    run.disabled = !!gone;
    run.title = gone || t('Run on {0}', folderLabel(entry));
    run.addEventListener('click', () => { hideTip(); replayHistory(entry, run); });
    actions.append(run);
  }
  if (restCall(el.dataset.cmd)) {
    const curl = tipNode('button', 'tip-curl', 'curl');
    curl.type = 'button';
    curl.title = t('Show as curl command (REST API v1)');
    curl.addEventListener('click', () => { hideTip(); showCurl(el.dataset.cmd); });
    actions.append(curl);
  }
  if (actions.children.length) foot.append(actions);
  if (info.note || foot.querySelector('button')) tipBox.append(foot);
  // inside the fullscreen element, or it would be hidden behind it
  (document.fullscreenElement || document.body).appendChild(tipBox);
  tipBox.style.left = '0';
  tipBox.style.top = '0';
  tipBox.classList.remove('up', 'down');
  const rect = el.getBoundingClientRect();
  const box = tipBox.getBoundingClientRect();
  // the history is at the right edge: its card ends with the entry, the others follow the pointer
  const wanted = el.closest('#right-panel') ? rect.right - box.width : tipX - 40;
  const left = Math.max(8, Math.min(wanted, window.innerWidth - box.width - 8));
  const room = rect.top - 8 - box.height;
  const above = room >= 8 || rect.top >= window.innerHeight - rect.bottom;
  tipBox.classList.add(above ? 'up' : 'down');
  tipBox.style.left = left + 'px';
  tipBox.style.top = Math.max(8, above ? rect.top - 8 - box.height : rect.bottom + 8) + 'px';
  tipBox.style.setProperty('--ax', Math.max(14, Math.min(tipX - left - 6, box.width - 26)) + 'px');
  tipBox.classList.add('show');
  el.classList.add('tip-on');
  tipTarget = el;
}

function hideTip() {
  clearTimeout(tipTimer);
  clearTimeout(tipHide);
  if (tipTarget) tipTarget.classList.remove('tip-on');
  tipTarget = null;
  tipBox.classList.remove('show');
}

function hideTipSoon() {
  clearTimeout(tipTimer);
  clearTimeout(tipHide);
  tipHide = setTimeout(hideTip, 380);
}

document.addEventListener('mouseover', event => {
  tipX = event.clientX;
  if (!event.target.closest || event.target.closest('#tip')) return;
  const el = event.target.closest('[data-cmd]');
  if (el && el === tipTarget) { clearTimeout(tipHide); return; }
  hideTip();
  if (el) tipTimer = setTimeout(() => showTip(el), 250);
});
document.addEventListener('mouseout', event => {
  const to = event.relatedTarget;
  const inside = to && to.closest && (to.closest('#tip') || (tipTarget && to.closest('[data-cmd]') === tipTarget));
  if (!inside && event.target.closest && (event.target.closest('#tip') || event.target.closest('[data-cmd]'))) hideTipSoon();
});
tipBox.addEventListener('mouseenter', () => clearTimeout(tipHide));
['scroll', 'keydown', 'fullscreenchange'].forEach(name => document.addEventListener(name, hideTip, true));
document.addEventListener('mousedown', event => { if (!event.target.closest || !event.target.closest('#tip')) hideTip(); }, true);

async function refreshMarkerCache(folder) {
  folder = folder || '';
  if (typeof macroCacheRefresh === 'function') macroCacheRefresh(folder);
  try {
    const r = await apiFetch(cfg.url + '/internal/markers/names?folder=' + encodeURIComponent(folder),
      { signal: AbortSignal.timeout(6000) });
    const j = await r.json();
    if (r.ok && j.ok) {
      markerCaches[folder] = { names: j.names || {}, devices: j.devices || [], actions: j.actions || {}, project: j.project || null };
    }
  } catch (e) { /* hover texts are a convenience */ }
}

function appendLine(type, text) {
  const out = document.getElementById('output');
  if (!out) return;
  const span = document.createElement('span');
  span.className = 'line line-' + type;
  span.textContent = text;
  if (type === 'cmd') {
    span.dataset.cmd = text.slice(2);
    span.dataset.folder = cfg.folder || '';
  }
  out.appendChild(span);
  out.scrollTop = out.scrollHeight;
}

function clearOutput() {
  document.getElementById('output').innerHTML = '';
  appendLine('sys', t('Console cleared'));
}

function setDot(state, label) {
  document.getElementById('status-dot').className = 'dot ' + state;
  document.getElementById('dot-label').textContent = label;
}

// Every adapter lives below its own virtual folder, e.g. http://host:8083/name/easy.cmd.
// The default adapter answers on the root (and optionally below its own folder).
function base(folder = cfg.folder) {
  return cfg.url + (folder ? '/' + folder : '');
}

function showTarget() {
  document.getElementById('sb-url').textContent = base() + '/easy.cmd';
  applyPlcType();
}

// Command groups and views are tied to PLC types by data-plc-types; without the attribute they apply to all types.
function currentPlcType() {
  const adapter = adapters.find(a => a.folder === cfg.folder);
  return (adapter && adapter.type) || 'easy-serial';
}

function applyPlcType() {
  const type = currentPlcType();
  document.querySelectorAll('[data-plc-types]').forEach(el => {
    el.hidden = !el.dataset.plcTypes.split(/[\s,]+/).includes(type);
  });
  if ((document.getElementById('mode-explorer').hidden && !document.getElementById('explorer-panel').hidden)
      || (document.getElementById('mode-editor').hidden && !document.getElementById('editor-panel').hidden)) setMode('console');
}

function folderLabel(a) {
  return a.folder || t('Default');
}

// true when the PLC an entry was sent to is no longer set up (unknown while the list is not loaded)
function entryGone(entry) {
  return entry.folder != null && adapters.length > 0
    && !adapters.some(a => (a.folder || '') === (entry.folder || ''));
}

function selectFolder(folder, showServer = true) {
  cfg.folder = folder;
  rememberChoice('folder', folder);
  showTarget();
  appendLine('sys', t('Target') + ': ' + base());
  macrosPlcChanged();
  if (!document.getElementById('explorer-panel').hidden) {
    document.getElementById('plan-rungs').replaceChildren();
    loadMarkerNames();
  } else {
    refreshMarkerCache(folder);
  }
  // the display view shows the PLC of the folder: read it again, with the NET-ID and layout of the new PLC
  const displayView = document.getElementById('display-view');
  if (displayView && !displayView.hidden && !document.getElementById('explorer-panel').hidden) startDisplayPage();
  if (showServer) runCmd('show server', false);
}

function renderAdapters() {
  const select = document.getElementById('instance-select');
  select.replaceChildren();
  adapters.forEach(a => {
    const opt = document.createElement('option');
    opt.value = a.folder;
    opt.textContent = folderLabel(a) + (a.com > 0 ? '  COM' + a.com : '') + (a.mock ? '  (' + t('Mock') + ')' : a.host ? '' : '  (' + t('not set up') + ')');
    opt.selected = a.folder === cfg.folder;
    select.appendChild(opt);
  });
}

async function loadAdapters() {
  try {
    const r = await apiFetch(cfg.url + '/api/v1/instances', { signal: AbortSignal.timeout(4000) });
    const data = await r.json();
    adapters = data.instances || [];
  } catch (e) {
    appendLine('err', 'ERROR ' + e.message);
    return;
  }
  historyPlcs = adapters.map(x => x.folder || '').join('|');
  renderHistory();
  if (!adapters.some(a => a.folder === cfg.folder)) cfg.folder = (adapters.find(a => a.host) || adapters[0] || { folder: '' }).folder;
  renderAdapters();
  showTarget();
  refreshMarkerCache(cfg.folder);
  // An explorer restored at page load asked for names before the PLC was known; ask again for the right one
  if (!document.getElementById('explorer-panel').hidden) loadMarkerNames();
}

// The PLC Explorer takes the place of the console output; the input line stays and the output is hidden.
function setMode(mode) {
  const explorer = mode === 'explorer';
  const editor = mode === 'editor';
  const macros = mode === 'macros';
  document.getElementById('explorer-panel').hidden = !explorer;
  document.getElementById('editor-panel').hidden = !editor;
  document.getElementById('macro-panel').hidden = !macros;
  document.getElementById('console-panel').classList.toggle('explorer', explorer);
  document.getElementById('console-panel').classList.toggle('editor', editor || macros);
  document.getElementById('workspace').classList.toggle('editor', editor || macros);
  document.getElementById('mode-console').classList.toggle('active', mode === 'console');
  document.getElementById('mode-explorer').classList.toggle('active', explorer);
  document.getElementById('mode-editor').classList.toggle('active', editor);
  document.getElementById('mode-macros').classList.toggle('active', macros);
  document.getElementById('mode-console').setAttribute('aria-pressed', String(mode === 'console'));
  document.getElementById('mode-explorer').setAttribute('aria-pressed', String(explorer));
  document.getElementById('mode-editor').setAttribute('aria-pressed', String(editor));
  document.getElementById('mode-macros').setAttribute('aria-pressed', String(macros));
  // Following the log only makes sense in the console; the editors already fill the workspace, so no fullscreen there
  const bar = document.getElementById('target-bar');
  bar.classList.toggle('no-follow', mode !== 'console');
  bar.classList.toggle('no-full', macros || editor);
  if ((macros || editor) && document.fullscreenElement) document.exitFullscreen().catch(() => {});
  rememberChoice('mode', mode);
  applySides();
  if (explorer) { loadMarkerNames(); resumeLive(); if (!document.getElementById('display-view').hidden) startDisplayPage(); }
  else stopDisplay();
  if (editor) editorRender();
  if (macros) macrosRender();
  const output = document.getElementById('output');
  output.scrollTop = output.scrollHeight;
}

window.addEventListener('DOMContentLoaded', () => {
  const mode = rememberedChoice('mode');
  if (mode === 'explorer' || mode === 'editor' || mode === 'macros') setMode(mode);
  const view = rememberedChoice('explorer-view');
  if (view === 'plan') setExplorerView('plan');
  // the display view reads the PLC, so it is only reopened where the explorer itself is open
  if (view === 'display' && mode === 'explorer') {
    const page = rememberedChoice('display-page');
    if (page && document.querySelector('#dsp-nav button[data-page="' + page + '"]')) displayPage = page;
    setExplorerView('display');
  }
});

// ── Console stream ──────────────────────────────────────────────────────────
// The server log is the only source of commands and answers: what this console sends comes back through it, like
// the commands of other callers (Homey, scripts). Its own lines are marked with a bar; the server tags them with
// this id (header X-Console-Client).
const LOG_LIMIT = 2000;

function addLogRow(entry) {
  const out = document.getElementById('output');
  const row = document.createElement('span');
  const mine = entry.client === CONSOLE_ID;
  row.className = 'log-row ' + entry.kind + (mine ? ' mine' : '');
  const time = document.createElement('span');
  time.className = 't';
  time.textContent = entry.time;
  row.append(time);
  if (entry.folder) {
    const folder = document.createElement('span');
    folder.className = 'f';
    folder.textContent = entry.folder.replace(/^\/|\/$/g, '') || t('Default');
    row.append(folder);
  }
  if (entry.source && !mine) {
    const source = document.createElement('span');
    source.className = 's';
    source.textContent = entry.source;
    row.append(source);
  }
  if (entry.kind === 'cmd') {
    row.dataset.cmd = entry.text;
    row.dataset.folder = entry.folder ? entry.folder.replace(/^\/|\/$/g, '') : '';
    row.dataset.when = entry.time;
    if (mine) row.dataset.note = t('Sent from this console');
    else if (entry.source) row.dataset.sender = entry.source;
    row.append(document.createTextNode('> ' + entry.text));
  } else {
    // the server joins the lines of an answer with " | "
    row.append(document.createTextNode(entry.text.split(' | ').join('\n')));
  }
  out.appendChild(row);
  while (out.children.length > LOG_LIMIT) out.removeChild(out.firstChild);
  if (document.getElementById('log-follow').checked) out.scrollTop = out.scrollHeight;
}

let pollBusy = false;
let pollAgain = false;
async function pollLog() {
  // one request at a time, or the same entries would be shown twice; a call during a request runs again right after it
  if (pollBusy) { pollAgain = true; return; }
  pollBusy = true;
  try {
    do {
      pollAgain = false;
      await pollLogOnce();
    } while (pollAgain);
  } finally {
    pollBusy = false;
  }
}

async function pollLogOnce() {
  try {
    const r = await apiFetch(cfg.url + '/internal/log?since=' + logSeq, { signal: AbortSignal.timeout(3000) });
    if (!r.ok) {
      if (!logDenied) {
        logDenied = true;
        appendLine('err', r.status === 401 ? t('Live log: sign-in required') : t('Live log not available (HTTP {0})', r.status));
      }
      return;
    }
    logDenied = false;
    const data = await r.json();
    (data.entries || []).forEach(entry => { logSeq = Math.max(logSeq, entry.seq); addLogRow(entry); });
    // commands of other clients (REST, easy.cmd, other consoles) are in the history as well
    if ((data.entries || []).some(entry => entry.kind === 'cmd' && entry.client !== CONSOLE_ID)) loadHistoryLater();
  } catch (e) {
    // server unreachable; the health poll shows it
  }
}

// The console fills the screen, like the live log of the setup page
const CONSOLE_ICONS = {
  expand: '<path d="M4 9V4h5M20 9V4h-5M4 15v5h5M20 15v5h-5"/>',
  shrink: '<path d="M9 4v5H4M15 4v5h5M9 20v-5H4M15 20v-5h5"/>',
};
function setConsoleIcon(icon, label) {
  const button = document.getElementById('console-full');
  button.innerHTML = '<svg viewBox="0 0 24 24" width="16" height="16" fill="none" stroke="currentColor" stroke-width="2" stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + CONSOLE_ICONS[icon] + '</svg>';
  button.title = t(label);
  button.setAttribute('aria-label', t(label));
}
function toggleConsoleFullscreen() {
  if (document.fullscreenElement) document.exitFullscreen();
  else document.getElementById('console-panel').requestFullscreen?.().catch(() => {});
}
document.addEventListener('fullscreenchange', () => {
  const full = document.fullscreenElement === document.getElementById('console-panel');
  setConsoleIcon(full ? 'shrink' : 'expand', full ? 'Exit fullscreen' : 'Fullscreen');
  const out = document.getElementById('output');
  out.scrollTop = out.scrollHeight;
});
setConsoleIcon('expand', 'Fullscreen');

// Default values of a dialog, taken from the selected PLC profile (COM number and baud rate)
function commandDefaults(base) {
  const profile = adapters.find(a => a.folder === cfg.folder) || adapters[0];
  if (base === 'open_comport' && profile) return [String(profile.com), String(profile.baudRate)];
  if (base === 'write_clock') return ['', ...currentClock()];
  return [];
}

// Year, month, day, hour and minute of this computer's clock, as the fields of WRITE_CLOCK
function currentClock() {
  const now = new Date();
  return [now.getFullYear(), now.getMonth() + 1, now.getDate(), now.getHours(), now.getMinutes()].map(String);
}

function promptAndRun(base, fields) {
  const dialog = document.getElementById('cmd-dialog');
  const box = document.getElementById('cmd-dialog-fields');
  const defaults = commandDefaults(base);
  document.getElementById('cmd-dialog-title').textContent = base.toUpperCase();
  box.replaceChildren();
  const objPos = fields.indexOf('OBJ');
  const netPos = fields.indexOf('NET_ID');
  const indexPos = objPos >= 0 ? fields.indexOf('INDEX') : -1;
  const lengthPos = objPos >= 0 ? fields.indexOf('LENGTH') : -1;
  const dataPos = objPos >= 0 && fields.includes('LENGTH') ? fields.findIndex(f => f === 'DATA' || f.startsWith('D1')) : -1;
  const pulse = dataPos >= 0 && fields[dataPos] !== 'DATA';
  const controls = fields.map((f, i) => {
    // NET_ID is chosen from the list of stations (all valid NET-IDs), OBJ from the object types of the explorer
    const stations = f === 'NET_ID' ? stationChoices() : null;
    if (f === 'OBJ') {
      const objects = Array.from(document.getElementById('mk-obj').options, option => ({ value: option.value, label: option.textContent }));
      return dialogField({ label: t(f), value: rememberedDialogObject(objects), options: objects, other: false });
    }
    if (i === indexPos || i === lengthPos || i === dataPos) return dialogField({ label: t(f) });
    // Time switches: the index runs from 1 to 255 and the channel from 0 to 3 (EasyProtocol.requireSwitch)
    if (f === 'INDEX') return dialogField({ label: t(f), options: numberChoices(1, 255), other: false });
    if (f === 'CHANNEL') return dialogField({ label: t(f), options: numberChoices(0, 3), other: false });
    return dialogField({ label: t(f), value: defaults[i] || (stations ? String(preferredStation()) : ''), options: stations, other: false });
  });
  // INDEX, LENGTH and DATA depend on the station and object type: the elements with their names, the lengths and
  // the value range that the object accepts
  const replaceControl = (pos, spec) => {
    const fresh = dialogField(spec);
    controls[pos].label.replaceWith(fresh.label);
    controls[pos] = fresh;
  };
  const rebuildDependent = () => {
    if (objPos < 0) return;
    const obj = Number(controls[objPos].read());
    if (indexPos >= 0) {
      replaceControl(indexPos, { label: t('INDEX'), value: controls[indexPos].read(), options: indexChoices(Number(controls[netPos]?.read()), obj, lengthPos >= 0) });
    }
    if (lengthPos >= 0) {
      const max = objectValueSpec(obj).maxLength;
      replaceControl(lengthPos, max > 1
        ? { label: t('LENGTH') + ' (1–' + max + ')', type: 'number', min: 1, max, required: true, value: controls[lengthPos].read() || '1' }
        : { label: t('LENGTH'), value: '1', options: [{ value: 1, label: '1' }], other: false });
    }
    if (dataPos >= 0 && !pulse) {
      const spec = objectValueSpec(obj);
      replaceControl(dataPos, spec.bit
        ? { label: t('DATA') + ' (0–1)', value: controls[dataPos].read(), options: [{ value: 0, label: '0 · ' + t('Off') }, { value: 1, label: '1 · ' + t('On') }], other: false }
        : { label: t('DATA') + ' (0–255)', type: 'number', min: 0, max: 255, required: true, value: controls[dataPos].read() });
    }
  };
  controls.forEach(control => box.appendChild(control.label));
  if (objPos >= 0) {
    rebuildDependent();
    for (const pos of [netPos, objPos]) controls[pos]?.onChange(rebuildDependent);
  }
  document.getElementById('cmd-dialog-form').onsubmit = () => {
    if (objPos >= 0) rememberExplorer('dialog-obj', controls[objPos].read());
    runCmd(base + ' ' + controls.map(control => control.read()).join(' '), true, true);
  };
  if (base === 'write_clock') followClock(dialog, controls);
  dialog.showModal();
  controls[0]?.focus();
}

// Keeps the time fields of WRITE_CLOCK on the current time until the user types into one of them
function followClock(dialog, controls) {
  const inputs = controls.slice(1).map(control => control.label.querySelector('input'));
  let manual = false;
  inputs.forEach(input => input.addEventListener('input', () => { manual = true; }));
  const timer = setInterval(() => {
    if (manual) return;
    currentClock().forEach((value, i) => { inputs[i].value = value; });
  }, 1000);
  dialog.addEventListener('close', () => clearInterval(timer), { once: true });
}

function numberChoices(from, to) {
  return Array.from({ length: to - from + 1 }, (_, i) => ({ value: from + i, label: String(from + i) }));
}

// What WRITE_OBJECT_VALUE accepts per object type (EasyProtocol.writeObjectValue): the highest index, the longest
// data and whether the value is a single bit. Read-only types have no entry here.
const WRITABLE_OBJECTS = { 4: { max: 128, maxLength: 1, bit: true }, 10: { max: 128, maxLength: 80 },
  16: { max: 16, maxLength: 1, bit: true }, 17: { max: 512, maxLength: 80 } };
// Highest index per object type when it is fixed by the protocol (EasyProtocol.readObjectBytes)
const READABLE_MAX_INDEX = { 4: 128, 6: 8, 7: 8, 9: 8, 10: 128, 11: 8, 12: 8, 16: 16, 17: 512 };

function objectValueSpec(obj) {
  return WRITABLE_OBJECTS[obj] || { max: READABLE_MAX_INDEX[obj] || 0, maxLength: 1, bit: false };
}

// The object type chosen last in a dialog; markers (4) until then
function rememberedDialogObject(objects) {
  const last = rememberedExplorer('dialog-obj');
  return objects.some(object => object.value === last) ? last : '4';
}

// The elements for a station and object type with their names: every index of the type's range, the saved names of
// the project and the indices of a scan
function indexChoices(net, obj, writing = false) {
  // Without an opened explorer the names come from the cache of this PLC
  const saved = Object.keys(savedOperandNames).length ? savedOperandNames : (markerCaches[cfg.folder || '']?.names || {});
  const names = labelsByStation(obj, saved).get(net) || new Map();
  const scanned = new Map((readOperands.get(net) || []).map(value => [value.index, value.name]));
  const max = writing ? (WRITABLE_OBJECTS[obj]?.max || 0) : (READABLE_MAX_INDEX[obj] || 0);
  const indices = new Set([...names.keys(), ...scanned.keys(), ...Array.from({ length: max }, (_, i) => i + 1)]);
  return [...indices].sort((a, b) => a - b).map(index => {
    const name = names.get(index) || scanned.get(index) || '';
    return { value: index, label: String(index) + (name ? ' · ' + name : '') };
  });
}

// The stations a NET_ID can be chosen from: every valid NET-ID (0 is the directly attached controller, 1 to 8 the
// easyNet stations). Known stations (imported project, scan) show their name and model; unknown ones are listed
// by their number, because a station can answer that is not in the project.
function stationChoices() {
  // The names come from the saved project of this PLC, also when the explorer was never opened
  const known = configuredDevices.length ? configuredDevices : (markerCaches[cfg.folder || '']?.devices || []);
  const devices = new Map(known.map(device => [device.net, device]));
  return Array.from({ length: 9 }, (_, net) => {
    const device = devices.get(net);
    const name = device?.name || (net === 0 ? t('Direct connection') : '');
    return { value: net, label: String(net) + (name ? ' · ' + name : '') + (device?.model ? ' (' + device.model + ')' : '') };
  });
}

// The preselected station: the one chosen in the explorer, else the first known one
function preferredStation() {
  return selectedProjectDevice?.net ?? knownStationIds()[0] ?? 0;
}

async function sendCmd() {
  const input = document.getElementById('cmd-input');
  const cmd = input.value.trim();
  if (!cmd) return;
  input.value = '';
  histIdx = -1;
  // "keller show server" sends the command to that PLC without switching the console to it
  const [first, ...rest] = cmd.split(/\s+/);
  const target = rest.length && !COMMANDS.includes(first.toLowerCase())
    ? adapters.find(a => a.folder && a.folder.toLowerCase() === first.toLowerCase()) : null;
  if (target) runCmd(rest.join(' '), true, false, target.folder);
  else runCmd(cmd);
}

// Puts a command at the top of the history at once. The server enters every command that reaches it on its own (also
// those of other clients), so nothing is sent from here; the next reload of the history replaces this entry.
function addToHistory(cmd, folder = cfg.folder) {
  cmdHistory = cmdHistory.filter(entry => entry.command !== cmd || entry.folder !== folder || entry.client !== CONSOLE_ID);
  cmdHistory.unshift({ command: cmd, folder, timestamp: new Date().toISOString(), client: CONSOLE_ID });
  if (cmdHistory.length > 200) cmdHistory.pop();
  renderHistory();
}

async function runCmd(cmd, recordHistory = true, fromSidebar = false, folder = cfg.folder) {
  if (!cmd) return;
  if (recordHistory) addToHistory(cmd, folder);
  cmdCount++;
  document.getElementById('sb-count').textContent = cmdCount;

  setDot('busy', t('sending ...'));
  // In the explorer the console output is hidden: the result of a clicked sidebar command appears in a popup.
  // Everything else (typed input, history, board switch) only goes to the console.
  const popup = fromSidebar && !document.getElementById('explorer-panel').hidden;
  const shown = [];
  // the console shows command and answer from the server log; only what never reaches the server is written here
  const emit = (type, line, local) => { if (local) appendLine(type, line); shown.push([type, line]); };

  try {
    const res = await apiFetch(base(folder) + '/easy.cmd?' + encodeURIComponent(cmd), {
      credentials: 'include',
      headers: recordHistory ? { 'X-Console-Client': CONSOLE_ID } : { 'X-Console-Client': CONSOLE_ID, 'X-Console-Silent': '1' },
      signal: AbortSignal.timeout(8000)
    });

    if (res.status === 401) {
      setDot('err', '401');
      emit('err', 'ERROR 401 - ' + t('sign-in required, reload the page'), true);
      return;
    }

    const text = (await res.text()).trim();
    text.split(/\r?\n/).forEach(l => { if (l) emit(classifyLine(l), l); });
    pollLog();
    updateLink(true);
    document.getElementById('status-msg').textContent =
      new Date().toLocaleTimeString('en') + ' - ' + cmd.split(' ')[0].toUpperCase();

  } catch (e) {
    setDot('err', 'error');
    emit('err', 'ERROR ' + e.message, true);
  } finally {
    if (popup) showResult(cmd, shown);
  }
}

// Turns the answer of a read command into labelled rows; null leaves the plain text (unknown or failed commands)
function resultRows(cmd, lines) {
  const [verb, ...a] = cmd.trim().split(/\s+/);
  const v = (verb || '').toLowerCase();
  const first = lines[0]?.[1] || '';
  // the answer is "OK" and the values on the following line(s)
  const body = lines.map(([, line]) => line).join(' ');
  if (v === 'show' && a[0] === 'connections' && !lines.some(([type]) => type === 'err')) return lines.map(([, line]) => connectionRow(line));
  if (lines.some(([type]) => type === 'err') || (!first.startsWith('OK') && v !== 'show')) return null;
  const numbers = body.replace(/^OK\s*/, '').split(/\s+/).filter(x => /^-?\d+$/.test(x)).map(Number);
  const pad = n => String(n).padStart(2, '0');
  const time = (h, m) => pad(h) + ':' + pad(m);
  if (v === 'read_clock' && numbers.length >= 5) {
    const [shortYear, mo, d, h, mi] = numbers;
    const y = shortYear < 100 ? 2000 + shortYear : shortYear; // the PLC reports the year with two digits
    return [[t('NET-ID'), a[0]], [t('Time'), time(h, mi)], [t('Date'), new Date(y, mo - 1, d).toLocaleDateString(uiLang() === 'de' ? 'de-DE' : 'en-GB', { weekday: 'long', year: 'numeric', month: '2-digit', day: '2-digit' })]];
  }
  if ((v === 'read_object_value' || v === 'read_operand') && numbers.length === 1) {
    const value = numbers[0];
    const rows = v === 'read_object_value' ? [[t('NET-ID'), a[0]], [t('Object'), a[1]], [t('Index'), a[2]]] : [];
    const bits = (value >>> 0).toString(2);
    return [...rows, [t('Value'), String(value)], ['Hex', '0x' + (value >>> 0).toString(16).toUpperCase()], [t('Binary'), bits.padStart(Math.ceil(bits.length / 4) * 4, '0').replace(/(.{4})(?=.)/g, '$1 ')]];
  }
  if (v === 'getcurrent_baudrate' && numbers.length === 1) return [[t('Baud rate'), String(numbers[0])]];
  if (v === 'read_channel_7daytimeswitch' && numbers.length >= 6) {
    const days = [t('Mon'), t('Tue'), t('Wed'), t('Thu'), t('Fri'), t('Sat'), t('Sun')];
    const [d1, d2, onH, onM, offH, offM] = numbers;
    return [[t('Days'), days[d1] + (d2 !== d1 ? ' – ' + days[d2] : '')], [t('On'), time(onH, onM)], [t('Off'), time(offH, offM)]];
  }
  if (v === 'read_channel_yeartimeswitch' && numbers.length >= 6) {
    const date = (y, m, d) => pad(d) + '.' + pad(m) + '.' + String(y).padStart(2, '0');
    return [[t('On'), date(numbers[0], numbers[1], numbers[2])], [t('Off'), date(numbers[3], numbers[4], numbers[5])]];
  }
  if (v === 'show' && a[0] === 'server') return lines.slice(0, 2).map(([, line], i) => [i ? t('Status') : t('Server'), line.replace(/^OK\s*/, '')]);
  const setting = lines.map(([, line]) => line.match(/^(?:OK\s+)?(\w+)=(.*)$/)).filter(Boolean);
  if (setting.length && setting.length === lines.length) return setting.map(m => [m[1], m[2]]);
  return null;
}

// The connections of the REST API as labelled rows, one block per PLC
function connectionRows(connections) {
  const rows = [];
  connections.forEach(connection => {
    const parameters = connection.connection || {};
    const state = connection.state || {};
    const folder = folderLabel(connection);
    rows.push([folder, connection.name + (connection.mock ? ' (' + t('Mock') + ')' : ''), 'head']);
    if (connection.type) rows.push([t('Type'), connection.type]);
    rows.push([t('Mode'), parameters.mode || '']);
    if (parameters.host) rows.push([t('Adapter'), parameters.host + (parameters.port ? ':' + parameters.port : '')]);
    if (parameters.com) rows.push([t('COM port'), 'COM' + parameters.com]);
    rows.push([t('Baud rate'), String(parameters.baudRate)]);
    rows.push([t('Idle timeout'), parameters.idleTimeoutSeconds + ' s']);
    rows.push([t('Status'), state.status || '']);
    rows.push([t('Shared with'), (state.sharedWith || []).filter(Boolean).join(', ') || '–']);
    if (state.lastError) rows.push([t('Last error'), state.lastError]);
  });
  return rows;
}

// A line of "show connections": "/folder/ COM3 status"
function connectionRow(line) {
  const m = line.match(/^(\S+)\s+(COM\d+\s+)?(.*)$/);
  return m ? [m[1] + (m[2] ? ' ' + m[2].trim() : ''), m[3]] : ['', line];
}

// Small result popup for commands clicked in the sidebar while the explorer is shown
async function showResult(cmd, lines) {
  document.getElementById('result-title').textContent = cmd;
  const pre = document.getElementById('result-text');
  pre.replaceChildren();
  let rows = resultRows(cmd, lines);
  if (/^show\s+connections$/i.test(cmd.trim())) {
    // the details (type, adapter, baud rate, clients sharing it) come from the REST resource
    try {
      const response = await apiFetch(cfg.url + '/api/v1/system/connections', { signal: AbortSignal.timeout(5000) });
      rows = connectionRows((await response.json()).result.connections);
    } catch (e) { /* the text lines stay */ }
  }
  pre.classList.toggle('rows', !!rows);
  if (rows) {
    rows.forEach(([label, value, kind]) => {
      const key = document.createElement('span');
      key.className = kind === 'head' ? 'rk rh' : 'rk';
      key.textContent = label;
      const val = document.createElement('span');
      val.className = kind === 'head' ? 'rv rh' : 'rv';
      val.textContent = value;
      pre.append(key, val);
    });
  } else {
    lines.forEach(([type, line]) => {
      const span = document.createElement('span');
      if (type === 'err') span.className = 'err';
      span.textContent = line + '\n';
      pre.append(span);
    });
  }
  const dialog = document.getElementById('result-dialog');
  if (!dialog.open) dialog.showModal();
}

// Maps a console command to the equivalent REST call below /api/v1; null if there is no REST resource for it
function restCall(cmd) {
  const [verb, ...a] = cmd.trim().split(/\s+/);
  const v = (verb || '').toLowerCase();
  const num = x => /^\d+$/.test(x);
  const dev = (n, rest) => '/api/v1/device/' + n + rest;
  if (v === 'show' && a[0] === 'server') return ['GET', '/api/v1/system'];
  if (v === 'show' && a[0] === 'connections') return ['GET', '/api/v1/system/connections'];
  if (v === 'getlastsystemerror') return ['GET', '/api/v1/system/error'];
  if (v === 'getcurrent_baudrate') return ['GET', '/api/v1/connection/baudrate'];
  if (v === 'list_macros') return ['GET', '/api/v1/macros'];
  if (v === 'run_macro' && a.length) {
    const dry = a.length > 1 && a[a.length - 1].toLowerCase() === 'dry';
    const name = (dry ? a.slice(0, -1) : a).join(' ');
    return ['POST', '/api/v1/macros/' + encodeURIComponent(name) + '/run' + (dry ? '?dry=true' : '')];
  }
  if (v === 'get_userwaitingtime') return ['GET', '/api/v1/connection/waitingtime'];
  if (v === 'set_userwaitingtime' && num(a[0])) return ['PUT', '/api/v1/connection/waitingtime', { ms: +a[0] }];
  if (v === 'open_comport' && a.length >= 2 && a.slice(0, 2).every(num)) {
    return ['POST', '/api/v1/connection/com', { port: +a[0], baud: +a[1] }];
  }
  if (v === 'close_comport') return ['DELETE', '/api/v1/connection/com'];
  if (v === 'open_ethernetport' && a.length >= 3 && a.slice(1, 3).every(num)) {
    return ['POST', '/api/v1/connection/ethernet', { ip: a[0], port: +a[1], baud: +a[2], noBaudScan: a[3] === '1' }];
  }
  if (v === 'close_ethernetport') return ['DELETE', '/api/v1/connection/ethernet'];
  if (v === 'test_tcp') return ['GET', '/api/v1/connection/tcp'];
  if (v === 'identify') return ['GET', '/api/v1/connection/identify'];
  if (v === 'read_clock' && num(a[0])) return ['GET', dev(a[0], '/clock')];
  if ((v === 'start_program' || v === 'stop_program') && num(a[0])) return ['POST', dev(a[0], '/' + v.split('_')[0])];
  if (v === 'lock_device' && num(a[0])) return ['POST', dev(a[0], '/lock')];
  if (v === 'unlock_device' && num(a[0]) && a[1]) return ['POST', dev(a[0], '/unlock'), { password: 'PASSWORD' }];
  if (v === 'read_operand' && a.length === 3 && a.every(num)) {
    return ['GET', dev(a[0], '/objects/' + a[1] + '/' + a[2] + '/value')];
  }
  if (v === 'read_object_value' && a.length >= 3 && a.slice(0, 3).every(num)) {
    return ['GET', dev(a[0], '/objects/' + a[1] + '/' + a[2])];
  }
  if (v === 'write_object_value' && a.length >= 5 && a.slice(0, 4).every(num)) {
    const p = a[4].split('|');
    const body = p.length === 3 && p.every(num)
      ? { length: +a[3], pulse: { on: +p[0], off: +p[1], ms: +p[2] } }
      : num(a[4]) ? { length: +a[3], value: +a[4] } : null;
    if (body) return ['PUT', dev(a[0], '/objects/' + a[1] + '/' + a[2]), body];
  }
  return null;
}

async function showCurl(command) {
  const cmd = (command || '').trim();
  const text = document.getElementById('curl-text');
  const note = document.getElementById('curl-note');
  const call = cmd && restCall(cmd);
  if (!cmd) {
    text.textContent = '';
    note.textContent = t('Enter a command first.');
  } else if (!call) {
    text.textContent = '';
    note.textContent = t('No REST resource for this command. It is available via easy.cmd only.');
  } else {
    const [method, path, body] = call;
    let apiAuth = false;
    try {
      apiAuth = !!(await (await apiFetch(cfg.url + '/internal/session', { signal: AbortSignal.timeout(4000) })).json()).apiAuth;
    } catch (e) { /* assume no authentication */ }
    const lines = ['curl' + (apiAuth ? ' -u USER:PASSWORD' : '') + (method === 'GET' ? '' : ' -X ' + method) + " '" + base() + path + "'"];
    if (body) lines.push("  -H 'Content-Type: application/json'", "  -d '" + JSON.stringify(body) + "'");
    text.textContent = lines.join(' \\\n');
    note.textContent = apiAuth ? t('Replace USER:PASSWORD with the API credentials from the setup page.') : '';
  }
  document.getElementById('curl-dialog').showModal();
}

function copyCurl() {
  const text = document.getElementById('curl-text').textContent;
  if (text) navigator.clipboard?.writeText(text).catch(() => {});
}

async function updateLink(force) {
  if (!force && document.getElementById('status-dot').classList.contains('busy')) return;
  try {
    const r = await apiFetch(cfg.url + '/api/v1/instances', { signal: AbortSignal.timeout(4000) });
    if (!r.ok) { setDot('err', t('offline')); return; }
    adapters = (await r.json()).instances || adapters;
    const known = adapters.map(x => x.folder || '').join('|');
    if (known !== historyPlcs) { historyPlcs = known; renderHistory(); }
    const a = adapters.find(x => x.folder === cfg.folder) || adapters[0];
    if (!a || !a.host) { setDot('', t('not set up')); return; }
    const com = a.com > 0 ? 'COM' + a.com : t('PLC');
    if (a.lastError && a.lastError !== '0') setDot('err', com + ': ' + t('error') + ' - ' + a.lastError.slice(0, 60));
    else if (a.connected) setDot('ok', com + ' ' + t('connected'));
    else setDot('', com + ' ' + t('idle (connects on demand)'));
  } catch { setDot('err', t('offline')); }
}

function classifyLine(l) {
  if (l.startsWith('OK'))    return 'ok';
  if (l.startsWith('ERROR')) return 'err';
  if (l.match(/^\d/))        return 'info';
  return 'info';
}

async function loadHistory() {
  try {
    const r = await apiFetch(cfg.url + '/internal/history');
    if (r.ok) {
      const history = await r.json();
      const loaded = history.entries || (history.commands || []).map(command => ({ command }));
      if (JSON.stringify(loaded) === JSON.stringify(cmdHistory)) return;
      // the hover card of an entry stays: draw the new list a moment later
      if (tipTarget) { loadHistoryLater(); return; }
      cmdHistory = loaded;
      renderHistory();
      [...new Set(cmdHistory.map(entry => entry.folder || ''))].forEach(refreshMarkerCache);
    }
  } catch (e) { /* not signed in or offline: the history stays empty */ }
}
document.addEventListener('DOMContentLoaded', loadHistory);

let historyReloadTimer = null;
function loadHistoryLater() {
  if (historyReloadTimer) return;
  historyReloadTimer = setTimeout(() => { historyReloadTimer = null; loadHistory(); }, 1500);
}

// Entries of this console, and old ones from before the server recorded the caller
function visibleHistory() {
  return historyLocalOnly ? cmdHistory.filter(historyIsLocal) : cmdHistory;
}
let historyLocalOnly = false;
try { historyLocalOnly = localStorage.getItem('plcdock-history-local') === '1'; } catch (e) { /* storage unavailable */ }
function historyIsLocal(entry) {
  return entry.client === CONSOLE_ID || (!entry.client && !entry.source);
}
function toggleHistoryLocal() {
  historyLocalOnly = !historyLocalOnly;
  try { localStorage.setItem('plcdock-history-local', historyLocalOnly ? '1' : '0'); } catch (e) { /* storage unavailable */ }
  renderHistory(false);
}

async function replayHistory(entry, button) {
  if (entry.folder == null) return;
  button.disabled = true;
  try {
    const response = await apiFetch(cfg.url + '/api/v1/instances', { signal: AbortSignal.timeout(4000) });
    if (!response.ok) throw new Error(response.status);
    const { instances } = await response.json();
    if (!instances.some(adapter => (adapter.folder || '') === (entry.folder || ''))) {
      appendLine('err', t('Original connection {0} is no longer available', folderLabel(entry)));
      return;
    }
    adapters = instances;
    if (cfg.folder !== entry.folder) selectFolder(entry.folder, false);
    renderAdapters();
    await runCmd(entry.command, false);
  } catch (error) {
    appendLine('err', t('Could not check the original connection') + ': ' + error.message);
  } finally {
    button.disabled = false;
  }
}

async function clearHistory() {
  if (!cmdHistory.length || !(await confirmDialog(t('Clear the command history?'), { ok: t('Clear'), danger: true }))) return;
  try {
    const r = await apiFetch(cfg.url + '/internal/history', { method: 'DELETE' });
    if (!r.ok) throw new Error(r.status);
    cmdHistory = [];
    histIdx = -1;
    renderHistory();
  } catch (e) {
    appendLine('err', t('Could not clear the history') + ': ' + e.message);
  }
}

const namesRequested = new Set();
function historyDay(timestamp, now) {
  const day = new Date(timestamp).setHours(0, 0, 0, 0);
  const today = new Date(now).setHours(0, 0, 0, 0);
  if (day === today) return t('Today');
  if (day === today - 86400000) return t('Yesterday');
  return new Intl.DateTimeFormat(undefined, { dateStyle: 'medium' }).format(timestamp);
}

function renderHistory(keepPosition = true) {
  const ul = document.getElementById('history-list');
  // Entries are added at the top. Whoever has scrolled down keeps the rows in view, at the top the new entry shows.
  const scrolled = keepPosition ? ul.scrollTop : 0;
  const height = ul.scrollHeight;
  ul.replaceChildren();
  const fullFormat = new Intl.DateTimeFormat(undefined, { dateStyle: 'short', timeStyle: 'medium' });
  const clockFormat = new Intl.DateTimeFormat(undefined, { timeStyle: 'short' });
  const now = Date.now();
  // the hover text needs the names of the PLC an entry was sent to, which is not always the one shown
  new Set(cmdHistory.map(entry => entry.folder || '')).forEach(folder => {
    if (!markerCaches[folder] && !namesRequested.has(folder)) { namesRequested.add(folder); refreshMarkerCache(folder); }
  });
  const button = document.getElementById('hist-local');
  button.classList.toggle('active', historyLocalOnly);
  button.setAttribute('aria-pressed', String(historyLocalOnly));
  let lastDay = null;
  cmdHistory.filter(entry => !historyLocalOnly || historyIsLocal(entry)).forEach(entry => {
    const timestamp = Date.parse(entry.timestamp);
    const valid = Number.isFinite(timestamp);
    const day = valid ? historyDay(timestamp, now) : '';
    if (day !== lastDay) {
      lastDay = day;
      if (day) ul.appendChild(Object.assign(document.createElement('li'), { className: 'hist-day', textContent: day }));
    }
    const li = document.createElement('li');
    const input = document.getElementById('cmd-input');
    const command = document.createElement('span');
    command.className = 'hist-command';
    command.textContent = entry.command;
    li.append(command);
    const gone = entryGone(entry);
    if (entry.folder != null) {
      li.append(Object.assign(document.createElement('span'), { className: 'hist-tag', textContent: folderLabel(entry) }));
    }
    li.classList.toggle('gone', gone);
    const time = document.createElement('time');
    time.className = 'hist-time';
    if (valid) {
      time.dateTime = entry.timestamp;
      time.textContent = clockFormat.format(timestamp);
    }
    li.append(time);
    li._entry = entry;
    li.dataset.cmd = entry.command;
    li.dataset.folder = entry.folder || '';
    li.dataset.note = gone ? t('Connection {0} is no longer set up', folderLabel(entry))
      : (entry.source && !historyIsLocal(entry) ? t('From {0}', entry.source) + ' · ' : '') + t('Click to reuse the command');
    if (valid) li.dataset.when = fullFormat.format(timestamp);
    li.onclick = () => {
      input.value = entry.command;
      input.focus();
    };
    ul.appendChild(li);
  });
  if (scrolled > 0) ul.scrollTop = scrolled + ul.scrollHeight - height;
}
setInterval(() => { if (!tipTarget) renderHistory(); }, 60000);

document.getElementById('cmd-input').addEventListener('keydown', e => {
  if (e.key === 'Enter') { sendCmd(); return; }

  if (e.key === 'ArrowUp') {
    e.preventDefault();
    const list = visibleHistory();
    if (histIdx < list.length - 1) histIdx++;
    document.getElementById('cmd-input').value = list[histIdx]?.command || '';
    return;
  }
  if (e.key === 'ArrowDown') {
    e.preventDefault();
    if (histIdx > 0) histIdx--;
    else { histIdx = -1; document.getElementById('cmd-input').value = ''; return; }
    document.getElementById('cmd-input').value = visibleHistory()[histIdx]?.command || '';
    return;
  }

  if (e.key === 'Tab') {
    e.preventDefault();
    const val = document.getElementById('cmd-input').value.toLowerCase();
    if (!val) return;
    const matches = COMMANDS.filter(c => c.startsWith(val));
    if (matches.length === 1) {
      document.getElementById('cmd-input').value = matches[0] + ' ';
    } else if (matches.length > 1) {
      appendLine('sys', matches.join('  '));
    }
  }
});

(function init() {
  cfg.url = location.protocol + '//' + location.host;
  showTarget();
  document.getElementById('instance-select').addEventListener('change', e => selectFolder(e.target.value));

  appendLine('sys', 'PlcDock ' + t('Console') + ' - ' + cfg.url);
  loadSession();
  loadAdapters().then(() => runCmd('show server', false));
  document.getElementById('cmd-input').focus();

  pollLog();
  setInterval(pollLog, 1500);

  // The dot shows the state of the PLC link (not of PlcDock): connected / idle / error, polled from the
  // instance list (no traffic to the PLC, nothing in the live log)
  setInterval(updateLink, 5000);
  updateLink();
})();


// ── Marker inventory ────────────────────────────────────────────────────────
let markerReadRevision = 0;
function mkNum(id) { return parseInt(document.getElementById(id).value, 10) || 0; }

const operandSymbols = ['I', 'Q', 'R', 'S', 'M', 'P', '', '', 'IA', 'QA', 'MD', 'RN', 'SN', 'ID', 'ID', 'LE', 'N', 'MB', 'I', 'Q'];
function mkLabel(obj, index) {
  if (obj === 11 || obj === 12) {
    return (Math.floor((index - 1) / 32) + 1) + operandSymbols[obj] + ((index - 1) % 32 + 1);
  }
  if (obj === 14) return 'ID' + (index + 16);
  return operandSymbols[obj] ? operandSymbols[obj] + index : 'NET-ID ' + index;
}

function clearObjectScan() {
  rememberExplorer('obj', document.getElementById('mk-obj').value);
  markerReadRevision++;
  readOperands.clear();
  renderProjectDevices();
}

function knownStationIds(folder = cfg.folder) {
  const discovered = discoveredStationsByFolder.get(folder);
  const stations = new Set(discovered?.size ? discovered : configuredDevices.map(device => device.net));
  if ([...stations].filter(net => net > 0).length >= 2) stations.delete(0);
  return [...stations].sort((a, b) => a - b);
}

async function fetchObjectValues(target, net, obj, nameNet) {
  const response = await apiFetch(target + '/api/v1/device/' + net + '/objects/' + obj + '/scan' + (nameNet ? '?nameNet=' + nameNet : ''),
    { signal: AbortSignal.timeout(60000) });
  const result = await response.json();
  if (!response.ok || !result.ok) throw new Error(result.error || response.status);
  return result.markers;
}

let stationScanBusy = false;
let loadingStationInventory = 0;

function updateStationScanButtons() {
  const busy = stationScanBusy || !!loadingStationInventory;
  document.getElementById('mk-scan').disabled = busy;
  document.getElementById('mk-discover').disabled = busy;
}

async function scanMarkers(rediscover = false) {
  if (stationScanBusy || loadingStationInventory) return;
  const obj = mkNum('mk-obj');
  const folder = cfg.folder;
  const target = base();
  const revision = ++markerReadRevision;
  const hint = document.getElementById('mk-hint');
  const isCurrent = () => revision === markerReadRevision && folder === cfg.folder && obj === mkNum('mk-obj');
  const known = knownStationIds(folder);
  const searching = rediscover || !known.length;
  const stations = searching ? [1, 2, 3, 4, 5, 6, 7, 8, 0] : known;
  const discovered = new Set();
  readOperands.clear();
  renderSelectedOperands();
  stationScanBusy = true;
  updateStationScanButtons();
  let failure = '';
  let savedStations = '';
  try {
    for (const net of stations) {
      if (!isCurrent()) return;
      // Two network replies make the direct address redundant.
      if (net === 0 && searching && discovered.size >= 2) continue;
      hint.textContent = t('Reading NET-ID {0} …', net);
      try {
        // Bit markers provide a common discovery read even if the chosen type is unavailable.
        const initial = await fetchObjectValues(target, net, searching ? 4 : obj);
        if (!isCurrent()) return;
        discovered.add(net);
        const values = searching && obj !== 4 ? await fetchObjectValues(target, net, obj) : initial;
        if (!isCurrent()) return;
        if (values.length) readOperands.set(net, values);
      } catch (error) {
        failure ||= error.message;
      }
    }
    if (!isCurrent()) return;
    if (searching && discovered.size) {
      discoveredStationsByFolder.set(folder, discovered);
      stationsChanged();
      try {
        const response = await apiFetch(cfg.url + '/internal/markers?folder=' + encodeURIComponent(folder), {
          method: 'PUT', headers: { 'Content-Type': 'application/json' },
          body: JSON.stringify({ stations: [...discovered] }), signal: AbortSignal.timeout(6000),
        });
        const result = await response.json();
        if (!response.ok || !result.ok || !Array.isArray(result.stations)) {
          throw new Error(result.error || response.status);
        }
        discoveredStationsByFolder.set(folder, new Set(result.stations));
        stationsChanged();
        if (rediscover) savedStations = t('Saved NET-IDs {0}', result.stations.join(', '));
      } catch (error) {
        savedStations = t('Could not save stations') + ': ' + error.message;
      }
    }
    if (!isCurrent()) return;
    const prefer = readOperands.has(selectedProjectDevice?.net) ? selectedProjectDevice.net : readOperands.keys().next().value;
    renderProjectDevices(prefer);
    if (!readOperands.size) {
      const message = searching && !discovered.size ? 'No stations found' : 'No readable values';
      hint.textContent = t(message) + (failure ? ': ' + failure : '');
    }
    if (savedStations) hint.textContent = [savedStations, hint.textContent].filter(Boolean).join(' · ');
  } finally {
    stationScanBusy = false;
    updateStationScanButtons();
  }
}


function markerCommand(kind, net, obj, index, value, ms) {
  const base = 'write_object_value ' + net + ' ' + obj + ' ' + index + ' 1 ';
  if (kind === 'on') return base + '1';
  if (kind === 'off') return base + '0';
  if (kind === 'pulse') return base + '1|0|' + Math.max(10, ms || mkNum('mk-ms') || 10);
  return base + (value ? '0' : '1');
}

// The derived command goes into the input line; with "Send directly" it is sent after a confirmation
async function useMarkerCommand(cmd) {
  const input = document.getElementById('cmd-input');
  input.value = cmd;
  if (document.getElementById('mk-send').checked && await confirmDialog(t('Send to the PLC?'), { ok: t('Send'), code: cmd })) {
    sendCmd();
    const folder = cfg.folder;
    const device = selectedProjectDevice;
    const obj = mkNum('mk-obj');
    setTimeout(() => {
      if (cfg.folder !== folder || selectedProjectDevice !== device || mkNum('mk-obj') !== obj) return;
      if (device) readProjectMarkers(device);
      else scanMarkers();
    }, Math.max(1500, (cmd.includes('|') ? Number(cmd.split('|').at(-1)) : 0) + 200));
  } else {
    input.focus();
  }
}

let lastMarkerRender = null;

function toggleNamedOnly() {
  try { localStorage.setItem('plcdock-named-only', document.getElementById('mk-named').checked ? '1' : '0'); } catch (error) { /* a convenience only */ }
  if (lastMarkerRender) renderMarkers(lastMarkerRender.d, lastMarkerRender.net, lastMarkerRender.obj);
}

window.addEventListener('DOMContentLoaded', () => {
  try { if (localStorage.getItem('plcdock-named-only') === '0') document.getElementById('mk-named').checked = false; } catch (error) { /* default stays */ }
  const obj = document.getElementById('mk-obj');
  const remembered = rememberedExplorer('obj');
  if (remembered && [...obj.options].some(option => option.value === remembered)) obj.value = remembered;
});

function renderMarkers(d, net, obj) {
  lastMarkerRender = { d, net, obj };
  const list = document.getElementById('marker-list');
  const folder = cfg.folder;
  list.replaceChildren();
  const namedOnly = document.getElementById('mk-named').checked;
  const shown = namedOnly ? d.markers.filter(m => m.name) : d.markers;
  const hidden = d.markers.length - shown.length;
  const note = document.getElementById('mk-hidden');
  note.textContent = hidden ? t('{0} unnamed hidden', hidden) : '';
  shown.forEach(m => {
    const li = document.createElement('li');
    const id = document.createElement('span'); id.className = 'mk-id'; id.textContent = mkLabel(obj, m.index);
    const name = document.createElement('button');
    name.type = 'button';
    name.className = 'mk-name';
    const command = 'read_operand ' + net + ' ' + obj + ' ' + m.index;
    name.textContent = m.name || '…';
    name.title = t('Copy read command for {0}', id.textContent);
    name.setAttribute('aria-label', name.title);
    name.addEventListener('click', () => {
      if (cfg.folder !== folder) return;
      const input = document.getElementById('cmd-input');
      input.value = command;
      input.focus();
    });
    const val = document.createElement('span'); val.className = 'mk-val' + (m.value === 1 ? ' on' : '');
    val.textContent = m.value == null ? 'n/a' : m.value;
    li.append(id, name, val);

    const actions = document.createElement('span');
    actions.className = 'mk-actions';
    function addAction(label, title, action, className = '', always = false) {
      const button = document.createElement('button');
      button.type = 'button';
      button.className = ('mk-btn ' + className).trim();
      button.textContent = label;
      button.title = title.includes('{') ? title : t(title);
      button.setAttribute('aria-label', button.title);
      button.disabled = !always && m.value == null;
      button.addEventListener('click', event => {
        event.stopPropagation();
        if (cfg.folder === folder && (always || m.value != null)) action();
      });
      actions.appendChild(button);
    }
    if (obj === 4 || obj === 16) {
      const key = net + '.' + obj + '.' + m.index;
      const saved = savedActions[key];
      const pulseMs = saved?.mode === 'pulse' ? saved.ms : 0;
      const mark = kind => saved && ((saved.mode === 'pulse') === (kind === 'pulse'))
        && (kind === 'pulse' || kind === 'on' || kind === 'off') ? 'primary' + (saved.source === 'user' ? ' custom' : '') : '';
      for (const [kind, label, title] of [
        ['toggle', '\u21c4', 'Toggle (by current value)'], ['on', '1', 'On'], ['off', '0', 'Off'],
        ['pulse', '\u23f1', 'Button press (pulse)'],
      ]) {
        addAction(label, kind === 'pulse' && pulseMs ? t('Pulse {0} ms', pulseMs) : title,
          () => useMarkerCommand(markerCommand(kind, net, obj, m.index, m.value, kind === 'pulse' ? pulseMs : 0)),
          mark(kind));
      }
      addAction('\u2699', t('Default action for {0}', id.textContent), () => openActionDialog(net, obj, m.index, id.textContent),
        '', true);
    } else if (obj === 17) {
      addAction('✎', 'Write marker byte', async () => {
        const answer = await promptDialog(t('Write marker byte'), [{ label: t('Marker byte value (0–255)'), type: 'number', min: 0, max: 255, value: String(m.value ?? ''), required: true }], { ok: t('Write') });
        const v = answer?.[0];
        if (v === undefined || !/^\d{1,3}$/.test(v) || Number(v) > 255) return;
        useMarkerCommand('write_object_value ' + net + ' ' + obj + ' ' + m.index + ' 1 ' + Number(v));
      });
    }
    if (actions.children.length) li.append(actions);
    list.appendChild(li);
  });
}

// ── easySoft project (.e60): comments grouped by device ────────────────────
let deviceTable = null;
async function loadDeviceTable() {
  if (!deviceTable) {
    try { deviceTable = new Map((await (await fetch('e60/devices.json')).json()).devices.map(d => [d.code, d])); }
    catch (error) { deviceTable = new Map(); }
  }
  return deviceTable;
}

const OPERAND_PREFIX = {
  1: 'I', 2: 'R', 3: 'Q', 4: 'S', 5: 'P', 6: 'M', 7: 'C', 8: 'T', 9: 'H', 10: 'A', 144: 'D', 155: 'SN', 156: 'RN',
  288: 'C', 290: 'H', 294: 'T', 295: 'A'
};
const BLOCK_OPERAND_NAME = {
  12: ':xx', 21: 'ARxxCY', 22: 'ARxxZE', 31: 'BVxxZE', 36: 'CPxxLT', 37: 'CPxxEQ', 38: 'CPxxGT', 50: 'TxxQ1',
  86: 'TxxQ1', 105: 'CxxOF', 106: 'CxxFB', 107: 'CxxCY', 108: 'CxxZE', 114: 'CHxxOF', 115: 'CHxxFB',
  116: 'CHxxCY', 117: 'CHxxZE', 123: 'CFxxOF', 124: 'CFxxFB', 126: 'CFxxZE', 131: 'CIxxOF', 132: 'CIxxFB',
  133: 'CIxxCY', 134: 'CIxxZE', 140: 'HYxxQ1', 142: 'HWxxQ1', 145: 'DxxQ1', 148: 'MRxxQ1', 152: 'OTxxQ1',
  158: 'AxxQ1', 159: 'AxxCY', 166: 'DBxxQ1', 168: 'GTxxQ1', 171: 'PTxxQ1', 174: 'SCxxQ1', 203: 'PWxxE1',
  224: 'BCxxEQ', 225: 'BCxxE1', 226: 'BCxxE2', 227: 'BCxxE3', 233: 'BTxxE1', 234: 'BTxxE2', 235: 'BTxxE3',
  287: 'Nxx', 293: 'Oxx', 331: 'TBxxTE', 332: 'TBxxTF', 351: 'POxxAC', 352: 'POxxE1', 366: 'MXxxE1',
  379: 'SPxxAC', 380: 'SPxxE1'
};
const BLOCK_COIL_NAME = {
  12: { 1: ':xx' }, 47: { 9: 'TxxEN' }, 48: { 3: 'STxxRE', 9: 'TxxRE' }, 83: { 1: 'TxxEN' },
  84: { 1: 'TxxRE' }, 85: { 1: 'TxxST' }, 101: { 1: 'CxxRE', 9: 'CxxRE' }, 102: { 1: 'CxxC_', 9: 'CxxC_' },
  103: { 1: 'CxxD_' }, 104: { 1: 'CxxSE', 9: 'CxxSE' }, 110: { 1: 'CHxxRE' }, 111: { 1: 'CHxxD_' },
  112: { 1: 'CHxxSE' }, 113: { 1: 'CHxxEN' }, 122: { 1: 'CFxxEN' }, 128: { 1: 'CIxxRE' }, 129: { 1: 'CIxxSE' },
  130: { 1: 'CIxxEN' }, 144: { 1: 'DxxEN', 2: 'DxxEN', 3: 'SDxxEN', 4: 'RDxxEN' }, 147: { 1: 'MRxxT_' },
  150: { 1: 'OTxxEN' }, 151: { 1: 'OTxxRE' }, 165: { 1: 'DBxxT_' }, 170: { 1: 'PTxxT_' }, 173: { 1: 'SCxxT_' },
  179: { 1: 'FTxxEN' }, 185: { 1: 'VCxxEN' }, 191: { 1: 'LSxxEN' }, 199: { 1: 'PWxxEN' }, 205: { 1: 'STxxEN' },
  212: { 1: 'NCxxEN' }, 220: { 1: 'BCxxEN' }, 229: { 1: 'BTxxT_' }, 237: { 1: 'DCxxEN' }, 238: { 1: 'DCxxEP' },
  239: { 1: 'DCxxEI' }, 240: { 1: 'DCxxED' }, 287: { 1: 'Nxx' }, 289: { 1: 'Dxx', 4: 'RDxx' },
  292: { 1: 'Zxx' }, 293: { 1: 'Oxx' }, 300: { 1: 'SRxxEN' }, 301: { 1: 'SRxxFP' }, 302: { 1: 'SRxxBP' },
  303: { 1: 'SRxxRE' }, 325: { 1: 'TBxxEN' }, 326: { 1: 'TBxxWP' }, 327: { 1: 'TBxxRF' }, 328: { 1: 'TBxxRL' },
  329: { 1: 'TBxxRE' }, 336: { 1: 'JCxxEN' }, 340: { 1: 'POxxEN' }, 341: { 1: 'POxxS_' }, 342: { 1: 'POxxBR' },
  343: { 1: 'POxxTP' }, 356: { 1: 'MXxxEN' }, 377: { 1: 'SPxxEN' }, 378: { 1: 'SPxxT_' }
};
// Timing relay (easy800): each of the ten operating modes is a family of six type codes, starting at 40 with
// on-delayed and rising by 6 in the order of the mode list. Within a family: +1 EN, +2 RE, +3 ST, +4 Q1.
for (let base = 40; base <= 94; base += 6) {
  BLOCK_COIL_NAME[base + 1] = { 1: 'TxxEN', ...BLOCK_COIL_NAME[base + 1] };
  BLOCK_COIL_NAME[base + 2] = { 1: 'TxxRE', ...BLOCK_COIL_NAME[base + 2] };
  BLOCK_COIL_NAME[base + 3] = { 1: 'TxxST', ...BLOCK_COIL_NAME[base + 3] };
  BLOCK_OPERAND_NAME[base + 4] ??= 'TxxQ1';
}

function operandName(operand) {
  if (!operand) return '';
  const number = String(operand.number).padStart(2, '0');
  const blockName = BLOCK_OPERAND_NAME[operand.type] ?? BLOCK_COIL_NAME[operand.type]?.[operand.fn];
  if (blockName) return blockName.replace('xx', number);
  const prefix = OPERAND_PREFIX[operand.type] || '?' + operand.type + '.';
  return (operand.peer ? operand.peer : '') + prefix + number;
}

// `deviceDb` maps device code -> { grid: { rows, cols } }. Without it the grid size is guessed from the model name.
function parseProject(buf, deviceDb = null) {
  const bytes = new Uint8Array(buf), view = new DataView(buf);
  const decoder = new TextDecoder('utf-16le', { fatal: true, ignoreBOM: true });
  const archiveTag = [0xff, 0xff, 1, 0, 16, 0, ...new TextEncoder().encode('CEasysoftEASInfo')];
  const tablePrefix = [0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0, 0, 0, 0];
  const matchesAt = (p, sequence) => sequence.every((byte, i) => bytes[p + i] === byte);
  if (!matchesAt(0, archiveTag)) return null;

  function readString(p) {
    if (!matchesAt(p, [0xff, 0xfe, 0xff]) || p + 4 > bytes.length) return null;
    let length = bytes[p + 3];
    p += 4;
    if (length === 0xff) {
      if (p + 2 > bytes.length) return null;
      length = view.getUint16(p, true);
      p += 2;
      if (length === 0xffff) {
        if (p + 4 > bytes.length) return null;
        length = view.getUint32(p, true);
        p += 4;
      }
    }
    const end = p + length * 2;
    if (end > bytes.length) return null;
    return { text: decoder.decode(bytes.subarray(p, end)), end };
  }

  // Circuit grid: chains of cells (CString plus 11 words), ten cells per row. The operand of a contact is the
  // last cell of the previous row; its text and wire flags (word 2 up, word 3 down) are in the first cell of the row.
  function readCell(p, limit) {
    let text;
    try { text = readString(p); } catch (error) { if (error instanceof TypeError) return null; throw error; }
    if (!text || text.end + 44 > limit) return null;
    const w = Array.from({ length: 11 }, (_, i) => view.getUint32(text.end + 4 * i, true));
    return { text: text.text, w, end: text.end + 44 };
  }

  function readAnnotation(p, limit) {
    let label;
    try { label = readString(p); }
    catch (error) { if (error instanceof TypeError) return null; throw error; }
    if (!label || label.end + 32 > limit) return null;
    const q = label.end;
    const left = view.getInt32(q, true), top = view.getInt32(q + 4, true);
    const right = view.getInt32(q + 8, true), bottom = view.getInt32(q + 12, true);
    const centered = view.getUint32(q + 16, true), bold = view.getUint32(q + 20, true);
    const italic = view.getUint32(q + 24, true), row = view.getUint32(q + 28, true);
    if (left >= right || top >= bottom || centered > 1 || bold > 1 || italic > 1 || row > 256) return null;
    return {
      row, end: q + 32,
      annotation: { row, text: label.text, centered: centered === 1, bold: bold === 1, italic: italic === 1 }
    };
  }

  function readProgramSlots(limit) {
    const endTag = '$EASY_PROJEKTINFO_ENDE';
    const endMarker = [0xff, 0xfe, 0xff, endTag.length, ...Array.from(endTag, c => [c.charCodeAt(0), 0]).flat()];
    const cellPrefix = [0xff, 0xfe, 0xff];
    const cellsPerGrid = 2827;
    const gapSizes = [4, 12, 20, 24, 28];
    let firstGrid;
    for (let p = bytes.indexOf(0xff, archiveTag.length); p >= 0 && p < limit; p = bytes.indexOf(0xff, p + 1)) {
      if (!matchesAt(p, endMarker)) continue;
      const start = p + endMarker.length + 108;
      if (start >= limit || !matchesAt(start, cellPrefix)) continue;
      if (firstGrid !== undefined) return [];
      firstGrid = start;
    }
    if (firstGrid === undefined) return [];

    const slots = Array.from({ length: 8 }, (_, index) => ({
      slot: index + 1,
      code: view.getUint32(firstGrid - 76 + index * 4, true)
    })).filter(({ code }) => code !== 0);
    let offset = firstGrid;
    let gridEnd;
    for (const [stationIndex, station] of slots.entries()) {
      if (offset === undefined) return [];
      const cells = [];
      for (let i = 0; i < cellsPerGrid; i++) {
        const cell = readCell(offset, limit);
        if (!cell) return [];
        cells.push(cell);
        offset = cell.end;
      }
      if (matchesAt(offset, cellPrefix)) return [];
      station.cells = cells;
      gridEnd = offset;
      // Four bytes lie between occupied slots, and four more for every slot skipped in the table.
      const nextSlot = slots[stationIndex + 1]?.slot;
      const expectedGaps = nextSlot ? [4 + 4 * (nextSlot - station.slot - 1)] : gapSizes;
      offset = expectedGaps.map(gap => gridEnd + gap).find(start => start < limit && matchesAt(start, cellPrefix));
    }
    if (offset !== undefined) return [];

    // Annotation lists follow all grids: one list of 257 flag dwords for each of the 8 slots, occupied or not. A
    // flag of 1 is followed by the annotation. The first list starts 36 bytes before the nominal grid end plus
    // 4 bytes for every empty slot behind the last grid (checked on 151 files, all lists end at the first device record).
    let annotationOffset = gridEnd - 36 + 4 * (8 - slots[slots.length - 1].slot);
    const lists = [];
    for (let index = 0; index < 8 && annotationOffset !== undefined; index++) {
      const list = [];
      const usedRows = new Set();
      for (let i = 0; i < 257 && annotationOffset !== undefined; i++) {
        if (annotationOffset + 4 > limit) { annotationOffset = undefined; break; }
        const flag = view.getUint32(annotationOffset, true);
        if (flag === 0) { annotationOffset += 4; continue; }
        const note = flag === 1 ? readAnnotation(annotationOffset + 4, limit) : null;
        if (!note || usedRows.has(note.row)) { annotationOffset = undefined; break; }
        usedRows.add(note.row);
        // easySoft keeps emptied annotations; they show nothing
        if (note.annotation.text.trim()) list.push(note.annotation);
        annotationOffset = note.end;
      }
      lists.push(list);
    }
    if (annotationOffset !== undefined) for (const slot of slots) slot.annotations = lists[slot.slot - 1];
    return slots;
  }

  function readCircuit(cells, model, annotations, code) {
    const grid = deviceDb && deviceDb.get(code) && deviceDb.get(code).grid;
    const compact = /^EASY [567][0-9]{2}-/.test(model);
    const columnCount = grid ? grid.cols : compact ? 7 : 9;
    const rowCount = grid ? grid.rows : compact ? 128 : 256;
    const rows = [];
    const rungs = [];
    let rung = null;
    for (let row = 1; row <= rowCount; row++) {
      const columns = Array.from({ length: columnCount }, (_, col) => {
        const index = row * 10 - 1 + col;
        const { w } = cells[index];
        const type = w[7], number = w[8];
        const operand = type && number ? {
          type, number, peer: type === 155 || type === 156 ? w[6] : 0,
          negated: w[9] === 1, fn: w[10], text: cells[index + 1].text.trim()
        } : null;
        return { operand, up: w[2] === 1, down: w[3] === 1, left: w[4] === 1, right: w[5] === 1 };
      });
      if (columns.some(cell => cell.operand || cell.up || cell.down || cell.left || cell.right)) {
        rows.push({ row, columns });
      }

      // Keep the existing marker-action heuristic scoped to the leftmost contact and the known coils.
      const contact = columns[0].operand;
      const rightmost = compact ? null : columns[8].operand;
      const coil = rightmost && [3, 4, 144, 155].includes(rightmost.type) ? rightmost : null;
      if (!contact && !coil) { rung = null; continue; }
      if (!columns[1].up || !rung) { rung = { contacts: [], coils: [] }; rungs.push(rung); }
      if (contact) rung.contacts.push(contact);
      if (coil) rung.coils.push(coil);
    }
    return { rows, rungs, columnCount, annotations: annotations.filter(note => note.row <= rowCount) };
  }

  function readComments(p) {
    const count = view.getUint16(p, true);
    p += 2;
    if (count > Math.floor((bytes.length - p) / 8)) return null;
    const entries = [];
    for (let i = 0; i < count; i++) {
      if (p + 8 > bytes.length) return null;
      const station = view.getUint16(p, true);
      const code = view.getUint16(p + 2, true);
      const comment = readString(p + 4);
      if (!comment) return null;
      entries.push({ station, code, text: comment.text });
      p = comment.end;
    }
    // In the observed layout the table is immediately followed by a CString and six trailer bytes.
    const description = readString(p);
    return description && description.end + 6 === bytes.length ? entries : null;
  }

  let entries = null;
  let commentTable = bytes.length;
  for (let p = bytes.length - tablePrefix.length - 2; p >= archiveTag.length; p--) {
    // The dword behind the prefix is 1 or 2 (easySoft writes 1 until names are edited, 2 in older saves)
    if (!matchesAt(p, tablePrefix) || ![1, 2].includes(view.getUint32(p + tablePrefix.length, true))) continue;
    try {
      entries = readComments(p + tablePrefix.length + 4);
      if (entries) { commentTable = p; break; }
    } catch (error) {
      if (!(error instanceof TypeError)) throw error;
    }
  }
  const commentsReadable = entries !== null;
  const slots = readProgramSlots(commentTable);
  if (!commentsReadable && !slots.length) return null;
  const codesBySlot = new Map(slots.map(({ slot, code }) => [slot, code]));

  // Device records carry the model CString, a fixed-width device name and a NET-ID.
  const configuredDevices = new Map();
  const deviceCodes = new Map();
  const recordStarts = new Map();
  const modelPrefix = [0xff, 0xfe, 0xff];
  const modelStarts = ['EASY', 'MFD'].map(prefix => new TextEncoder().encode(prefix));
  for (let p = bytes.indexOf(0xff, archiveTag.length); p >= 0 && p < commentTable; p = bytes.indexOf(0xff, p + 1)) {
    if (!matchesAt(p, modelPrefix) || view.getUint32(p - 8, true) !== 1) continue;
    const isKnownFamily = modelStarts.some(start => start.every((c, i) => bytes[p + 4 + 2 * i] === c && bytes[p + 5 + 2 * i] === 0));
    if (!isKnownFamily) continue;
    try {
      const model = readString(p);
      if (!model || model.end + 138 > commentTable || !/^(EASY [0-9]+|MFD)-[A-Z0-9+-]+$/.test(model.text)) continue;
      if (!matchesAt(model.end + 56, modelPrefix)) continue;
      // The device text at +56 has a variable length; every field behind it moves with it.
      const shift = readString(model.end + 56).end - (model.end + 60);
      const mode = view.getUint32(model.end + 52, true);
      const linked = view.getUint32(model.end + 72 + shift, true);
      const net = view.getUint32(model.end + 134 + shift, true);
      const code = view.getUint32(p - 4, true);
      if (net > 8 || linked > 1) continue;
      // Some devices report other values at +52, or set +72 with NET-ID 0.
      const unusualFlags = mode > 1 || (linked === 1 && net === 0);
      if (unusualFlags && codesBySlot.get(net || 1) !== code) continue;
      // A zero at +72 also occurs in older networked saves. Such a node needs a grid in the slot table; the grid may
      // be empty, because easySoft stores new stations with an empty grid.
      if (linked === 0 && (net > 1 || configuredDevices.size)) {
        if (!slots.some(entry => entry.slot === net && entry.code === code)) continue;
      }
      const name = decoder.decode(bytes.subarray(model.end + 88 + shift, model.end + 120 + shift)).split('\0', 1)[0].trim();
      if (configuredDevices.has(net)) {
        deviceCodes.set(net, null);
      } else {
        configuredDevices.set(net, { net, name, model: model.text, code });
        recordStarts.set(net, p - 8);
        deviceCodes.set(net, code);
      }
    } catch (error) {
      if (!(error instanceof TypeError)) throw error;
    }
  }

  // The table uses slot 1 for a directly attached device. Keep its recorded NET-ID for viewer selection.
  const lone = [...configuredDevices.values()];
  const direct = lone.length === 1 && lone[0].net === 0;
  const consistent = (!configuredDevices.has(0) || direct)
    && [...deviceCodes].every(([net, code]) => codesBySlot.get(net || 1) === code);
  if (!commentsReadable && (!consistent || !lone.length)) return null;
  entries ??= [];

  const groups = new Map();
  for (const { station, code, text } of entries) {
    if (station > 7 || (code & 0x1ff) !== 6) continue;
    const number = code >>> 9;
    const label = text.replace(/\s*[\r\n]+\s*/g, ' ').trim();
    if (!number || !label) continue;
    const net = station + 1;
    if (!groups.has(net)) groups.set(net, new Map());
    const names = groups.get(net);
    // Ambiguous entries stay out of the preview instead of choosing a label by file order.
    names.set(number, names.has(number) && names.get(number) !== label ? null : label);
  }

  // The comments of a lone NET-ID 0 device are stored under station 0, which would read as NET-ID 1
  if (direct && groups.has(1)) {
    groups.set(0, groups.get(1));
    groups.delete(1);
  }

  const tableNames = new Map();
  for (const { station, code, text } of entries) {
    const name = text.replace(/\s*[\r\n]+\s*/g, ' ').trim();
    if (name) tableNames.set(station + ':' + code, name);
  }
  const circuits = consistent ? slots.flatMap(({ slot, cells, annotations = [] }, chain) => {
    const net = direct && slot === 1 ? 0 : slot;
    const device = configuredDevices.get(net);
    if (!device) return [];
    const circuit = readCircuit(cells, device.model, annotations, device.code);
    // The name table is authoritative; the text stored in the cell may come from another NET-ID.
    const station = net === 0 ? 0 : net - 1;
    for (const { columns } of circuit.rows) {
      for (const { operand } of columns) {
        const name = operand && [1, 3, 6].includes(operand.type) && tableNames.get(station + ':' + ((operand.number << 9) | operand.type));
        if (name) operand.text = name;
      }
    }
    return circuit.rows.length || circuit.annotations.length ? [{ chain, net, ...circuit }] : [];
  }) : [];

  // Word 10 identifies the coil function. Suggested marker actions can be overridden for the application.
  const derivedActions = {};
  const modes = new Map();
  for (const { net, rungs } of circuits) {
    for (const rung of rungs) {
      const fns = new Set(rung.coils.filter(coil => coil.type === 3 || coil.type === 4).map(coil => coil.fn));
      if (fns.size !== 1) continue;
      const mode = fns.has(2) ? 'pulse' : fns.has(1) ? 'hold' : null;
      if (!mode) continue;
      for (const contact of rung.contacts) {
        if (contact.type !== 6 || contact.peer) continue;
        const key = net + '.4.' + contact.number;
        modes.set(key, modes.has(key) && modes.get(key) !== mode ? null : mode);
      }
    }
  }
  for (const [key, mode] of modes) {
    if (mode) derivedActions[key] = mode === 'pulse' ? { mode, ms: 10 } : { mode };
  }

  const operandNames = {};
  for (const { station, code, text } of entries) {
    const type = code & 0x1ff;
    const object = ({ 1: 0, 3: 1, 155: 12, 156: 11 })[type];
    if (object === undefined) continue;
    const selector = station & 0xff;
    const peer = station >>> 8;
    const number = code >>> 9;
    const label = text.replace(/\s*[\r\n]+\s*/g, ' ').trim();
    if (selector > 7 || !number || !label
        || (type < 155 ? peer !== 0 : peer < 1 || peer > 8 || number > 32)) continue;
    const net = direct && selector === 0 ? 0 : selector + 1;
    const index = peer ? (peer - 1) * 32 + number : number;
    const key = net + '.' + object + '.' + index;
    operandNames[key] = key in operandNames && operandNames[key] !== label ? null : label;
  }
  for (const key of Object.keys(operandNames)) {
    if (operandNames[key] === null) delete operandNames[key];
  }

  const devices = [];
  for (const [net, names] of [...groups].sort(([a], [b]) => a - b)) {
    const labels = [...names].filter(([, label]) => label !== null).sort(([a], [b]) => a - b);
    if (labels.length) devices.push({ net, labels });
  }
  const comments = entries.filter(entry => entry.text.trim());
  const blockParameters = lone.length === 1 && /^EASY 8/.test(lone[0].model)
    ? readBlockParameters(view, recordStarts.get(lone[0].net)) : [];
  let blockParameterIssues = [];
  let blockParametersByNet = {};
  if (lone.length === 1) {
    blockParametersByNet = { [lone[0].net]: blockParameters, '*': blockParameters };
  } else if (lone.length > 1 && lone.every(device => /^EASY 8/.test(device.model) && recordStarts.has(device.net))) {
    const ordered = lone.map(device => ({ net: device.net, start: recordStarts.get(device.net) })).sort((a, b) => a.start - b.start);
    if (ordered.every((entry, i) => !i || entry.start - ordered[i - 1].start === 939)) {
      const usedByNet = new Map();
      for (const circuit of circuits) {
        const used = usedByNet.get(circuit.net) ?? new Set();
        for (const { columns } of circuit.rows) {
          for (const cell of columns) {
            const match = cell.operand && /^([A-Z]+)(\d\d)/.exec(operandName(cell.operand));
            if (match) used.add(match[1] + match[2]);
          }
        }
        usedByNet.set(circuit.net, used);
      }
      const read = readMultiDeviceParameters(view, ordered.map(entry => entry.net).sort((a, b) => a - b), ordered[ordered.length - 1].start + 939, usedByNet);
      blockParametersByNet = read.byNet;
      blockParameterIssues = read.issues;
    }
  }
  return { devices, operandNames, configuredDevices: lone, comments, commentsReadable, derivedActions, circuits, blockParameters, blockParametersByNet, blockParameterIssues };
}

// Parameter lists of easy800 projects: 16-bit counts, one list per block type, records back to back.
// An index without a known record size ends the walk as soon as its list is not empty.
const TIMING_MODES = { 0: 'on-delayed', 1: 'off-delayed', 2: 'on-delayed, random', 3: 'off-delayed, random', 4: 'impulse shaping',
  5: 'flashing', 6: 'on/off-delayed', 7: 'on/off-delayed, random', 8: 'off-delayed, retriggerable', 9: 'off-delayed, random, retriggerable' };
const operandSlots = (labels, first) => labels.map((label, i) => [label, first + 12 * i]);
const BLOCK_LISTS = {
  0: { name: 'AR', size: 73, display: true, modeAt: 31, modes: { 0: 'ADD', 2: 'SUB', 3: 'MUL', 4: 'DIV' }, operands: operandSlots(['I1', 'I2', 'QV'], 35) }, 1: { name: 'BV', size: 72, display: true, modeAt: 30, modes: { 1: 'AND', 2: 'OR', 3: 'XOR', 4: 'NOT' }, operands: operandSlots(['I1', 'I2'], 34) }, 2: { name: 'CP', size: 58, display: true, operands: operandSlots(['I1', 'I2'], 32) },
  3: { name: 'T', size: 81, timing: true }, 4: { name: 'C', size: 92, display: true, operands: operandSlots(['SH', 'SL', 'SV', 'QV'], 42) }, 5: { name: 'HW', size: 131, display: true, channels: 'week' }, 6: { name: 'HY', size: 131, display: true, channels: 'year' },
  7: { name: 'D', size: 385, texts: true }, 8: { name: 'MR', size: 37, display: true, modeAt: 31, modes: { 1: 'Q', 2: 'M', 3: 'ALL' } }, 9: { name: 'OT', size: 58, display: true, operands: operandSlots(['I1', 'QV'], 32) }, 10: { name: 'SC', size: 32 },
  11: { name: 'A', size: 109, display: true, modeAt: 31, modes: { 0: 'LT', 1: 'GT', 3: 'EQ' }, operands: operandSlots(['I1', 'I2', 'F1', 'F2', 'OS', 'HY'], 35) }, 12: { name: 'FT', size: 80, display: true, operands: operandSlots(['I1', 'TG', 'KP', 'QV'], 30) }, 13: { name: 'VC', size: 80, display: true, operands: operandSlots(['I1', 'SH', 'SL', 'QV'], 30) }, 14: { name: 'LS', size: 104, display: true, operands: operandSlots(['I1', 'X1', 'Y1', 'X2', 'Y2', 'QV'], 30) },
  15: { name: 'PW', size: 69, display: true, operands: operandSlots(['SV', 'PD', 'ME'], 31) }, 16: { name: 'ST', size: 44, display: true, operands: operandSlots(['I1'], 30) }, 17: { name: 'NC', size: 60, display: true, modeAt: 30, modes: { 0: 'BCD to integer', 1: 'BIN' }, operands: operandSlots(['I1', 'QV'], 34) }, 18: { name: 'BC', size: 72, display: true, operands: operandSlots(['I1', 'I2', 'NO'], 34) },
  19: { name: 'BT', size: 72, display: true, operands: operandSlots(['I1', 'I2', 'NO'], 34) },
  20: { name: 'DC', size: 137, display: true, operands: operandSlots(['I1', 'I2', 'KP', 'TN', 'TV', 'TC', 'MV', 'QV'], 39) },
  21: { name: 'CH', size: 92, operands: operandSlots(['SH', 'SL', 'SV'], 42) },
  22: { name: 'CF', size: 92, operands: operandSlots(['I1', 'I2'], 42) },
  23: { name: 'CI', size: 92, display: true, operands: operandSlots(['SH', 'SL', 'SV', 'QV'], 42) },
  24: { name: 'DB', size: 57, operands: operandSlots(['I1'], 31) },
  25: { name: 'GT', size: 64, display: true, network: true, operands: operandSlots(['QV'], 38) },
  26: { name: 'PT', size: 47, display: true, operands: operandSlots(['I1'], 33) },
  33: { name: 'SR', size: 166, display: true, operands: operandSlots(['I1', 'I2', 'D1', 'D2', 'D3', 'D4', 'D5', 'D6', 'D7', 'D8'], 44) },
  34: { name: 'TB', size: 74, display: true, operands: operandSlots(['I1'], 36) },
  35: { name: 'JC', size: 37 }, 36: { name: 'LB', size: 35 },
  37: { name: 'PO', size: 145, display: true, operands: operandSlots(['I1', 'FS', 'FO', 'RF', 'BF', 'P1', 'PF'], 35) },
  38: { name: 'MX', size: 153, display: true, operands: operandSlots(['K', 'I1', 'I2', 'I3', 'I4', 'I5', 'I6', 'I7', 'I8'], 31) },
  39: { name: 'SP', size: 35, display: true }
};

// Time switches: four channels, six 32-bit fields each laid out field by field (all channels of one field in a row).
// -1 marks an unset value. Weekday switch: day 1, on hour, on minute, day 2, off hour, off minute from offset 29.
// Year switch: on year, month, day and off year, month, day from offset 29.
const WEEKDAYS = ['Sun', 'Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat'];
function channelFields(view, base, kind) {
  const fields = [];
  for (let channel = 0; channel < 4; channel++) {
    const value = field => view.getInt32(base + 29 + 16 * field + 4 * channel, true);
    const v = [0, 1, 2, 3, 4, 5].map(value);
    if (v.every(x => x === -1 || (kind === 'year' && x === 0))) continue;
    const two = x => String(x).padStart(2, '0');
    let text;
    if (kind === 'week') {
      const days = v[0] === -1 ? '' : WEEKDAYS[v[0]] + (v[3] === -1 ? '' : '–' + WEEKDAYS[v[3]]);
      text = days + ' ' + two(v[1]) + ':' + two(v[2]) + '–' + two(v[4]) + ':' + two(v[5]);
    } else {
      text = two(v[2]) + '.' + two(v[1]) + '.' + two(v[0]) + '–' + two(v[5]) + '.' + two(v[4]) + '.' + two(v[3]);
    }
    fields.push(['Channel ' + 'ABCD'[channel], text]);
  }
  return fields;
}

function readBlockParameters(view, recordStart) {
  if (recordStart === undefined || recordStart + 1200 > view.byteLength) return [];
  const version = view.getUint32(108, true);
  if (version !== 8 && version !== 9) return [];
  const serial = recordStart + 790;
  if (view.getUint8(serial) !== 0xff || view.getUint8(serial + 1) !== 0xfe || view.getUint8(serial + 2) !== 0xff) return [];
  const at = recordStart + (version === 9 ? 981 : 860) + 2 * view.getUint8(serial + 3);
  return readParameterSet(view, at, 39, false)?.blocks ?? [];
}

// Projects with several devices (checked with one three-device project, file version 9): the device records are
// 939 bytes each and follow each other; the first parameter set starts 62 bytes behind the last of them. Every
// set has the slots 0 to 31 and the next one follows directly. A set that does not pass the structure check ends
// the chain, so unknown layouts show nothing instead of wrong values.
// Projects with several devices keep one list set per device behind the device records. The distance to the first
// set and the gaps between the sets vary, so the sets are searched: a candidate must pass the structure check and
// contain blocks that the circuit of its device uses. A device without a match has no stored parameters (unchanged
// blocks are not stored); a tie stops the search. The sets
// follow each other in ascending NET-ID order, also when the device records are stored in another order.
function readMultiDeviceParameters(view, nets, deviceEnd, usedByNet) {
  const byNet = {};
  const issues = [];
  if (view.getUint32(108, true) !== 9) return { byNet, issues };
  let from = deviceEnd;
  let slack = 128;
  for (const net of nets) {
    const used = usedByNet.get(net) ?? new Set();
    let best = null;
    let tie = false;
    for (let at = from; at <= Math.min(from + slack, view.byteLength - 64); at++) {
      // Devices of version 04 have 34 slots, the others 32; the longer reading wins when both are valid.
      let candidate = null;
      for (const lastIndex of [31, 33]) {
        const set = readParameterSet(view, at, lastIndex, true);
        if (set && (!candidate || set.blocks.length > candidate.blocks.length)) candidate = set;
      }
      if (!candidate) continue;
      const matched = candidate.blocks.filter(block => used.has(block.name + String(block.number).padStart(2, '0'))).length;
      if (!matched) continue;
      const score = matched * 1000 + candidate.blocks.length;
      if (!best || score > best.score) { best = { at, set: candidate, score }; tie = false; }
      else if (score === best.score) tie = true;
    }
    if (tie) {
      issues.push('NET-ID ' + net + ': parameter list is ambiguous');
      break;
    }
    // Blocks that were never changed are not stored, so the set of a device can be empty.
    if (!best) {
      byNet[net] = [];
      continue;
    }
    byNet[net] = best.set.blocks;
    from = best.set.end;
    slack = 512;
  }
  return { byNet, issues };
}

function readParameterSet(view, start, lastIndex, strict) {
  let at = start;
  const blocks = [];
  const operand = (base, offset) => {
    const marker = view.getUint32(base + offset, true);
    const value = view.getInt32(base + offset + 4, true);
    const number = String(value).padStart(2, '0');
    return marker === 135 ? String(value) : marker === 136 ? 'MB' + number : marker === 137 ? 'MW' + number
      : marker === 162 ? 'IA' + number : '?' + marker + ':' + value;
  };
  for (let index = 0; index <= lastIndex; index++) {
    const def = BLOCK_LISTS[index];
    if (at + 2 > view.byteLength) return strict ? null : { blocks, end: at };
    const count = view.getUint16(at, true);
    if (count > 200 || (count && !def?.size)) return strict ? null : { blocks, end: at };
    for (let n = 0; n < count; n++) {
      const base = at + 2 + n * def.size;
      if (base + def.size > view.byteLength || (strict && (view.getUint8(base + 8) > 1 || view.getUint32(base + 9, true) > 255))) return strict ? null : { blocks, end: at };
      const fields = [];
      if (def.timing) {
        const mode = view.getUint32(base + 0x21, true);
        fields.push(['Mode', TIMING_MODES[mode] ?? String(mode)], ['Range', String(view.getUint32(base + 0x25, true))],
          ['I1', operand(base, 0x29)], ['I2', operand(base, 0x35)]);
      }
      if (def.network) {
        fields.push(['Participant', String(view.getUint32(base + 34, true))], ['PT', String(view.getUint32(base + 30, true))]);
      }
      if (def.modes) fields.push(['Mode', def.modes[view.getUint8(base + def.modeAt)] ?? Object.values(def.modes)[0]]);
      if (def.channels) fields.push(...channelFields(view, base, def.channels));
      if (def.texts) {
        for (let line = 0; line < 4; line++) {
          let text = '';
          for (let i = 0; i < 24; i++) {
            const unit = view.getUint16(base + 29 + 81 * line + 2 * i, true);
            if (!unit) break;
            text += String.fromCharCode(unit);
          }
          fields.push(['Line ' + (line + 1), text.trimEnd()]);
        }
      }
      for (const [label, offset] of def.operands ?? []) fields.push([label, operand(base, offset)]);
      if (def.display) fields.push(['Parameter display', view.getUint8(base + def.size - 2) ? 'call possible' : 'call blocked']);
      blocks.push({ name: def.name, number: view.getUint32(base + 9, true), edited: view.getUint8(base + 8) === 1, fields });
    }
    at += 2 + count * (def?.size ?? 0);
  }
  return { blocks, end: at };
}

// Live state of a circuit diagram. `bitOf(operand)` returns true, false, or null when the state is not
// known (function blocks, network bits, nothing read yet). Power runs from the left rail to the right,
// through wires and closed contacts; vertical connections carry it in both directions. A cell comes out as
// POWER_OFF, POWER_ON or POWER_UNKNOWN (power would arrive only if the unknown contacts were closed).
const POWER_OFF = 0, POWER_UNKNOWN = 1, POWER_ON = 2;
// PLC object that holds the bits of an operand type (see the object list of the Explorer).
const OPERAND_OBJECT = { 1: 0, 2: 2, 3: 1, 4: 3, 5: 5, 6: 4 };

// The network of a circuit: nodes are cell ends, edges are wires or contacts, rails are where power enters and a coil
// is the node where its power arrives. evaluateCircuit and the mirror model of the mock mode are built from it.
function circuitGraph(circuit) {
  const rows = new Map(circuit.rows.map(({ row, columns }) => [row, columns]));
  const last = circuit.columnCount - 1;
  const id = (row, col, side) => (row * 16 + col) * 2 + side; // side 0 = left end, 1 = right end of a cell
  const edges = []; // [from, to, contact or null]
  const rails = [];
  const coils = []; // [node, operand]
  for (const [row, columns] of rows) {
    columns.forEach((cell, col) => {
      const { operand } = cell;
      if (!operand) edges.push([id(row, col, 0), id(row, col, 1), null], [id(row, col, 1), id(row, col, 0), null]);
      else if (col < last) edges.push([id(row, col, 0), id(row, col, 1), operand]);
      else coils.push([id(row, col, 0), operand]);
      if (col === 0 && (cell.left || operand)) rails.push(id(row, col, 0));
      const next = columns[col + 1];
      if (next && (cell.right || next.left || (operand && next.operand))) edges.push([id(row, col, 1), id(row, col + 1, 0), null]);
      const below = rows.get(row + 1)?.[col];
      if (cell.down && below?.up) edges.push([id(row, col, 0), id(row + 1, col, 0), null], [id(row + 1, col, 0), id(row, col, 0), null]);
    });
  }
  return { rows, edges, rails, coils, id };
}

function evaluateCircuit(circuit, bitOf) {
  const { rows, edges, rails, id } = circuitGraph(circuit);
  const reach = unknownCloses => {
    const power = new Set(rails);
    for (let grown = true; grown;) {
      grown = false;
      for (const [from, to, contact] of edges) {
        if (!power.has(from) || power.has(to)) continue;
        let closed = true;
        if (contact) {
          const bit = OPERAND_OBJECT[contact.type] === undefined ? null : bitOf(contact);
          closed = bit === null || bit === undefined ? unknownCloses : bit !== contact.negated;
        }
        if (closed) { power.add(to); grown = true; }
      }
    }
    return power;
  };
  const sure = reach(false), possible = reach(true);
  const level = node => sure.has(node) ? POWER_ON : possible.has(node) ? POWER_UNKNOWN : POWER_OFF;
  const cells = new Map();
  for (const [row, columns] of rows) {
    columns.forEach((cell, col) => cells.set(row + ':' + col, { into: level(id(row, col, 0)), out: level(id(row, col, 1)) }));
  }
  return cells;
}

// The mirror model of a project for the mock mode of the server: the console interprets the E60 file, the server only
// runs the simplified network (MockModel.java). It is sent when its checksum differs from the one stored with the project.
function mirrorModel(circuits) {
  return {
    version: 1,
    nets: circuits.map(circuit => {
      const { edges, rails, coils } = circuitGraph(circuit);
      return {
        net: circuit.net, rails,
        edges: edges.map(([from, to, contact]) => contact ? [from, to, contact.type, contact.number, !!contact.negated] : [from, to]),
        coils: coils.map(([node, operand]) => ({ node, type: operand.type, number: operand.number, fn: operand.fn ?? 0 }))
      };
    })
  };
}

// 53-bit string hash (cyrb53): enough to notice a changed model, and available on plain HTTP where crypto.subtle is not.
function textChecksum(text) {
  let h1 = 0xdeadbeef, h2 = 0x41c6ce57;
  for (let i = 0; i < text.length; i++) {
    const code = text.charCodeAt(i);
    h1 = Math.imul(h1 ^ code, 2654435761);
    h2 = Math.imul(h2 ^ code, 1597334677);
  }
  h1 = Math.imul(h1 ^ (h1 >>> 16), 2246822507) ^ Math.imul(h2 ^ (h2 >>> 13), 3266489909);
  h2 = Math.imul(h2 ^ (h2 >>> 16), 2246822507) ^ Math.imul(h1 ^ (h1 >>> 13), 3266489909);
  return (4294967296 * (2097151 & h2) + (h1 >>> 0)).toString(16);
}

const mirrorChecked = new Set();

// Makes sure the server holds the mirror model of the PLC's stored project; a failure is not shown (only the mock mode uses it).
async function ensureMirror(folder, stored) {
  const key = folder + '|' + stored?.importedAt;
  if (!stored || mirrorChecked.has(key)) return;
  mirrorChecked.add(key);
  try {
    const project = parseProject(await (await fetchProjectFile()).arrayBuffer(), await loadDeviceTable());
    if (!project?.circuits.length) return;
    const text = JSON.stringify(mirrorModel(project.circuits));
    const sum = textChecksum(text);
    const base = cfg.url + '/internal/project/mirror?folder=' + encodeURIComponent(folder);
    const state = await (await apiFetch(base, { signal: AbortSignal.timeout(6000) })).json();
    if (state.sum === sum) return;
    await apiFetch(base, { method: 'PUT', headers: { 'Content-Type': 'application/json' },
      body: '{"sum":"' + sum + '","model":' + text + '}', signal: AbortSignal.timeout(10000) });
  } catch (error) {
    mirrorChecked.delete(key);
  }
}

// Project writer. Rules and evidence: docs/reference/E60-FORMAT.md, "Adding a device by hand" and "Writing rungs".
// Both functions return a new ArrayBuffer; the input is not changed.
function scanProjectLayout(buf) {
  const src = new Uint8Array(buf), view = new DataView(buf);
  const fail = message => { throw new Error('E60 writer: ' + message); };
  const cellsPerGrid = 2827, lastWindow = 36;
  const tag = '$EASY_PROJEKTINFO_ENDE';
  const endMarker = [0xff, 0xfe, 0xff, tag.length, ...Array.from(tag, c => [c.charCodeAt(0), 0]).flat()];
  const isString = p => src[p] === 0xff && src[p + 1] === 0xfe && src[p + 2] === 0xff;
  const stringEnd = p => {
    if (!isString(p)) return -1;
    let length = src[p + 3], q = p + 4;
    if (length === 0xff) { length = view.getUint16(q, true); q += 2; }
    return q + 2 * length;
  };

  let firstGrid = -1;
  for (let p = src.indexOf(0xff); p >= 0; p = src.indexOf(0xff, p + 1)) {
    if (!endMarker.every((byte, i) => src[p + i] === byte)) continue;
    const start = p + endMarker.length + 108;
    if (!isString(start)) continue;
    if (firstGrid >= 0) fail('project info tag occurs twice');
    firstGrid = start;
  }
  if (firstGrid < 0) fail('no project info');
  const tableAt = firstGrid - 76;
  const table = Array.from({ length: 8 }, (_, i) => view.getUint32(tableAt + 4 * i, true));
  const occupied = table.flatMap((code, i) => code ? [i] : []);

  // Grids of the occupied slots, with 4 bytes (plus 4 per skipped slot) between them.
  const grids = new Map();
  let offset = firstGrid, gaps = 0;
  for (const [k, slot] of occupied.entries()) {
    const start = offset;
    for (let i = 0; i < cellsPerGrid; i++) {
      const end = stringEnd(offset);
      if (end < 0 || end + 44 > src.length) fail('cannot read the grid of slot ' + (slot + 1));
      offset = end + 44;
    }
    grids.set(slot, { start, end: offset });
    if (k < occupied.length - 1) { const gap = 4 + 4 * (occupied[k + 1] - slot - 1); gaps += gap; offset += gap; }
  }
  const gridsEnd = offset;

  // Annotation lists: 257 flag dwords for each of the 8 slots; a flag of 1 is followed by the annotation
  // (CString and 8 dwords). The first list starts 36 bytes before the nominal grid end plus 4 per empty trailing slot.
  const trailing = 7 - occupied.at(-1);
  const listsStart = gridsEnd - lastWindow + 4 * trailing;
  const lists = Array.from({ length: 8 }, () => []);
  let at = listsStart;
  for (const list of lists) {
    for (let i = 0; i < 257; i++) {
      if (at + 4 > src.length) fail('annotation lists run past the end of the file');
      const flag = view.getUint32(at, true);
      list.push({ at, flag });
      at += 4;
      if (flag === 0) continue;
      const end = flag === 1 ? stringEnd(at) : -1;
      if (end < 0 || end + 32 > src.length) fail('cannot read an annotation');
      list.at(-1).row = view.getUint32(end + 28, true);
      at = end + 32;
    }
  }
  return { src, view, fail, firstGrid, tableAt, table, occupied, grids, gaps, gridsEnd, trailing, listsStart, listsEnd: at, lists, isString, stringEnd, readNameTable };

  // Operand names: at the end of the file, 7 x 0xff, a zero dword, a version dword (1 or 2), a 16-bit count and the
  // entries (station, code = number << 9 | type, CString), then a CString and six trailer bytes.
  function readNameTable() {
    const prefix = [0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0xff, 0, 0, 0, 0];
    for (let p = src.length - prefix.length - 6; p >= 0; p--) {
      if (!prefix.every((byte, i) => src[p + i] === byte)) continue;
      const countAt = p + prefix.length + 4, entries = [];
      let q = countAt + 2;
      for (let i = 0, count = view.getUint16(countAt, true); i < count; i++) {
        const end = stringEnd(q + 4);
        if (end < 0) { q = -1; break; }
        entries.push({ station: view.getUint16(q, true), code: view.getUint16(q + 2, true), start: q, end });
        q = end;
      }
      if (q < 0) continue;
      const description = stringEnd(q);
      if (description >= 0 && description + 6 === src.length) return { countAt, entries, end: q };
    }
    return null;
  }
}

// Adds a station (NET-ID 2 to 8) by cloning the newest device record.
// Device records behind the annotation lists. A record is: flag dword 1, device code, model CString (own length per record),
// then 12 + 887 bytes (newer files) or 12 + 766 bytes (older files) in which three CStrings sit at fixed distances:
// a device text 44 bytes behind the 12 bytes, a second text 242 bytes behind the first, a third 444 bytes behind the second.
// Newer files continue 112 bytes behind the third text with two more CStrings, the marker dword 0x2711 and 21 bytes;
// older files end 24 bytes behind the third text. Empty texts take 4 bytes (`ff fe ff 00`).
function scanDeviceRecords(layout, first) {
  const { src, view, isString, stringEnd } = layout;
  const records = []; // {start, size, me, texts, strings: [[from, to], ...], shift (length of the first text minus 4)}
  for (let p = first; p + 8 <= src.length && view.getUint32(p, true) === 1 && isString(p + 8);) {
    const me = stringEnd(p + 8) - p, base = p + me + 12;
    const one = stringEnd(base + 44), two = one < 0 ? -1 : stringEnd(one + 242), three = two < 0 ? -1 : stringEnd(two + 444);
    if (three < 0) break;
    const four = stringEnd(three + 112), five = four < 0 ? -1 : stringEnd(four);
    const texts = five >= 0 && five + 4 <= src.length && view.getUint32(five, true) === 0x2711;
    const size = (texts ? five + 4 + 21 : three + 24) - p;
    if (p + size > src.length) break;
    const strings = [[base + 44, one], [one + 242, two], [two + 444, three]];
    if (texts) strings.push([three + 112, four], [four, five]);
    records.push({ start: p, size, me, texts, strings, shift: one - (base + 48) });
    p += size;
  }
  return records;
}

// options.name: device name (at most 16 characters, empty by default); stored as a fixed UTF-16 buffer at modelEnd + 88.
function addProjectStation(buf, newNet, options = {}) {
  const layout = scanProjectLayout(buf);
  const { src, view, fail, firstGrid, tableAt, grids, occupied, trailing, listsStart, listsEnd, isString, stringEnd } = layout;
  if (!Number.isInteger(newNet) || newNet < 2 || newNet > 8) fail('NET-ID must be 2 to 8');
  const cellsPerGrid = 2827, cellBytes = 48, recordFixed = 899, lastWindow = 36;
  const focusAt = firstGrid - 44, flagAt = firstGrid - 12;

  // Device records follow the annotation lists.
  const first = listsEnd;
  if (view.getUint32(first, true) !== 1 || !isString(first + 8)) fail('no device record after the annotation lists');
  const records = scanDeviceRecords(layout, first);
  if (!records.length) fail('device record layout not known for this device');
  const netAt = 134, ordinalAt = 40, newestAt = 76;
  const nets = records.map(({ start, me, shift }) => view.getUint32(start + me + shift + netAt, true));
  if (nets.includes(newNet)) fail('NET-ID ' + newNet + ' exists already');
  if (nets.includes(0) && records.length > 1) fail('NET-ID 0 in a networked project');
  const afterNets = [...new Set([...nets.map(net => net || 1), newNet])];

  // Slots: one per NET-ID, plus an empty spare at the lowest unused NET-ID below the highest one.
  const used = new Set(afterNets.map(net => net - 1));
  const spare = [...Array(Math.max(...used)).keys()].find(slot => !used.has(slot));
  const slots = [...used, ...(spare === undefined ? [] : [spare])].sort((a, b) => a - b);
  for (const slot of grids.keys()) if (!slots.includes(slot)) fail('grid of slot ' + (slot + 1) + ' would be dropped');

  const head = src.slice(0, firstGrid), headView = new DataView(head.buffer);
  // Existing slots keep their device code; new ones get the code of the record that is cloned.
  // The record that is cloned has the code of the new slot where possible (an old spare grid keeps its code).
  const wanted = layout.table[newNet - 1];
  const source = records.findLast(record => view.getUint32(record.start + 4, true) === wanted) ?? records.at(-1);
  const code = wanted || view.getUint32(source.start + 4, true);
  for (let i = 0; i < 8; i++) headView.setUint32(tableAt + 4 * i, slots.includes(i) ? layout.table[i] || code : 0, true);
  headView.setUint32(focusAt, newNet - 1, true);
  headView.setUint32(flagAt, 1, true);

  // Between grids: the flag dwords of the skipped slots and, inside the last 36 bytes of a grid, the flag 1 of the
  // next occupied slot at dword 'skipped'. After the last grid: one zero flag per empty slot, then the annotation lists.
  const out = [head];
  const newTrailing = 7 - slots.at(-1);
  for (const [k, slot] of slots.entries()) {
    const old = grids.get(slot);
    const grid = old ? src.slice(old.start, old.end)
      : Uint8Array.from({ length: cellsPerGrid * cellBytes }, (_, i) => [0xff, 0xfe, 0xff][i % cellBytes] ?? 0);
    const gridView = new DataView(grid.buffer), window = grid.length - lastWindow;
    if (k === slots.length - 1) {
      out.push(grid.subarray(0, window), new Uint8Array(4 * newTrailing), src.subarray(listsStart, listsEnd));
      break;
    }
    if (slot === occupied.at(-1)) grid.fill(0, window);
    else for (let i = 0; i < 6; i++) gridView.setUint32(window + 4 * i, 0, true);
    const skipped = slots[k + 1] - slot - 1;
    if (skipped > 5) fail('too many skipped slots');
    gridView.setUint32(window + 4 * skipped, 1, true);
    out.push(grid, new Uint8Array(4 + 4 * skipped));
  }

  // Records: the newest one is flagged; a lone standalone device becomes NET-ID 1.
  const k = records.length + 1;
  const newest = records.at(-1);
  // The new record is a copy of the source record with empty texts.
  const parts = [];
  let copied = source.start;
  for (const [from, to] of source.strings) { parts.push(src.subarray(copied, from), Uint8Array.of(0xff, 0xfe, 0xff, 0)); copied = to; }
  parts.push(src.subarray(copied, source.start + source.size));
  const added = new Uint8Array(parts.reduce((sum, part) => sum + part.length, 0));
  parts.reduce((at, part) => { added.set(part, at); return at + part.length; }, 0);
  const addedView = new DataView(added.buffer);
  const me = source.me;
  addedView.setUint32(me + netAt, newNet, true);
  addedView.setUint32(me + 4, 60 + 165 * ((k - 1) % 4), true);
  addedView.setUint32(me + 8, 100 + 225 * Math.floor((k - 1) / 4), true);
  addedView.setUint32(me + ordinalAt, k, true);
  addedView.setUint32(me + newestAt, 1, true);
  const name = String(options.name ?? '');
  if (name.length > 16) fail('device name is longer than 16 characters');
  added.fill(0, me + 88, me + 122);
  for (const [i, char] of [...name].entries()) addedView.setUint16(me + 88 + 2 * i, char.charCodeAt(0), true);
  added.fill(0, me + 490, me + 494);
  added.fill(0, me + 758, me + 762);
  for (const [i, { start, size, me: recordMe, shift }] of records.entries()) {
    const record = src.slice(start, start + size), recordView = new DataView(record.buffer);
    if (nets[i] === 0) recordView.setUint32(recordMe + shift + netAt, 1, true);
    if (i === records.length - 1) recordView.setUint32(recordMe + shift + newestAt, 0, true);
    out.push(record);
  }
  out.push(added);

  // Parameter sets: the zero run in front of the first one loses 4 bytes per device.
  const tail = src.subarray(newest.start + newest.size);
  if (tail.length < 4 || tail.subarray(0, 4).some(byte => byte !== 0)) fail('device records of this file version are not known (no zero run behind them)');
  out.push(tail.subarray(4));

  const result = new Uint8Array(out.reduce((sum, part) => sum + part.length, 0));
  let at = 0;
  for (const part of out) { result.set(part, at); at += part.length; }
  return result.buffer;
}

// EASY500, EASY600 and EASY700 use the seven-column, 128-row grid. The timing relay of the EASY600 has its own operand
// type and parameter record (see COMPACT_TIMER_TYPE and COMPACT_TIMER_RECORD).
const isCompactModel = name => /^EASY [567][0-9]{2}-/.test(name);
const isEasy600 = name => /^EASY 6[0-9]{2}-/.test(name);

// A CString of the MFC archive: marker ff fe ff, length (one byte, or ff plus 16 bits from 255 characters), UTF-16LE text.
function e60CString(text) {
  const long = text.length >= 0xff;
  const bytes = new Uint8Array(4 + (long ? 2 : 0) + 2 * text.length);
  bytes.set([0xff, 0xfe, 0xff, long ? 0xff : text.length]);
  const view = new DataView(bytes.buffer);
  let at = 4;
  if (long) { view.setUint16(at, text.length, true); at += 2; }
  for (let i = 0; i < text.length; i++, at += 2) view.setUint16(at, text.charCodeAt(i), true);
  return bytes;
}

// Applies edits {at, remove, insert, order} (given in any order) to the bytes in one pass and returns the new buffer.
function e60ApplyEdits(out, edits) {
  edits.sort((a, b) => a.at - b.at || (a.order ?? 0) - (b.order ?? 0));
  const parts = [];
  let from = 0;
  for (const edit of edits) {
    parts.push(out.subarray(from, edit.at), edit.insert);
    from = edit.at + edit.remove;
  }
  parts.push(out.subarray(from));
  const result = new Uint8Array(parts.reduce((sum, part) => sum + part.length, 0));
  let at = 0;
  for (const part of parts) { result.set(part, at); at += part.length; }
  return result.buffer;
}

// Appends a Strompfad to the grid of a station.
// rung = { contacts: [{ type, number, negated }], coil: { type, number, fn }, comment: { text, centered, bold, italic } }.
// Several contacts form parallel branches (one row each); types are operand type codes (1 I, 3 Q, 6 M).
function addProjectRung(buf, net, rung, options = {}) {
  const { src, fail, grids, stringEnd, lists, readNameTable, listsEnd } = scanProjectLayout(buf);
  // easy500 and easy700 devices have 7 columns and 128 rows, the others 9 columns and 256 rows
  const model = isCompactModel(new TextDecoder('utf-16le').decode(src.subarray(listsEnd + 12, stringEnd(listsEnd + 8))));
  const { columns = model ? 7 : 9, rows = model ? 128 : 256 } = options;
  const slot = Math.max(net, 1) - 1;
  const grid = grids.get(slot);
  if (!grid) fail('no grid for NET-ID ' + net);
  const contacts = rung?.contacts ?? [], coil = rung?.coil;
  if (!contacts.length || !coil) fail('a rung needs contacts and a coil');
  const check = ({ type, number }) => { if (!Number.isInteger(type) || !Number.isInteger(number) || type < 1 || number < 1) fail('bad operand'); };
  [...contacts, coil].forEach(check);

  const out = src.slice();
  const out32 = new DataView(out.buffer);
  const starts = [];
  for (let p = grid.start; p < grid.end; p = stringEnd(p) + 44) starts.push(p);
  const word = (row, col, index) => { const cell = starts[row * 10 - 1 + col]; return cell + (stringEnd(cell) - cell) + 4 * index; };
  const get = (row, col, index) => out32.getUint32(word(row, col, index), true);
  const set = (row, col, index, value) => out32.setUint32(word(row, col, index), value, true);
  const busy = row => Array.from({ length: 10 }, (_, col) => col).some(col => [2, 3, 4, 5, 6, 7, 9, 10].some(i => get(row, col, i)));
  let last = 0;
  for (let row = 1; row <= rows; row++) if (busy(row)) last = row;
  const top = last + 1;
  if (top + contacts.length - 1 > rows) fail('no free rows left');

  contacts.forEach((contact, j) => {
    const row = top + j;
    set(row, 0, 7, contact.type); set(row, 0, 8, contact.number); set(row, 0, 9, contact.negated ? 1 : 0);
    set(row, 1, 2, j > 0 ? 1 : 0); set(row, 1, 3, j < contacts.length - 1 ? 1 : 0);
    set(row, 1, 4, 1); set(row, 1, 5, j === 0 ? 1 : 0); set(row, 1, 8, 1);
  });
  for (let col = 2; col < columns - 1; col++) { set(top, col, 4, 1); set(top, col, 5, 1); set(top, col, 8, 1); }
  set(top, columns - 1, 7, coil.type); set(top, columns - 1, 8, coil.number); set(top, columns - 1, 10, coil.fn ?? 1);

  // Everything that changes the length is spliced in one pass, in file order: names in the cell texts (the cell
  // behind the operand), the name table, the comment in the annotation list.
  const cstring = e60CString;
  const edits = [];
  const labelled = [...contacts.map((operand, j) => ({ operand, row: top + j, col: 1 })), { operand: coil, row: top, col: columns }];
  const names = labelled.filter(({ operand }) => operand.label);
  if (names.length) {
    const table = readNameTable();
    if (!table) fail('operand names need a project with a name table');
    const entries = new Map(table.entries.map(entry => [entry.station + ':' + entry.code, entry]));
    const added = new Map(), seen = new Set();
    for (const { operand, row, col } of names) {
      if (![1, 3, 6].includes(operand.type) || operand.number > 127) fail('names are supported for I, Q and M operands up to 127');
      const key = slot + ':' + ((operand.number << 9) | operand.type);
      const text = cstring(operand.label), cell = starts[row * 10 - 1 + col];
      if (stringEnd(cell) - cell !== 4) fail('cell text exists already');
      edits.push({ at: cell, remove: 4, insert: text });
      if (seen.has(key)) continue;
      seen.add(key);
      if (entries.has(key)) {
        const entry = entries.get(key);
        edits.push({ at: entry.start + 4, remove: entry.end - entry.start - 4, insert: text, order: 1 });
      } else added.set(key, text);
    }
    if (added.size) {
      const header = new Uint8Array(2);
      new DataView(header.buffer).setUint16(0, table.entries.length + added.size, true);
      edits.push({ at: table.countAt, remove: 2, insert: header, order: 0 });
      const parts = [...added].map(([key, text]) => {
        const [station, code] = key.split(':').map(Number);
        const entry = new Uint8Array(4 + text.length);
        new DataView(entry.buffer).setUint16(0, station, true);
        new DataView(entry.buffer).setUint16(2, code, true);
        entry.set(text, 4);
        return entry;
      });
      edits.push({ at: table.end, remove: 0, insert: Uint8Array.from(parts.flatMap(part => [...part])), order: 2 });
    }
  }
  if (rung.comment?.text) {
    // The comment goes into the first free entry of the annotation list of the slot. Its frame follows easySoft's
    // default: the full plan width (36 to 734 for 9 columns, 31 to 573 for 7), 21 high, row pitch 78 starting at 100.
    const { text, centered = false, bold = false, italic = false } = rung.comment;
    if (lists[slot].some(entry => entry.flag && entry.row === top)) fail('row ' + top + ' has a comment already');
    const entry = lists[slot].find(item => !item.flag);
    if (!entry) fail('annotation list is full');
    const string = cstring(text);
    const bytes = new Uint8Array(4 + string.length + 32);
    const view = new DataView(bytes.buffer);
    view.setUint32(0, 1, true);
    bytes.set(string, 4);
    const frameTop = 100 + 78 * (top - 1);
    [columns === 7 ? 31 : 36, frameTop, columns === 7 ? 573 : 734, frameTop + 21, centered, bold, italic, top].forEach((value, i) => view.setUint32(4 + string.length + 4 * i, Number(value), true));
    edits.push({ at: entry.at, remove: 4, insert: bytes });
  }
  return e60ApplyEdits(out, edits);
}

// The name that the project's name table holds for an I, Q or M operand ('' without an entry).
function projectOperandName(buf, net, type, number) {
  const { src, readNameTable } = scanProjectLayout(buf);
  const table = readNameTable();
  const key = (Math.max(net, 1) - 1) + ':' + ((number << 9) | type);
  const entry = table?.entries.find(item => item.station + ':' + item.code === key);
  return entry ? new TextDecoder('utf-16le').decode(src.subarray(entry.start + 8 + (src[entry.start + 7] === 0xff ? 2 : 0), entry.end)) : '';
}

// Changes, places or removes the operand in a cell of an existing Strompfad and sets the wire flags of a cell.
// operand = { type, number, negated, fn, label } changes the operand of the cell: the cell words keep their size, and
// the name sits in the cell behind the operand and in the name table, so both follow the new operand (the name of an
// operand that exists in the table is taken from there, a given label is written to both). With options.place a cell
// without operand receives the operand (a wire cell becomes a series contact; only I, Q and M, and the cell must not be
// a vertical junction). operand = null removes an I, Q or M element: a contact leaves a wire, a coil an empty cell.
// operand = undefined leaves the operand alone. With options.block, null also removes a cell of a function block. options.wires = { up, down, left, right } sets the wire flags of a cell
// that holds no operand.
function editProjectOperand(buf, net, row, col, operand, options = {}) {
  const { src, fail, grids, stringEnd, readNameTable, listsEnd } = scanProjectLayout(buf);
  const slot = Math.max(net, 1) - 1;
  const grid = grids.get(slot);
  if (!grid) fail('no grid for NET-ID ' + net);
  // easy500 and easy700 devices have 7 columns and 128 rows, the others 9 columns and 256 rows
  const compact = isCompactModel(new TextDecoder('utf-16le').decode(src.subarray(listsEnd + 12, stringEnd(listsEnd + 8))));
  const columns = compact ? 7 : 9, rows = compact ? 128 : 256;
  if (![row, col].every(Number.isInteger) || row < 1 || row > rows || col < 0 || col >= columns) fail('cell outside the circuit');
  const { type, number } = operand ?? {};
  if (operand && (!Number.isInteger(type) || !Number.isInteger(number) || type < 1 || number < 1)) fail('bad operand');
  const out = src.slice();
  const view = new DataView(out.buffer);
  const starts = [];
  for (let p = grid.start; p < grid.end; p = stringEnd(p) + 44) starts.push(p);
  const cellAt = (r, c) => starts[r * 10 - 1 + c];
  const wordAt = (r, c, index) => { const cell = cellAt(r, c); return cell + (stringEnd(cell) - cell) + 4 * index; };
  const get = (r, c, index) => view.getUint32(wordAt(r, c, index), true);
  const set = (r, c, index, value) => view.setUint32(wordAt(r, c, index), value, true);
  const present = get(row, col, 7) !== 0;
  const supported = [1, 3, 6];
  const edits = [];
  let holds = present;
  if (operand === null) {
    if (!present) fail('no operand in row ' + row + ', column ' + col);
    if (!supported.includes(get(row, col, 7)) && !options.block) fail('this element cannot be removed yet');
    [6, 7, 9, 10].forEach(index => set(row, col, index, 0));
    set(row, col, 8, 1);
    // a contact leaves the wire that it interrupted, a coil an empty cell
    const through = col === columns - 1 ? 0 : 1;
    [2, 3].forEach(index => set(row, col, index, 0));
    [4, 5].forEach(index => set(row, col, index, through));
    const behind = cellAt(row, col + 1);
    if (options.block && !options.compact) set(row, col + 1, 0, 0); // the registry number of a function block
    if (stringEnd(behind) - behind !== 4) edits.push({ at: behind, remove: stringEnd(behind) - behind, insert: e60CString('') });
    holds = false;
  } else if (operand) {
    if (!present) {
      if (!options.place) fail('no operand in row ' + row + ', column ' + col);
      if (!supported.includes(type) && !options.block) fail('only I, Q and M elements can be placed');
      if (col === columns - 1 && type === 1) fail('an input cannot drive the coil column');
      if (get(row, col, 2) || get(row, col, 3) || (row > 1 && get(row - 1, col, 3)) || (row < rows && get(row + 1, col, 2))) fail('the cell is a vertical junction');
      [2, 3, 4, 5].forEach(index => set(row, col, index, 0));
      set(row, col, 6, operand.partner ?? 0);
      set(row, col, 9, operand.negated ? 1 : 0);
      set(row, col, 10, col === columns - 1 ? (operand.fn ?? 1) : 0);
    }
    set(row, col, 7, type);
    set(row, col, 8, number);
    if (operand.negated !== undefined) set(row, col, 9, operand.negated ? 1 : 0);
    if (operand.fn !== undefined) set(row, col, 10, operand.fn);
    if (options.block && options.registry) set(row, col + 1, 0, options.registry); // registry number of the block
    holds = true;
  }
  if (options.wires) {
    const flags = { up: 2, down: 3, left: 4, right: 5 };
    if (holds && Object.values(options.wires).some(Boolean)) fail('an operand cell carries no wire flags');
    for (const [name, index] of Object.entries(flags)) if (name in options.wires) set(row, col, index, options.wires[name] ? 1 : 0);
  }

  const textCell = cellAt(row, col + 1);
  if (operand && textCell && [1, 3, 6].includes(type) && number <= 127) {
    const table = readNameTable();
    if (table) {
      const key = slot + ':' + ((number << 9) | type);
      const entry = table.entries.find(item => item.station + ':' + item.code === key);
      const label = operand.label || (entry ? new TextDecoder('utf-16le').decode(out.subarray(entry.start + 8 + (out[entry.start + 7] === 0xff ? 2 : 0), entry.end)) : '');
      const text = e60CString(label);
      edits.push({ at: textCell, remove: stringEnd(textCell) - textCell, insert: text });
      if (operand.label && entry && out.subarray(entry.start + 4, entry.end).join() !== text.join()) {
        edits.push({ at: entry.start + 4, remove: entry.end - entry.start - 4, insert: text, order: 1 });
      } else if (operand.label && !entry) {
        const header = new Uint8Array(2);
        new DataView(header.buffer).setUint16(0, table.entries.length + 1, true);
        edits.push({ at: table.countAt, remove: 2, insert: header, order: 0 });
        const created = new Uint8Array(4 + text.length);
        new DataView(created.buffer).setUint16(0, slot, true);
        new DataView(created.buffer).setUint16(2, (number << 9) | type, true);
        created.set(text, 4);
        edits.push({ at: table.end, remove: 0, insert: created, order: 2 });
      }
    }
  }
  return e60ApplyEdits(out, edits);
}

// Removes the function block whose coil or contact sits in the given cell: every cell of the circuit that belongs to the
// block (its registry number is in the word 0 of the cell behind it) is removed like a contact or coil. With
// options.registry the block also leaves the registry behind the circuit rows: the later entries move up and the registry
// numbers of the remaining cells follow. The parameter record of the block is removed with it; operand names stay in the file.
function removeProjectBlock(buf, net, row, col, options = {}) {
  const first = scanProjectLayout(buf);
  const { fail } = first;
  const slot = Math.max(net, 1) - 1;
  if (!first.grids.get(slot)) fail('no grid for NET-ID ' + net);
  const compact = isCompactModel(new TextDecoder('utf-16le').decode(first.src.subarray(first.listsEnd + 12, first.stringEnd(first.listsEnd + 8))));
  if (compact) return removeCompactBlock(buf, net, row, col);
  const columns = 9, rows = 256, base = 10 * 257 - 1;
  const view = layout => ({ cells: (() => { const g = layout.grids.get(slot), list = []; for (let p = g.start; p < g.end; p = layout.stringEnd(p) + 44) list.push(p); return list; })(), layout });
  const word = (v, index, w) => { const cell = v.cells[index]; return v.layout.view.getUint32(cell + (v.layout.stringEnd(cell) - cell) + 4 * w, true); };
  // the registry entries: class and instance per number k (1-based) up to the first entry without class
  const entries = v => { const list = []; for (let k = 1; base + k < v.cells.length - 1; k++) { if (!word(v, base + k, 7)) break; list.push({ k, type: word(v, base + k, 7), instance: word(v, base + k, 8) }); } return list; };
  // the block that a grid cell belongs to: its registry number k, when the operand type lies in the class of entry k
  const blockOf = (v, list, r, c) => {
    const index = 10 * r - 1 + c, type = word(v, index, 7), k = c < 9 ? word(v, index + 1, 0) : 0;
    const entry = type && k ? list.find(item => item.k === k) : null;
    return entry && type > entry.type && type <= entry.type + 8 ? entry : null;
  };
  const v0 = view(first), list0 = entries(v0);
  const target = blockOf(v0, list0, row, col);
  if (!target) fail('no function block in row ' + row + ', column ' + col);
  let out = buf;
  for (let r = 1; r <= rows; r++) {
    for (let c = 0; c < columns; c++) {
      if (blockOf(v0, list0, r, c)?.k === target.k) out = editProjectOperand(out, net, r, c, null, { block: true });
    }
  }
  if (!options.registry) return out;

  const layout = scanProjectLayout(out), v = view(layout), list = entries(v);
  if (!list.some(entry => entry.k === target.k)) fail('the registry entry is missing');
  for (let r = 1; r <= rows; r++) for (let c = 0; c < columns; c++) if (blockOf(v, list, r, c)?.k === target.k) fail('the block is still in use');
  const bytes = layout.src.slice();
  const data = new DataView(bytes.buffer);
  const wordAt = (index, w) => { const cell = v.cells[index]; return cell + (layout.stringEnd(cell) - cell) + 4 * w; };
  const textOf = index => layout.src.slice(v.cells[index], layout.stringEnd(v.cells[index]));
  const edits = [];
  const n = list.length;
  for (let j = target.k; j <= n; j++) {
    const from = list[j] ?? { type: 0, instance: 1 };
    data.setUint32(wordAt(base + j, 7), from.type, true);
    data.setUint32(wordAt(base + j, 8), from.instance, true);
    const cell = v.cells[base + j + 1];
    edits.push({ at: cell, remove: layout.stringEnd(cell) - cell, insert: j < n ? textOf(base + j + 2) : e60CString('') });
  }
  data.setUint32(wordAt(base + n + 1, 0), 0, true);
  // the registry numbers of the cells behind the removed entry move up
  for (let r = 1; r <= rows; r++) {
    for (let c = 0; c < columns; c++) {
      const entry = blockOf(v, list, r, c);
      if (entry && entry.k > target.k) data.setUint32(wordAt(10 * r - 1 + c + 1, 0), entry.k - 1, true);
    }
  }
  return removeBlockParameters(e60ApplyEdits(bytes, edits), net, target);
}

// EASY500/600/700: a timing relay or counter is the operand type and number of its cells (no registry). All cells of the block and its
// parameter record, if there is one, are removed.
function removeCompactBlock(buf, net, row, col) {
  const layout = scanProjectLayout(buf);
  const { src, view, fail, grids, stringEnd, listsEnd } = layout;
  const grid = grids.get(Math.max(net, 1) - 1);
  if (!grid) fail('no grid for NET-ID ' + net);
  const starts = [];
  for (let p = grid.start; p < grid.end; p = stringEnd(p) + 44) starts.push(p);
  const word = (r, c, index) => { const cell = starts[r * 10 - 1 + c]; return view.getUint32(cell + (stringEnd(cell) - cell) + 4 * index, true); };
  const easy600 = isEasy600(new TextDecoder('utf-16le').decode(src.subarray(listsEnd + 12, stringEnd(listsEnd + 8))));
  const timerType = easy600 ? EASY600_TIMER_TYPE : COMPACT_TIMER_TYPE, counterType = easy600 ? EASY600_COUNTER_TYPE : COMPACT_COUNTER_TYPE;
  const type = word(row, col, 7), number = word(row, col, 8);
  if (type !== timerType && type !== counterType) fail('no function block in row ' + row + ', column ' + col);
  let out = buf;
  for (let r = 1; r <= 128; r++) {
    for (let c = 0; c < 7; c++) {
      if (word(r, c, 7) === type && word(r, c, 8) === number) out = editProjectOperand(out, net, r, c, null, { block: true, compact: true });
    }
  }
  // the parameter record
  const after = scanProjectLayout(out);
  const counter = type === counterType;
  const list = counter ? compactCounterList(after, net) : blockParameterList(after, net, true, false);
  const readInstance = place => after.view.getUint32(place, true);
  const index = Array.from({ length: list.recordCount }, (_, n) => readInstance(list.at + 2 + n * list.size + list.instanceAt)).indexOf(number);
  if (index < 0) return out;
  const bytes = after.src.slice();
  new DataView(bytes.buffer).setUint16(list.at, list.recordCount - 1, true);
  return e60ApplyEdits(bytes, [{ at: list.at + 2 + index * list.size, remove: list.size, insert: new Uint8Array(0) }]);
}

// Removes the parameter record of a block that has left the registry (timing relay or counter of an easy800 device).
function removeBlockParameters(buf, net, entry) {
  const counter = entry.type === COUNTER_CLASS;
  if (!counter && !Object.values(TIMER_MODES).some(item => item.cls === entry.type)) return buf;
  const layout = scanProjectLayout(buf);
  const { at, size, instanceAt, recordCount } = blockParameterList(layout, net, false, counter);
  const index = Array.from({ length: recordCount }, (_, n) => layout.view.getUint32(at + 2 + n * size + instanceAt, true)).indexOf(entry.instance);
  if (index < 0) return buf;
  const out = layout.src.slice();
  new DataView(out.buffer).setUint16(at, recordCount - 1, true);
  return e60ApplyEdits(out, [{ at: at + 2 + index * size, remove: size, insert: new Uint8Array(0) }]);
}

// Timing relay in its default mode (on-delayed): operand types 41 (T..EN, coil), 42 (T..RE, coil) and 44 (T..Q1, contact)
// are the block class 40 plus 1, 2 and 4. DEFAULT_TIMER_RECORD is the parameter record that easySoft stores for a new
// timing relay with default values (81 bytes, the block number in the dword at offset 9).
const TIMER_CLASS = 40;
// cls: first type of the family of the mode (the registry class), mode: the value in the parameter record
const TIMER_MODES = {
  'on-delayed': { cls: 40, mode: 0 }, 'on-delayed-random': { cls: 52, mode: 2 }, 'off-delayed': { cls: 46, mode: 1 },
  'off-delayed-random': { cls: 58, mode: 3 }, 'on-off-delayed': { cls: 64, mode: 6 }, 'on-off-delayed-random': { cls: 70, mode: 7 },
  'pulse-shaping': { cls: 76, mode: 4 }, flashing: { cls: 82, mode: 5 }, 'off-delayed-retriggerable': { cls: 88, mode: 8 },
  'off-delayed-random-retriggerable': { cls: 94, mode: 9 }
};
const TIMER_MODE_LABELS = {
  'on-delayed': 'on-delayed', 'on-delayed-random': 'on-delayed, random', 'off-delayed': 'off-delayed', 'off-delayed-random': 'off-delayed, random',
  'on-off-delayed': 'on/off-delayed', 'on-off-delayed-random': 'on/off-delayed, random', 'pulse-shaping': 'impulse shaping', flashing: 'flashing',
  'off-delayed-retriggerable': 'off-delayed, retriggerable', 'off-delayed-random-retriggerable': 'off-delayed, random, retriggerable'
};
const TIMER_PARTS = { EN: [1, 'coil'], RE: [2, 'coil'], Q1: [4, 'contact'] };
const COUNTER_CLASS = 100;
const COUNTER_PARTS = { RE: [1, 'coil'], C_: [2, 'coil'], OF: [5, 'contact'] };
// name table families of a counter (one entry per family and number)
const COUNTER_FAMILIES = [100, 101, 102, 103, 104, 105, 106, 107, 108, 264, 265, 266, 370];
// parameter record of a counter in an easy800 device (92 bytes, the block number in the dword at offset 9)
const DEFAULT_COUNTER_RECORD = '447f080102000000000100000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000000100';
const COMPACT_TIMER_TYPE = 294;
// set value of a timing relay in EASY500/700 taken from the current value of a counter or another timing relay: the operand types of the grid, then the number
const COMPACT_TIMER_SOURCES = { C: 288, T: 294 };
const COMPACT_COUNTER_TYPE = 288, EASY600_COUNTER_TYPE = 7;
const EASY600_TIMER_TYPE = 8;
// parameter record of a timing relay in the compact devices (31 bytes, the block number in the first dword)
const COMPACT_TIMER_RECORD = '01000000000000000000000087000000000000000000000000000000010000';
// the EASY600 record has 21 bytes: 01, the block number, zeros
const EASY600_TIMER_RECORD = '0101' + '00'.repeat(19);
// the same record as written for a project with two devices
const NETWORK_TIMER_RECORD = '207f05010200000000010000000000000000000000000000000000000000000001000000000000000087000000000000000000000087000000000000000000000000000000000000000000000001000101';
const DEFAULT_TIMER_RECORD = '207f0b010100000000010000000000000000000000000000000000000000010000000000000000000087000000000000000000000087000000000000000000000000000000000000000000000001000101';

// Places a coil or contact of a timing relay with default parameters into an empty cell: the first cell of a block also
// creates the registry entry, the name table entry and the parameter record. The new number must be larger than the
// numbers in use. block.mode is one of the keys of TIMER_MODES (easy800 only; 'on-delayed' is the default); a contact takes the mode of the relay
// that already exists under its number. easy800 devices (one or two in a project) and easy500/easy700 devices are supported.
function placeProjectBlock(buf, net, row, col, block) {
  const { number, part, mode, kind = 'timer', fn } = block ?? {};
  const layout = scanProjectLayout(buf);
  const { fail } = layout;
  const counter = kind === 'counter';
  const [offset, role] = (counter ? COUNTER_PARTS : TIMER_PARTS)[part] ?? fail('unknown part of a function block');
  if (!Number.isInteger(number) || number < 1 || number > 99) fail('bad block number');
  if (mode !== undefined && (counter || !(mode in TIMER_MODES))) fail('unknown timing relay mode');
  if (fn !== undefined && !(counter && part === 'C_' && [1, 4].includes(fn))) fail('this coil function is not supported for this block');
  const model = new TextDecoder('utf-16le').decode(layout.src.subarray(layout.listsEnd + 12, layout.stringEnd(layout.listsEnd + 8)));
  const compact = isCompactModel(model);
  if (!compact && !/^EASY 8/.test(model)) fail('function blocks cannot be placed in this device type yet');
  // the compact devices have the first eight modes, the EASY600 the first six
  if (compact && !counter && mode && TIMER_MODES[mode].mode > (isEasy600(model) ? 5 : 7)) fail('this block cannot be placed in this device type yet');
  if ((col === (compact ? 6 : 8)) !== (role === 'coil')) fail(role === 'coil' ? 'a coil belongs into the last column' : 'a contact cannot sit in the coil column');
  // a counter of the compact devices has no parameter record until a value is edited: the cells are all there is to place
  if (compact && counter) {
    const operand = { type: isEasy600(model) ? EASY600_COUNTER_TYPE : COMPACT_COUNTER_TYPE, number, negated: false, fn: part === 'C_' ? 7 : part === 'RE' ? 4 : 0 };
    return editProjectOperand(buf, net, row, col, operand, { place: true, block: true });
  }
  const added = addProjectBlockEntry(buf, net, number, compact, mode, kind, part);
  const operand = compact
    ? { type: isEasy600(model) ? EASY600_TIMER_TYPE : COMPACT_TIMER_TYPE, number, negated: false, fn: role === 'coil' ? 5 : 0 }
    : { type: (counter ? COUNTER_CLASS : TIMER_MODES[added.mode].cls) + offset, number, negated: false, fn: role === 'coil' ? (fn ?? 1) : 0 };
  return editProjectOperand(added.buffer, net, row, col, operand, { place: true, block: true, registry: compact ? undefined : added.registry });
}

// Position of the parameter list of the timing relays (or counters) of a device: the count word, the record size, the
// offset of the block number in a record and the number of records.
function blockParameterList(layout, net, compact, counter) {
  const { src, view, fail, listsEnd, stringEnd } = layout;
  const easy600 = compact && isEasy600(new TextDecoder('utf-16le').decode(src.subarray(listsEnd + 12, stringEnd(listsEnd + 8))));
  const slot = Math.max(net, 1) - 1;
  const records = scanDeviceRecords(layout, listsEnd);
  const version = view.getUint32(108, true);
  if (!records.length || records.length > 2 || (version !== 8 && version !== 9)) fail('function blocks cannot be placed in this project');
  if (records.length === 2 && (version !== 9 || compact || records.some(record => src[record.start + 793] !== 0))) fail('function blocks cannot be placed in this project');
  const sets = records.length === 1
    ? [records[0].start + (version === 9 ? (easy600 ? 917 : 981) : 860) + 2 * src[records[0].start + 793]]
    : [records[1].start + 939 + 38];
  // `counter` is false (timing relays), true (counters) or the name of a time switch (HW, HY; H in EASY500/600/700)
  const switchKind = typeof counter === 'string' ? counter : null;
  const SLOTS = 45, TIMER_SLOT = compact ? 27 : switchKind ? SWITCH_KINDS[switchKind].slot : counter ? 4 : 3;
  const size = switchKind ? (compact ? COMPACT_SWITCH_SIZE : BLOCK_LISTS[TIMER_SLOT].size) : compact ? (easy600 ? EASY600_TIMER_RECORD : COMPACT_TIMER_RECORD).length / 2 : BLOCK_LISTS[TIMER_SLOT].size;
  if (records.length === 2) {
    // the sets follow each other; an empty set is one count per slot
    let at = sets[0];
    for (let index = 0; index < SLOTS; index++) {
      const count = view.getUint16(at, true), def = BLOCK_LISTS[index];
      if (count && !def) fail('parameter lists not known');
      at += 2 + count * (def?.size ?? 0);
    }
    sets.push(at);
  }
  if (slot >= sets.length) fail('no parameter list for NET-ID ' + net);
  let at = sets[slot];
  // the EASY600 count word of the timing relays is at a fixed place (the counts before it are not a list of slots there)
  if (switchKind && compact && easy600) {
    // EASY600: the weekly switches follow the counters, which follow the timing relays (both lists have a variable length)
    const timerAt = at + 54, timers = view.getUint16(timerAt, true);
    const counterAt = timerAt + 2 + timers * (EASY600_TIMER_RECORD.length / 2), counters = view.getUint16(counterAt, true);
    if (timers > 99 || counters > 99) fail('parameter lists not known');
    at = counterAt + 2 + counters * EASY600_COUNTER_SIZE;
  } else if (compact && !easy600) {
    // EASY500/700: the set starts 64 bytes before the position above; slot 29 holds the weekly switches (102 bytes per record), the timing
    // relays are slot 59 and the other lists in front of them are empty (slots 6 and 7 hold a fixed marker)
    const start = at - 64;
    let place = start;
    for (let index = 0; index < 59; index++) {
      const count = view.getUint16(place, true);
      if (index === 29) { if (count > 99) fail('parameter lists not known'); place += 2 + count * COMPACT_SWITCH_SIZE; }
      else { if (count && index !== 6 && index !== 7) fail('parameter lists not known'); place += 2; } // slots 6 and 7 hold a fixed marker (0xFFFF, 0x00FF)
    }
    at = switchKind ? start + 58 : place;
  } else if (easy600) at += 54;
  else for (let index = 0; index < TIMER_SLOT; index++) {
    const count = view.getUint16(at, true);
    if (compact ? count : (count && !BLOCK_LISTS[index])) fail('parameter lists not known');
    at += 2 + (compact ? 0 : count * (BLOCK_LISTS[index]?.size ?? 0));
  }
  const recordCount = view.getUint16(at, true);
  if (recordCount > 99) fail('parameter lists not known');
  const instanceAt = switchKind ? (compact ? 100 : 9) : easy600 ? 1 : compact ? 0 : 9;
  return { at, size, instanceAt, recordCount, easy600 };
}

// Registry entry (easy800 only), name table entry and default parameter record of a timing relay; existing entries stay as they are.
function addProjectBlockEntry(buf, net, number, compact, requested, kind = 'timer', part) {
  const counter = kind === 'counter', timeSwitch = kind in SWITCH_KINDS || kind === 'H' ? kind : null;
  const layout = scanProjectLayout(buf);
  const { src, view, fail, grids, stringEnd, readNameTable, listsEnd } = layout;
  const slot = Math.max(net, 1) - 1;
  const grid = grids.get(slot);
  if (!grid) fail('no grid for NET-ID ' + net);
  const out = src.slice();
  const data = new DataView(out.buffer);
  const edits = [];
  const { at, size, instanceAt, recordCount, easy600 } = blockParameterList(layout, net, compact, timeSwitch ?? counter);
  const readInstance = timeSwitch && compact ? place => view.getUint16(place, true) : place => view.getUint32(place, true);
  const existing = Array.from({ length: recordCount }, (_, n) => readInstance(at + 2 + n * size + instanceAt));
  const known = existing.indexOf(number);
  let mode = requested ?? 'on-delayed';
  if (known >= 0 && !compact && !counter && !timeSwitch) {
    const stored = Object.keys(TIMER_MODES).find(key => TIMER_MODES[key].mode === view.getUint32(at + 2 + known * size + 0x21, true));
    if (!stored) fail('this relay has a mode that is not supported yet');
    if (requested && requested !== stored) fail('this block number is used with another mode');
    mode = stored;
  } else if (known >= 0 && compact && !counter && !timeSwitch) {
    // the record of a compact relay keeps its mode (EASY600: byte 5, EASY500/700: dword 4); another mode cannot be asked for
    const value = easy600 ? src[at + 2 + known * size + 5] : view.getUint32(at + 2 + known * size + 4, true);
    const stored = Object.keys(TIMER_MODES).find(key => TIMER_MODES[key].mode === value);
    if (!stored) fail('this relay has a mode that is not supported yet');
    if (requested && requested !== stored) fail('this block number is used with another mode');
    mode = stored;
  }
  if (known < 0 && timeSwitch) {
    // a time switch record is inserted in the order of the numbers
    const record = defaultSwitchRecord(timeSwitch, number, easy600);
    if (record.length !== size) fail('bad default record');
    data.setUint16(at, recordCount + 1, true);
    edits.push({ at: at + 2 + existing.filter(item => item < number).length * size, remove: 0, insert: record });
  } else if (known < 0) {
    if (existing.some(item => item >= number)) fail('the number of a new block must be larger than the numbers in use');
    const record = Uint8Array.from((compact ? (easy600 ? EASY600_TIMER_RECORD : COMPACT_TIMER_RECORD) : counter ? DEFAULT_COUNTER_RECORD : scanDeviceRecords(layout, listsEnd).length === 2 ? NETWORK_TIMER_RECORD : DEFAULT_TIMER_RECORD).match(/../g), byte => parseInt(byte, 16));
    if (record.length !== size) fail('bad default record');
    const fields = new DataView(record.buffer);
    fields.setUint32(instanceAt, number, true);
    if (counter) { if (part === 'RE') record[29] = 1; if (part === 'OF') record[33] = 1; }
    if (!compact && !counter && TIMER_MODES[mode].mode) {
      fields.setUint32(0x21, TIMER_MODES[mode].mode, true);
      record[4] = 2;
    }
    // EASY600: the mode is the byte at offset 5
    if (easy600 && TIMER_MODES[mode].mode) record[5] = TIMER_MODES[mode].mode;
    if (compact && !easy600 && TIMER_MODES[mode].mode) {
      // EASY500/700: the mode is the dword at offset 4; the modes with a second time (5, 6, 7) also fill I2 (dword at 16, flag at 29)
      fields.setUint32(4, TIMER_MODES[mode].mode, true);
      if ([5, 6, 7].includes(TIMER_MODES[mode].mode)) { fields.setUint32(20, 0x87, true); record[29] = 1; }
    }
    data.setUint16(at, recordCount + 1, true);
    edits.push({ at: at + 2 + recordCount * size, remove: 0, insert: record });
  } else if (counter && (part === 'RE' || part === 'OF')) {
    out[at + 2 + known * size + (part === 'RE' ? 29 : 33)] = 1; // the reset input or the output is used
  }
  if (counter && !compact) {
    // easySoft marks every counter of a device with a second counter in byte 30
    const total = known < 0 ? recordCount + 1 : recordCount;
    if (total > 1) {
      for (let n = 0; n < recordCount; n++) out[at + 2 + n * size + 30] = 1;
      if (known < 0) edits[edits.length - 1].insert[30] = 1;
    }
  }
  // registry: the cells of row 257 (easy800)
  let registry = 0;
  if (!compact) {
    const blockClass = counter ? COUNTER_CLASS : timeSwitch ? SWITCH_KINDS[timeSwitch].cls : TIMER_MODES[mode].cls;
    const starts = [];
    for (let p = grid.start; p < grid.end; p = stringEnd(p) + 44) starts.push(p);
    const base = 10 * 257 - 1;
    const wordAt = (index, w) => { const cell = starts[index]; return cell + (stringEnd(cell) - cell) + 4 * w; };
    const get = (index, w) => view.getUint32(wordAt(index, w), true);
    let count = 0;
    while (base + count + 1 < starts.length - 2 && get(base + count + 1, 7)) {
      count++;
      if (get(base + count, 7) === blockClass && get(base + count, 8) === number) registry = count;
    }
    if (!registry) {
      if (count >= 15) fail('the block registry is full');
      registry = count + 1;
      data.setUint32(wordAt(base + registry, 7), blockClass, true);
      data.setUint32(wordAt(base + registry, 8), number, true);
      data.setUint32(wordAt(base + registry + 1, 0), registry, true);
    }
  }
  // name table: one empty entry per operand family of the block (family 8 for a timing relay)
  const table = readNameTable();
  const families = (counter ? COUNTER_FAMILIES : timeSwitch ? (compact ? [] : SWITCH_KINDS[timeSwitch].families) : [8]).filter(family => table && !table.entries.some(item => item.station === slot && item.code === ((number << 9) | family)));
  if (families.length) {
    const header = new Uint8Array(2);
    new DataView(header.buffer).setUint16(0, table.entries.length + families.length, true);
    edits.push({ at: table.countAt, remove: 2, insert: header, order: 0 });
    const text = e60CString('');
    const entry = new Uint8Array(families.length * (4 + text.length));
    families.forEach((family, index) => {
      const at = index * (4 + text.length);
      new DataView(entry.buffer).setUint16(at, slot, true);
      new DataView(entry.buffer).setUint16(at + 2, (number << 9) | family, true);
      entry.set(text, at + 4);
    });
    edits.push({ at: table.end, remove: 0, insert: entry, order: 2 });
  }
  return { buffer: e60ApplyEdits(out, edits), registry, mode };
}

// Time switches. EASY800: weekly (HW, 131 bytes) and yearly (HY, 131 bytes) switches with four channels each; EASY500/600/700: the weekly
// switch H (102 bytes). A channel of a weekly switch has two days, an on and an off time; a channel of a yearly switch an on and an off date.
// Days are Mon 0 … Sun 6 in this API; the files use Sun 0, Mon 1 … Sat 6 (EASY800) and Mon 1 … Sun 7 (EASY500/600/700).
const SWITCH_KINDS = { HW: { slot: 5, cls: 141, families: [141, 142], year: false }, HY: { slot: 6, cls: 139, families: [139, 140], year: true } };
const EASY600_COUNTER_SIZE = 9, COMPACT_SWITCH_SIZE = 102, EASY800_SWITCH_HEADER = { HW: 0xb0, HY: 0x8c };

function defaultSwitchRecord(kind, number, easy600) {
  if (kind === 'H') {
    const record = new Uint8Array(COMPACT_SWITCH_SIZE), fields = new DataView(record.buffer);
    for (let channel = 0; channel < 4; channel++) {
      const base = channel * 25;
      record[base] = easy600 ? 1 : 0;
      [0, -1, -1, 0, -1, -1].forEach((value, index) => fields.setInt32(base + 1 + 4 * index, value, true));
    }
    fields.setUint16(100, number, true);
    return record;
  }
  const record = new Uint8Array(131), fields = new DataView(record.buffer);
  record.set([EASY800_SWITCH_HEADER[kind], 0x7f, 7, 1]);
  fields.setUint32(9, number, true);
  for (let index = 0; index < 24; index++) fields.setInt32(29 + 4 * index, kind === 'HW' ? -1 : 0, true);
  record.set([1, 1, 1, 1, 1, 0], 125);
  return record;
}

function switchParameterContext(buf, net, kind, number) {
  const layout = scanProjectLayout(buf);
  const { src, view, fail, stringEnd, listsEnd } = layout;
  const compact = isCompactModel(new TextDecoder('utf-16le').decode(src.subarray(listsEnd + 12, stringEnd(listsEnd + 8))));
  if ((kind === 'H') !== compact) fail('this time switch does not exist in this device');
  const { at: listAt, size, instanceAt, recordCount, easy600 } = blockParameterList(layout, net, compact, kind);
  const readInstance = compact ? place => view.getUint16(place, true) : place => view.getUint32(place, true);
  const index = Array.from({ length: recordCount }, (_, n) => readInstance(listAt + 2 + n * size + instanceAt)).indexOf(number);
  return { layout, compact, easy600, size, listAt, recordCount, index, at: listAt + 2 + index * size };
}

const switchDay = (compact, value) => compact ? value - 1 : (value + 6) % 7;
const switchFileDay = (compact, day) => compact ? day + 1 : (day + 1) % 7;

// { family, kind, channels: [4 × (null | week: { days: [from, to], on: [h, m], off: [h, m] } | year: { on: {year, month, day}, off: {...} })], display: [4 × boolean] }
// A year is null when the file has no year ("--" in easySoft). A switch without a stored record (easySoft stores one when edited) is empty.
function readSwitchParameters(buf, net, kind, number) {
  const ctx = switchParameterContext(buf, net, kind, number);
  const { layout, at, compact } = ctx, { view, src } = layout;
  const family = compact ? (ctx.easy600 ? 'easy600' : 'compact') : 'easy800';
  const result = { family, kind, channels: [null, null, null, null], display: [true, true, true, true] };
  if (ctx.index < 0) return result;
  for (let channel = 0; channel < 4; channel++) {
    if (compact) {
      const base = at + channel * 25, value = index => view.getInt32(base + 1 + 4 * index, true);
      result.display[channel] = ctx.easy600 ? src[base] === 1 : src[base] === 0;
      if (value(0) !== 0) result.channels[channel] = { days: [switchDay(true, value(0)), switchDay(true, value(3))], on: [value(1), value(2)], off: [value(4), value(5)] };
    } else {
      const value = field => view.getInt32(at + 29 + 16 * field + 4 * channel, true);
      result.display[channel] = src[at + 126 + channel] === 1;
      if (kind === 'HW') {
        if (value(0) !== -1) result.channels[channel] = { days: [switchDay(false, value(0)), switchDay(false, value(3))], on: [value(1), value(2)], off: [value(4), value(5)] };
      } else if (value(1) !== 0) {
        result.channels[channel] = { on: { year: value(0) ? 2000 + value(0) : null, month: value(1), day: value(2) }, off: { year: value(3) ? 2000 + value(3) : null, month: value(4), day: value(5) } };
      }
    }
  }
  return result;
}

function setSwitchParameters(buf, net, kind, number, values) {
  let ctx = switchParameterContext(buf, net, kind, number);
  if (ctx.index < 0) {
    buf = addProjectBlockEntry(buf, net, number, ctx.compact, null, kind).buffer;
    ctx = switchParameterContext(buf, net, kind, number);
  }
  const current = readSwitchParameters(buf, net, kind, number);
  const { layout, compact, at } = ctx, { src, fail } = layout;
  const channels = values.channels ?? current.channels, display = values.display ?? current.display;
  const out = src.slice(), data = new DataView(out.buffer);
  const integer = (value, low, high) => { if (!Number.isInteger(value) || value < low || value > high) fail('value of the time switch outside its range'); return value; };
  for (let channel = 0; channel < 4; channel++) {
    const entry = channels[channel];
    let fields; // the six numbers of the channel in the order of the file
    if (kind === 'HY') {
      if (!entry) fields = [0, 0, 0, 0, 0, 0];
      else {
        const date = item => [item.year == null ? 0 : integer(item.year, 2000, 2099) - 2000, integer(item.month, 1, 12), integer(item.day, 1, 31)];
        fields = [...date(entry.on), ...date(entry.off)];
      }
    } else if (!entry) fields = compact ? [0, -1, -1, 0, -1, -1] : [-1, -1, -1, -1, -1, -1];
    else fields = [switchFileDay(compact, integer(entry.days[0], 0, 6)), integer(entry.on[0], 0, 23), integer(entry.on[1], 0, 59), switchFileDay(compact, integer(entry.days[1], 0, 6)), integer(entry.off[0], 0, 23), integer(entry.off[1], 0, 59)];
    if (compact) {
      const base = at + channel * 25;
      out[base] = (ctx.easy600 ? display[channel] : !display[channel]) ? 1 : 0;
      fields.forEach((value, index) => data.setInt32(base + 1 + 4 * index, value, true));
    } else {
      fields.forEach((value, index) => data.setInt32(at + 29 + 16 * index + 4 * channel, value, true));
      out[at + 126 + channel] = display[channel] ? 1 : 0;
    }
  }
  if (!compact && JSON.stringify([channels, display]) !== JSON.stringify([current.channels, current.display])) out[at + 8] = 1; // easySoft marks an edited record
  return out.buffer;
}

// Parameters of an existing timing relay: mode, time range, the two set values (constants) and the display of the
// parameters. A time is a whole number of the unit of its range: milliseconds (S), seconds (M:S) or minutes (H:M).
// easySoft stores it per family: EASY800 (record of 81 bytes) as that number, EASY500/700 (31 bytes) in steps of 10 ms for
// S, EASY600 (21 bytes) as two numbers (whole part and rest: seconds and 10 ms, minutes and seconds, hours and minutes).
const TIMER_RANGES = ['S', 'MS', 'HM'];
const TIMER_SECOND_TIME_MODES = [5, 6, 7];
const TIME_CONSTANT = 0x87;

// Markers of the operands that an easy800 block takes as set values (as in the selection lists of easySoft) and the highest number that is offered.
const EASY800_OPERANDS = { MB: 0x88, MW: 0x89, MD: 0x8a, AR: 0x170, BV: 0x171, C: 0x172, CF: 0x173, CH: 0x174, CI: 0x175, DB: 0x176, T: 0x177, DC: 0xec, FT: 0xb7, GT: 0x116, LS: 0xc5, NC: 0xd2, OT: 0x9a, VC: 0xbd, MX: 0x16f, PO: 0x161, TB: 0x14d };
const EASY800_OUTPUT_OPERANDS = ['MB', 'MW', 'MD'];
const easy800OperandMax = name => EASY800_OUTPUT_OPERANDS.includes(name) ? 96 : { CF: 4, CH: 4, CI: 2, OT: 4, PO: 2 }[name] ?? 32;

// An operand field of a record (32-bit marker, 32-bit number): { operand, number }, or null when the field is empty.
function readEasy800Operand(view, at) {
  const marker = view.getUint32(at, true), name = Object.keys(EASY800_OPERANDS).find(key => EASY800_OPERANDS[key] === marker);
  return name ? { operand: name, number: view.getUint32(at + 4, true) } : null;
}

function checkEasy800Operand(slot, fail, outputOnly = false) {
  if (!slot || !(slot.operand in EASY800_OPERANDS) || (outputOnly && !EASY800_OUTPUT_OPERANDS.includes(slot.operand))) fail('this operand cannot be used here');
  if (!Number.isInteger(slot.number) || slot.number < 1 || slot.number > easy800OperandMax(slot.operand)) fail('operand number outside the range of the device');
}

// The counter relays of the compact devices (EASY500/700: 21 bytes, EASY600: 9 bytes) follow the list of the timing relays directly.
function compactCounterList(layout, net) {
  const timers = blockParameterList(layout, net, true, false);
  const at = timers.at + 2 + timers.recordCount * timers.size;
  const recordCount = layout.view.getUint16(at, true);
  if (recordCount > 99) layout.fail('parameter lists not known');
  return { at, size: timers.easy600 ? EASY600_COUNTER_SIZE : 21, instanceAt: timers.easy600 ? 5 : 0, recordCount, easy600: timers.easy600 };
}

// A counter of a compact device without stored parameters (easySoft stores a record when a value was edited) has index -1.
function timerParameterContext(buf, net, number, counter = false) {
  const layout = scanProjectLayout(buf);
  const { src, view, fail, stringEnd, listsEnd } = layout;
  const compact = isCompactModel(new TextDecoder('utf-16le').decode(src.subarray(listsEnd + 12, stringEnd(listsEnd + 8))));
  const list = counter && compact ? compactCounterList(layout, net) : blockParameterList(layout, net, compact, counter);
  const { at, size, instanceAt, recordCount, easy600 } = list;
  const index = Array.from({ length: recordCount }, (_, n) => view.getUint32(at + 2 + n * size + instanceAt, true)).indexOf(number);
  if (index < 0 && !(counter && compact)) fail(counter ? 'no parameters for this counter' : 'no parameters for this timing relay');
  return { layout, compact, easy600, size, instanceAt, recordCount, listAt: at, index, at: at + 2 + index * size };
}

// Largest value of a range (EASY800 up to 999.995 s; the other families are limited to what was tested: 99.99 s)
function timerLimit(family, range) {
  return range === 'S' ? (family === 'easy800' ? 999995 : 99990) : 5999;
}

function timerFamily(ctx) { return ctx.easy600 ? 'easy600' : ctx.compact ? 'compact' : 'easy800'; }

function readTimerParameters(buf, net, number) {
  const ctx = timerParameterContext(buf, net, number);
  const { layout, at } = ctx, { view, src } = layout, family = timerFamily(ctx);
  const u32 = offset => view.getUint32(at + offset, true);
  let modeValue, base, display, i1 = null, i2 = null, i1Operand = null, i2Operand = null;
  if (family === 'easy600') {
    modeValue = src[at + 5]; base = u32(9); display = src[at] === 1;
    const major = u32(13), minor = u32(17);
    i1 = base === 0 ? major * 1000 + minor * 10 : major * 60 + minor;
  } else {
    const start = family === 'easy800' ? 0x21 : 4;
    const at1 = family === 'easy800' ? 0x29 : 12, at2 = family === 'easy800' ? 0x35 : 20;
    modeValue = u32(start); base = u32(start + 4);
    const scale = base === 0 && family === 'compact' ? 10 : 1;
    display = family === 'easy800' ? src[at + 0x4d] === 1 : src[at + 30] === 0;
    if (u32(at1) === TIME_CONSTANT) i1 = u32(at1 + 4) * scale;
    if (u32(at2) === TIME_CONSTANT) i2 = u32(at2 + 4) * scale;
    if (family === 'easy800') { i1Operand = readEasy800Operand(view, at + at1); i2Operand = readEasy800Operand(view, at + at2); }
    else {
      const source = fieldAt => { const name = Object.keys(COMPACT_TIMER_SOURCES).find(key => COMPACT_TIMER_SOURCES[key] === u32(fieldAt)); return name ? { operand: name, number: u32(fieldAt + 4) } : null; };
      i1Operand = source(at1); i2Operand = source(at2);
    }
  }
  const mode = Object.keys(TIMER_MODES).find(key => TIMER_MODES[key].mode === modeValue);
  return { mode, base: TIMER_RANGES[base], i1, i2, i1Operand, i2Operand, display, family };
}

function setTimerParameters(buf, net, number, values) {
  const ctx = timerParameterContext(buf, net, number);
  const { layout, compact, easy600, at } = ctx, { src, fail, grids, stringEnd } = layout, family = timerFamily(ctx);
  const current = readTimerParameters(buf, net, number);
  const mode = values.mode ?? current.mode;
  const range = values.base ?? current.base;
  if (!TIMER_MODES[mode]) fail('this relay has a mode that is not supported yet');
  if (!TIMER_RANGES.includes(range)) fail('unknown time range');
  if (compact && TIMER_MODES[mode].mode > (easy600 ? 5 : 7)) fail('this mode does not exist in this device type');
  const twoTimes = TIMER_SECOND_TIME_MODES.includes(TIMER_MODES[mode].mode) && !easy600;
  // a set value is a time (constant) or an operand { operand, number }; an unused I2 follows the kind of I1
  const isOperand = slot => slot !== null && typeof slot === 'object';
  const i1 = values.i1 ?? current.i1 ?? current.i1Operand;
  const i2 = twoTimes ? (values.i2 ?? current.i2 ?? current.i2Operand ?? 0) : (isOperand(i1) ? null : 0);
  if (i1 === null || i1 === undefined) fail('the set value of this relay is not a constant: give a value');
  if (family !== 'easy800' && family !== 'compact' && (isOperand(i1) || isOperand(i2))) fail('operands as set values can only be set in easy700 and easy800 devices');
  const step = range === 'S' ? (family === 'easy800' ? 5 : 10) : 1, limit = timerLimit(family, range);
  for (const value of twoTimes ? [i1, i2] : [i1]) {
    if (isOperand(value) && family === 'compact') {
      if (!(value.operand in COMPACT_TIMER_SOURCES)) fail('this operand cannot be used here');
      if (!Number.isInteger(value.number) || value.number < 1 || value.number > 16) fail('operand number outside the range of the device');
      continue;
    }
    if (isOperand(value)) { checkEasy800Operand(value, fail); continue; }
    if (!Number.isInteger(value) || value < 0 || value > limit || value % step) fail('time outside the range of the device');
  }
  const out = src.slice();
  const data = new DataView(out.buffer);
  const baseValue = TIMER_RANGES.indexOf(range);
  const display = values.display ?? current.display;
  if (easy600) {
    out[at] = display ? 1 : 0;
    out[at + 5] = TIMER_MODES[mode].mode;
    data.setUint32(at + 9, baseValue, true);
    const parts = range === 'S' ? [Math.floor(i1 / 1000), (i1 % 1000) / 10] : [Math.floor(i1 / 60), i1 % 60];
    data.setUint32(at + 13, parts[0], true);
    data.setUint32(at + 17, parts[1], true);
  } else if (compact) {
    const scale = range === 'S' ? 10 : 1;
    data.setUint32(at + 4, TIMER_MODES[mode].mode, true);
    data.setUint32(at + 8, baseValue, true);
    // a constant is the marker 0x87 with the time and flag 1; a counter or timing relay is its operand type with the number and flag 0
    const putInput = (fieldAt, flagAt, slot) => {
      const constant = slot !== null && !isOperand(slot);
      data.setUint32(at + fieldAt, slot === null ? 0 : constant ? TIME_CONSTANT : COMPACT_TIMER_SOURCES[slot.operand], true);
      data.setUint32(at + fieldAt + 4, slot === null ? 0 : constant ? slot / scale : slot.number, true);
      out[at + flagAt] = constant ? 1 : 0;
    };
    putInput(12, 28, i1); putInput(20, 29, twoTimes ? i2 : null);
    out[at + 30] = display ? 0 : 1;
  } else {
    data.setUint32(at + 0x21, TIMER_MODES[mode].mode, true);
    data.setUint32(at + 0x25, baseValue, true);
    // a constant is marker 0x87 with the time and flag 1; an operand is its marker with the number and flag 0; an empty field is zero
    const putInput = (fieldAt, flagAt, slot) => {
      const constant = slot !== null && !isOperand(slot);
      data.setUint32(at + fieldAt, slot === null ? 0 : constant ? TIME_CONSTANT : EASY800_OPERANDS[slot.operand], true);
      data.setUint32(at + fieldAt + 4, slot === null ? 0 : constant ? slot : slot.number, true);
      out[at + flagAt] = constant ? 1 : 0;
    };
    putInput(0x29, 0x4f, i1); putInput(0x35, 0x50, i2);
    out[at + 0x4d] = display ? 1 : 0;
    // easySoft marks a record whose times, operands or display were edited (not one whose mode only changed)
    const changedSlot = (given, currentTime, currentOperand) => given !== undefined && JSON.stringify(given) !== JSON.stringify(currentTime ?? currentOperand);
    if (values.base !== undefined && values.base !== current.base || changedSlot(values.i1, current.i1, current.i1Operand) || changedSlot(values.i2, current.i2, current.i2Operand) || values.display !== undefined && values.display !== current.display) out[at + 8] = 1;
    if (mode !== current.mode) {
      // another mode is another block class: the registry entry and the operand types of the cells follow
      const from = TIMER_MODES[current.mode].cls, to = TIMER_MODES[mode].cls;
      const grid = grids.get(Math.max(net, 1) - 1);
      if (!grid) fail('no grid for NET-ID ' + net);
      const starts = [];
      for (let p = grid.start; p < grid.end; p = stringEnd(p) + 44) starts.push(p);
      const wordAt = (cell, w) => cell + (stringEnd(cell) - cell) + 4 * w;
      for (const cell of starts) {
        const type = data.getUint32(wordAt(cell, 7), true);
        if (type > from && type <= from + 4 && data.getUint32(wordAt(cell, 8), true) === number) data.setUint32(wordAt(cell, 7), type - from + to, true);
      }
      const base = 10 * 257 - 1;
      for (let count = 1; base + count < starts.length - 2; count++) {
        const cell = starts[base + count];
        if (!data.getUint32(wordAt(cell, 7), true)) break;
        if (data.getUint32(wordAt(cell, 7), true) === from && data.getUint32(wordAt(cell, 8), true) === number) data.setUint32(wordAt(cell, 7), to, true);
      }
    }
  }
  return out.buffer;
}

// Counter relay of an easy800 device: the four operand fields SH, SL, SV (inputs) and QV (output) at the record offsets 42, 54, 66 and 78 and the parameter display at size − 2.
const COUNTER_FIELDS = { sh: 42, sl: 54, sv: 66, qv: 78 };

function readCounterParameters(buf, net, number) {
  const ctx = timerParameterContext(buf, net, number, true);
  const { layout, at, size } = ctx, { view, src } = layout;
  if (ctx.compact) {
    // one set value (0 to 9999, a constant) and the parameter display; without a stored record the defaults apply
    const family = ctx.easy600 ? 'easy600' : 'compact';
    if (ctx.index < 0) return { family, value: 0, source: null, display: true };
    if (ctx.easy600) return { family, value: view.getUint32(at + 1, true), source: null, display: src[at] === 1 };
    // EASY500/700: the set value is a constant or the current value of a counter (C) or timing relay (T): marker at offset 8, value or number at offset 12
    const marker = view.getUint32(at + 8, true), name = Object.keys(COMPACT_TIMER_SOURCES).find(key => COMPACT_TIMER_SOURCES[key] === marker);
    return { family, value: name ? null : view.getUint32(at + 12, true), source: name ? { operand: name, number: view.getUint32(at + 12, true) } : null, display: src[at + 20] === 0 };
  }
  const result = { family: 'easy800', display: src[at + size - 2] === 1 };
  for (const [key, offset] of Object.entries(COUNTER_FIELDS)) result[key] = readEasy800Operand(view, at + offset);
  return result;
}

// values: { sh, sl, sv, qv (each { operand, number } or null), display }; fields that are left out keep their value
function setCounterParameters(buf, net, number, values) {
  const ctx = timerParameterContext(buf, net, number, true);
  const { layout, at, size } = ctx;
  const { src, fail } = layout;
  const current = readCounterParameters(buf, net, number);
  if (ctx.compact) {
    const source = values.source !== undefined ? values.source : values.value !== undefined ? null : current.source;
    const value = values.value ?? current.value ?? 0, display = values.display ?? current.display;
    if (source) {
      if (ctx.easy600) fail('operands as set values can only be set in easy700 and easy800 devices');
      if (!(source.operand in COMPACT_TIMER_SOURCES) || !Number.isInteger(source.number) || source.number < 1 || source.number > 16) fail('this operand cannot be used here');
    } else if (!Number.isInteger(value) || value < 0 || value > 9999) fail('set value outside the range of the device');
    const record = new Uint8Array(size), fields = new DataView(record.buffer);
    if (ctx.easy600) { record[0] = display ? 1 : 0; fields.setUint32(1, value, true); fields.setUint32(5, number, true); }
    else { fields.setUint32(0, number, true); fields.setUint32(8, source ? COMPACT_TIMER_SOURCES[source.operand] : TIME_CONSTANT, true); fields.setUint32(12, source ? source.number : value, true); record[20] = display ? 0 : 1; }
    const out = src.slice();
    if (ctx.index >= 0) { out.set(record, at); return out.buffer; }
    // a counter without stored parameters gets a record, in the order of the numbers
    const before = Array.from({ length: ctx.recordCount }, (_, n) => layout.view.getUint32(ctx.listAt + 2 + n * size + ctx.instanceAt, true)).filter(item => item < number).length;
    new DataView(out.buffer).setUint16(ctx.listAt, ctx.recordCount + 1, true);
    return e60ApplyEdits(out, [{ at: ctx.listAt + 2 + before * size, remove: 0, insert: record }]);
  }
  const out = src.slice();
  const data = new DataView(out.buffer);
  let changed = values.display !== undefined && values.display !== current.display;
  for (const [key, offset] of Object.entries(COUNTER_FIELDS)) {
    const slot = values[key] === undefined ? current[key] : values[key];
    if (slot !== null) checkEasy800Operand(slot, fail, key === 'qv');
    if (JSON.stringify(slot) !== JSON.stringify(current[key])) changed = true;
    data.setUint32(at + offset, slot === null ? 0 : EASY800_OPERANDS[slot.operand], true);
    data.setUint32(at + offset + 4, slot === null ? 0 : slot.number, true);
  }
  out[at + size - 2] = (values.display ?? current.display) ? 1 : 0;
  // easySoft marks an edited record with byte 8 and clears byte 29
  if (changed) { out[at + 8] = 1; out[at + 29] = 0; }
  return out.buffer;
}

// Inserts blank rows before `row` (count > 0) or deletes -count rows from `row` on (count < 0) in the circuit of a
// station. The rows behind move with their cells and comments. A vertical bus that crosses an insertion point continues
// through the new rows. The last rows of the grid must be free for an insertion; a deletion must not remove the first
// row of a bus whose lower rows stay (delete the whole rung instead), and a bus that ended in the deleted rows ends at
// the row above.
function shiftProjectRows(buf, net, row, count) {
  const { src, view, fail, grids, stringEnd, listsEnd } = scanProjectLayout(buf);
  const slot = Math.max(net, 1) - 1;
  const grid = grids.get(slot);
  if (!grid) fail('no grid for NET-ID ' + net);
  const compact = isCompactModel(new TextDecoder('utf-16le').decode(src.subarray(listsEnd + 12, stringEnd(listsEnd + 8))));
  const columns = compact ? 7 : 9, rows = compact ? 128 : 256;
  if (!Number.isInteger(row) || !Number.isInteger(count) || !count) fail('bad row change');
  const n = Math.abs(count);
  if (row < 1 || row + (count > 0 ? n - 1 : 0) > rows || (count < 0 && row + n - 1 > rows)) fail('rows outside the circuit');
  const starts = [];
  for (let p = grid.start; p < grid.end; p = stringEnd(p) + 44) starts.push(p);
  const rowStart = r => starts[10 * r - 1];
  const cellWord = (r, c, index) => { const cell = starts[10 * r - 1 + c]; return view.getUint32(cell + (stringEnd(cell) - cell) + 4 * index, true); };
  const blankCell = (r, c) => {
    const cell = starts[10 * r - 1 + c];
    return stringEnd(cell) - cell === 4 && [0, 1, 2, 3, 4, 5, 6, 7, 9, 10].every(index => cellWord(r, c, index) === 0);
  };
  const blankRow = r => Array.from({ length: 10 }, (_, c) => c).every(c => blankCell(r, c));
  // the vertical links between the rows above and below the change
  const above = row - 1, below = count > 0 ? row : row + n;
  const links = Array.from({ length: columns }, (_, c) => [above >= 1 && cellWord(above, c, 3) !== 0, below <= rows && cellWord(below, c, 2) !== 0]);

  const parts = [src.subarray(0, rowStart(row))];
  if (count > 0) {
    if (row > rows - n + 1) fail('no free rows left');
    for (let r = rows - n + 1; r <= rows; r++) if (!blankRow(r)) fail('no free rows left');
    parts.push(src.subarray(rowStart(rows - n + 1), rowStart(rows + 1)), src.subarray(rowStart(row), rowStart(rows - n + 1)));
  } else {
    if (links.some(([upper, lower]) => !upper && lower)) fail('the rows start a branch of the rung; delete the whole rung');
    let template = null;
    for (let r = rows; r >= 1 && !template; r--) {
      for (let c = 0; c < 10 && !template; c++) {
        const cell = starts[10 * r - 1 + c];
        if (blankCell(r, c)) template = src.slice(cell, cell + 48);
      }
    }
    if (!template) fail('no blank cell to copy');
    new DataView(template.buffer).setUint32(36, 1, true);
    parts.push(src.subarray(rowStart(row + n), rowStart(rows + 1)));
    for (let i = 0; i < 10 * n; i++) parts.push(template);
  }
  parts.push(src.subarray(rowStart(rows + 1)));
  const moved = new Uint8Array(parts.reduce((sum, part) => sum + part.length, 0));
  parts.reduce((at, part) => { moved.set(part, at); return at + part.length; }, 0);

  const next = scanProjectLayout(moved.buffer);
  const out = moved.slice();
  const view2 = new DataView(out.buffer);
  const starts2 = [];
  for (let p = next.grids.get(slot).start; p < next.grids.get(slot).end; p = next.stringEnd(p) + 44) starts2.push(p);
  const setWord = (r, c, index, value) => { const cell = starts2[10 * r - 1 + c]; view2.setUint32(cell + (next.stringEnd(cell) - cell) + 4 * index, value, true); };
  links.forEach(([upper, lower], c) => {
    if (count > 0 && upper && lower) {
      for (let r = row; r < row + n; r++) { setWord(r, c, 2, 1); setWord(r, c, 3, 1); }
    } else if (count < 0 && upper && !lower) setWord(above, c, 3, 0);
  });

  // The comments of the station follow their rows; those of deleted rows disappear.
  const edits = [];
  for (const entry of next.lists[slot]) {
    if (!entry.flag || entry.row < row) continue;
    const end = next.stringEnd(entry.at + 4);
    if (count > 0 && entry.row + n > rows) fail('a comment would leave the circuit');
    if (count < 0 && entry.row < row + n) { edits.push({ at: entry.at, remove: end + 32 - entry.at, insert: new Uint8Array(4) }); continue; }
    const frame = [0, 1, 2, 3].map(i => view2.getUint32(end + 4 * i, true));
    const pitch = frame[3] - frame[1] === 33 ? 126 : 78, base = pitch === 126 ? 36 : 22;
    if (frame[1] !== base + pitch * entry.row) fail('a comment frame has an unknown scale');
    view2.setUint32(end + 4, frame[1] + pitch * count, true);
    view2.setUint32(end + 12, frame[3] + pitch * count, true);
    view2.setUint32(end + 28, entry.row + count, true);
  }
  return e60ApplyEdits(out, edits);
}

// Adds a contact in parallel to the contact at (row, col): a row is inserted below, the contact goes into it and the
// wire cells on both sides of the original contact (the rail on the left for column A) are joined to it. A bus that
// already runs through these columns continues through the new row. The cells beside the contact must be wires.
function addProjectBranch(buf, net, row, col, operand) {
  const { src, view, fail, grids, stringEnd, listsEnd } = scanProjectLayout(buf);
  const grid = grids.get(Math.max(net, 1) - 1);
  if (!grid) fail('no grid for NET-ID ' + net);
  const compact = isCompactModel(new TextDecoder('utf-16le').decode(src.subarray(listsEnd + 12, stringEnd(listsEnd + 8))));
  const columns = compact ? 7 : 9;
  const starts = [];
  for (let p = grid.start; p < grid.end; p = stringEnd(p) + 44) starts.push(p);
  const word = (r, c, index) => { const cell = starts[10 * r - 1 + c]; return view.getUint32(cell + (stringEnd(cell) - cell) + 4 * index, true); };
  if (col < 0 || col >= columns - 1 || !word(row, col, 7)) fail('a branch needs a contact');
  const left = col - 1, right = col + 1;
  if (right >= columns - 1) fail('no wire cell right of the contact');
  const wire = (c, flag) => !word(row, c, 7) && word(row, c, flag);
  if (!wire(right, 4) || (left >= 0 && !wire(left, 5))) fail('the contact has no wire cells beside it');
  let out = shiftProjectRows(buf, net, row + 1, 1);
  const wires = (r, c, flags) => { out = editProjectOperand(out, net, r, c, undefined, { wires: flags }); };
  wires(row, right, { down: 1 });
  wires(row + 1, right, { up: 1, left: 1 });
  if (left >= 0) { wires(row, left, { down: 1 }); wires(row + 1, left, { up: 1, right: 1 }); }
  return editProjectOperand(out, net, row + 1, col, operand, { place: true });
}

// Sets the comment of a row: a new text replaces the old one (its frame and style stay), an empty text removes the
// annotation, a row without a comment gets one in the first free entry of the annotation list.
function setProjectComment(buf, net, row, text) {
  const { src, fail, grids, lists, stringEnd, listsEnd } = scanProjectLayout(buf);
  const slot = Math.max(net, 1) - 1;
  if (!grids.get(slot)) fail('no grid for NET-ID ' + net);
  const compact = isCompactModel(new TextDecoder('utf-16le').decode(src.subarray(listsEnd + 12, stringEnd(listsEnd + 8))));
  const out = src.slice();
  const list = lists[slot];
  const existing = list.find(entry => entry.flag && entry.row === row);
  const edits = [];
  if (existing) {
    const end = stringEnd(existing.at + 4);
    if (text) edits.push({ at: existing.at + 4, remove: end - existing.at - 4, insert: e60CString(text) });
    else edits.push({ at: existing.at, remove: end + 32 - existing.at, insert: new Uint8Array(4) });
  } else if (text) {
    const entry = list.find(item => !item.flag);
    if (!entry) fail('annotation list is full');
    const string = e60CString(text);
    const bytes = new Uint8Array(4 + string.length + 32);
    const data = new DataView(bytes.buffer);
    data.setUint32(0, 1, true);
    bytes.set(string, 4);
    const frameTop = 100 + 78 * (row - 1);
    [compact ? 31 : 36, frameTop, compact ? 573 : 734, frameTop + 21, 0, 0, 0, row].forEach((value, i) => data.setUint32(4 + string.length + 4 * i, value, true));
    edits.push({ at: entry.at, remove: 4, insert: bytes });
  }
  return e60ApplyEdits(out, edits);
}

let selectedProjectDevice = null;
let configuredDevices = [];
let savedOperandNames = {};
const discoveredStationsByFolder = new Map();
// the NET-ID tabs of the display view follow the known stations (they arrive after the page has loaded)
let displayNetChanged = false;
function stationsChanged() {
  const view = document.getElementById('display-view');
  if (view && !view.hidden) {
    displayNetChanged = false;
    renderNetTabs(false);
    // the station that was shown does not exist on this PLC: show the one the tabs jumped to
    if (displayNetChanged) startDisplayPage();
    // the peer tabs of the network bit pages (RN, SN) follow the stations as well
    else if (BIT_PAGES[displayPage]?.peers) startDisplayPage();
  }
}
const readOperands = new Map();
let readingProjectMarkers = false;
let markerNamesRequest = 0;

function setProjectReadBusy(busy) {
  readingProjectMarkers = busy;
  updateReadButtons();
}

async function readProjectMarkers(device) {
  if (readingProjectMarkers) return;

  const net = device.net;
  const obj = mkNum('mk-obj');
  const folder = cfg.folder;
  const revision = ++markerReadRevision;
  const hint = document.getElementById('mk-hint');
  const isCurrent = () => revision === markerReadRevision && cfg.folder === folder && mkNum('mk-obj') === obj;
  readOperands.delete(net);
  showProjectDevice(device);
  setProjectReadBusy(true);
  hint.textContent = t('Reading ...');
  try {
    const values = await fetchObjectValues(base(), net, obj);
    if (!isCurrent()) return;
    readOperands.set(net, values);
    if (selectedProjectDevice?.net === net) renderSelectedOperands();
  } catch (error) {
    if (isCurrent() && selectedProjectDevice?.net === net) hint.textContent = t('Not readable') + ': ' + error.message;
  } finally {
    setProjectReadBusy(false);
  }
}

function highlightProjectDevice() {
  const rows = document.getElementById('mk-device-rows').rows;
  for (const row of rows) {
    const selected = Number(row.dataset.net) === selectedProjectDevice?.net;
    row.toggleAttribute('data-selected', selected);
    row.querySelector('button').setAttribute('aria-pressed', String(selected));
  }
}

function labelsByStation(obj, saved = savedOperandNames) {
  const labels = new Map();
  for (const [key, name] of Object.entries(saved)) {
    const parts = /^([0-8])\.(\d+)\.([1-9]\d{0,3})$/.exec(key);
    if (!parts) continue;
    const [, net, type, index] = parts.map(Number);
    if (type !== obj && !(obj === 18 && type === 0) && !(obj === 19 && type === 1)) continue;
    if (!labels.has(net)) labels.set(net, new Map());
    if (type === obj || !labels.get(net).has(index)) labels.get(net).set(index, name);
  }
  return labels;
}

function renderSelectedOperands() {
  const list = document.getElementById('marker-list');
  const hint = document.getElementById('mk-hint');
  if (!selectedProjectDevice) {
    list.replaceChildren();
    hint.textContent = '';
    document.getElementById('mk-hidden').textContent = '';
    return;
  }
  const net = selectedProjectDevice.net;
  const obj = mkNum('mk-obj');
  const names = labelsByStation(obj).get(net) || new Map();
  const values = readOperands.get(net);
  const markers = new Map([...names].map(([index, name]) => [index, { index, name, value: null }]));
  for (const value of values || []) {
    markers.set(value.index, { ...value, name: names.get(value.index) ?? (value.name || '') });
  }
  renderMarkers({ markers: [...markers.values()].sort((a, b) => a.index - b.index) }, net, obj);
  hint.textContent = values?.length ? t('Current values for NET-ID {0}', net)
    : t('{0} saved labels', names.size);
}

function rememberExplorer(key, value) {
  try { localStorage.setItem('plcdock-explorer-' + key, String(value)); } catch (error) { /* a convenience only */ }
}

function rememberedExplorer(key) {
  try { return localStorage.getItem('plcdock-explorer-' + key); } catch (error) { return null; }
}

function showProjectDevice(device) {
  rememberExplorer('net', device.net);
  selectedProjectDevice = device;
  highlightProjectDevice();
  renderSelectedOperands();
  if (document.getElementById('explorer-panel').classList.contains('plan')) renderPlan();
}

function renderProjectDevices(preferredNet = selectedProjectDevice?.net ?? Number(rememberedExplorer('net') ?? NaN)) {
  // The Labels column follows the chosen object type of the list (markers by default); beside the circuit diagram it
  // counts every saved name of the station, because the diagram shows operands of all types.
  const labels = labelsByStation(mkNum('mk-obj'));
  const labelCount = new Map();
  if (document.getElementById('explorer-panel').classList.contains('plan')) {
    for (const key of Object.keys(savedOperandNames)) {
      const match = /^([0-8])\.\d+\.\d+$/.exec(key);
      if (match) labelCount.set(+match[1], (labelCount.get(+match[1]) || 0) + 1);
    }
  } else {
    for (const [net, names] of labels) labelCount.set(net, names.size);
  }
  const groups = new Map(configuredDevices.map(device => [device.net, device]));
  if (!configuredDevices.length) {
    for (const key of Object.keys(savedOperandNames)) {
      const match = /^([0-8])\.\d+\.\d+$/.exec(key);
      if (match) groups.set(+match[1], { net: +match[1] });
    }
  }
  const known = knownStationIds();
  for (const net of known) if (!groups.has(net)) groups.set(net, { net });
  if (known.filter(net => net > 0).length >= 2) groups.delete(0);
  const devices = [...groups.values()].sort((a, b) => a.net - b.net);
  const rows = document.getElementById('mk-device-rows');
  rows.replaceChildren();
  for (const device of devices) {
    const row = rows.insertRow();
    row.dataset.net = device.net;
    const select = document.createElement('button');
    select.type = 'button';
    select.className = 'btn';
    select.textContent = device.net;
    select.setAttribute('aria-label', ['NET-ID ' + device.net, device.name].filter(Boolean).join(' · '));
    row.addEventListener('click', () => showProjectDevice(device));
    row.insertCell().append(select);
    row.insertCell().textContent = device.name || '—';
    row.insertCell().textContent = device.model || '—';
    row.insertCell().textContent = labelCount.get(device.net) || 0;
    const read = document.createElement('button');
    read.type = 'button';
    read.className = 'btn mk-read-values';
    read.textContent = t('Read values');
    read.setAttribute('aria-label', read.textContent + ' · NET-ID ' + device.net);
    read.disabled = readingProjectMarkers || planLive;
    read.addEventListener('click', event => {
      event.stopPropagation();
      return readProjectMarkers(device);
    });
    row.insertCell().append(read);
  }
  document.getElementById('mk-devices').hidden = !devices.length;
  selectedProjectDevice = devices.find(device => device.net === preferredNet) || devices[0] || null;
  highlightProjectDevice();
  renderSelectedOperands();
}

function showProjectButtons() {
  document.getElementById('mk-reprocess').hidden = !projectMeta;
  const exportButton = document.getElementById('mk-export');
  exportButton.hidden = !projectMeta;
  exportButton.title = projectMeta ? t('Project file: {0}', projectMeta.name) : '';
}

function showSavedMarkerNames(names, devices = [], actions = {}, project = null) {
  savedActions = actions || {};
  projectMeta = project;
  showProjectButtons();
  if (project) ensureMirror(cfg.folder || '', project);
  savedOperandNames = names;
  configuredDevices = devices;
  readOperands.clear();
  renderProjectDevices();
}

async function loadMarkerNames() {
  const request = ++markerNamesRequest;
  loadingStationInventory = request;
  updateStationScanButtons();
  markerReadRevision++;
  const folder = cfg.folder;
  const hint = document.getElementById('mk-hint');
  const isCurrent = () => request === markerNamesRequest && folder === cfg.folder;
  const cached = markerCaches[folder || ''];
  showSavedMarkerNames(cached?.names || {}, cached?.devices || [], cached?.actions || {}, cached?.project || null);
  hint.textContent = t('Loading marker names ...');
  try {
    const response = await apiFetch(cfg.url + '/internal/markers/names?folder=' + encodeURIComponent(folder),
      { signal: AbortSignal.timeout(6000) });
    const result = await response.json();
    if (!isCurrent()) return;
    if (!response.ok || !result.ok) throw new Error(result.error || response.status);
    hint.textContent = t('No saved marker names');
    discoveredStationsByFolder.set(folder, new Set(result.stations || []));
    stationsChanged();
    showSavedMarkerNames(result.names, result.devices, result.actions, result.project);
    markerCaches[folder || ''] = { names: result.names || {}, devices: result.devices || [], actions: result.actions || {}, project: result.project || null };
    if (document.getElementById('explorer-panel').classList.contains('plan')) loadPlan();
  } catch (error) {
    if (isCurrent()) hint.textContent = t('Could not load marker names') + ': ' + error.message;
  } finally {
    if (loadingStationInventory === request) {
      loadingStationInventory = 0;
      updateStationScanButtons();
    }
  }
}

async function loadProject(file, upload = true) {
  if (!file) return;
  const request = ++markerNamesRequest;
  markerReadRevision++;
  const folder = cfg.folder;
  const hint = document.getElementById('mk-hint');
  const isCurrent = () => request === markerNamesRequest && folder === cfg.folder;
  const fileInput = document.getElementById('mk-file');
  fileInput.disabled = true;
  hint.textContent = t('Importing marker names ...');
  try {
    const project = parseProject(await file.arrayBuffer(), await loadDeviceTable());
    if (!isCurrent()) return;
    if (!project) {
      hint.textContent = t('No readable easySoft comment table');
      return;
    }
    if (!project.devices.length && !project.configuredDevices.length && !project.comments.length) {
      hint.textContent = t('No marker labels in the easySoft comment table');
      return;
    }

    const names = { ...project.operandNames };
    for (const { net, labels } of project.devices) {
      for (const [index, label] of labels) names[net + '.4.' + index] = label;
    }
    const payload = { names, devices: project.configuredDevices, comments: project.comments,
      derivedActions: project.derivedActions };
    const response = await apiFetch(cfg.url + '/internal/markers?folder=' + encodeURIComponent(folder), {
      method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(payload),
      signal: AbortSignal.timeout(6000),
    });
    const result = await response.json();
    if (!isCurrent()) return;
    if (!response.ok || !result.ok) throw new Error(result.error || response.status);
    discoveredStationsByFolder.set(folder, new Set(result.stations || []));
    stationsChanged();
    let stored = projectMeta;
    let storeFailure = '';
    if (upload) {
      try {
        const sent = await apiFetch(cfg.url + '/internal/project?folder=' + encodeURIComponent(folder)
          + '&name=' + encodeURIComponent(file.name), {
          method: 'PUT', headers: { 'Content-Type': 'application/octet-stream' }, body: file,
          signal: AbortSignal.timeout(20000),
        });
        const answer = await sent.json();
        if (!sent.ok || !answer.ok) throw new Error(answer.error || sent.status);
        stored = answer.project;
      } catch (error) {
        storeFailure = t('Could not store the project file') + ': ' + error.message;
      }
    }
    if (!isCurrent()) return;
    showSavedMarkerNames(result.names, result.devices, result.actions, stored);
    markerCaches[folder || ''] = { names: result.names || {}, devices: result.devices || [], actions: result.actions || {}, project: stored };
    const importStatus = project.commentsReadable
      ? t('{0} operand names imported', Object.keys(names).length)
      : t('No readable easySoft comment table');
    hint.textContent = [importStatus, storeFailure].filter(Boolean).join(' · ');
  } catch (error) {
    if (isCurrent()) hint.textContent = t('Could not import marker names') + ': ' + error.message;
  } finally {
    fileInput.value = '';
    fileInput.disabled = false;
  }
}


// ── stored easySoft project: export and reprocessing ───────────────────────
async function fetchProjectFile() {
  const folder = cfg.folder;
  const response = await apiFetch(cfg.url + '/internal/project?folder=' + encodeURIComponent(folder),
    { signal: AbortSignal.timeout(20000) });
  if (!response.ok) {
    let reason = response.status;
    try { reason = (await response.json()).error || reason; } catch (error) { /* no JSON body */ }
    throw new Error(reason);
  }
  return new File([await response.blob()], projectMeta?.name || 'project.e60');
}

async function exportProject() {
  const hint = document.getElementById('mk-hint');
  try {
    const file = await fetchProjectFile();
    const link = document.createElement('a');
    link.href = URL.createObjectURL(file);
    link.download = file.name;
    document.body.appendChild(link);
    link.click();
    link.remove();
    setTimeout(() => URL.revokeObjectURL(link.href), 10000);
  } catch (error) {
    hint.textContent = t('Could not load the project file') + ': ' + error.message;
  }
}

async function reprocessProject() {
  const hint = document.getElementById('mk-hint');
  try {
    await loadProject(await fetchProjectFile(), false);
  } catch (error) {
    hint.textContent = t('Could not load the project file') + ': ' + error.message;
  }
}

// ── default action per marker ──────────────────────────────────────────────
function openActionDialog(net, obj, index, label) {
  const folder = cfg.folder;
  const key = net + '.' + obj + '.' + index;
  const dialog = document.getElementById('act-dialog');
  const mode = document.getElementById('act-mode');
  const ms = document.getElementById('act-ms');
  const saved = savedActions[key];
  document.getElementById('act-dialog-title').textContent = t('Default action for {0}', label);
  mode.value = saved?.mode || 'hold';
  ms.value = saved?.mode === 'pulse' ? saved.ms : Math.max(10, mkNum('mk-ms') || 1000);
  const toggle = () => { document.getElementById('act-ms-row').hidden = mode.value !== 'pulse'; };
  mode.onchange = toggle;
  toggle();
  async function save(value) {
    try {
      const response = await apiFetch(cfg.url + '/internal/markers?folder=' + encodeURIComponent(folder), {
        method: 'PUT', headers: { 'Content-Type': 'application/json' },
        body: JSON.stringify({ actions: { [key]: value } }), signal: AbortSignal.timeout(6000),
      });
      const result = await response.json();
      if (!response.ok || !result.ok) throw new Error(result.error || response.status);
      if (cfg.folder !== folder) return;
      savedActions = result.actions || {};
      markerCaches[folder || ''] = { ...(markerCaches[folder || ''] || { names: {}, devices: [] }), actions: savedActions };
      if (lastMarkerRender) renderMarkers(lastMarkerRender.d, lastMarkerRender.net, lastMarkerRender.obj);
    } catch (error) {
      document.getElementById('mk-hint').textContent = t('Could not save the action') + ': ' + error.message;
    }
  }
  document.getElementById('act-dialog-form').onsubmit = () => {
    save(mode.value === 'pulse' ? { mode: 'pulse', ms: Math.round(Number(ms.value)) } : { mode: 'hold' });
  };
  document.getElementById('act-reset').onclick = () => { dialog.close(); save(null); };
  dialog.showModal();
}


// ── circuit diagram of the stored project ──────────────────────────────────
const planCache = {};
const parameterCache = {};

function setExplorerView(view) {
  const plan = view === 'plan';
  const display = view === 'display';
  rememberChoice('explorer-view', plan ? 'plan' : display ? 'display' : 'markers');
  const panel = document.getElementById('explorer-panel');
  panel.classList.toggle('plan', plan);
  panel.classList.toggle('dsp', display);
  document.getElementById('plan-view').hidden = !plan;
  document.getElementById('display-view').hidden = !display;
  for (const [id, active] of [['view-markers', !plan && !display], ['view-display', display], ['view-plan', plan]]) {
    document.getElementById(id).classList.toggle('active', active);
    document.getElementById(id).setAttribute('aria-pressed', String(active));
  }
  applySides();
  // the Labels column counts differently beside the circuit diagram
  if (document.getElementById('mk-device-rows').rows.length) renderProjectDevices();
  if (plan) loadPlan();
  if (display) startDisplayPage(); else stopDisplay();
}

// ── Display of the PLC ──────────────────────────────────────────────────────
// Reads the display like the vendor software (command 0x0e, capture of 2026-12-01) while the view is open, and stops
// when it is left. One read at a time; the answer carries the size, the lines and the blink phase of the clock colon.
let displayTimer = null;
let displayRun = 0;

function stopDisplay() {
  displayRun++;
  clearTimeout(displayTimer);
  displayTimer = null;
}

function displayStations() {
  const stations = knownStationIds();
  // nothing known about this PLC yet: only the directly attached controller (NET-ID 0) is certain to answer
  return stations.length ? stations : [0];
}

// The directly attached controller: NET-ID 0 when it is known (a single device answers only there, and a network
// without 0 starts at its lowest NET-ID), otherwise the lowest NET-ID (assumption, as for the RN/SN tabs).
function directNet(nets) {
  return nets.includes(0) ? 0 : nets[0];
}

let displayNet = null; // the chosen NET-ID: every page of the display view shows only this station

// The layout family of a station ('mfd' for the Titan), as far as it is known: it decides which display font is drawn.
function layoutOfNet(net) {
  const memory = 'display-layout-' + (cfg.folder || '') + '-' + net;
  return deviceFamilies.get(memory) ?? rememberedChoice(memory) ?? '';
}

function displayCard(net) {
  const card = document.createElement('div');
  card.className = 'dsp-card live';
  card.dataset.net = String(net);
  const lcd = document.createElement('div');
  lcd.className = 'lcd loading';
  lcd.dataset.family = layoutOfNet(net);
  lcd.setAttribute('role', 'img');
  lcd.setAttribute('aria-label', t('PLC display') + ' ' + t('NET-ID {0}', net));
  // an empty display of the last known size keeps the layout in place until the first answer arrives
  const canvas = document.createElement('canvas');
  lcd.append(canvas);
  const size = rememberedDisplaySize(net);
  // a display seen before shows its last text while the backlight is "off" and the new answer is awaited
  const cached = cachedDisplay(net);
  if (cached) drawLcd(canvas, cached.lines, cached.columns, cached.raw, true, layoutOfNet(net));
  else drawLcd(canvas, Array.from({ length: size.rows }, () => ''), size.columns, undefined, undefined, layoutOfNet(net));
  const error = document.createElement('div');
  error.className = 'dsp-card-error';
  card.append(lcd, error);
  loadDisplayLayouts().then(data => placeLamps(card, data, layoutOfNet(net)));
  return card;
}

// The last answer of every display (per PLC folder and NET-ID), kept for the session.
const displayCache = new Map();
function displayCacheKey(net) { return (cfg.folder || '') + '-' + net; }
function cachedDisplay(net) {
  if (displayCache.has(displayCacheKey(net))) return displayCache.get(displayCacheKey(net));
  try {
    const stored = sessionStorage.getItem('display-cache-' + displayCacheKey(net));
    if (stored) {
      const display = JSON.parse(stored);
      displayCache.set(displayCacheKey(net), display);
      return display;
    }
  } catch (error) { /* storage is optional */ }
  return null;
}
function cacheDisplay(net, display) {
  displayCache.set(displayCacheKey(net), display);
  try { sessionStorage.setItem('display-cache-' + displayCacheKey(net), JSON.stringify(display)); } catch (error) { /* storage is optional */ }
}

// The size of a display, remembered per station and as the last known one for stations not seen yet (the stations of
// one PLC type have the same display).
function rememberedDisplaySize(net) {
  for (const key of ['display-size-' + (cfg.folder || '') + '-' + net, 'display-size-last']) {
    const parts = (rememberedChoice(key) || '').split('x').map(Number);
    if (parts.length === 2 && parts[0] > 0 && parts[1] > 0) return { columns: parts[0], rows: parts[1] };
  }
  return { columns: 16, rows: 4 };
}

function rememberDisplaySize(net, columns, rows) {
  const value = columns + 'x' + rows;
  rememberChoice('display-size-' + (cfg.folder || '') + '-' + net, value);
  rememberChoice('display-size-last', value);
}

// The NET-ID tabs above every page: the station whose display, keys and values are shown (only this one is read).
// Pages that the controller answers only on the direct connection (RN, SN, ID) keep the tab of the directly attached controller.
// The directly attached controller is taken as the lowest known NET-ID (assumption, as for the RN/SN tabs)
function localNet() { return directNet(displayStations()); }

let displayNetFolder = null;
function netChoiceKey() { return 'display-net:' + (cfg.folder || ''); }

function renderNetTabs(direct) {
  const nets = displayStations();
  // the chosen NET-ID belongs to one PLC: another PLC starts with its own remembered or directly attached one
  if (displayNetFolder !== cfg.folder) {
    displayNetFolder = cfg.folder;
    const saved = rememberedChoice(netChoiceKey());
    displayNet = saved !== null && Number.isInteger(Number(saved)) ? Number(saved) : null;
  }
  if (displayNet === null) displayNet = directNet(nets);
  // another PLC may not have the remembered NET-ID: once its stations are known, jump to the first valid one
  const known = discoveredStationsByFolder.get(cfg.folder)?.size || configuredDevices.length;
  if (known && !nets.includes(displayNet)) {
    displayNet = directNet(nets);
    rememberChoice(netChoiceKey(), String(displayNet));
    displayNetChanged = true;
  }
  // the remembered station stays selectable while the known stations are still loading
  if (!nets.includes(displayNet)) nets.push(displayNet);
  nets.sort((a, b) => a - b);
  const own = directNet(nets);
  const shown = direct ? own : displayNet;
  document.getElementById('dsp-net-tabs').replaceChildren(...nets.map(net => {
    const button = document.createElement('button');
    button.type = 'button';
    button.textContent = t('NET-ID {0}', net);
    button.classList.toggle('active', net === shown);
    button.disabled = !!direct && net !== own;
    button.onclick = () => { displayNet = net; rememberChoice(netChoiceKey(), String(net)); startDisplayPage(); };
    return button;
  }));
}

// The keypad shrinks with its box instead of sticking out of it (a narrow layout).
function fitKeypad(pad, width) {
  pad.dataset.width = width;
  const fit = () => {
    const space = pad.parentElement.clientWidth - 24;
    const natural = Number(pad.dataset.width) * 0.095 * parseFloat(getComputedStyle(document.documentElement).fontSize);
    pad.style.zoom = space > 0 && space < natural ? String(space / natural) : '';
  };
  if (!pad.dataset.watched) {
    pad.dataset.watched = '1';
    new ResizeObserver(fit).observe(pad.parentElement);
  }
  fit();
}

function renderDisplay(card, display) {
  const lcd = card.querySelector('.lcd');
  // the colon of the clock blinks with the phase of the answer (reading of the capture, not documented)
  const lines = display.lines.map(line => line.replace(/(\d):(\d)/, (all, before, after) => before + (display.blink ? ':' : ' ') + after));
  let canvas = lcd.querySelector('canvas');
  if (!canvas) {
    canvas = document.createElement('canvas');
    lcd.replaceChildren(canvas);
  }
  lcd.setAttribute('aria-label', lines.join(' / '));
  lcd.dataset.family = layoutOfNet(Number(card.dataset.net));
  drawLcd(canvas, lines, display.columns || Math.max(...lines.map(line => line.length)), display.raw, display.blink, layoutOfNet(Number(card.dataset.net)));
  lcd.hidden = false;
  lcd.classList.remove('loading');
  cacheDisplay(Number(card.dataset.net), { lines, columns: display.columns || Math.max(...lines.map(line => line.length)), raw: display.raw });
  rememberDisplaySize(Number(card.dataset.net), display.columns || Math.max(...lines.map(line => line.length)), lines.length);
  card.querySelector('.dsp-card-error').textContent = '';
}

async function readDisplayOf(net) {
  const response = await apiFetch(base() + '/api/v1/device/' + net + '/display', { signal: AbortSignal.timeout(10000) });
  const result = await response.json();
  if (!response.ok || !result.ok) throw new Error(result.error || response.status);
  return result.result;
}

// ── Pages beside the display (like the vendor software's tree) ─────────────
// Display & keys, device information, and the bit images I, R and Q per NET-ID. They share the run counter of the
// display: one read at a time, everything stops when the view is left or another page is chosen.
let displayPage = 'display';
// Bit images show lamps (min: how many are shown at least, the answer decides when it is longer), the value pages a table.
// The object numbers are those of the Explorer; how many bits an object has comes from EasyProtocol.scanObject.
const BIT_PAGES = {
  // I14 to I16 are fixed diagnostic bits; the vendor software labels them only for the local device, without a project name
  i: { object: 0, min: 16, fallback: { 14: 'Expansion device without function', 15: 'Transistor output Q5...Q8 faulty', 16: 'Transistor output Q1...Q4 faulty' } },
  r: { object: 2, min: 16 }, q: { object: 1, min: 8 }, s: { object: 3, min: 8 },
  m: { object: 4, min: 96, slow: true, group: 32, groupLabel: 'Markers M' }, p: { object: 5, min: 4 },
  // network bits: 32 bits per peer station; the peer is chosen by a second row of tabs like in the vendor software
  // the vendor software reads these three from the directly attached controller (NET-ID 0) only
  rn: { object: 11, min: 32, slow: true, peers: true, direct: true }, sn: { object: 12, min: 32, slow: true, peers: true, direct: true },
  id: { object: 13, min: 16, direct: true, alarm: true, wide: true, tabs: [{ label: 'Diagnostic indicators ID1-16' }],
    // ID1 to ID8 report the easyNet participants NT1 to NT8 (the other texts are not known)
    text: index => index <= 8 ? t('Participant NT{0} not present / failed', index) : '' }
};
const VALUE_PAGES = {
  mb: { object: 17, grid: { count: 96, width: 2, columns: 10 } },
  // no object of its own: a marker word is read as two marker bytes, low byte first (assumption)
  mw: { object: 17, words: true, grid: { count: 96, width: 4, columns: 10, tabs: [[1, 50], [51, 96]] },
    hint: 'A marker word is formed from two marker bytes, low byte first (assumption, not read separately).' },
  md: { object: 10, grid: { count: 96, width: 8, columns: 5, tabs: [[1, 25], [26, 50], [51, 75], [76, 96]] } },
  ia: { object: 8, tabs: [{ label: 'Analog inputs' }, { label: 'Analog inputs, expansion device', disabled: true }], analog: { prefix: 'IA', inputs: [7, 8, 11, 12] } },
  qa: { object: 9, tabs: [{ label: 'Analog outputs' }, { label: 'Analog outputs, expansion device', disabled: true }], analog: { prefix: 'QA' } }
};
let bitPeer = null;
let bitGroup = 0;
const BIT_REFRESH_MS = 1000;

function setDisplayPage(page) {
  displayPage = page;
  rememberChoice('display-page', page);
  startDisplayPage();
}

function startDisplayPage() {
  stopDisplay();
  for (const button of document.querySelectorAll('#dsp-nav button')) {
    button.classList.toggle('active', button.dataset.page === displayPage);
  }
  const isDisplay = displayPage === 'display';
  document.getElementById('dsp-screens').hidden = !isDisplay;
  document.getElementById('dsp-info').hidden = displayPage !== 'info';
  document.getElementById('dsp-bits').hidden = !BIT_PAGES[displayPage] && !VALUE_PAGES[displayPage];
  document.getElementById('dsp-note').hidden = !isDisplay;
  document.getElementById('dsp-keys').hidden = !isDisplay;
  renderNetTabs(false);
  document.getElementById('dsp-status').textContent = '…'; // never empty: the line keeps its height, nothing below jumps
  if (isDisplay) startDisplay();
  else if (displayPage === 'info') startInfo();
  else startBits(BIT_PAGES[displayPage] || VALUE_PAGES[displayPage]);
}

// Keys of the live display's PLC (command 0x0f, write mode): only after the box is ticked, one press per click.
// The box is never remembered: a key press changes the PLC.
// The keys come from data/display-layouts.json: one layout per device family (which keys exist and where they sit).
// The family of a station is read once from its device information and remembered.
let displayLayouts = null;
const deviceFamilies = new Map();
async function loadDisplayLayouts() {
  if (!displayLayouts) {
    try { displayLayouts = await (await fetch('data/display-layouts.json')).json(); }
    catch (error) { displayLayouts = { layouts: {}, families: {}, default: '' }; }
  }
  return displayLayouts;
}

const KEY_ICONS = {
  up: ['2,10 10,2 18,10', 0], down: ['2,2 10,10 18,2', 0], left: ['2,10 10,2 18,10', -90], right: ['2,10 10,2 18,10', 90]
};
const KEY_ICON_NAMES = { up: 'Up', down: 'Down', left: 'Left', right: 'Right' };

function renderKeypad(data, name) {
  name = data.layouts[name] ? name : data.default;
  const layout = data.layouts[name];
  const pad = document.getElementById('dsp-keypad');
  if (!layout || pad.dataset.layout === name) return;
  pad.dataset.layout = name;
  pad.style.width = 'calc(' + layout.width + ' * var(--du))';
  pad.style.height = 'calc(' + layout.height + ' * var(--du))';
  pad.replaceChildren(...layout.keys.map(key => {
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'btn';
    button.dataset.key = key.key;
    button.style.left = 'calc(' + key.x + ' * var(--du))';
    button.style.top = 'calc(' + key.y + ' * var(--du))';
    button.style.width = 'calc(' + key.w + ' * var(--du))';
    button.style.height = 'calc(' + key.h + ' * var(--du))';
    const icon = KEY_ICONS[key.icon];
    if (icon) {
      button.setAttribute('aria-label', t(KEY_ICON_NAMES[key.icon]));
      button.innerHTML = '<svg viewBox="0 0 20 12" width="20" height="12" aria-hidden="true" style="transform:rotate(' + icon[1]
        + 'deg)"><polyline points="' + icon[0] + '" fill="none" stroke="currentColor" stroke-width="3"/></svg>';
    } else {
      button.textContent = key.label;
    }
    return button;
  }));
  fitKeypad(pad, layout.width);
}

// The lamps of the layout (L1, L2 of the MFD) sit beside the display of the card, so they go with the card when the device changes.
function placeLamps(card, data, family) {
  const lcd = card.querySelector('.lcd');
  if (!lcd) return;
  lcd.querySelectorAll('.dsp-lamp').forEach(lamp => lamp.remove());
  const layout = data.layouts[data.layouts[family] ? family : data.default];
  const lamps = (layout?.lamps || []).filter(lamp => lamp.read);
  lcd.classList.toggle('has-lamps', lamps.length > 0);
  for (const lamp of lamps) {
    const led = document.createElement('span');
    led.className = 'dsp-led dsp-lamp';
    led.title = lamp.name;
    if (lamp.color) led.dataset.color = lamp.color;
    led.dataset.object = lamp.read.object;
    led.dataset.index = lamp.read.index;
    led.style.top = 'calc(' + lamp.top + '% - .55rem)';
    lcd.append(led);
  }
}

// The lamps of the layout (L1, L2 of the MFD) show the value rows of their object, like the P lamps.
async function readLamps(net, run) {
  const lamps = [...document.querySelectorAll('#dsp-screens .dsp-lamp')];
  for (const object of new Set(lamps.map(lamp => lamp.dataset.object))) {
    try {
      const rows = await fetchObjectValues(base(), net, Number(object));
      if (run !== displayRun) return;
      for (const lamp of lamps.filter(item => item.dataset.object === object)) {
        lamp.classList.toggle('on', rows.some(row => row.index === Number(lamp.dataset.index) && Number(row.value) !== 0));
      }
    } catch (error) {
      // the lamps stay as they were
    }
  }
}

async function applyKeypad(net, run) {
  const data = await loadDisplayLayouts();
  const memory = 'display-layout-' + (cfg.folder || '') + '-' + net;
  renderKeypad(data, deviceFamilies.get(memory) ?? rememberedChoice(memory) ?? '');
  // read at every start: another device can sit behind the same port (a mock, a replaced PLC)
  try {
    const response = await apiFetch(base() + '/api/v1/device/' + net + '/info', { signal: AbortSignal.timeout(10000) });
    const result = await response.json();
    if (!response.ok || !result.ok) return;
    const family = result.result.layout || '';
    deviceFamilies.set(memory, family);
    rememberChoice(memory, family);
    if (run === displayRun) {
      renderKeypad(data, family);
      const card = document.querySelector('#dsp-screens .dsp-card');
      if (card) placeLamps(card, data, family);
    }
  } catch (error) { /* the remembered or the default layout stays */ }
}
document.querySelector('.dsp-keypad').addEventListener('click', async event => {
  const button = event.target.closest('button[data-key]');
  if (!button || button.disabled || displayNet === null) return;
  const hint = document.getElementById('dsp-keys-hint');
  try {
    const response = await apiFetch(base() + '/api/v1/device/' + displayNet + '/key', {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ key: button.dataset.key }) });
    const result = await response.json();
    if (!response.ok || !result.ok) throw new Error(result.error || response.status);
    hint.textContent = t('Key sent to NET-ID {0}', displayNet) + ': ' + button.dataset.key.toUpperCase();
  } catch (error) {
    hint.textContent = t('Could not send the key') + ': ' + error.message;
  }
});

// P1 to P4 (cursor buttons, object 5) of the live display's PLC, read every few cycles of the display
async function readPLeds(net, run) {
  try {
    const rows = await fetchObjectValues(base(), net, 5);
    if (run !== displayRun) return;
    const area = document.getElementById('dsp-p');
    area.replaceChildren(...[1, 2, 3, 4].map(index => {
      const item = document.createElement('span');
      const led = document.createElement('span');
      led.className = 'dsp-led' + (rows.some(row => row.index === index && Number(row.value) !== 0) ? ' on' : '');
      item.append('P' + index + ':', led);
      return item;
    }));
  } catch (error) {
    // the lamps simply stay as they were
  }
}

document.getElementById('dsp-nav').addEventListener('click', event => {
  const button = event.target.closest('button[data-page]');
  if (button) setDisplayPage(button.dataset.page);
});

async function startInfo() {
  const run = displayRun;
  const area = document.getElementById('dsp-info');
  const table = document.createElement('table');
  const head = document.createElement('tr');
  for (const label of ['Station', 'Device type', 'Operating system version']) {
    const cell = document.createElement('th');
    cell.textContent = t(label);
    head.append(cell);
  }
  table.append(head);
  area.replaceChildren(table);
  for (const net of [displayNet]) {
    const row = document.createElement('tr');
    const station = document.createElement('td');
    station.textContent = t('NET-ID {0}', net);
    const type = document.createElement('td');
    const version = document.createElement('td');
    version.textContent = '…';
    row.append(station, type, version);
    table.append(row);
    try {
      const response = await apiFetch(base() + '/api/v1/device/' + net + '/info', { signal: AbortSignal.timeout(10000) });
      const result = await response.json();
      if (run !== displayRun) return;
      if (!response.ok || !result.ok) throw new Error(result.error || response.status);
      version.textContent = result.result.version;
      version.title = result.result.data;
      type.textContent = result.result.model || t('Unknown device code {0}', result.result.code);
    } catch (error) {
      if (run !== displayRun) return;
      version.textContent = t('Not readable') + ': ' + error.message;
    }
  }
}

function startBits(page) {
  const run = displayRun;
  const nets = displayStations();
  // the station of the NET-ID tab is taken as the directly attached controller whose network bits are read (assumption)
  const own = displayNet > 0 ? displayNet : (nets.find(net => net > 0) ?? 1);
  const readNet = page.direct ? 0 : displayNet;
  const area = document.getElementById('dsp-bit-leds');
  const values = document.getElementById('dsp-bit-values');
  const hint = document.getElementById('dsp-bit-hint');
  const table = page.min === undefined;
  area.hidden = table;
  values.hidden = !table;
  hint.hidden = !page.hint;
  hint.textContent = page.hint ? t(page.hint) : '';
  // pages with many bits are split into tabs of 32 like in the vendor software (M1-32, M33-64, ...)
  const groupTabs = document.getElementById('dsp-group-tabs');
  groupTabs.hidden = !page.group;
  if (page.group) {
    const groups = Math.ceil(page.min / page.group);
    if (bitGroup >= groups) bitGroup = 0;
    groupTabs.replaceChildren(...Array.from({ length: groups }, (_, g) => {
      const button = document.createElement('button');
      button.type = 'button';
      button.textContent = t(page.groupLabel) + (g * page.group + 1) + '-' + (g + 1) * page.group;
      button.classList.toggle('active', g === bitGroup);
      button.onclick = () => { stopDisplay(); bitGroup = g; startBits(page); };
      return button;
    }));
  }
  const peerTabs = document.getElementById('dsp-peer-tabs');
  peerTabs.hidden = !page.peers;
  if (page.peers) {
    // only the stations that exist on this PLC; all eight while they are not known yet
    const peers = nets.filter(net => net >= 1 && net <= 8);
    if (!peers.length) peers.push(1, 2, 3, 4, 5, 6, 7, 8);
    if (bitPeer === null || bitPeer === own || !peers.includes(bitPeer)) bitPeer = peers.find(peer => peer !== own) ?? peers[0];
    peerTabs.replaceChildren(...peers.map(peer => {
      const button = document.createElement('button');
      button.type = 'button';
      button.textContent = peer === 1 ? t(page.object === 12 ? 'Send bit (SN) NET-ID {0}' : 'Receive bit (RN) NET-ID {0}', peer) : t('NET-ID {0}', peer);
      button.disabled = peer === own; // the own station is no peer
      button.classList.toggle('active', peer === bitPeer);
      button.onclick = () => { stopDisplay(); bitPeer = peer; startBits(page); };
      return button;
    }));
  }
  // the index of a network bit runs over all peers: 32 bits each, in the order of the peers
  const offset = page.peers ? (bitPeer - 1) * 32 : page.group ? bitGroup * page.group : 0;
  const span = page.peers ? 32 : page.group || Infinity;
  let leds = new Map();
  function showLeds(rows) {
    const byIndex = new Map(rows.filter(value => value.index > offset && value.index <= offset + span)
      .map(value => [value.index - offset, { ...value, index: value.index - offset }]));
    const count = page.group ? page.group : Math.max(page.min, ...byIndex.keys());
    if (leds.size !== count) {
      leds = new Map();
      area.replaceChildren(...Array.from({ length: count }, (_, i) => {
        const bit = document.createElement('div');
        bit.className = 'dsp-bit na';
        const led = document.createElement('span');
        led.className = 'dsp-led';
        const label = document.createElement('span');
        bit.append(led, label);
        leds.set(i + 1, { bit, label });
        return bit;
      }));
    }
    for (const [index, { bit, label }] of leds) {
      const value = byIndex.get(index);
      bit.classList.toggle('na', !value);
      bit.classList.toggle('on', !!value && Number(value.value) !== 0);
      bit.classList.toggle('alarm', !!page.alarm);
      const text = page.text ? page.text(index) : value && value.name ? value.name : page.fallback && displayNet === localNet() && page.fallback[index] ? t(page.fallback[index]) : '';
      const full = (index + (page.group ? offset : 0)) + ':' + (text ? ' ' + text : '');
      label.textContent = full;
      label.title = full; // long names are cut off like in the vendor software, the whole text is the tooltip
    }
  }
  let gridView = 'dec';
  let gridTab = 0;
  let lastRows = [];
  function showAnalog(rows) {
    const spec = page.analog;
    const area = document.createElement('div');
    area.className = 'dsp-analog';
    const volts = new Intl.NumberFormat(undefined, { minimumFractionDigits: 2, maximumFractionDigits: 2 });
    rows.forEach((row, i) => {
      const raw = Number(row.value);
      const name = spec.prefix + (i + 1) + (spec.inputs && spec.inputs[i] ? ' (I' + spec.inputs[i] + ')' : '') + ':';
      const bar = document.createElement('div');
      bar.className = 'bar';
      const fill = document.createElement('i');
      fill.style.width = Math.min(100, raw / 10.23) + '%';
      bar.append(fill);
      const label = document.createElement('span');
      label.textContent = name;
      const value = document.createElement('span');
      value.textContent = volts.format(raw * 10 / 1023) + ' V (' + raw + ')';
      const range = document.createElement('span');
      range.textContent = t('0…10 V, resolution approx. 10 mV (10 bit)');
      area.append(label, value, bar, range);
    });
    values.replaceChildren(area);
  }
  function showGrid(rows) {
    lastRows = rows;
    const spec = page.grid;
    let numbers;
    if (page.words) {
      const bytes = new Map(rows.map(row => [row.index, Number(row.value)]));
      numbers = new Map();
      for (let word = 1; bytes.has(word * 2 - 1) && bytes.has(word * 2); word++) {
        numbers.set(word, bytes.get(word * 2 - 1) + bytes.get(word * 2) * 256);
      }
    } else {
      numbers = new Map(rows.map(row => [row.index, Number(row.value)]));
    }
    const [from, to] = spec.tabs ? spec.tabs[gridTab] : [1, spec.count];
    const tools = document.createElement('div');
    tools.className = 'dsp-grid-tools';
    const select = document.createElement('select');
    for (const [value, label] of [['dec', 'Decimal'], ['hex', 'Hexadecimal']]) {
      const option = document.createElement('option');
      option.value = value;
      option.textContent = t(label);
      select.append(option);
    }
    select.value = gridView;
    select.onchange = () => { gridView = select.value; showGrid(lastRows); };
    tools.append(t('View') + ':', select);
    const columns = spec.columns;
    const table = document.createElement('table');
    table.className = 'dsp-grid';
    const head = document.createElement('tr');
    head.append(document.createElement('th'));
    for (let column = 1; column <= columns; column++) {
      const cell = document.createElement('th');
      cell.textContent = '+' + column;
      head.append(cell);
    }
    table.append(head);
    // rows labelled 0, n, 2n ... from the start of the shown range
    for (let start = from - 1; start < to; start += columns) {
      const line = document.createElement('tr');
      const label = document.createElement('th');
      label.textContent = start - (from - 1) + (from - 1);
      line.append(label);
      for (let column = 1; column <= columns && start + column <= to; column++) {
        const number = numbers.get(start + column);
        const cell = document.createElement('td');
        const box = document.createElement('span');
        box.textContent = number === undefined ? '' : gridView === 'hex'
          ? number.toString(16).toUpperCase().padStart(spec.width, '0') : String(number);
        cell.append(box);
        line.append(cell);
      }
      table.append(line);
    }
    values.replaceChildren(tools, table);
  }
  function showTable(rows) {
    if (page.analog) return showAnalog(rows);
    if (page.grid) return showGrid(rows);
    if (page.words) {
      const bytes = new Map(rows.map(row => [row.index, Number(row.value)]));
      rows = [];
      for (let word = 1; bytes.has(word * 2 - 1) && bytes.has(word * 2); word++) {
        rows.push({ index: word, name: '', value: bytes.get(word * 2 - 1) + bytes.get(word * 2) * 256 });
      }
    }
    const grid = document.createElement('table');
    const head = document.createElement('tr');
    for (const label of ['Index', 'Name', 'Value']) {
      const cell = document.createElement('th');
      cell.textContent = t(label);
      head.append(cell);
    }
    grid.append(head);
    for (const row of rows) {
      const line = document.createElement('tr');
      const number = document.createElement('td');
      number.textContent = row.index;
      const name = document.createElement('td');
      name.textContent = row.name || '';
      const value = document.createElement('td');
      value.className = 'num';
      value.textContent = row.value;
      line.append(number, name, value);
      grid.append(line);
    }
    values.replaceChildren(grid);
  }
  // one tab strip above the values like in the vendor software: the ranges of a grid, the titles of the other pages
  if (!page.group) {
    let specs = page.tabs || null;
    if (page.grid) {
      const kind = page.words ? 'Marker word' : page.grid.width === 8 ? 'Marker double word' : 'Marker byte';
      specs = (page.grid.tabs || [[1, page.grid.count]]).map(([from, to], i) => ({
        label: t(kind) + ' ' + from + '-' + to, active: () => i === gridTab, onclick: () => { gridTab = i; startBitTabs(); showGrid(lastRows); } }));
    }
    var startBitTabs = () => {
      if (!specs) { groupTabs.hidden = true; return; }
      groupTabs.hidden = false;
      groupTabs.replaceChildren(...specs.map((spec, i) => {
        const button = document.createElement('button');
        button.type = 'button';
        button.textContent = spec.label.startsWith(t('Marker')) ? spec.label : t(spec.label);
        button.disabled = !!spec.disabled;
        button.classList.toggle('active', spec.active ? spec.active() : i === 0);
        if (spec.onclick) button.onclick = spec.onclick;
        return button;
      }));
    };
    startBitTabs();
  }
  area.classList.toggle('wide', !!page.wide);
  const status = document.getElementById('dsp-status');
  let failures = 0;
  async function loop() {
    if (run !== displayRun) return;
    // a hidden browser tab reads nothing: the serial line is shared, and the view is not seen
    if (document.hidden) { displayTimer = setTimeout(loop, 1000); return; }
    let ok = false;
    try {
      const rows = await fetchObjectValues(base(), readNet, page.object, page.direct ? own : 0);
      if (run !== displayRun) return;
      if (table) showTable(rows); else showLeds(rows);
      status.textContent = t('Updated {0}', new Date().toLocaleTimeString());
      ok = true;
    } catch (error) {
      if (run !== displayRun) return;
      // a single failed read (the vendor software uses the same line) keeps the last values and is tried again at once
      if (++failures < 2) { displayTimer = setTimeout(loop, 400); return; }
      status.textContent = t('Not readable') + ': ' + error.message;
    }
    if (ok) failures = 0;
    // objects that need many requests are read less often: the serial line is shared with the vendor software
    displayTimer = setTimeout(loop, !ok ? 3000 : (page.slow || table) ? 3000 : BIT_REFRESH_MS);
  }
  loop();
}

// Only the display of the chosen NET-ID is read (and the P lamps of its PLC). Several displays at once load the serial line so
// much that the vendor software shows cut-off characters. The display is opened and closed by a read (command 0x0e, 0x0f).
function startDisplay() {
  const run = ++displayRun;
  const status = document.getElementById('dsp-status');
  const area = document.getElementById('dsp-screens');
  const net = displayNet;
  const card = displayCard(net);
  area.replaceChildren(card);
  document.getElementById('dsp-p').replaceChildren();
  applyKeypad(net, run);
  let pCycle = 0;
  async function loop() {
    if (run !== displayRun) return;
    // a hidden browser tab reads nothing: the serial line is shared, and the display is not seen
    if (document.hidden) { displayTimer = setTimeout(loop, 1000); return; }
    let ok = false;
    try {
      const display = await readDisplayOf(net);
      if (run !== displayRun) return;
      renderDisplay(card, display);
      ok = true;
    } catch (error) {
      if (run !== displayRun) return;
      card.querySelector('.dsp-card-error').textContent = t('Could not read the display') + ': ' + error.message;
    }
    // the time is shown at once: reading the P lamps afterwards takes several requests on the first cycle
    status.textContent = t('Updated {0}', new Date().toLocaleTimeString());
    if (ok && pCycle++ % 3 === 0) { await readPLeds(net, run); await readLamps(net, run); }
    if (run !== displayRun) return;
    displayTimer = setTimeout(loop, ok ? 300 : 3000);
  }
  loop();
}

// ── Live state of the circuit diagram ───────────────────────────────────────
// The bits that the displayed circuit uses are read from the PLC object by object and the power flow is
// computed from them (evaluateCircuit). Coils show their real value. Contacts of function blocks and network
// bits have no state here and are drawn as unknown. One read at a time; reads wait for the Explorer's scans.
let planLive = false;
let planLiveTimer = null;
let planLiveRun = 0;
const planBits = new Map(); // folder|net.object -> Map(index -> boolean)

function planBitKey(net, obj) { return (cfg.folder || '') + '|' + net + '.' + obj; }

function planBitOf(net) {
  return operand => {
    const obj = OPERAND_OBJECT[operand.type];
    const bits = obj === undefined ? null : planBits.get(planBitKey(net, obj));
    return bits && bits.has(operand.number) ? bits.get(operand.number) : null;
  };
}

function livePlanOptions(circuit) {
  const bitOf = planBitOf(circuit.net);
  return { power: evaluateCircuit(circuit, bitOf), coilBit: bitOf };
}

function planLiveObjects(circuit) {
  const objects = new Set();
  for (const { columns } of circuit.rows) for (const { operand } of columns) {
    if (operand && OPERAND_OBJECT[operand.type] !== undefined) objects.add(OPERAND_OBJECT[operand.type]);
  }
  return [...objects].sort((a, b) => a - b);
}

function setPlanLiveStatus(text) {
  const status = document.getElementById('plan-live-status');
  status.textContent = text;
  status.classList.remove('reading');
}
// While a reading runs the last status stays and fades; only without a previous status the text says so.
function setPlanLiveReading() {
  const status = document.getElementById('plan-live-status');
  if (status.textContent) status.classList.add('reading');
  else status.textContent = t('Reading ...');
}

function stopPlanLive() {
  planLive = false;
  updateReadButtons();
  planLiveRun++;
  clearTimeout(planLiveTimer);
  document.getElementById('plan-live').classList.remove('active');
  document.getElementById('plan-live').setAttribute('aria-pressed', 'false');
  setPlanLiveStatus('');
}

// The Live switch applies to the object list and to the circuit diagram and is remembered in the browser.
function togglePlanLive() {
  if (planLive) {
    rememberChoice('explorer-live', '0');
    stopPlanLive();
    if (document.getElementById('explorer-panel').classList.contains('plan')) renderPlan();
    return;
  }
  rememberChoice('explorer-live', '1');
  startPlanLive();
}

function resumeLive() {
  if (!planLive && rememberedChoice('explorer-live') === '1') startPlanLive();
}

// Live reads the values continuously, so the single read is not needed meanwhile
function updateReadButtons() {
  document.querySelectorAll('.mk-read-values').forEach(button => { button.disabled = readingProjectMarkers || planLive; });
}

function startPlanLive() {
  planLive = true;
  updateReadButtons();
  planBits.clear();
  const run = ++planLiveRun;
  document.getElementById('plan-live').classList.add('active');
  document.getElementById('plan-live').setAttribute('aria-pressed', 'true');
  pollPlanLive(run);
}

async function pollPlanLive(run) {
  if (!planLive || run !== planLiveRun) return;
  const panel = document.getElementById('explorer-panel');
  if (panel.hidden) { stopPlanLive(); return; }
  const next = () => { if (planLive && run === planLiveRun) planLiveTimer = setTimeout(() => pollPlanLive(run), 1000); };
  // The display view reads the PLC itself: reading the objects in parallel loads the serial line and disturbs the vendor software
  if (!document.getElementById('display-view').hidden) { next(); return; }
  if (!panel.classList.contains('plan')) { await pollObjectLive(run); next(); return; }
  const key = (cfg.folder || '') + '|' + projectMeta?.importedAt;
  const circuit = (planCache[key] || []).find(item => item.net === selectedProjectDevice?.net);
  if (!circuit || document.hidden || stationScanBusy || loadingStationInventory || readingProjectMarkers) { next(); return; }
  const folder = cfg.folder, net = circuit.net;
  setPlanLiveReading();
  try {
    for (const obj of planLiveObjects(circuit)) {
      const values = await fetchObjectValues(base(), net, obj);
      if (!planLive || run !== planLiveRun || cfg.folder !== folder) return;
      planBits.set(planBitKey(net, obj), new Map(values.map(({ index, value }) => [index, Number(value) !== 0])));
    }
    renderPlan();
    setPlanLiveStatus(t('Updated {0}', new Date().toLocaleTimeString()));
  } catch (error) {
    setPlanLiveStatus(t('Not readable') + ': ' + error.message);
  }
  next();
}

// Object list: the values of the stations shown are read again with the chosen object (e.g. digital outputs).
// Live needs no scan first: the stations are scanned by the same reads.
async function pollObjectLive(run) {
  if (document.hidden || stationScanBusy || loadingStationInventory || readingProjectMarkers) return;
  // Without a scan Live starts with the chosen station, else the first known one, else the directly attached PLC
  // The chosen station always belongs to it, also when it was not read before, so a change of the station stays live
  const nets = [...new Set([selectedProjectDevice?.net, ...readOperands.keys()].filter(net => net !== undefined))];
  if (!nets.length) nets.push(knownStationIds()[0] ?? 0);
  const folder = cfg.folder, obj = mkNum('mk-obj');
  setPlanLiveReading();
  try {
    const fresh = new Map();
    let failure = null;
    for (const net of nets) {
      // A station that cannot be read (not there, other type) does not stop the others
      try { fresh.set(net, await fetchObjectValues(base(), net, obj)); } catch (error) { if (net === selectedProjectDevice?.net) failure = error; }
      if (!planLive || run !== planLiveRun || cfg.folder !== folder || mkNum('mk-obj') !== obj) return;
    }
    for (const [net, values] of fresh) readOperands.set(net, values);
    renderSelectedOperands();
    if (failure) throw failure;
    setPlanLiveStatus(t('Updated {0}', new Date().toLocaleTimeString()));
  } catch (error) {
    setPlanLiveStatus(t('Not readable') + ': ' + error.message);
  }
}

async function loadPlan() {
  const folder = cfg.folder;
  const hint = document.getElementById('plan-hint');
  document.getElementById('plan-rungs').replaceChildren();
  document.getElementById('plan-params').replaceChildren();
  if (!projectMeta) { hint.textContent = t('Import an E60 project first'); return; }
  hint.textContent = '';
  try {
    const key = (folder || '') + '|' + projectMeta.importedAt;
    if (!planCache[key]) {
      const project = parseProject(await (await fetchProjectFile()).arrayBuffer(), await loadDeviceTable());
      planCache[key] = project ? project.circuits : [];
      parameterCache[key] = project ? project.blockParametersByNet : {};
    }
    if (cfg.folder !== folder) return;
    const circuits = planCache[key];
    if (!circuits.length) { hint.textContent = t('No circuit diagram found in the project'); return; }
    renderPlan();
  } catch (error) {
    hint.textContent = t('Could not read the circuit diagram') + ': ' + error.message;
  }
}

function renderPlan() {
  const key = (cfg.folder || '') + '|' + projectMeta?.importedAt;
  const circuits = planCache[key] || [];
  const net = selectedProjectDevice?.net;
  // The device is chosen in the list of project devices that the marker view uses as well
  const circuit = circuits.find(c => c.net === net);
  const target = document.getElementById('plan-rungs');
  const hint = document.getElementById('plan-hint');
  target.replaceChildren();
  document.getElementById('plan-params').replaceChildren();
  hint.textContent = !circuit && circuits.length ? t('No circuit diagram for this device') : '';
  if (!circuit) return;
  renderCircuitSvg(circuit, target, planLive ? livePlanOptions(circuit) : {});
  const byNet = parameterCache[key] || {};
  renderBlockParameters(circuit, byNet[circuit.net] ?? byNet['*'] ?? []);
}

// The editor deliberately uses the same renderer as the read-only circuit view.
// A project must never acquire a second, visually different interpretation merely
// because it is opened for editing.
// `options.power` (from evaluateCircuit) colours the conducting paths; `options.coilBit(operand)` supplies the
// real state of a coil (true, false or null) that is shown instead of the computed one.
function renderCircuitSvg(circuit, target, options = {}) {
  const NS = 'http://www.w3.org/2000/svg';
  const rowHeight = 78, railLeft = 74, colWidth = 100;
  const columns = circuit.columnCount;
  const railRight = railLeft + columns * colWidth;
  const columnX = col => railLeft + (col + 0.5) * colWidth;
  const rowData = new Map(circuit.rows.map(({ row, columns }) => [row, columns]));
  const lastRow = Math.max(0, ...rowData.keys(), ...circuit.annotations.map(note => note.row)) + 2;
  const height = lastRow * rowHeight + 50;
  const svg = document.createElementNS(NS, 'svg');
  svg.setAttribute('viewBox', '0 0 ' + (railRight + 60) + ' ' + height);
  const add = (tag, attributes, text) => {
    const element = document.createElementNS(NS, tag);
    for (const [name, value] of Object.entries(attributes)) element.setAttribute(name, value);
    if (text !== undefined) element.textContent = text;
    svg.appendChild(element);
    return element;
  };
  const lineY = row => 30 + row * rowHeight;
  for (const note of circuit.annotations) {
    const y = lineY(note.row) + 29;
    const width = railRight - railLeft;
    add('rect', { x: railLeft, y, width, height: 18, class: 'pl-note-background' });
    const text = note.text.replace(/[\r\n\t]+/g, ' ');
    const label = add('text', {
      x: note.centered ? railLeft + width / 2 : railLeft + 4, y: y + 13,
      'text-anchor': note.centered ? 'middle' : 'start',
      'font-weight': note.bold ? '700' : '400', 'font-style': note.italic ? 'italic' : 'normal',
      'xml:space': 'preserve', class: 'pl-note'
    }, text);
    if (text.length * 7 > width - 8) {
      label.setAttribute('textLength', width - 8);
      label.setAttribute('lengthAdjust', 'spacingAndGlyphs');
      label.appendChild(Object.assign(document.createElementNS(NS, 'title'), { textContent: text }));
    }
  }
  const power = options.power;
  const powerClass = level => level === POWER_ON ? ' pl-on' : level === POWER_UNKNOWN ? ' pl-unknown' : '';
  const levelAt = (row, col, key) => power ? powerClass(power.get(row + ':' + col)?.[key]) : '';
  const wire = (x1, y1, x2, y2, level = '') => add('path', { d: 'M' + x1 + ' ' + y1 + 'L' + x2 + ' ' + y2, class: 'pl-wire' + level });
  'ABCDEFGHI'.slice(0, columns).split('').forEach((letter, i) => add('text', { x: columnX(i), y: 16, 'text-anchor': 'middle', class: 'pl-col' }, letter));
  add('path', { d: 'M' + railLeft + ' 24V' + (height - 10), class: 'pl-rail' });
  add('path', { d: 'M' + railRight + ' 24V' + (height - 10), class: 'pl-rail pl-rail-right' });
  for (let r = 1; r <= lastRow; r++) {
    const y = lineY(r);
    add('text', { x: 8, y: y + 4, class: 'pl-row' }, String(r).padStart(3, '0'));
    for (let c = 1; c < columns; c++) add('circle', { cx: railLeft + c * colWidth + 12, cy: y - 36, r: 1.6, class: 'pl-dot' });
    const row = rowData.get(r);
    if (!row) continue;
    const below = rowData.get(r + 1);
    const contactMargin = 29, coilMargin = 39;
    row.forEach((cell, col) => {
      const x = columnX(col);
      const operand = cell.operand;
      const coil = col === columns - 1;
      const next = row[col + 1];
      if (col === 0 && (cell.left || operand)) wire(railLeft, y, x - (operand ? contactMargin : 0), y, levelAt(r, col, 'into'));
      if (next && (cell.right || next.left || (operand && next.operand))) {
        const endMargin = col === columns - 2 ? coilMargin : contactMargin;
        wire(x + (operand ? contactMargin : 0), y, columnX(col + 1) - (next.operand ? endMargin : 0), y, levelAt(r, col, 'out'));
      }
      if (cell.down && below?.[col].up) wire(x, y, x, lineY(r + 1), levelAt(r, col, 'into'));
      if (!operand) return;

      const label = operandName(operand);
      add('text', { x, y: y - 16, 'text-anchor': 'middle', class: 'pl-text' }, operand.text);
      // a contact lights up while it conducts, a coil while it is energised (or reads 1 in the PLC)
      let live = levelAt(r, col, coil ? 'into' : 'out');
      if (coil && options.coilBit) {
        const bit = options.coilBit(operand);
        if (bit === true || bit === false) live = bit ? ' pl-on' : '';
      }
      if (!coil) {
        add('text', { x, y: y + 5, 'text-anchor': 'middle', class: 'pl-name' + live }, label);
        if (operand.negated) wire(x - 19, y - 9, x + 19, y - 9);
        return;
      }

      let coilPrefix = '';
      if ([3, 4, 6].includes(operand.type)) coilPrefix = ({ 3: 'S', 4: 'R' })[operand.fn] || '';
      if (operand.type === 288) coilPrefix = ({ 4: 'R', 7: 'C' })[operand.fn] || '';
      if (operand.type === 294 && operand.fn === 5) coilPrefix = 'T';
      if (coilPrefix) {
        add('text', { x, y: y + 5, 'text-anchor': 'middle', class: 'pl-name' + live }, coilPrefix + label);
        wire(x - coilMargin, y, x - contactMargin, y, levelAt(r, col, 'into'));
        wire(x + contactMargin, y, railRight, y, live);
        return;
      }

      const bracketX = x - 28;
      const name = add('text', { x: x + 5, y: y + 5, 'text-anchor': 'middle', class: 'pl-name' + live },
        operand.type === 144 ? label + 'EN' : label);
      const fallingEdge = operand.type === 6 && operand.fn === 10;
      const hook = operand.fn === 2 ? bracketX - 8 : bracketX + 8;
      const symbol = fallingEdge
        ? 'M' + (bracketX - 5) + ' ' + (y - 13) + 'H' + bracketX + 'V' + (y + 13) + 'H' + (bracketX + 4) + 'V' + y + 'H' + (bracketX + 8)
        : 'M' + (bracketX + 8) + ' ' + (y - 13) + 'H' + bracketX + 'V' + (y + 13) + 'H' + hook;
      add('path', { d: symbol, class: 'pl-wire' + live });
      wire(x - coilMargin, y, bracketX, y, levelAt(r, col, 'into'));
      wire(x + coilMargin, y, railRight, y, live);
      const kind = fallingEdge ? t('Falling edge')
        : operand.fn === 2 ? t('Impulse relay') : operand.fn === 1 ? t('Contactor') : '';
      if (kind) name.appendChild(Object.assign(document.createElementNS(NS, 'title'), { textContent: kind }));
    });
  }
  if (options.edit) {
    // Transparent hit areas on top of the drawing: an operand to change, the comment strip of a row and the empty row
    // at the end where a dropped element starts a new rung.
    const hit = (kind, row, col, x, y, width, height, extra = '') => {
      const rect = add('rect', { x, y, width, height, rx: 4, class: 'ed-hit ed-hit-' + kind + extra });
      rect.dataset.kind = kind; rect.dataset.row = row; rect.dataset.col = col;
      return rect;
    };
    const used = [...rowData.keys()];
    const newRow = Math.max(0, ...used) + 1;
    const noteRows = new Set(circuit.annotations.map(note => note.row));
    for (let r = 1; r < newRow; r++) noteRows.add(r);
    for (const r of noteRows) hit('note', r, -1, railLeft, lineY(r) + 29, railRight - railLeft, 18, noteRows.has(r) && circuit.annotations.some(note => note.row === r) ? ' has-note' : '');
    for (const [r, row] of rowData) {
      row.forEach((cell, col) => {
        if (cell.operand) hit('cell', r, col, columnX(col) - 45, lineY(r) - 25, 90, 50);
        else hit('slot', r, col, columnX(col) - 45, lineY(r) - 25, 90, 50);
      });
    }
    // the wire tool's edge areas lie on top of the cell areas
    for (const [r, row] of rowData) {
      row.forEach((cell, col) => {
        if (col < columns - 1) hit('wireh', r, col, columnX(col) + 30, lineY(r) - 12, 40, 24);
        if (rowData.has(r + 1)) hit('wirev', r, col, columnX(col) - 12, lineY(r) + 10, 24, rowHeight - 20);
      });
    }
    for (let r = 1; r <= newRow; r++) hit('rowhead', r, -1, 0, lineY(r) - 14, railLeft - 6, 28);
    hit('new', newRow, -1, railLeft + 4, lineY(newRow) - 26, railRight - railLeft - 8, 52);
    add('text', { x: (railLeft + railRight) / 2, y: lineY(newRow) + 4, 'text-anchor': 'middle', class: 'pl-text', 'pointer-events': 'none' }, t('Drop an element here to add a rung'));
  }
  target.appendChild(svg);
}

// Parameter lists also hold deleted blocks, so only blocks that the circuit diagram uses are listed.
function renderBlockParameters(circuit, parameters) {
  const target = document.getElementById('plan-params');
  target.replaceChildren();
  const used = new Set();
  for (const { columns } of circuit.rows) {
    for (const cell of columns) {
      const match = cell.operand && /^([A-Z]+)(\d\d)/.exec(operandName(cell.operand));
      if (match) used.add(match[1] + match[2]);
    }
  }
  const rows = parameters.filter(block => used.has(block.name + String(block.number).padStart(2, '0')) && block.fields.length);
  if (!rows.length) return;
  const table = document.createElement('table');
  table.className = 'plan-params-table';
  const addRow = (tag, first, second) => {
    const row = document.createElement('tr');
    for (const text of [first, second]) {
      const cell = document.createElement(tag);
      cell.textContent = text;
      row.appendChild(cell);
    }
    table.appendChild(row);
  };
  addRow('th', t('Function block'), t('Parameters'));
  for (const block of rows) {
    addRow('td', block.name + String(block.number).padStart(2, '0'),
      block.fields.map(([label, value]) => t(label) + ' = ' + t(value)).join(', '));
  }
  target.appendChild(table);
}

// ── E60 editor (experimental) ───────────────────────────────────────────────
// A separate work surface on the same tested reader and writer as the Explorer. The input buffer stays in memory,
// every change produces a new buffer and only a downloaded copy leaves the page; the imported project is never touched.
// Palette elements are dragged onto an operand (change it) or onto the empty row at the end (new rung); clicking an
// operand or, with the comment tool, a row opens the same small form.
let editorBuffer = null;
let editorProject = null;
let editorName = '';
let editorTool = 'select';
let editorDragging = null;
let editorSelectedElement = null;

const EDITOR_CONTACTS = { 1: 'I', 6: 'M', 3: 'Q' };
const EDITOR_COILS = { 3: 'Q', 6: 'M' };
const EDITOR_COIL_FUNCTIONS = { 1: 'Contactor', 2: 'Impulse relay', 3: 'Set', 4: 'Reset' };

function editorStatus(message, error = false) {
  const node = document.getElementById('ed-status');
  node.textContent = message;
  node.style.color = error ? '#a32727' : '';
}

function editorSetTool(tool) {
  // a second click on the active tool switches back to Select
  if (tool === editorTool && tool !== 'select') tool = 'select';
  editorTool = tool;
  document.querySelectorAll('.ed-tools [data-tool]').forEach(node => {
    node.classList.toggle('active', node.dataset.tool === tool);
    node.setAttribute('aria-pressed', String(node.dataset.tool === tool));
  });
  const canvas = document.getElementById('ed-canvas');
  ['comment', 'wire', 'erase'].forEach(name => canvas.classList.toggle('tool-' + name, tool === name));
  editorStatus(tool === 'comment' ? t('Click a row to write or change its comment.')
    : tool === 'wire' ? t('Click the edge between two cells to join or separate them.')
    : tool === 'erase' ? t('Click an element or a wire to remove it.')
    : t('Click an element or drop one from the palette to change it.'));
}

function editorClosePopup() { document.querySelector('.ed-pop')?.remove(); }

// A small form next to the click. fields: { key, label, kind: select|number|check|text|area, options: [[value, label]], value, half }.
function editorPopup(point, title, fields, apply, onChange = null, actions = []) {
  editorClosePopup();
  const pop = document.createElement('form');
  pop.className = 'ed-pop';
  pop.appendChild(Object.assign(document.createElement('h4'), { textContent: title }));
  const inputs = {};
  let row = null;
  for (const field of fields) {
    const label = document.createElement('label');
    let input;
    if (field.kind === 'select') {
      input = document.createElement('select');
      for (const [value, text] of field.options) input.appendChild(Object.assign(document.createElement('option'), { value, textContent: text }));
      input.value = String(field.value);
    } else if (field.kind === 'area') {
      input = Object.assign(document.createElement('textarea'), { rows: 3, value: field.value ?? '' });
    } else if (field.kind === 'check') {
      input = Object.assign(document.createElement('input'), { type: 'checkbox', checked: !!field.value });
      label.className = 'is-check';
    } else {
      input = Object.assign(document.createElement('input'), { type: field.kind, value: field.value ?? '' });
      if (field.kind === 'number') { input.min = 1; input.max = 255; }
    }
    inputs[field.key] = input;
    const caption = document.createElement('span');
    caption.textContent = field.label;
    if (field.kind === 'check') label.append(input, caption); else label.append(caption, input);
    if (field.half) {
      if (!row) { row = document.createElement('div'); row.className = 'ed-pop-row'; pop.appendChild(row); }
      row.appendChild(label);
    } else { row = null; pop.appendChild(label); }
  }
  const buttons = document.createElement('div');
  buttons.className = 'ed-pop-buttons';
  const cancel = Object.assign(document.createElement('button'), { type: 'button', className: 'btn', textContent: t('Cancel') });
  cancel.onclick = editorClosePopup;
  for (const action of actions) {
    const button = Object.assign(document.createElement('button'), { type: 'button', className: 'btn', textContent: action.label });
    button.onclick = () => { editorClosePopup(); try { action.run(); } catch (error) { editorStatus(error.message, true); } };
    buttons.appendChild(button);
  }
  buttons.append(cancel);
  if (fields.length) buttons.append(Object.assign(document.createElement('button'), { type: 'submit', className: 'btn primary', textContent: t('Apply') }));
  pop.appendChild(buttons);
  pop.addEventListener('submit', event => {
    event.preventDefault();
    const values = {};
    for (const field of fields) {
      const input = inputs[field.key];
      values[field.key] = field.kind === 'check' ? input.checked : field.kind === 'number' || (field.kind === 'select' && input.value !== '' && !isNaN(Number(input.value))) ? Number(input.value) : field.kind === 'select' ? input.value : input.value.trim();
    }
    editorClosePopup();
    try { apply(values); } catch (error) { editorStatus(error.message, true); }
  });
  pop.addEventListener('keydown', event => { if (event.key === 'Escape') editorClosePopup(); });
  if (onChange) pop.addEventListener('input', event => onChange(event.target, inputs));
  document.getElementById('editor-panel').appendChild(pop);
  const box = pop.getBoundingClientRect();
  pop.style.left = Math.max(4, Math.min(point.x, window.innerWidth - box.width - 8)) + 'px';
  pop.style.top = Math.max(4, Math.min(point.y, window.innerHeight - box.height - 8)) + 'px';
  (pop.querySelector('input:not([type=checkbox]), textarea, select'))?.focus();
}

const editorOptions = map => Object.entries(map).map(([value, text]) => [value, typeof text === 'string' && /^[A-Z]$/.test(text) ? text : t(text)]);

// The stored name for an operand, '' when there is none or the number is not valid yet.
function editorNameFor(type, number) {
  return Number.isInteger(number) && number >= 1 && number <= 127 ? projectOperandName(editorBuffer, editorSelectedNet(), type, number) : '';
}

// operand = null places a new element into an empty or wire cell; mode 'branch' adds it in parallel to the contact at
// (row, col) instead. An existing element can also be removed (it leaves a wire) or get a parallel contact.
function editorEditOperand(point, row, col, operand, coil, preset, mode = null) {
  if (preset === TIMER_CLASS && !operand && mode !== 'branch') { editorPlaceTimer(point, row, col, coil); return; }
  if (preset === COUNTER_CLASS && !operand && mode !== 'branch') { editorPlaceCounter(point, row, col, coil); return; }
  const fresh = !operand || mode === 'branch';
  const current = operand ?? { type: 1, number: 1, negated: false, fn: 1, text: '' };
  const types = coil ? EDITOR_COILS : EDITOR_CONTACTS;
  if (operand && mode !== 'branch' && ![1, 3, 6].includes(operand.type)) {
    if (editorTimerParameters(point, row, col, operand) || editorCounterParameters(point, row, col, operand) || editorSwitchParameters(point, row, col, operand)) return;
    // the other function blocks can only be removed as a whole
    editorPopup(point, operandName(operand) + ' · ' + t('row') + ' ' + String(row).padStart(3, '0'), [], () => {}, null,
      [{ label: t('Remove function block'), run: () => editorRemoveElement(row, col) }]);
    return;
  }
  if (!fresh && (!(current.type in types) || (coil && !(current.fn in EDITOR_COIL_FUNCTIONS)))) {
    editorStatus(t('This element cannot be changed yet.'), true);
    return;
  }
  const net = editorSelectedNet();
  const shownType = preset in types ? preset : (fresh && !(current.type in types)) ? Number(Object.keys(types)[0]) : current.type;
  const number = fresh ? 1 : current.number;
  const fields = [
    { key: 'type', label: t('Type'), kind: 'select', options: editorOptions(types), value: shownType, half: true },
    { key: 'number', label: t('Number'), kind: 'number', value: number, half: true }
  ];
  if (coil) fields.push({ key: 'fn', label: t('Function'), kind: 'select', options: editorOptions(EDITOR_COIL_FUNCTIONS), value: fresh ? 1 : current.fn });
  else fields.push({ key: 'negated', label: t('Negated contact'), kind: 'check', value: fresh ? false : current.negated });
  fields.push({ key: 'label', label: t('Name'), kind: 'text', value: !fresh && shownType === current.type ? current.text : editorNameFor(shownType, number) });
  const title = mode === 'branch' ? t('Parallel contact') : (coil ? t('Coil') : t('Contact'));
  const actions = [];
  if (operand && mode !== 'branch') {
    actions.push({ label: t('Remove'), run: () => editorRemoveElement(row, col) });
    if (!coil) actions.push({ label: t('Parallel contact'), run: () => editorEditOperand(point, row, col, operand, false, null, 'branch') });
  }
  editorPopup(point, title + ' · ' + t('row') + ' ' + String(row).padStart(3, '0'), fields, values => {
    const next = { type: values.type, number: values.number, label: fresh ? (values.label || undefined) : (values.label !== current.text ? values.label : undefined) };
    if (coil) next.fn = values.fn; else next.negated = values.negated;
    if (mode === 'branch') editorCommit(addProjectBranch(editorBuffer, net, row, col, next), t('Branch added.'));
    else if (!operand) editorCommit(editProjectOperand(editorBuffer, net, row, col, next, { place: true }), t('Element placed.'));
    else editorCommit(editProjectOperand(editorBuffer, net, row, col, next), t('Element changed.'));
  }, (changed, inputs) => {
    // another operand brings the name that the project already holds for it
    if (changed !== inputs.type && changed !== inputs.number) return;
    inputs.label.value = editorNameFor(Number(inputs.type.value), Number(inputs.number.value));
  }, actions);
}

// A time as shown in easySoft: seconds.milliseconds (S) or minutes:seconds and hours:minutes (M:S, H:M).
function formatTimerValue(range, units) {
  if (range === 'S') return Math.floor(units / 1000) + '.' + String(units % 1000).padStart(3, '0');
  return Math.floor(units / 60) + ':' + String(units % 60).padStart(2, '0');
}

// Stored unit of a time range in milliseconds: S in ms, M:S in seconds, H:M in minutes.
const TIMER_UNIT_MS = { S: 1, MS: 1000, HM: 60000 };

function parseTimerValue(range, text) {
  const match = range === 'S' ? /^(\d+)(?:[.,](\d{1,3}))?$/.exec(text.trim()) : /^(\d+):(\d{1,2})$/.exec(text.trim());
  if (!match) throw new Error(t('Enter a time as seconds.milliseconds (12.345) or as 12:34.'));
  if (range === 'S') return Number(match[1]) * 1000 + Number((match[2] ?? '').padEnd(3, '0'));
  if (Number(match[2]) > 59) throw new Error(t('Enter a time as seconds.milliseconds (12.345) or as 12:34.'));
  return Number(match[1]) * 60 + Number(match[2]);
}

const isTimerOperand = operand => [COMPACT_TIMER_TYPE, EASY600_TIMER_TYPE].includes(operand.type) || Object.values(TIMER_MODES).some(({ cls }) => operand.type > cls && operand.type <= cls + 4);

// Mode, time range, set values and parameter display of a timing relay; returns false when the parameters cannot be read.
// In easy800 devices a set value is a constant time or an operand.
function editorTimerParameters(point, row, col, operand) {
  if (!isTimerOperand(operand)) return false;
  const net = editorSelectedNet();
  let current;
  try { current = readTimerParameters(editorBuffer, net, operand.number); } catch (error) { return false; }
  if (!current.mode) return false;
  const limit = current.family === 'easy600' ? 5 : current.family === 'compact' ? 7 : 9;
  const modes = Object.fromEntries(Object.entries(TIMER_MODE_LABELS).filter(([key]) => TIMER_MODES[key].mode <= limit).map(([key, label]) => [key, t(label)]));
  const single = current.family === 'easy600', operands = current.family === 'easy800' || current.family === 'compact';
  const sources = current.family === 'compact' ? Object.keys(COMPACT_TIMER_SOURCES) : Object.keys(EASY800_OPERANDS);
  const keys = single ? ['i1'] : ['i1', 'i2'];
  const show = (range, units) => units === null ? '' : formatTimerValue(range, units);
  let shown = current.base;
  const exact = {}, kindOf = {};
  const fields = [
    { key: 'mode', label: t('Mode'), kind: 'select', options: editorOptions(modes), value: current.mode },
    { key: 'base', label: t('Time range'), kind: 'select', options: [['S', 'S'], ['MS', 'M:S'], ['HM', 'H:M']], value: current.base, half: true },
    { key: 'display', label: t('Show parameters'), kind: 'check', value: current.display, half: true }
  ];
  for (const key of keys) {
    const units = current[key], slot = current[key + 'Operand'];
    exact[key] = units === null ? null : units * TIMER_UNIT_MS[current.base];
    kindOf[key] = slot ? slot.operand : 'const';
    if (operands) fields.push({ key: key + 'kind', label: t(key === 'i1' ? 'Source I1' : 'Source I2'), kind: 'select', options: [['const', t('Constant')], ...sources.map(name => [name, name])], value: kindOf[key] });
    const caption = t(key === 'i1' ? 'Set value I1' : 'Set value I2') + (key === 'i2' ? ' (' + t('modes with two times') + ')' : '');
    fields.push({ key, label: caption, kind: 'text', value: slot ? String(slot.number) : show(current.base, units) });
  }
  editorPopup(point, operandName(operand) + ' · ' + t('row') + ' ' + String(row).padStart(3, '0'), fields, values => {
    const next = { mode: values.mode, base: values.base, display: values.display };
    for (const key of keys) {
      const text = values[key].trim(), name = operands ? values[key + 'kind'] : 'const';
      if (name !== 'const') {
        if (!/^\d+$/.test(text)) throw new Error(t('Enter the number of the operand.'));
        next[key] = { operand: name, number: Number(text) };
      } else if (text !== '') next[key] = parseTimerValue(values.base, text);
    }
    editorCommit(setTimerParameters(editorBuffer, net, operand.number, next), t('Parameters changed.'));
  }, (changed, inputs) => {
    const isConstant = key => !operands || inputs[key + 'kind'].value === 'const';
    if (changed === inputs.base) {
      // another range keeps the time and shows it in its own unit; the exact time is remembered so that switching back and forth loses nothing
      for (const key of keys) {
        if (isConstant(key) && exact[key] !== null) inputs[key].value = formatTimerValue(changed.value, Math.floor(exact[key] / TIMER_UNIT_MS[changed.value]));
      }
      shown = changed.value;
      return;
    }
    for (const key of keys) {
      if (changed === inputs[key] && isConstant(key)) {
        try { exact[key] = changed.value.trim() === '' ? null : parseTimerValue(shown, changed.value) * TIMER_UNIT_MS[shown]; } catch (error) { exact[key] = null; }
      }
      if (operands && changed === inputs[key + 'kind']) {
        if (isConstant(key)) inputs[key].value = formatTimerValue(shown, Math.floor((exact[key] ?? 0) / TIMER_UNIT_MS[shown]));
        else if (!/^\d+$/.test(inputs[key].value.trim())) inputs[key].value = '1';
      }
    }
  }, [{ label: t('Remove function block'), run: () => editorRemoveElement(row, col) }]);
  return true;
}

// Time switches: the weekly switch (H in EASY500/600/700, HW in EASY800) and the yearly switch (HY, EASY800). Four channels, each with days and
// times (weekly) or two dates (yearly); an empty first day or an empty on date leaves the channel unused.
const SWITCH_OPERAND_TYPES = { 142: 'HW', 140: 'HY' };
const SWITCH_DAYS = ['Mon', 'Tue', 'Wed', 'Thu', 'Fri', 'Sat', 'Sun'];
function editorSwitchParameters(point, row, col, operand) {
  const net = editorSelectedNet();
  const compactGrid = editorProject.circuits.find(item => item.net === net)?.columnCount === 7;
  const kind = compactGrid ? ([290, 9].includes(operand.type) ? 'H' : null) : SWITCH_OPERAND_TYPES[operand.type];
  if (!kind || operand.fn !== 0) return false;
  let current;
  try { current = readSwitchParameters(editorBuffer, net, kind, operand.number); } catch (error) { return false; }
  const year = kind === 'HY', two = value => String(value).padStart(2, '0');
  const dateText = item => item ? two(item.day) + '.' + two(item.month) + '.' + (item.year ?? '') : '';
  const fields = [];
  for (let channel = 0; channel < 4; channel++) {
    const entry = current.channels[channel], name = t('Channel ' + 'ABCD'[channel]);
    if (year) {
      fields.push({ key: 'on' + channel, label: name + ' · ' + t('On') + ' (' + t('DD.MM. or DD.MM.YYYY') + ')', kind: 'text', value: dateText(entry?.on) });
      fields.push({ key: 'off' + channel, label: t('Off'), kind: 'text', value: dateText(entry?.off) });
    } else {
      const days = [['', '–'], ...SWITCH_DAYS.map((day, index) => [String(index), t(day)])];
      fields.push({ key: 'from' + channel, label: name + ' · ' + t('Days'), kind: 'select', options: days, value: entry ? String(entry.days[0]) : '', half: true });
      fields.push({ key: 'to' + channel, label: t('to'), kind: 'select', options: days, value: entry ? String(entry.days[1]) : '', half: true });
      fields.push({ key: 'on' + channel, label: t('On') + ' (HH:MM)', kind: 'text', value: entry ? two(entry.on[0]) + ':' + two(entry.on[1]) : '', half: true });
      fields.push({ key: 'off' + channel, label: t('Off') + ' (HH:MM)', kind: 'text', value: entry ? two(entry.off[0]) + ':' + two(entry.off[1]) : '', half: true });
    }
    fields.push({ key: 'display' + channel, label: t('Show parameters'), kind: 'check', value: current.display[channel] });
  }
  const parseTime = text => {
    const match = /^(\d{1,2}):(\d{2})$/.exec(text.trim());
    if (!match || Number(match[1]) > 23 || Number(match[2]) > 59) throw new Error(t('Enter the time as HH:MM.'));
    return [Number(match[1]), Number(match[2])];
  };
  const parseDate = text => {
    const match = /^(\d{1,2})\.(\d{1,2})\.(\d{4})?$/.exec(text.trim());
    if (!match || Number(match[1]) < 1 || Number(match[1]) > 31 || Number(match[2]) < 1 || Number(match[2]) > 12) throw new Error(t('Enter the date as DD.MM. or DD.MM.YYYY.'));
    return { day: Number(match[1]), month: Number(match[2]), year: match[3] ? Number(match[3]) : null };
  };
  editorPopup(point, operandName(operand) + ' · ' + t('row') + ' ' + String(row).padStart(3, '0'), fields, values => {
    const channels = [], display = [];
    for (let channel = 0; channel < 4; channel++) {
      display.push(values['display' + channel]);
      if (year) channels.push(values['on' + channel].trim() ? { on: parseDate(values['on' + channel]), off: parseDate(values['off' + channel]) } : null);
      else if (values['from' + channel] === '') channels.push(null);
      else {
        if (values['to' + channel] === '') throw new Error(t('Select both days.'));
        channels.push({ days: [Number(values['from' + channel]), Number(values['to' + channel])], on: parseTime(values['on' + channel]), off: parseTime(values['off' + channel]) });
      }
    }
    editorCommit(setSwitchParameters(editorBuffer, net, kind, operand.number, { channels, display }), t('Parameters changed.'));
  });
  return true;
}

const isCounterOperand = operand => (operand.type > COUNTER_CLASS && operand.type <= COUNTER_CLASS + 8) || operand.type === COMPACT_COUNTER_TYPE || operand.type === EASY600_COUNTER_TYPE;

// Operands of a counter relay (easy800): set values SH, SL, SV, output QV and the parameter display; returns false when they cannot be read.
function editorCounterParameters(point, row, col, operand) {
  if (!isCounterOperand(operand)) return false;
  const net = editorSelectedNet();
  const compactGrid = editorProject.circuits.find(item => item.net === net)?.columnCount === 7;
  let current;
  try { current = readCounterParameters(editorBuffer, net, operand.number); } catch (error) { return false; }
  if (compactGrid !== (current.family !== 'easy800')) return false;
  if (compactGrid) {
    // EASY500, 600 and 700: one set value and the parameter display
    const sources = current.family === 'compact';
    editorPopup(point, operandName(operand) + ' · ' + t('row') + ' ' + String(row).padStart(3, '0'), [
      ...(sources ? [{ key: 'kind', label: t('Source of the set value'), kind: 'select', options: [['const', t('Constant')], ...Object.keys(COMPACT_TIMER_SOURCES).map(name => [name, name])], value: current.source?.operand ?? 'const' }] : []),
      { key: 'value', label: t('Set value') + ' (0…9999)', kind: 'text', value: String(current.source ? current.source.number : current.value) },
      { key: 'display', label: t('Show parameters'), kind: 'check', value: current.display }
    ], values => {
      if (!/^\d+$/.test(values.value.trim())) throw new Error(t(sources && values.kind !== 'const' ? 'Enter the number of the operand.' : 'Enter a whole number.'));
      const next = sources && values.kind !== 'const' ? { source: { operand: values.kind, number: Number(values.value) } } : { source: null, value: Number(values.value) };
      editorCommit(setCounterParameters(editorBuffer, net, operand.number, { ...next, display: values.display }), t('Parameters changed.'));
    }, null, [{ label: t('Remove function block'), run: () => editorRemoveElement(row, col) }]);
    return true;
  }
  const names = key => key === 'qv' ? EASY800_OUTPUT_OPERANDS : Object.keys(EASY800_OPERANDS);
  const captions = { sh: 'SH', sl: 'SL', sv: 'SV', qv: 'QV' };
  const fields = [];
  for (const key of Object.keys(captions)) {
    fields.push({ key: key + 'kind', label: captions[key], kind: 'select', options: [['', '–'], ...names(key).map(name => [name, name])], value: current[key]?.operand ?? '', half: true });
    fields.push({ key, label: t('Number'), kind: 'text', value: current[key] ? String(current[key].number) : '', half: true });
  }
  fields.push({ key: 'display', label: t('Show parameters'), kind: 'check', value: current.display });
  editorPopup(point, operandName(operand) + ' · ' + t('row') + ' ' + String(row).padStart(3, '0'), fields, values => {
    const next = { display: values.display };
    for (const key of Object.keys(captions)) {
      const name = values[key + 'kind'], text = values[key].trim();
      if (!name) { next[key] = null; continue; }
      if (!/^\d+$/.test(text)) throw new Error(t('Enter the number of the operand.'));
      next[key] = { operand: name, number: Number(text) };
    }
    editorCommit(setCounterParameters(editorBuffer, net, operand.number, next), t('Parameters changed.'));
  }, (changed, inputs) => {
    // an operand without a number starts with 1, no operand clears the number
    for (const key of Object.keys(captions)) {
      if (changed !== inputs[key + 'kind']) continue;
      if (!changed.value) inputs[key].value = '';
      else if (!/^\d+$/.test(inputs[key].value.trim())) inputs[key].value = '1';
    }
  }, [{ label: t('Remove function block'), run: () => editorRemoveElement(row, col) }]);
  return true;
}

// Timing relay (default mode, default parameters): coil T..EN in the last column, contact T..Q1 elsewhere.
function editorPlaceTimer(point, row, col, coil) {
  const net = editorSelectedNet();
  const circuit = editorProject.circuits.find(item => item.net === net);
  const device = editorProject.configuredDevices.find(item => item.net === net);
  const highestMode = circuit.columnCount !== 7 ? Infinity : isEasy600(device?.model ?? '') ? 5 : 7;
  const used = [];
  for (const { columns } of circuit.rows) for (const cell of columns) if (cell.operand && ([COMPACT_TIMER_TYPE, EASY600_TIMER_TYPE].includes(cell.operand.type) && circuit.columnCount === 7 || Object.values(TIMER_MODES).some(({ cls }) => cell.operand.type > cls && cell.operand.type <= cls + 8))) used.push(cell.operand.number);
  for (const entry of editorProject.blockParametersByNet?.[net] ?? editorProject.blockParameters ?? []) if (entry.name === 'T') used.push(entry.number);
  // a coil starts the next relay, a contact reads the latest one
  const next = coil ? Math.max(0, ...used) + 1 : Math.max(1, ...used);
  const parts = coil ? { EN: 'T..EN · ' + t('enable') } : { Q1: 'T..Q1 · ' + t('output') };
  editorPopup(point, t('Timing relay') + ' · ' + t('row') + ' ' + String(row).padStart(3, '0'), [
    { key: 'part', label: t('Part'), kind: 'select', options: editorOptions(parts), value: coil ? 'EN' : 'Q1', half: true },
    { key: 'number', label: t('Number'), kind: 'number', value: next, half: true },
    ...(coil ? [{ key: 'mode', label: t('Mode'), kind: 'select', options: editorOptions(Object.fromEntries(Object.entries(TIMER_MODE_LABELS).filter(([key]) => TIMER_MODES[key].mode <= highestMode).map(([key, label]) => [key, t(label)]))), value: 'on-delayed' }] : [])
  ], values => editorCommit(placeProjectBlock(editorBuffer, net, row, col, { part: values.part, number: values.number, mode: coil ? values.mode : undefined }), t('Function block placed.') + ' ' + t('Click the block to set its times.')));
}

// Counter (easy800, default parameters): coil C..C_ (count) or C..RE (reset) in the last column, contact C..OF elsewhere.
function editorPlaceCounter(point, row, col, coil) {
  const net = editorSelectedNet();
  const circuit = editorProject.circuits.find(item => item.net === net);
  const compactGrid = circuit.columnCount === 7;
  const used = [];
  for (const { columns } of circuit.rows) for (const cell of columns) if (cell.operand && (compactGrid ? [COMPACT_COUNTER_TYPE, EASY600_COUNTER_TYPE].includes(cell.operand.type) : cell.operand.type > COUNTER_CLASS && cell.operand.type <= COUNTER_CLASS + 8)) used.push(cell.operand.number);
  for (const entry of editorProject.blockParametersByNet?.[net] ?? editorProject.blockParameters ?? []) if (entry.name === 'C') used.push(entry.number);
  const next = coil ? Math.max(0, ...used) + 1 : Math.max(1, ...used);
  const parts = coil ? { C_: 'C..C_ · ' + t('count'), RE: 'C..RE · ' + t('reset') } : { OF: 'C..OF · ' + t('output') };
  editorPopup(point, t('Counter') + ' · ' + t('row') + ' ' + String(row).padStart(3, '0'), [
    { key: 'part', label: t('Part'), kind: 'select', options: editorOptions(parts), value: coil ? 'C_' : 'OF', half: true },
    { key: 'number', label: t('Number'), kind: 'number', value: next, half: true }
  ], values => editorCommit(placeProjectBlock(editorBuffer, net, row, col, { kind: 'counter', part: values.part, number: values.number }), t('Function block placed.') + ' ' + t(compactGrid ? 'Click the block to set its set value.' : 'Click the block to set its operands.')));
}

// Removes the element in a cell: an I, Q or M element alone, a function block as a whole with its registry entry.
function editorRemoveElement(row, col) {
  const net = editorSelectedNet();
  const circuit = editorProject.circuits.find(item => item.net === net);
  const operand = circuit.rows.find(item => item.row === row)?.columns[col]?.operand;
  if (operand && ![1, 3, 6].includes(operand.type)) editorCommit(removeProjectBlock(editorBuffer, net, row, col, { registry: true }), t('Function block removed.'));
  else editorCommit(editProjectOperand(editorBuffer, net, row, col, null), t('Element removed.'));
}

// Menu of a row number: insert a row, delete a row or the whole rung (the rows that are joined by vertical wires).
function editorRowMenu(point, row) {
  const circuit = editorProject.circuits.find(item => item.net === editorSelectedNet());
  const cells = r => circuit.rows.find(item => item.row === r)?.columns ?? [];
  let first = row, last = row;
  while (first > 1 && cells(first - 1).some(cell => cell.down)) first--;
  while (cells(last).some(cell => cell.down)) last++;
  const options = [['above', t('Insert row above')], ['below', t('Insert row below')]];
  if (cells(row).length) options.push(['row', t('Delete row')], ['rung', t('Delete rung') + ' (' + first + (last > first ? '–' + last : '') + ')']);
  editorPopup(point, t('Row') + ' ' + String(row).padStart(3, '0'), [{ key: 'action', label: t('Action'), kind: 'select', options, value: 'above' }], values => {
    const net = editorSelectedNet();
    const change = { above: [row, 1], below: [row + 1, 1], row: [row, -1], rung: [first, first - last - 1] }[values.action];
    editorCommit(shiftProjectRows(editorBuffer, net, ...change), t('Rows changed.'));
  });
}

// The eraser on a cell without element removes its wires, including the matching ends in the neighbouring cells.
function editorEraseWire(row, col) {
  const circuit = editorProject.circuits.find(item => item.net === editorSelectedNet());
  const cell = (r, c) => circuit.rows.find(item => item.row === r)?.columns[c];
  const net = editorSelectedNet();
  const here = cell(row, col);
  if (!here || !(here.up || here.down || here.left || here.right)) { editorStatus(t('There is no wire here.'), true); return; }
  let next = editProjectOperand(editorBuffer, net, row, col, undefined, { wires: { up: false, down: false, left: false, right: false } });
  for (const [r, c, side] of [[row - 1, col, 'down'], [row + 1, col, 'up'], [row, col - 1, 'right'], [row, col + 1, 'left']]) {
    const other = cell(r, c);
    if (other && !other.operand && other[side]) next = editProjectOperand(next, net, r, c, undefined, { wires: { [side]: false } });
  }
  editorCommit(next, t('Wire removed.'));
}

// The wire tool joins or separates two neighbouring cells. Operands next to each other are always connected; a vertical
// connection needs wire cells on both sides.
function editorToggleWire(row, col, vertical) {
  const circuit = editorProject.circuits.find(item => item.net === editorSelectedNet());
  const cell = (r, c) => circuit.rows.find(item => item.row === r)?.columns[c];
  const [r2, c2] = vertical ? [row + 1, col] : [row, col + 1];
  const a = cell(row, col), b = cell(r2, c2);
  if (!a || !b) { editorStatus(t('There is no cell on the other side.'), true); return; }
  if (vertical && (a.operand || b.operand)) { editorStatus(t('A contact or coil has no vertical connection.'), true); return; }
  if (!vertical && a.operand && b.operand) { editorStatus(t('Operands next to each other are always connected.'), true); return; }
  const first = vertical ? 'down' : 'right', second = vertical ? 'up' : 'left';
  const joined = [a.operand ? 0 : a[first], b.operand ? 0 : b[second]].some(Boolean);
  const net = editorSelectedNet();
  let next = editorBuffer;
  if (!a.operand) next = editProjectOperand(next, net, row, col, undefined, { wires: { [first]: !joined } });
  if (!b.operand) next = editProjectOperand(next, net, r2, c2, undefined, { wires: { [second]: !joined } });
  editorCommit(next, t('Connection changed.'));
}

function editorEditComment(point, row) {
  const circuit = editorProject.circuits.find(item => item.net === editorSelectedNet());
  const note = circuit?.annotations.find(item => item.row === row);
  editorPopup(point, t('Comment') + ' · ' + t('row') + ' ' + String(row).padStart(3, '0'),
    [{ key: 'text', label: t('Empty text removes the comment'), kind: 'area', value: note ? note.text : '' }],
    values => editorCommit(setProjectComment(editorBuffer, editorSelectedNet(), row, values.text), values.text ? t('Comment saved.') : t('Comment removed.')));
}

// A new rung: one contact and one coil. preset = { kind, type } from the dragged palette element.
function editorAddRung(point, preset = null) {
  if (!editorBuffer) return;
  const contactType = preset?.kind === 'contact' ? preset.type : 1;
  const coilType = preset?.kind === 'coil' ? preset.type : 3;
  editorPopup(point, t('New rung'), [
    { key: 'contactType', label: t('Contact'), kind: 'select', options: editorOptions(EDITOR_CONTACTS), value: contactType, half: true },
    { key: 'contact', label: t('Number'), kind: 'number', value: 1, half: true },
    { key: 'contactName', label: t('Contact name'), kind: 'text', value: editorNameFor(contactType, 1) },
    { key: 'negated', label: t('Negated contact'), kind: 'check', value: false },
    { key: 'coilType', label: t('Coil'), kind: 'select', options: editorOptions(EDITOR_COILS), value: coilType, half: true },
    { key: 'coil', label: t('Number'), kind: 'number', value: 1, half: true },
    { key: 'coilName', label: t('Coil name'), kind: 'text', value: editorNameFor(coilType, 1) },
    { key: 'fn', label: t('Function'), kind: 'select', options: editorOptions(EDITOR_COIL_FUNCTIONS), value: 1 },
    { key: 'comment', label: t('Comment'), kind: 'area', value: '' }
  ], values => {
    const rung = {
      contacts: [{ type: values.contactType, number: values.contact, negated: values.negated, label: values.contactName }],
      coil: { type: values.coilType, number: values.coil, fn: values.fn, label: values.coilName }
    };
    if (values.comment) rung.comment = { text: values.comment };
    editorCommit(addProjectRung(editorBuffer, editorSelectedNet(), rung), t('Rung added.'));
  }, (changed, inputs) => {
    const pairs = [['contactType', 'contact', 'contactName'], ['coilType', 'coil', 'coilName']];
    for (const [type, number, name] of pairs) {
      if (changed === inputs[type] || changed === inputs[number]) inputs[name].value = editorNameFor(Number(inputs[type].value), Number(inputs[number].value));
    }
  });
}

function editorSetupDragAndDrop() {
  const canvas = document.getElementById('ed-canvas');
  if (!canvas || canvas.dataset.dragReady) return;
  canvas.dataset.dragReady = 'true';
  for (const tool of document.querySelectorAll('.ed-el[data-roles]')) {
    const payload = () => ({ type: Number(tool.dataset.type), roles: tool.dataset.roles.split(',') });
    tool.addEventListener('dragstart', event => {
      document.querySelectorAll('.ed-el.selected').forEach(item => item.classList.toggle('selected', item === tool));
      editorDragging = editorSelectedElement = payload();
      event.dataTransfer.effectAllowed = 'copy';
      event.dataTransfer.setData('application/x-plcdock-element', JSON.stringify(editorDragging));
      event.dataTransfer.setData('text/plain', tool.textContent.trim());
      canvas.classList.add('ed-dragging');
    });
    tool.addEventListener('dragend', () => { editorDragging = null; canvas.classList.remove('ed-dragging'); });
    // On touch displays a short tap selects the palette entry; a second interaction is still required to change a file.
    tool.addEventListener('click', event => {
      document.querySelectorAll('.ed-el.selected').forEach(item => item.classList.toggle('selected', item === tool));
      editorSelectedElement = payload();
      editorStatus(t('Drag an element onto a contact or coil to change it, or onto the empty row at the bottom to add a rung.'));
    });
  }
  const isCoilCell = hit => {
    const circuit = editorProject?.circuits.find(item => item.net === editorSelectedNet());
    return circuit && Number(hit.dataset.col) === circuit.columnCount - 1;
  };
  const roleFor = (payload, hit) => hit.dataset.kind === 'new'
    ? (payload.roles.includes('coil') ? 'coil' : 'contact')
    : isCoilCell(hit) ? 'coil' : 'contact';
  const accepts = (hit, payload = editorDragging) => !!hit && !!payload && ['new', 'cell', 'slot'].includes(hit.dataset.kind) && payload.roles.includes(roleFor(payload, hit));
  const cellOf = hit => {
    const circuit = editorProject.circuits.find(item => item.net === editorSelectedNet());
    return circuit.rows.find(item => item.row === Number(hit.dataset.row))?.columns[Number(hit.dataset.col)];
  };
  const applyPalette = (payload, hit, point) => {
    const kind = roleFor(payload, hit);
    if ((payload.type === TIMER_CLASS || payload.type === COUNTER_CLASS) && hit.dataset.kind === 'new') editorStatus(t('Drop a function block onto an empty position of a row.'), true);
    else if (hit.dataset.kind === 'new') editorAddRung(point, { kind, type: payload.type });
    else editorEditOperand(point, Number(hit.dataset.row), Number(hit.dataset.col), cellOf(hit).operand ?? null, kind === 'coil', payload.type);
  };
  canvas.addEventListener('dragover', event => {
    const hit = event.target.closest?.('.ed-hit');
    canvas.querySelectorAll('.ed-over').forEach(node => { if (node !== hit) node.classList.remove('ed-over'); });
    if (!accepts(hit)) return;
    event.preventDefault();
    event.dataTransfer.dropEffect = 'copy';
    hit.classList.add('ed-over');
  });
  canvas.addEventListener('dragleave', event => event.target.classList?.remove('ed-over'));
  canvas.addEventListener('drop', event => {
    const hit = event.target.closest?.('.ed-hit');
    canvas.querySelectorAll('.ed-over').forEach(node => node.classList.remove('ed-over'));
    if (!accepts(hit)) return;
    event.preventDefault();
    const point = { x: event.clientX, y: event.clientY }, preset = editorDragging;
    editorDragging = null; canvas.classList.remove('ed-dragging');
    applyPalette(preset, hit, point);
  });
  canvas.addEventListener('click', event => {
    const hit = event.target.closest?.('.ed-hit');
    if (!hit || !editorProject) return;
    const point = { x: event.clientX, y: event.clientY };
    const kind = hit.dataset.kind, at = [Number(hit.dataset.row), Number(hit.dataset.col)];
    try {
      if (kind === 'wireh' || kind === 'wirev') { if (editorTool === 'wire') editorToggleWire(...at, kind === 'wirev'); return; }
      if (kind === 'rowhead') { editorRowMenu(point, at[0]); return; }
      if (editorTool === 'wire') return;
      if (editorTool === 'erase' && kind === 'cell') { editorRemoveElement(...at); return; }
      if (editorTool === 'erase' && kind === 'slot') { editorEraseWire(...at); return; }
    } catch (error) { editorStatus(error.message, true); return; }
    if (kind === 'slot') { editorEditOperand(point, ...at, null, isCoilCell(hit), editorSelectedElement?.type ?? null); return; }
    if (editorSelectedElement && accepts(hit, editorSelectedElement)) applyPalette(editorSelectedElement, hit, point);
    else if (hit.dataset.kind === 'new') editorAddRung(point);
    else if (hit.dataset.kind === 'note') editorEditComment(point, Number(hit.dataset.row));
    else editorEditOperand(point, Number(hit.dataset.row), Number(hit.dataset.col), cellOf(hit).operand, !!isCoilCell(hit));
  });
  document.addEventListener('mousedown', event => { if (!event.target.closest?.('.ed-pop')) editorClosePopup(); });
}

if (typeof window !== 'undefined') window.addEventListener('DOMContentLoaded', editorSetupDragAndDrop);

async function editorOpenFile(file) {
  if (!file) return;
  try {
    editorLoadBuffer(await file.arrayBuffer(), file.name);
  } catch (error) {
    editorStatus(t('Could not open project') + ': ' + error.message, true);
  }
}

async function editorLoadImportedProject() {
  if (!projectMeta) { editorStatus(t('Import an E60 project in PLC Explorer first.'), true); return; }
  try {
    const file = await fetchProjectFile();
    editorLoadBuffer(await file.arrayBuffer(), file.name);
  } catch (error) {
    editorStatus(t('Could not load imported project') + ': ' + error.message, true);
  }
}

function editorLoadBuffer(buffer, name, keepNet = null) {
  const copy = buffer.slice(0);
  const parsed = parseProject(copy);
  if (!parsed) throw new Error('not a readable easySoft E60 project');
  editorBuffer = copy;
  editorProject = parsed;
  editorName = name || 'project.e60';
  document.getElementById('ed-file-name').textContent = editorName;
  document.getElementById('ed-download').disabled = false;
  document.getElementById('ed-add-station').disabled = false;
  const select = document.getElementById('ed-net');
  select.replaceChildren();
  const devices = parsed.configuredDevices.length ? parsed.configuredDevices : [...new Set(parsed.circuits.map(c => ({ net: c.net, model: '' })) )];
  for (const device of devices) {
    const option = document.createElement('option');
    option.value = device.net;
    option.textContent = 'NET ' + device.net + (device.name ? ' · ' + device.name : '') + (device.model ? ' · ' + device.model : '');
    select.appendChild(option);
  }
  const firstCircuit = parsed.circuits[0];
  if (firstCircuit) select.value = String(firstCircuit.net);
  if (keepNet !== null && [...select.options].some(option => option.value === String(keepNet))) select.value = String(keepNet);
  editorStatus(t('Project loaded. Changes are kept only in this editor session.'));
  editorRender();
}

function editorSelectedNet() { return Number(document.getElementById('ed-net').value); }

function editorRender() {
  editorClosePopup();
  const target = document.getElementById('ed-canvas');
  target.replaceChildren();
  if (!editorProject) return;
  const net = editorSelectedNet();
  const circuit = editorProject.circuits.find(item => item.net === net);
  const device = editorProject.configuredDevices.find(item => item.net === net);
  document.getElementById('ed-device').textContent = device ? (device.name || device.model || '') : '';
  if (!circuit) {
    const empty = document.createElement('div');
    empty.className = 'ed-empty';
    empty.append(t('This station has no visible circuit yet.') + ' ');
    const start = Object.assign(document.createElement('button'), { type: 'button', className: 'btn', textContent: t('Add first rung') });
    start.onclick = event => editorAddRung({ x: event.clientX, y: event.clientY });
    empty.appendChild(start);
    target.appendChild(empty);
    return;
  }
  renderCircuitSvg(circuit, target, { edit: true });
}

// Re-reads the written buffer, keeps the station the user is working on selected
// (a single device becomes NET-ID 1 when the first station is added) and reports the activity.
function editorCommit(next, activity, net = editorSelectedNet()) {
  if (!parseProject(next)) throw new Error('writer produced an unreadable project');
  editorLoadBuffer(next, editorName, net);
  editorStatus(activity + ' ' + t('Original file remains unchanged.'));
}

async function editorAddStation() {
  if (!editorBuffer) return;
  const answer = await promptDialog(t('Add station'), [{ label: t('New NET-ID (2–8)'), value: '2', other: false,
    options: [2, 3, 4, 5, 6, 7, 8].map(id => ({ value: id, label: 'NET-ID ' + id })) }], { ok: t('Add station') });
  if (!answer) return;
  const net = Number(answer[0]);
  if (!Number.isInteger(net)) return;
  try {
    editorCommit(addProjectStation(editorBuffer, net), t('NET {0} added.', net), net);
  } catch (error) { editorStatus(error.message, true); }
}

function editorDownload() {
  if (!editorBuffer) return;
  const base = editorName.replace(/\.e60$/i, '') || 'project';
  const link = document.createElement('a');
  link.href = URL.createObjectURL(new Blob([editorBuffer], { type: 'application/octet-stream' }));
  link.download = base + '-edited.e60';
  document.body.appendChild(link); link.click(); link.remove();
  setTimeout(() => URL.revokeObjectURL(link.href), 10000);
  editorStatus(t('Edited copy downloaded.'));
}


// The side columns fold in and out; the choice stays in this browser. Narrow windows start with the command list folded in.
function setSide(side, collapsed) {
  document.getElementById('workspace').classList.toggle('no-' + side, collapsed);
  const handle = document.getElementById('handle-' + side);
  const name = side === 'left' ? t('command list') : t('log');
  handle.title = handle.ariaLabel = collapsed ? t('Show the {0}', name) : t('Fold in the {0}', name);
  handle.setAttribute('aria-expanded', String(!collapsed));
}
// Every area (console, editor, explorer, circuit diagram) remembers its own state of the two side columns in this browser.
// Defaults: the explorer starts with the command list folded in (the display needs the room), the circuit diagram also
// with the log folded in (the diagram needs the width); narrow windows start with the command list folded in.
function sideArea() {
  if (!document.getElementById('editor-panel').hidden) return 'editor';
  if (document.getElementById('explorer-panel').hidden) return 'console';
  return document.getElementById('explorer-panel').classList.contains('plan') ? 'circuit' : 'explorer';
}
function sideKey(side) {
  const area = sideArea();
  return 'side-' + side + (area === 'console' ? '' : '-' + area);
}
function sideDefault(side) {
  const area = sideArea();
  if (side === 'left') return area === 'explorer' || area === 'circuit' || window.innerWidth < 900;
  return area === 'circuit';
}
function applySides() {
  ['left', 'right'].forEach(side => {
    const stored = rememberedChoice(sideKey(side));
    setSide(side, stored === null ? sideDefault(side) : stored === '1');
  });
}
function toggleSide(side) {
  const collapsed = !document.getElementById('workspace').classList.contains('no-' + side);
  setSide(side, collapsed);
  rememberChoice(sideKey(side), collapsed ? '1' : '0');
}
applySides();
