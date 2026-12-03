// Fills the licenses page: build version and the Maven dependency report generated at build time.
(async function () {
  try {
    const r = await fetch('/internal/session', { credentials: 'same-origin' });
    const s = await r.json();
    if (s.version) document.getElementById('version').textContent = s.version;
  } catch (e) { /* version stays "development" */ }
  const report = document.getElementById('java-report');
  try {
    const r = await fetch('legal/MAVEN-THIRD-PARTY.txt', { credentials: 'same-origin' });
    const type = r.headers.get('content-type') || '';
    if (!r.ok || type.includes('html')) throw new Error('missing');
    report.textContent = await r.text();
  } catch (e) {
    report.hidden = true;
    document.getElementById('java-missing').hidden = false;
  }
  try {
    const r = await fetch('legal/components.json', { credentials: 'same-origin' });
    const data = await r.json();
    if (!data.available) throw new Error('missing');
    const list = document.getElementById('container-list');
    data.components.forEach((c, i) => {
      const li = document.createElement('li');
      const text = document.createElement('div');
      const name = document.createElement('strong');
      name.textContent = c.name;
      const version = document.createElement('span');
      version.className = 'note';
      version.textContent = ' ' + c.version;
      const license = document.createElement('p');
      license.className = 'note';
      license.textContent = c.license;
      text.append(name, version, license);
      const link = document.createElement('a');
      link.href = 'legal/components/' + i + '.txt';
      link.target = '_blank';
      link.rel = 'noopener noreferrer';
      link.textContent = t('Read notices');
      li.append(text, link);
      list.append(li);
    });
  } catch (e) {
    document.getElementById('container-missing').hidden = false;
  }
})();
