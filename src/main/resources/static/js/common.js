// Theme: stored choice, otherwise the system setting (see shared.css)
(function theme() {
  let stored = null;
  try { stored = localStorage.getItem('theme'); } catch (e) { /* storage unavailable */ }
  if (stored === 'light' || stored === 'dark') document.documentElement.dataset.theme = stored;
})();


const ICONS = {
  gauge: '<path d="M4 18a9 9 0 1 1 16 0"/><path d="M12 14l4-5"/><circle cx="12" cy="14" r="1.2"/>',
  plug: '<path d="M9 2v6M15 2v6"/><path d="M6 8h12v3a6 6 0 0 1-12 0z"/><path d="M12 17v5"/>',
  wave: '<circle cx="12" cy="12" r="2"/><path d="M16.2 7.8a6 6 0 0 1 0 8.4M7.8 16.2a6 6 0 0 1 0-8.4M19.1 4.9a10 10 0 0 1 0 14.2M4.9 19.1a10 10 0 0 1 0-14.2"/>',
  box: '<path d="M21 8l-9-5-9 5v8l9 5 9-5z"/><path d="M3 8l9 5 9-5M12 13v8"/>',
  rec: '<circle cx="12" cy="12" r="9"/><circle cx="12" cy="12" r="3.5" fill="currentColor"/>',
  filetext: '<path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z"/><path d="M14 3v5h5M9 13h6M9 17h4"/>',
  sun: '<circle cx="12" cy="12" r="4"/><path d="M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4"/>',
  moon: '<path d="M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z"/>',
  logout: '<path d="M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4"/><path d="M16 17l5-5-5-5"/><path d="M21 12H9"/>',
  login: '<path d="M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4"/><path d="M10 17l5-5-5-5"/><path d="M15 12H3"/>',
  terminal: '<path d="M4 6l6 6-6 6"/><path d="M13 19h7"/>',
  code: '<path d="M8 7l-5 5 5 5"/><path d="M16 7l5 5-5 5"/><path d="M14 4l-4 16"/>',
  sliders: '<path d="M4 6h8M18 6h2M4 12h2M12 12h8M4 18h10M20 18h0"/><circle cx="15" cy="6" r="2"/><circle cx="9" cy="12" r="2"/><circle cx="17" cy="18" r="2"/>',
  cpu: '<rect x="6" y="6" width="12" height="12" rx="2"/><rect x="9.5" y="9.5" width="5" height="5"/><path d="M9 2v3M15 2v3M9 19v3M15 19v3M2 9h3M2 15h3M19 9h3M19 15h3"/>',
  lock: '<rect x="4" y="11" width="16" height="10" rx="2"/><path d="M8 11V7a4 4 0 0 1 8 0v4"/>',
  activity: '<path d="M3 12h4l3 8 4-16 3 8h4"/>',
  file: '<path d="M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z"/><path d="M14 3v5h5"/>',
  home: '<path d="M3 11l9-8 9 8"/><path d="M5 10v10h14V10"/>',
  grid: '<rect x="3" y="3" width="7" height="7" rx="1"/><rect x="14" y="3" width="7" height="7" rx="1"/><rect x="3" y="14" width="7" height="7" rx="1"/><rect x="14" y="14" width="7" height="7" rx="1"/>',
  edit: '<path d="M4 20h4L19 9l-4-4L4 16z"/><path d="M13.5 6.5l4 4"/>',
  globe: '<circle cx="12" cy="12" r="9"/><path d="M3 12h18"/><path d="M12 3a14 14 0 0 1 0 18M12 3a14 14 0 0 0 0 18"/>'
  ,close: '<path d="M6 6l12 12M18 6L6 18"/>'
  ,plus: '<path d="M12 5v14M5 12h14"/>'
  ,upload: '<path d="M12 16V3M7 8l5-5 5 5"/><path d="M5 15v4a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-4"/>'
  ,download: '<path d="M12 3v13M7 11l5 5 5-5"/><path d="M5 20h14"/>'
  ,save: '<path d="M5 3h12l3 3v15H5z"/><path d="M8 3v6h8V3M8 21v-7h8v7"/>'
  ,check: '<path d="M5 12l4 4L19 6"/>'
  ,play: '<path d="M8 5v14l11-7z"/>'
  ,copy: '<rect x="9" y="9" width="11" height="11" rx="2"/><path d="M15 9V5a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v8a2 2 0 0 0 2 2h4"/>'
  ,trash: '<path d="M4 7h16M10 11v6M14 11v6M5 7l1 12a2 2 0 0 0 2 2h8a2 2 0 0 0 2-2l1-12M9 7V4h6v3"/>'
};

