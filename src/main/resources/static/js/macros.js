// Macro editor: the fourth tab. A macro is a stored list of steps per PLC (REST: /api/v1/macros), run by the command
// run_macro <name> or by POST /api/v1/macros/<name>/run. Steps: if (guard), then (writes), wait, check.
// Operands are picked by name (the saved marker names) or typed as kind, NET-ID and index.

// The operand types that read_operand knows (a bit each); the letters are those of easySoft. Only outputs and markers are written.
const MACRO_KINDS = [[0, 'I', 'Input'], [1, 'Q', 'Output'], [2, 'R', ''], [3, 'S', ''], [4, 'M', 'Marker'], [5, 'P', ''],
  [11, 'SN', ''], [12, 'RN', '']];
const MACRO_WRITABLE = [1, 4];
const MACRO_OPS = ['==', '!=', '<', '>', '<=', '>='];
const MACRO_STEPS = [['if', 'If'], ['then', 'Then'], ['wait', 'Wait'], ['check', 'Check']];

let macroList = [];
let macroDraft = null;      // the macro that is edited: { name, steps }
let macroOriginal = null;   // its saved name, null for a new macro
let macroOriginalId = null; // its saved ID: the macro is called, saved and deleted by it
let macroDirty = false;
let macroDeleteArmed = false;
let macroFolder = null;
let macroRun = null;        // result lines of the last run

// The names of the macros per PLC, by ID and by name (lower case): the history shows a macro by its name.
window.macroNameCache = {};
function macroCacheFill(folder, macros) {
  const names = {};
  macros.forEach(m => { names[m.id.toLowerCase()] = m.name; names[m.name.toLowerCase()] = m.name; });
  window.macroNameCache[folder || ''] = names;
}
async function macroCacheRefresh(folder) {
  try {
    const response = await apiFetch(base(folder) + '/api/v1/macros', { signal: AbortSignal.timeout(6000) });
    const result = await response.json();
    if (response.ok && result.ok) macroCacheFill(folder, result.result.macros || []);
  } catch (error) { /* the history card then shows the ID */ }
}

function macroKindLetter(object) {
  const kind = MACRO_KINDS.find(k => k[0] === object);
  return kind ? kind[1] : 'O' + object;
}
function macroNames() {
  return markerCaches[cfg.folder || '']?.names || {};
}
// The ID a name leads to, as the server makes it: lower case ASCII, umlauts spelled out, other characters one hyphen.
function macroSlug(name) {
  return name.toLowerCase().replace(/ä/g, 'ae').replace(/ö/g, 'oe').replace(/ü/g, 'ue').replace(/ß/g, 'ss')
    .normalize('NFD').replace(/\p{M}+/gu, '').replace(/[^a-z0-9]+/g, '-').replace(/^-+|-+$/g, '');
}

const MACRO_EXPORT_FORMAT = 'plcdock-macros';
const MACRO_EXPORT_VERSION = 1;

function macroApi(path = '') {
  return base() + '/api/v1/macros' + path;
}
function macroStatus(text, error = false) {
  const el = document.getElementById('mc-status');
  el.textContent = text;
  el.classList.toggle('err', error);
}
function macroTouch() {
  macroDirty = true;
  macroDeleteArmed = false;
  macroUpdateButtons();
}

function macroNewStep(type) {
  const condition = () => ({ net: 1, object: 4, index: 1, op: '==', value: 1 });
  switch (type) {
    case 'if': return { type, match: 'all', conditions: [condition()], otherwise: '' };
    case 'then': return { type, actions: [{ net: 1, object: 4, index: 1, mode: 'pulse', ms: 100 }] };
    case 'wait': return { type, ms: 500 };
    default: return { type: 'check', match: 'all', conditions: [condition()], success: '', failure: '' };
  }
}

