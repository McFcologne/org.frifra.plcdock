// Every PLC (folder) is a server of the API: the root is the default PLC, each folder adds /<folder>/api/v1.
const SERVER_KEY = 'plcdock.swagger.server';
let storedServer = '';
try { storedServer = localStorage.getItem(SERVER_KEY) || ''; } catch (e) { /* optional */ }

const instancesReady = fetch('api/v1/instances', { credentials: 'include', headers: { 'X-Requested-With': 'XMLHttpRequest' } })
  .then(r => r.json())
  .then(d => d.instances || [])
  .catch(() => []); // without the list only the default PLC is offered

let serversApplied = false;
const ui = SwaggerUIBundle({
  url: './openapi.yaml',
  dom_id: '#swagger-ui',
  presets: [SwaggerUIBundle.presets.apis, SwaggerUIBundle.SwaggerUIStandalonePreset],
  layout: 'BaseLayout',
  deepLinking: true,
  tryItOutEnabled: true,
  requestInterceptor: req => {
    req.url = req.url.replace(/^http:\/\/localhost:\d+/, location.protocol + '//' + location.host);
    return req;
  },
  onComplete: () => instancesReady.then(list => {
    if (serversApplied) return;
    serversApplied = true;
    const base = location.origin;
    const servers = [{ url: base + '/api/v1', description: t('Default PLC') }];
    list.filter(a => a.folder).forEach(a => servers.push({
      url: base + '/' + encodeURIComponent(a.folder) + '/api/v1',
      description: '/' + a.folder + '/' + (a.com > 0 ? '  COM' + a.com : ''),
    }));
    const spec = ui.specSelectors.specJson().toJS();
    spec.servers = servers;
    ui.specActions.updateJsonSpec(spec);
    if (servers.some(s => s.url === storedServer)) {
      const system = ui.getSystem();
      if (system.oas3Actions && system.oas3Actions.setSelectedServer) system.oas3Actions.setSelectedServer(storedServer);
    }
  }),
});

// remember the chosen server
document.addEventListener('change', event => {
  const select = event.target;
  if (select && select.closest && select.closest('.servers')) {
    try { localStorage.setItem(SERVER_KEY, select.value); } catch (e) { /* optional */ }
  }
});