function icon(name, size = 18) {
  return '<svg viewBox="0 0 24 24" width="' + size + '" height="' + size + '" fill="none" stroke="currentColor" stroke-width="2" ' +
    'stroke-linecap="round" stroke-linejoin="round" aria-hidden="true">' + ICONS[name] + '</svg>';
}

function iconButton(name, title, onclick, extra) {
  const button = document.createElement('button');
  button.className = 'btn icon';
  button.title = title;
  button.setAttribute('aria-label', title);
  button.innerHTML = icon(name) + (extra ? '<span>' + extra + '</span>' : '');
  button.onclick = onclick;
  return button;
}

function currentTheme() {
  return document.documentElement.dataset.theme
    || (window.matchMedia('(prefers-color-scheme: light)').matches ? 'light' : 'dark');
}

function themeIcon() {
  return currentTheme() === 'light' ? 'moon' : 'sun';
}

function themeLabel() {
  return currentTheme() === 'light' ? '\u263E ' + t('Dark') : '\u2600 ' + t('Light');
}

function toggleTheme() {
  const next = currentTheme() === 'light' ? 'dark' : 'light';
  document.documentElement.dataset.theme = next;
  try { localStorage.setItem('theme', next); } catch (e) { /* storage unavailable */ }
  document.querySelectorAll('[data-theme-toggle]').forEach(button => {
    button.textContent = themeLabel();
    button.setAttribute('aria-pressed', String(next === 'dark'));
  });
}

// Header like VibeDock's: brand row (logo, name, buttons) above a tab bar. A page declares its place with
// <header id="header" class="appbar" data-page="console"></header> and calls initHeader() right behind it, so nothing
// jumps while heavy scripts (Swagger UI) are still loading; DOMContentLoaded is the fallback.
// Like VibeDock: the settings come last; README and licenses are in the footer
const NAV = [['console', 'index.html', 'Overview', 'home'], ['api', 'swagger.html', 'API', 'code'],
  ['settings', 'settings.html', 'Settings', 'sliders']];

function initHeader() {
  const header = document.getElementById('header');
  if (!header || header.dataset.ready) return;
  header.dataset.ready = '1';
  const page = header.dataset.page || '';
  const inner = document.createElement('div');
  inner.className = 'appbar-inner';
  const brand = document.createElement('a');
  brand.className = 'brand';
  brand.href = 'index.html';
  brand.innerHTML = '<img class="logo" src="img/plcdock-icon.svg" alt=""><span><h1><span class="brand-accent">Plc</span>Dock</h1><small></small></span>';
  brand.querySelector('small').textContent = t('Gateway');
  const spacer = document.createElement('span');
  spacer.className = 'spacer';
  const theme = document.createElement('button');
  theme.type = 'button';
  theme.className = 'ghost theme-toggle';
  theme.dataset.themeToggle = '';
  theme.textContent = themeLabel();
  theme.setAttribute('aria-pressed', String(currentTheme() === 'dark'));
  theme.onclick = toggleTheme;
  const lang = document.createElement('button');
  lang.type = 'button';
  lang.className = 'ghost';
  lang.title = t('Switch language');
  lang.textContent = uiLang() === 'de' ? 'EN' : 'DE';
  lang.onclick = toggleLang;
  const box = document.createElement('div');
  box.id = 'session-box';
  inner.append(brand, spacer, theme, lang, box);
  const nav = document.createElement('nav');
  nav.className = 'admin-nav';
  nav.setAttribute('aria-label', 'PlcDock');
  NAV.forEach(([key, href, label, glyph]) => {
    const a = document.createElement('a');
    a.href = href;
    a.innerHTML = icon(glyph, 16);
    a.append(t(label));
    if (key === page) { a.className = 'active'; a.setAttribute('aria-current', 'page'); }
    nav.append(a);
  });
  header.append(inner, nav);
  loadSession();
}
window.addEventListener('DOMContentLoaded', initHeader);