async function macrosRender() {
  if (macroFolder !== (cfg.folder || '')) {
    macroFolder = cfg.folder || '';
    macroDraft = null;
    macroOriginal = null;
    macroOriginalId = null;
    macroRun = null;
  }
  await macroLoad();
  macroRenderAll();
}
function macrosPlcChanged() {
  if (!document.getElementById('macro-panel').hidden) macrosRender();
}

async function macroLoad() {
  try {
    const response = await apiFetch(macroApi(), { signal: AbortSignal.timeout(6000) });
    const result = await response.json();
    if (!response.ok || !result.ok) throw new Error(result.error || response.status);
    macroList = result.result.macros || [];
    macroCacheFill(cfg.folder, macroList);
    macroStatus('');
  } catch (error) {
    macroList = [];
    macroStatus(t('Could not load the macros') + ': ' + error.message, true);
  }
}

function macroRenderAll() {
  const filter = document.getElementById('mc-filter');
  filter.oninput = macroRenderList;
  macroRenderList();
  macroRenderEditor();
}

function macroSummary(macro) {
  const steps = macro.steps || [];
  const writes = steps.filter(step => step.type === 'then').reduce((count, step) => count + (step.actions || []).length, 0);
  const parts = [steps.length + ' ' + t('steps')];
  if (writes) parts.push(writes + ' ' + t(writes === 1 ? 'write' : 'writes'));
  return parts.join(' · ');
}

function macroRenderList() {
  const list = document.getElementById('mc-list');
  const filter = document.getElementById('mc-filter');
  const query = filter.value.trim().toLowerCase();
  const shown = macroList.filter(macro => !query || (macro.name + ' ' + macro.id).toLowerCase().includes(query));
  document.getElementById('mc-count').textContent = t('{0} macros', macroList.length);
  list.replaceChildren();
  shown.forEach(macro => {
    const li = document.createElement('li');
    li.className = macro.id === macroOriginalId ? 'active' : '';
    li.title = macro.id;
    li.onclick = () => macroOpen(macro);
    const name = document.createElement('span');
    name.className = 'mc-list-name';
    name.textContent = macro.name;
    const summary = document.createElement('span');
    summary.className = 'mc-list-summary';
    summary.textContent = macroSummary(macro);
    li.append(name, summary);
    list.append(li);
  });
  if (!shown.length) {
    const li = document.createElement('li');
    li.className = 'empty';
    li.textContent = macroList.length ? t('No matching macros') : t('No macros yet');
    list.append(li);
  }
}

function macroOpen(macro) {
  macroDraft = JSON.parse(JSON.stringify(macro));
  macroOriginal = macro.name;
  macroOriginalId = macro.id || null;
  macroDirty = false;
  macroDeleteArmed = false;
  macroRun = null;
  macroRenderAll();
}
function macroNew() {
  macroDraft = { name: '', steps: [macroNewStep('if'), macroNewStep('then')] };
  macroOriginal = null;
  macroOriginalId = null;
  macroDirty = true;
  macroDeleteArmed = false;
  macroRun = null;
  macroRenderAll();
  document.getElementById('mc-name').focus();
}

// The copy is a new, unsaved macro with the same steps; its name gets "copy" and a number until it is free.
function macroDuplicate() {
  if (!macroDraft) return;
  const taken = new Set(macroList.map(m => m.name.toLowerCase()));
  const stem = (macroDraft.name.trim() || t('Macro')) + ' ' + t('copy');
  let name = stem;
  for (let n = 2; taken.has(name.toLowerCase()); n++) name = stem + ' ' + n;
  macroDraft = JSON.parse(JSON.stringify(macroDraft));
  macroDraft.name = name;
  delete macroDraft.id; // the copy gets an ID of its own
  macroOriginal = null;
  macroOriginalId = null;
  macroDirty = true;
  macroDeleteArmed = false;
  macroRun = null;
  macroRenderAll();
  const input = document.getElementById('mc-name');
  input.focus();
  input.select();
}