// Small icon in front of every element with data-icon (the tabs of the settings page)
window.addEventListener('DOMContentLoaded', () => {
  document.querySelectorAll('[data-icon]').forEach(el => el.insertAdjacentHTML('afterbegin', icon(el.dataset.icon, 16)));
});

// Footer shared by all pages: build version on the left, project documents on the right (same layout as VibeDock).
// The documents open in the README page, which renders them locally.
async function initFooter() {
  if (document.getElementById('app-footer') || location.pathname.endsWith('/login.html')) return;
  const footer = document.createElement('footer');
  footer.id = 'app-footer';
  footer.className = 'app-footer';
  const inner = document.createElement('div');
  inner.className = 'app-footer-inner';
  const name = document.createElement('span');
  name.textContent = 'PlcDock';
  const nav = document.createElement('nav');
  nav.setAttribute('aria-label', t('Project information'));
  [['README', 'readme.html'], ['Licenses & notices', 'licenses.html']].forEach(([label, href]) => {
    const a = document.createElement('a');
    a.href = href;
    a.textContent = t(label);
    nav.append(a);
  });
  // The manual is the PDF of the Docker image; without it (MANUAL=skip, a plain Maven run) the Markdown text opens in the README page
  const manual = (href, label, pdf) => {
    const a = document.createElement('a');
    a.href = href;
    a.textContent = t(label);
    if (pdf) { a.target = '_blank'; a.rel = 'noopener'; }
    nav.insertBefore(a, nav.lastChild);
  };
  fetch('docs/manual/plcdock-manual.pdf', { method: 'HEAD', credentials: 'same-origin' })
    .then(r => r.ok ? manual('docs/manual/plcdock-manual.pdf', 'Manual (PDF)', true) : manual('readme.html?doc=docs/manual/MANUAL.md', 'Manual'))
    .catch(() => manual('readme.html?doc=docs/manual/MANUAL.md', 'Manual'));
  inner.append(name, nav);
  footer.append(inner);
  (document.getElementById('app') || document.body).append(footer);
  try {
    const r = await fetch('/internal/session', { credentials: 'same-origin', signal: AbortSignal.timeout(4000) });
    const s = await r.json();
    if (s.version) name.textContent = 'PlcDock ' + s.version;
  } catch (e) { /* the footer works without a version */ }
}
window.addEventListener('DOMContentLoaded', initFooter);

// Shared helpers: every request carries the CSRF token (cookie XSRF-TOKEN) and marks itself as XHR, so a
// missing login answers 401 without a browser password dialog.
function cookie(name) {
  const match = document.cookie.match(new RegExp('(?:^|; )' + name + '=([^;]*)'));
  return match ? decodeURIComponent(match[1]) : '';
}

// The ID of this page: the server tags the commands of this console with it (header X-Console-Client), so the live
// log and the command history can tell them from those of other callers.
// It stays the same when the page is reloaded (sessionStorage: one ID per browser tab), so the commands of this tab
// are still its own afterwards and a repeated command replaces its entry in the history.
const CONSOLE_ID = (() => {
  try {
    const kept = sessionStorage.getItem('plcdock-console-id');
    if (kept) return kept;
  } catch (e) { /* storage unavailable: the ID lasts until the page is reloaded */ }
  const id = crypto.randomUUID ? crypto.randomUUID() : String(Math.random()).slice(2) + Date.now();
  try { sessionStorage.setItem('plcdock-console-id', id); } catch (e) { /* see above */ }
  return id;
})();