// ── Operand: pick by name, or kind + NET-ID + index ──
function macroOperandRow(operand, writable, onChange) {
  const row = document.createElement('span');
  row.className = 'mc-operand';
  const names = macroNames();
  const search = document.createElement('input');
  search.type = 'text';
  search.className = 'mc-search';
  search.placeholder = t('Name …');
  search.setAttribute('list', writable ? 'mc-names-w' : 'mc-names');
  const kind = document.createElement('select');
  const kinds = MACRO_KINDS.filter(k => !writable || MACRO_WRITABLE.includes(k[0]));
  if (!kinds.some(k => k[0] === operand.object)) kinds.push([operand.object, 'O' + operand.object, 'Object ' + operand.object]);
  kinds.forEach(([object, letter, label]) => {
    const option = document.createElement('option');
    option.value = object;
    option.textContent = label ? letter + ' ' + t(label) : letter;
    kind.append(option);
  });
  kind.value = operand.object;
  const net = document.createElement('input');
  net.type = 'number'; net.min = 0; net.max = 8; net.className = 'mc-num mc-net'; net.title = 'NET-ID';
  net.value = operand.net;
  const index = document.createElement('input');
  index.type = 'number'; index.min = 0; index.max = 65535; index.className = 'mc-num mc-index'; index.title = t('Index');
  index.value = operand.index;
  const reference = document.createElement('span');
  reference.className = 'mc-reference';
  const refresh = () => {
    const address = macroKindLetter(operand.object) + operand.index;
    const name = names[operand.net + '.' + operand.object + '.' + operand.index];
    reference.replaceChildren();
    const code = document.createElement('strong');
    code.textContent = address;
    reference.append(code, document.createTextNode((name ? ' · ' + name : '') + ' · NET ' + operand.net));
  };
  refresh();
  const changed = () => { refresh(); onChange(); };
  kind.onchange = () => { operand.object = +kind.value; changed(); };
  net.oninput = () => { operand.net = +net.value; changed(); };
  index.oninput = () => { operand.index = +index.value; changed(); };
  search.onchange = () => {
    const hit = macroNameIndex(writable).get(search.value);
    if (!hit) return;
    operand.net = hit.net; operand.object = hit.object; operand.index = hit.index;
    net.value = hit.net; index.value = hit.index; kind.value = hit.object;
    search.value = '';
    changed();
  };
  row.append(search, kind, document.createTextNode(' NET '), net, document.createTextNode(' #'), index, reference);
  return row;
}

// The saved names as picker entries: "Name (M5, NET 1)" -> operand. Built once per rendering of the lists.
function macroNameIndex(writable) {
  const map = new Map();
  Object.entries(macroNames()).forEach(([key, text]) => {
    const [net, object, index] = key.split('.').map(Number);
    if (![net, object, index].every(Number.isInteger)) return;
    if (writable && !MACRO_WRITABLE.includes(object)) return;
    map.set(text + ' (' + macroKindLetter(object) + index + ', NET ' + net + ')', { net, object, index });
  });
  return map;
}
function macroFillNameLists() {
  ['mc-names', 'mc-names-w'].forEach(id => {
    const list = document.getElementById(id);
    list.replaceChildren();
    [...macroNameIndex(id === 'mc-names-w').keys()].sort().forEach(value => {
      const option = document.createElement('option');
      option.value = value;
      list.append(option);
    });
  });
}

// ── Editor ──
function macroField(label, control) {
  const wrap = document.createElement('label');
  wrap.className = 'mc-field';
  const text = document.createElement('span');
  text.textContent = label;
  wrap.append(text, control);
  return wrap;
}
function macroTextInput(object, key, placeholder) {
  const input = document.createElement('input');
  input.type = 'text';
  input.maxLength = 120;
  input.placeholder = placeholder;
  input.value = object[key] || '';
  input.oninput = () => { object[key] = input.value; macroTouch(); };
  return input;
}
function macroNumberInput(object, key, min, max) {
  const input = document.createElement('input');
  input.type = 'number'; input.min = min; input.max = max; input.className = 'mc-num';
  input.value = object[key];
  input.oninput = () => { object[key] = +input.value; macroTouch(); };
  return input;
}
function macroIconButton(text, title, onclick, disabled = false) {
  const button = document.createElement('button');
  button.type = 'button';
  button.className = 'btn icon-btn mc-small';
  button.textContent = text;
  button.title = title;
  button.setAttribute('aria-label', title);
  button.disabled = disabled;
  button.onclick = onclick;
  return button;
}