function apiFetch(url, options = {}) {
  options.credentials = 'same-origin';
  // A read of the page (a GET other than a typed command) is a background read: it stays out of the command history.
  const background = (options.method || 'GET').toUpperCase() === 'GET' && !String(url).includes('/easy.cmd');
  options.headers = Object.assign({ 'X-Requested-With': 'XMLHttpRequest', 'X-XSRF-TOKEN': cookie('XSRF-TOKEN'),
    'X-Console-Client': CONSOLE_ID }, background ? { 'X-Console-Silent': '1' } : {}, options.headers || {});
  requestsOpen++;
  return fetch(url, options).then(response => {
    requestsOpen--;
    noteBuild(response);
    return response;
  }, error => { requestsOpen--; throw error; });
}

// ── Update while the page is open ───────────────────────────────────────────
// The server names its build on every answer of the internal API. When the container is replaced the sign-in
// stays (it is stored), so the page only has to load the new files. An answer only notes the change; the reload
// comes from a timer, never from inside a request, and only when the page is idle. Otherwise a notice with a
// button stays on the page.
let knownBuild = null;
let updateTimer = null;
let updateNotice = null;
let requestsOpen = 0;              // requests of this page that have not answered yet
let lastActivity = Date.now();     // last click, key or change by the person (a download or upload follows one)
const editedFields = new Set();    // fields the person changed; busy while they hold something

for (const name of ['click', 'keydown', 'input', 'change']) {
  document.addEventListener(name, event => {
    lastActivity = Date.now();
    const field = event.target;
    if ((name === 'input' || name === 'change') && field.matches && field.matches('input:not([readonly]):not([type=search]), textarea, select')) {
      editedFields.add(field);
    }
  }, true);
}

function noteBuild(response) {
  const build = response.headers.get('X-PlcDock-Build');
  if (!build) return;
  if (knownBuild === null) { knownBuild = build; return; }
  if (build !== knownBuild && !updateTimer) updateTimer = setInterval(tryUpdate, 2000);
}

function tryUpdate() {
  if (pageBusy()) { showUpdateNotice(); return; }
  let times = [];
  try { times = JSON.parse(sessionStorage.getItem('plcdock-auto-reload') || '[]').filter(time => Date.now() - time < 60000); }
  catch (e) { /* unreadable: treated as none */ }
  // Answers that alternate between two builds (two instances behind one address) would reload again and again.
  if (times.length >= 2) { showUpdateNotice(); return; }
  times.push(Date.now());
  try { sessionStorage.setItem('plcdock-auto-reload', JSON.stringify(times)); }
  catch (e) { showUpdateNotice(); return; } // without the counter a loop could not be stopped
  location.reload();
}

// Something is going on that a reload would lose or cut off: a request, a recent action, a dialog, unsaved macro
// changes, or a changed field that still holds something.
function pageBusy() {
  if (requestsOpen > 0 || Date.now() - lastActivity < 10000) return true;
  if (document.querySelector('dialog[open]')) return true;
  if (typeof macroDirty !== 'undefined' && macroDirty) return true;
  for (const field of editedFields) {
    if (!field.isConnected) { editedFields.delete(field); continue; }
    if (field.tagName === 'SELECT' || /^(checkbox|radio|file|range|color)$/.test(field.type) || field.value !== '') return true;
  }
  return false;
}

function showUpdateNotice() {
  if (!updateNotice) {
    updateNotice = document.createElement('div');
    updateNotice.className = 'update-notice';
    updateNotice.setAttribute('role', 'status');
    const text = document.createElement('span');
    text.textContent = t('A new version is available.');
    const button = document.createElement('button');
    button.type = 'button';
    button.className = 'btn';
    button.textContent = t('Reload now');
    button.onclick = () => location.reload();
    updateNotice.append(text, button);
  }
  // An open dialog or a fullscreen element covers the page, so the notice goes inside it.
  (document.querySelector('dialog[open]') || document.fullscreenElement || document.body).appendChild(updateNotice);
}

async function logout() {
  await apiFetch('/logout', { method: 'POST' });
  location.href = '/login.html?logout';
}

// Shows the logged-in administrator in the header (when the element exists)
async function loadSession() {
  try {
    const r = await apiFetch('/internal/session', { signal: AbortSignal.timeout(4000) });
    const s = await r.json();
    const box = document.getElementById('session-box');
    if (box) {
      box.replaceChildren();
      if (s.authenticated) {
        const out = document.createElement('button');
        out.type = 'button';
        out.className = 'secondary';
        out.title = s.user;
        out.textContent = t('Sign out');
        out.onclick = logout;
        box.append(out);
      } else if (s.adminConfigured) {
        const link = document.createElement('button');
        link.type = 'button';
        link.className = 'secondary';
        link.textContent = t('Sign in');
        link.onclick = () => { location.href = '/login.html'; };
        box.append(link);
      }
    }
    return s;
  } catch (e) {
    return null;
  }
}

// ── Dialogs on the page (instead of the browser's confirm() and prompt()) ───────────────────────────────
// One input of a dialog. With `options` ([{value, label}]) it is a drop-down you can search by typing; text that
// matches no entry is taken as typed, unless `other` is false.
function dialogField(spec) {
  if (spec.type === 'checkbox') {
    const label = document.createElement('label');
    label.className = 'app-check';
    const box = document.createElement('input');
    box.type = 'checkbox';
    box.checked = spec.value !== false;
    const text = document.createElement('span');
    text.textContent = spec.label;
    label.append(box, text);
    return { label, read: () => box.checked, focus: () => box.focus(), onChange: handler => box.addEventListener('change', handler) };
  }
  const label = document.createElement('label');
  label.className = 'app-field';
  const text = document.createElement('span');
  text.textContent = spec.label;
  label.appendChild(text);
  const input = document.createElement('input');
  input.type = spec.type === 'number' ? 'number' : spec.type === 'password' ? 'password' : 'text';
  input.autocomplete = spec.type === 'password' ? 'new-password' : 'off';
  input.spellcheck = false;
  if (spec.min !== undefined) input.min = spec.min;
  if (spec.max !== undefined) input.max = spec.max;
  input.required = !!spec.required;
  input.value = spec.value ?? '';
  const options = spec.options || [];
  if (!options.length) {
    label.appendChild(input);
    return { label, read: () => spec.type === 'password' ? input.value : input.value.trim(), focus: () => { input.focus(); input.select(); },
      onChange: handler => input.addEventListener('input', handler) };
  }
  return searchableField(spec, label, input, options);
}

const SEARCH_MIN_ENTRIES = 10;