function macroConditions(step) {
  const box = document.createElement('div');
  box.className = 'mc-rows';
  if (step.conditions.length > 1) {
    const match = document.createElement('select');
    [['all', 'all of these hold'], ['any', 'any of these holds']].forEach(([value, text]) => {
      const option = document.createElement('option');
      option.value = value; option.textContent = t(text);
      match.append(option);
    });
    match.value = step.match || 'all';
    match.onchange = () => { step.match = match.value; macroTouch(); };
    box.append(match);
  }
  step.conditions.forEach((condition, i) => {
    const row = document.createElement('div');
    row.className = 'mc-row';
    const op = document.createElement('select');
    op.className = 'mc-op';
    MACRO_OPS.forEach(value => {
      const option = document.createElement('option');
      option.value = value; option.textContent = value;
      op.append(option);
    });
    op.value = condition.op || '==';
    op.onchange = () => { condition.op = op.value; macroTouch(); };
    const value = macroNumberInput(condition, 'value', -2147483648, 2147483647);
    value.classList.add('mc-value');
    row.append(macroOperandRow(condition, false, macroTouch), op, value,
      macroIconButton('×', t('Remove condition'), () => { step.conditions.splice(i, 1); macroTouch(); macroRenderEditor(); }, step.conditions.length < 2));
    box.append(row);
  });
  if (step.conditions.length < 8) {
    box.append(macroIconButton('+ ' + t('Condition'), t('Add condition'), () => {
      step.conditions.push({ net: 1, object: 4, index: 1, op: '==', value: 1 });
      macroTouch(); macroRenderEditor();
    }));
  }
  return box;
}

function macroActions(step) {
  const box = document.createElement('div');
  box.className = 'mc-rows';
  step.actions.forEach((action, i) => {
    const row = document.createElement('div');
    row.className = 'mc-row';
    const mode = document.createElement('select');
    mode.className = 'mc-mode';
    [['set', 'Set'], ['pulse', 'Pulse']].forEach(([value, text]) => {
      const option = document.createElement('option');
      option.value = value; option.textContent = t(text);
      mode.append(option);
    });
    mode.value = action.mode;
    mode.onchange = () => {
      action.mode = mode.value;
      if (action.mode === 'set') { action.value = action.value ?? 1; delete action.ms; }
      else { action.ms = action.ms || 100; delete action.value; }
      macroTouch(); macroRenderEditor();
    };
    row.append(macroOperandRow(action, true, macroTouch), mode);
    if (action.mode === 'set') {
      const value = macroNumberInput(action, 'value', 0, 255);
      value.classList.add('mc-value');
      row.append(value);
    } else {
      const duration = macroNumberInput(action, 'ms', 1, 60000);
      duration.classList.add('mc-duration');
      row.append(duration, document.createTextNode(' ms'));
    }
    row.append(macroIconButton('×', t('Remove action'), () => { step.actions.splice(i, 1); macroTouch(); macroRenderEditor(); }, step.actions.length < 2));
    box.append(row);
  });
  if (step.actions.length < 8) {
    box.append(macroIconButton('+ ' + t('Action'), t('Add action'), () => {
      step.actions.push({ net: 1, object: 4, index: 1, mode: 'pulse', ms: 100 });
      macroTouch(); macroRenderEditor();
    }));
  }
  return box;
}