// A combo box: type to filter the entries by their text (number and name), arrow keys and Enter or a click pick one.
// Text that matches no entry is taken as typed when `other` allows it, otherwise the last pick stays.
function searchableField(spec, label, input, options) {
  const other = spec.other !== false;
  const wrap = document.createElement('div');
  wrap.className = 'app-combo';
  const list = document.createElement('div');
  list.className = 'app-combo-list';
  list.hidden = true;
  wrap.append(input, list);
  label.appendChild(wrap);
  input.type = 'text';
  input.required = !!spec.required;
  // Short lists are a plain drop-down in the same design; the field is searchable from SEARCH_MIN_ENTRIES entries on,
  // or where free text is allowed
  const searchable = () => other || options.length > SEARCH_MIN_ENTRIES;
  const applyMode = () => { input.readOnly = !searchable(); wrap.classList.toggle('plain', input.readOnly); };
  const handlers = [];
  const find = value => options.find(option => String(option.value) === String(value));
  let chosen = find(spec.value) || (other && spec.value ? null : options[0]);
  let typed = chosen ? null : String(spec.value ?? '');
  let shown = [];
  let active = 0;
  input.value = chosen ? chosen.label : typed;
  applyMode();
  const paint = () => list.childNodes.forEach((node, i) => node.classList.toggle('active', i === active));
  // `all`: show the whole list (on focus or arrow key); while typing it is filtered
  const open = (all = false) => {
    const query = input.value.trim().toLowerCase();
    const exact = all && chosen && input.value === chosen.label;
    shown = exact || !query ? options : options.filter(option => option.label.toLowerCase().includes(query));
    active = Math.max(0, shown.findIndex(option => String(option.value) === query));
    if (exact) active = Math.max(0, shown.indexOf(chosen));
    list.replaceChildren(...shown.map((option, i) => {
      const item = document.createElement('div');
      item.textContent = option.label;
      item.onmousedown = event => { event.preventDefault(); pick(option); };
      item.onmouseenter = () => { active = i; paint(); };
      return item;
    }));
    if (!shown.length) {
      const empty = document.createElement('div');
      empty.className = 'empty';
      empty.textContent = other && query ? t('Use "{0}"', input.value.trim()) : t('No match');
      list.appendChild(empty);
    }
    list.hidden = false;
    paint();
    list.querySelector('.active')?.scrollIntoView({ block: 'nearest' });
  };
  const close = () => { list.hidden = true; };
  const pick = option => {
    chosen = option;
    typed = null;
    input.value = option.label;
    close();
    handlers.forEach(handler => handler());
  };
  // Focus alone (the dialog focuses the first field when it opens) only selects the text; a click opens the list
  input.addEventListener('focus', () => { if (searchable()) input.select(); });
  input.addEventListener('click', () => { if (list.hidden) open(true); });
  input.addEventListener('input', () => {
    chosen = find(input.value.trim()) || null;
    typed = chosen ? null : input.value.trim();
    open();
    handlers.forEach(handler => handler());
  });
  input.addEventListener('blur', () => {
    close();
    if (!chosen && !(other && typed)) { chosen = options[0]; }
    if (chosen) input.value = chosen.label;
    input.scrollLeft = 0;
  });
  input.addEventListener('keydown', event => {
    if (event.key === 'ArrowDown' || event.key === 'ArrowUp') {
      event.preventDefault();
      if (list.hidden) { open(true); return; }
      if (shown.length) active = (active + (event.key === 'ArrowDown' ? 1 : shown.length - 1)) % shown.length;
      paint();
      list.querySelector('.active')?.scrollIntoView({ block: 'nearest' });
    } else if (event.key === 'Enter' && !list.hidden && shown.length && !(other && typed && !shown[active])) {
      event.preventDefault();
      pick(shown[active]);
    } else if (event.key === 'Escape' && !list.hidden) {
      event.preventDefault();
      event.stopPropagation();
      close();
    }
  });
  return {
    label,
    read: () => (chosen ? String(chosen.value) : (other ? (typed || '') : String(options[0]?.value ?? ''))),
    // The entry that is chosen right now, undefined while the typed text matches none
    current: () => (chosen ? String(chosen.value) : undefined),
    focus: () => input.focus(),
    onChange: handler => handlers.push(handler),
    // For a select that is replaced by this field: new entries and a value set from outside
    setOptions: next => {
      options.splice(0, options.length, ...next);
      chosen = find(chosen?.value) || options[0];
      input.value = chosen ? chosen.label : '';
      applyMode();
      if (!list.hidden) open(true);
    },
    setValue: value => {
      chosen = find(value) || chosen;
      input.value = chosen ? chosen.label : '';
    },
    setDisabled: disabled => { input.disabled = disabled; },
    input,
  };
}

// Replaces a native <select> of the page by the same searchable field the dialogs use. The select stays in the
// page, hidden, and keeps its value, options and change event, so the code that works with it needs no change.
function enhanceSelect(select) {
  if (select.dataset.plain !== undefined || select.dataset.enhanced) return;
  select.dataset.enhanced = '1';
  const read = () => Array.from(select.options, option => ({ value: option.value, label: option.textContent }));
  const holder = document.createElement('span');
  const nativeValue = Object.getOwnPropertyDescriptor(HTMLSelectElement.prototype, 'value');
  const control = searchableField({ value: nativeValue.get.call(select), other: false }, holder, document.createElement('input'), read());
  const wrap = holder.firstElementChild;
  wrap.classList.add('enhanced');
  if (select.id) wrap.dataset.for = select.id;
  control.input.disabled = select.disabled;
  const fit = () => { control.input.size = Math.max(6, ...read().map(option => option.label.length)) + 3; };
  fit();
  select.after(wrap);
  select.hidden = true;
  select.style.display = 'none';
  // A pick (or text that equals an entry) becomes the value of the select
  control.onChange(() => {
    const value = control.current();
    if (value === undefined || value === nativeValue.get.call(select)) return;
    nativeValue.set.call(select, value);
    select.dispatchEvent(new Event('change', { bubbles: true }));
  });
  // The page sets the value or fills the options of the select: show it in the field
  Object.defineProperty(select, 'value', {
    get: () => nativeValue.get.call(select),
    set: value => { nativeValue.set.call(select, value); control.setValue(value); },
  });
  new MutationObserver(() => {
    control.setOptions(read());
    control.setValue(nativeValue.get.call(select));
    control.setDisabled(select.disabled);
    fit();
  }).observe(select, { childList: true, subtree: true, characterData: true, attributes: true, attributeFilter: ['disabled'] });
}

document.addEventListener('DOMContentLoaded', () => document.querySelectorAll('select').forEach(enhanceSelect));

// Shows a modal dialog. Resolves with the values of the fields (an array of strings), or null when it was cancelled.
function appDialog({ title = '', message = '', code = '', fields = [], ok = t('OK'), danger = false } = {}) {
  return new Promise(resolve => {
    const dialog = document.createElement('dialog');
    dialog.className = 'app-dialog';
    const form = document.createElement('form');
    form.method = 'dialog';
    if (title) {
      const heading = document.createElement('h3');
      heading.textContent = title;
      form.appendChild(heading);
    }
    for (const part of String(message).split('\n\n').filter(Boolean)) {
      const paragraph = document.createElement('p');
      paragraph.textContent = part;
      form.appendChild(paragraph);
    }
    if (code) {
      const pre = document.createElement('pre');
      pre.className = 'app-code';
      pre.textContent = code;
      form.appendChild(pre);
    }
    const controls = fields.map(spec => dialogField(spec));
    controls.forEach(control => form.appendChild(control.label));
    const actions = document.createElement('div');
    actions.className = 'dlg-actions';
    const cancel = document.createElement('button');
    cancel.type = 'button';
    cancel.className = 'btn';
    cancel.textContent = t('Cancel');
    cancel.onclick = () => dialog.close('cancel');
    const confirm = document.createElement('button');
    confirm.type = 'submit';
    confirm.value = 'ok';
    confirm.className = 'btn ' + (danger ? 'danger' : 'primary');
    confirm.textContent = ok;
    actions.append(cancel, confirm);
    form.appendChild(actions);
    dialog.appendChild(form);
    dialog.addEventListener('close', () => {
      const accepted = dialog.returnValue === 'ok';
      const values = controls.map(control => control.read());
      dialog.remove();
      resolve(accepted ? values : null);
    });
    document.body.appendChild(dialog);
    dialog.showModal();
    (controls[0] || { focus: () => (danger ? cancel : confirm).focus() }).focus();
  });
}

async function confirmDialog(message, { title = '', ok = t('OK'), danger = false, code = '' } = {}) {
  return (await appDialog({ title, message, code, ok, danger })) !== null;
}

function promptDialog(title, fields, { ok = t('OK'), message = '' } = {}) {
  return appDialog({ title, message, fields, ok });
}

// A click on the backdrop closes the open dialog, like Cancel. A press inside the dialog that ends outside (text
// selection) does not count: both the press and the release must hit the backdrop.
(function closeDialogOnBackdrop() {
  const outside = (dialog, event) => {
    const box = dialog.getBoundingClientRect();
    return event.clientX < box.left || event.clientX > box.right || event.clientY < box.top || event.clientY > box.bottom;
  };
  let pressed = null;
  document.addEventListener('mousedown', event => {
    pressed = event.target instanceof HTMLDialogElement && outside(event.target, event) ? event.target : null;
  }, true);
  document.addEventListener('click', event => {
    const dialog = event.target;
    if (dialog instanceof HTMLDialogElement && dialog === pressed && dialog.open && outside(dialog, event)) dialog.close();
    pressed = null;
  }, true);
})();