function macroStepBlock(step, i, count) {
  const block = document.createElement('div');
  block.className = 'mc-step mc-' + step.type;
  const head = document.createElement('div');
  head.className = 'mc-step-head';
  const title = document.createElement('b');
  title.textContent = (i + 1) + ' · ' + t(MACRO_STEPS.find(s => s[0] === step.type)[1]);
  const spacer = document.createElement('span');
  spacer.className = 'spacer';
  head.append(title, spacer,
    macroIconButton('↑', t('Move up'), () => { [macroDraft.steps[i - 1], macroDraft.steps[i]] = [macroDraft.steps[i], macroDraft.steps[i - 1]]; macroTouch(); macroRenderEditor(); }, i === 0),
    macroIconButton('↓', t('Move down'), () => { [macroDraft.steps[i + 1], macroDraft.steps[i]] = [macroDraft.steps[i], macroDraft.steps[i + 1]]; macroTouch(); macroRenderEditor(); }, i === count - 1),
    macroIconButton('×', t('Remove step'), () => { macroDraft.steps.splice(i, 1); macroTouch(); macroRenderEditor(); }, count < 2));
  block.append(head);
  if (step.type === 'if') {
    block.append(macroConditions(step), macroField(t('If not met, end with the message'), macroTextInput(step, 'otherwise', t('Already on'))));
  } else if (step.type === 'then') {
    block.append(macroActions(step));
  } else if (step.type === 'wait') {
    const row = document.createElement('div');
    row.className = 'mc-row';
    const duration = macroNumberInput(step, 'ms', 0, 10000);
    duration.classList.add('mc-duration');
    row.append(duration, document.createTextNode(' ms'));
    block.append(row);
  } else {
    block.append(macroConditions(step),
      macroField(t('Message when it holds'), macroTextInput(step, 'success', t('Light is on'))),
      macroField(t('Message when it does not'), macroTextInput(step, 'failure', t('Light did not react'))));
  }
  return block;
}

function macroRenderEditor() {
  macroFillNameLists();
  const empty = document.getElementById('mc-empty');
  const editor = document.getElementById('mc-editor');
  empty.hidden = !!macroDraft;
  editor.hidden = !macroDraft;
  if (!macroDraft) return;
  const name = document.getElementById('mc-name');
  name.value = macroDraft.name;
  name.oninput = () => { macroDraft.name = name.value; macroTouch(); macroShowIdHint(); };
  const id = document.getElementById('mc-id');
  id.value = macroDraft.id || '';
  id.oninput = () => { macroDraft.id = id.value.trim().toLowerCase(); macroTouch(); };
  macroShowIdHint();
  const steps = document.getElementById('mc-steps');
  steps.replaceChildren();
  macroDraft.steps.forEach((step, i) => steps.append(macroStepBlock(step, i, macroDraft.steps.length)));
  const add = document.getElementById('mc-add');
  add.replaceChildren();
  MACRO_STEPS.forEach(([type, text]) => {
    add.append(macroIconButton('+ ' + t(text), t('Add step'), () => {
      if (macroDraft.steps.length >= 50) return;
      macroDraft.steps.push(macroNewStep(type)); macroTouch(); macroRenderEditor();
    }));
  });
  macroUpdateButtons();
  macroRenderCall();
  macroRenderRun();
}

// A macro without an ID yet shows the one its name leads to; it can be typed over.
function macroShowIdHint() {
  document.getElementById('mc-id').placeholder = macroSlug(macroDraft.name || '') || 'macro';
}

function macroRenderCall() {
  const box = document.getElementById('mc-call');
  box.replaceChildren();
  if (!macroOriginalId) { box.textContent = t('Save the macro to get its call.'); return; }
  [['Command', 'run_macro ' + macroOriginalId],
    ['curl', "curl -X POST '" + macroApi('/' + macroOriginalId + '/run') + "'"]].forEach(([label, text]) => {
    const line = document.createElement('div');
    const name = document.createElement('span');
    name.textContent = label;
    const code = document.createElement('code');
    code.textContent = text;
    line.append(name, code);
    box.append(line);
  });
}

function macroRenderRun() {
  const box = document.getElementById('mc-run');
  box.replaceChildren();
  box.hidden = !macroRun;
  if (!macroRun) return;
  const head = document.createElement('div');
  head.className = 'mc-run-head ' + macroRun.status;
  head.textContent = (macroRun.dry ? t('Test run') + ': ' : '') + macroRun.status + ' – ' + macroRun.message;
  box.append(head);
  (macroRun.steps || []).forEach(line => {
    const div = document.createElement('div');
    div.textContent = line;
    box.append(div);
  });
}

function macroUpdateButtons() {
  if (!macroDraft) return;
  const saved = !!macroOriginalId && !macroDirty;
  document.getElementById('mc-save').disabled = !macroDirty;
  document.getElementById('mc-test').disabled = !saved;
  document.getElementById('mc-exec').disabled = !saved;
  document.getElementById('mc-delete').disabled = !macroOriginalId;
  document.getElementById('mc-delete').textContent = macroDeleteArmed ? t('Really delete?') : t('Delete');
  document.getElementById('mc-dirty').hidden = !macroDirty;
}

// What is sent: only the fields that belong to the step type, no empty messages.
function macroClean(draft) {
  const copy = { name: draft.name.trim(), steps: [] };
  if ((draft.id || '').trim()) copy.id = draft.id.trim();
  draft.steps.forEach(step => {
    const out = { type: step.type };
    if (step.type === 'if' || step.type === 'check') {
      out.match = step.match || 'all';
      out.conditions = step.conditions.map(c => ({ net: c.net, object: c.object, index: c.index, op: c.op || '==', value: c.value }));
      const texts = step.type === 'if' ? ['otherwise'] : ['success', 'failure'];
      texts.forEach(key => { if ((step[key] || '').trim()) out[key] = step[key].trim(); });
    } else if (step.type === 'then') {
      out.actions = step.actions.map(a => a.mode === 'set'
        ? { net: a.net, object: a.object, index: a.index, mode: 'set', value: a.value }
        : { net: a.net, object: a.object, index: a.index, mode: 'pulse', ms: a.ms });
    } else {
      out.ms = step.ms;
    }
    copy.steps.push(out);
  });
  return copy;
}

async function macroSave() {
  if (!macroDraft) return;
  const payload = macroClean(macroDraft);
  if (!payload.name) { macroStatus(t('A macro needs a name'), true); return; }
  if (!macroOriginalId) {
    // a new macro must not overwrite one that exists
    const taken = macroList.some(m => m.name.toLowerCase() === payload.name.toLowerCase() || m.id === (payload.id || macroSlug(payload.name))
      || macroSlug(m.name) === macroSlug(payload.name));
    if (taken) { macroStatus(t('A macro with this name or ID exists'), true); return; }
  }
  try {
    const response = await apiFetch(macroApi('/' + (macroOriginalId || payload.id || macroSlug(payload.name) || 'macro')), {
      method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(payload) });
    const result = await response.json();
    if (!response.ok || !result.ok) throw new Error(result.error || response.status);
    macroStatus(t('Saved'));
    await macroLoad();
    macroOpen(macroList.find(m => m.id === result.result.id) || result.result);
  } catch (error) {
    macroStatus(t('Could not save') + ': ' + error.message, true);
  }
}

async function macroDelete() {
  if (!macroOriginalId) return;
  if (!macroDeleteArmed) { macroDeleteArmed = true; macroUpdateButtons(); return; }
  try {
    const response = await apiFetch(macroApi('/' + macroOriginalId), { method: 'DELETE' });
    const result = await response.json();
    if (!response.ok || !result.ok) throw new Error(result.error || response.status);
    macroDraft = null; macroOriginal = null; macroOriginalId = null; macroDirty = false; macroDeleteArmed = false; macroRun = null;
    await macroLoad();
    macroRenderAll();
    macroStatus(t('Deleted'));
  } catch (error) {
    macroStatus(t('Could not delete') + ': ' + error.message, true);
  }
}