// ── Encrypted settings file (settings page and macro editor) ───────────────
const MIN_BACKUP_PASSWORD = 8;
// The areas of the export: label, the sections of the settings file they stand for, and whether they are chosen at first.
// The developer mode is not: it opens listeners and belongs to the machine it was set up on.
const BACKUP_AREAS = [
  ['PLCs and adapters', ['adapters'], true],
  ['Administrator, API access and IP whitelist', ['security'], true],
  ['Marker names, devices and actions', ['markers', 'markerDevices', 'markerActions'], true],
  ['E60 projects, comments and NET stations', ['e60Comments', 'netStations', 'projectFiles'], true],
  ['Macros', ['macros'], true],
  ['Monitoring (InfluxDB)', ['influx'], true],
  ['Developer mode', ['developer'], false]
];

// Asks for a password (and the areas, unless `sections` is given) and downloads the encrypted file.
// Returns false when the person cancels.
async function settingsExportFile(sections = null) {
  const hint = t('The file is encrypted with this password. Without it the settings cannot be restored.');
  let message = sections ? t('The macros of all PLCs go into the file.') + '\n\n' + hint : hint;
  let kept = BACKUP_AREAS.map(([, , chosen]) => chosen);
  let password = null;
  let chosen = sections;
  while (password === null) {
    const values = await appDialog({
      title: sections ? t('Export macros') : t('Export settings'), message,
      fields: [{ label: t('Password'), type: 'password', required: true },
        ...(sections ? [] : BACKUP_AREAS.map(([name], i) => ({ label: t(name), type: 'checkbox', value: kept[i] })))],
      ok: t('Export')
    });
    if (!values) return false;
    if (!sections) {
      kept = values.slice(1);
      chosen = BACKUP_AREAS.flatMap(([, names], i) => values[i + 1] ? names : []);
    }
    if (values[0].length < MIN_BACKUP_PASSWORD) message = t('The password needs at least {0} characters', MIN_BACKUP_PASSWORD);
    else if (!chosen.length) message = t('Choose at least one area');
    else password = values[0];
  }
  const r = await apiFetch('/internal/settings/export', {
    method: 'POST', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ password, sections: chosen })
  });
  if (!r.ok) throw new Error((await r.json().catch(() => ({}))).error || 'HTTP ' + r.status);
  const url = URL.createObjectURL(await r.blob());
  const link = document.createElement('a');
  link.href = url;
  link.download = sections ? 'plcdock-' + sections.join('-') + '.json' : 'plcdock-settings-backup.json';
  link.click();
  URL.revokeObjectURL(url);
  return true;
}

// Asks for the password of the file and imports it; `sections` limits what is taken from the file.
// Returns false when the person cancels.
async function settingsImportFile(file, sections = null) {
  if (!file) return false;
  let envelope;
  try { envelope = JSON.parse(await file.text()); } catch (e) { throw new Error(t('This is not an encrypted PlcDock settings file')); }
  if (!envelope || envelope.format !== 'plcdock-settings') throw new Error(t('This is not an encrypted PlcDock settings file'));
  const values = await appDialog({
    title: sections ? t('Import macros') : t('Import settings'),
    message: sections ? t('Replace the macros of all PLCs with the content of "{0}"?', file.name) : t('Replace the settings contained in "{0}"?', file.name),
    fields: [{ label: t('Password of the file'), type: 'password', required: true }],
    ok: t('Replace'), danger: true
  });
  if (!values) return false;
  const r = await apiFetch('/internal/settings/import', {
    method: 'PUT', headers: { 'Content-Type': 'application/json' }, body: JSON.stringify({ password: values[0], file: envelope, sections })
  });
  if (!r.ok) throw new Error((await r.json().catch(() => ({}))).error || 'HTTP ' + r.status);
  return true;
}