function macroUsedOperands(macros) {
  const operands = new Map();
  macros.forEach(macro => (macro.steps || []).forEach(step => {
    const values = step.type === 'then' ? step.actions : step.conditions;
    (values || []).forEach(value => {
      if (![value.net, value.object, value.index].every(Number.isInteger)) return;
      operands.set(value.net + '.' + value.object + '.' + value.index, value);
    });
  }));
  return operands;
}

function macroPayload(macros, labels) {
  return { format: MACRO_EXPORT_FORMAT, version: MACRO_EXPORT_VERSION, macros, labels };
}

async function macroChecksum(payload) {
  const bytes = new TextEncoder().encode(JSON.stringify(payload));
  const digest = await crypto.subtle.digest('SHA-256', bytes);
  return Array.from(new Uint8Array(digest), byte => byte.toString(16).padStart(2, '0')).join('');
}

async function macroGzip(text) {
  const stream = new Blob([text]).stream().pipeThrough(new CompressionStream('gzip'));
  return new Blob([await new Response(stream).arrayBuffer()], { type: 'application/gzip' });
}

async function macroBundle(file) {
  const bytes = new Uint8Array(await file.arrayBuffer());
  const gzipped = bytes[0] === 0x1f && bytes[1] === 0x8b;
  if (!gzipped) return JSON.parse(new TextDecoder().decode(bytes));
  if (!('DecompressionStream' in window)) throw new Error(t('This browser cannot open compressed macro files'));
  const stream = new Blob([bytes]).stream().pipeThrough(new DecompressionStream('gzip'));
  return JSON.parse(await new Response(stream).text());
}

// A macro file intentionally holds only macro definitions and the labels of its referenced operands. The labels are
// comparison data, never imported settings: they can warn about a mismatched PLC project without changing it.
async function macroExport() {
  const macros = macroList;
  const names = macroNames();
  const labels = {};
  macroUsedOperands(macros).forEach((value, key) => {
    if (names[key]) labels[key] = names[key];
  });
  try {
    const payload = macroPayload(macros, labels);
    const file = { ...payload, checksum: await macroChecksum(payload) };
    const url = URL.createObjectURL(await macroGzip(JSON.stringify(file)));
    const link = document.createElement('a');
    link.href = url;
    link.download = 'plcdock-macros.json.gz';
    link.click();
    URL.revokeObjectURL(url);
    macroStatus(t('Exported {0} macros', macros.length));
  } catch (error) {
    macroStatus(t('Could not export macros') + ': ' + error.message, true);
  }
}

function macroConflicting(existing, macro) {
  const name = String(macro.name || '').trim().toLowerCase();
  const id = String(macro.id || macroSlug(macro.name || '')).trim().toLowerCase();
  return existing.find(saved => saved.id.toLowerCase() === id
    || saved.name.trim().toLowerCase() === name
    || macroSlug(saved.name).toLowerCase() === macroSlug(macro.name || '').toLowerCase());
}

function macroImportCopy(macro, existing) {
  const copy = JSON.parse(JSON.stringify(macro));
  const taken = new Set(existing.map(item => item.name.trim().toLowerCase()));
  const stem = (copy.name.trim() || t('Macro')) + ' ' + t('copy');
  let name = stem;
  for (let n = 2; taken.has(name.toLowerCase()); n++) name = stem + ' ' + n;
  copy.name = name;
  delete copy.id;
  return copy;
}

function macroLabelComparison(labels) {
  const target = macroNames();
  const rows = [];
  Object.entries(labels || {}).forEach(([key, source]) => {
    if (typeof source !== 'string' || !source.trim()) return;
    const destination = target[key];
    if (destination === source) return;
    rows.push({ key, source, destination: destination || '' });
  });
  return rows;
}

async function macroImport(file) {
  if (!file) return;
  try {
    let bundle;
    try { bundle = await macroBundle(file); } catch (error) { throw new Error(t('This is not a PlcDock macro file')); }
    if (!bundle || bundle.format !== MACRO_EXPORT_FORMAT || bundle.version !== MACRO_EXPORT_VERSION || !Array.isArray(bundle.macros)
      || typeof bundle.checksum !== 'string' || bundle.checksum !== await macroChecksum(macroPayload(bundle.macros, bundle.labels || {}))) {
      throw new Error(t('This is not a PlcDock macro file'));
    }
    const conflicts = bundle.macros.filter(macro => macroConflicting(macroList, macro)).length;
    const labelWarnings = macroLabelComparison(bundle.labels);
    const message = t('"{0}" contains {1} macros. {2} conflict with a macro of this PLC. The numeric operands are kept exactly; names are not imported.', file.name, bundle.macros.length, conflicts)
      + (labelWarnings.length ? '\n\n' + t('{0} referenced labels do not match this PLC. Check them before importing.', labelWarnings.length) : '');
    const values = await appDialog({
      title: t('Import macros'),
      message,
      code: labelWarnings.length ? labelWarnings.slice(0, 12).map(row => row.key + ': ' + row.source + ' → ' + (row.destination || t('no local label'))).join('\n')
        + (labelWarnings.length > 12 ? '\n…' : '') : '',
      fields: [{ label: t('When a macro already exists'), value: 'copy', other: false, options: [
        { value: 'copy', label: t('Import as copies (recommended)') },
        { value: 'skip', label: t('Skip conflicting macros') },
        { value: 'replace', label: t('Replace conflicting macros') },
      ] }],
      ok: t('Import')
    });
    if (!values) return;
    const policy = values[0];
    const pending = [];
    const simulated = [...macroList];
    for (const macro of bundle.macros) {
      if (!macro || typeof macro !== 'object') throw new Error(t('The macro file contains an invalid macro'));
      const conflict = macroConflicting(simulated, macro);
      if (conflict && policy === 'skip') continue;
      const incoming = conflict && policy === 'copy' ? macroImportCopy(macro, simulated) : macro;
      pending.push({ macro: incoming, replacing: conflict?.id || null });
      const index = conflict ? simulated.indexOf(conflict) : -1;
      if (index >= 0 && policy === 'replace') simulated[index] = incoming;
      else simulated.push(incoming);
    }
    let imported = 0;
    for (const item of pending) {
      const reference = item.replacing || item.macro.id || macroSlug(item.macro.name) || 'macro';
      const response = await apiFetch(macroApi('/' + encodeURIComponent(reference)), {
        method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify(item.macro),
      });
      const result = await response.json();
      if (!response.ok || !result.ok) throw new Error(result.error || response.status);
      imported++;
    }
    await macroLoad();
    macroRenderAll();
    macroStatus(t('Imported {0} macros', imported));
  } catch (error) {
    macroStatus(t('Could not import macros') + ': ' + error.message, true);
  } finally {
    document.getElementById('mc-import-file').value = '';
  }
}

// dry: only reads and reports what would happen. A real run writes to the PLC.
async function macroExecute(dry) {
  if (!macroOriginalId || macroDirty) return;
  macroStatus(t('running …'));
  addToHistory('run_macro ' + macroOriginalId + (dry ? ' dry' : ''));
  try {
    const response = await apiFetch(macroApi('/' + macroOriginalId + '/run'), {
      method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ dry }) });
    const result = await response.json();
    const run = result.result;
    if (!run) throw new Error(result.error || response.status);
    macroRun = run;
    macroStatus('');
  } catch (error) {
    macroRun = null;
    macroStatus(t('Run failed') + ': ' + error.message, true);
  }
  macroRenderRun();
}
