// English by default, German with the German UI language. The repository logo path is mapped to the copy served
// with the console. The banner of the repository page is left out: the header of the application has the brand. The documents the README links open in this page as ?doc=NAME.
const DOCS = ['README.md', 'README.de.md', 'LICENSE', 'THIRD_PARTY_NOTICES.md', 'SECURITY.md', 'CONTRIBUTING.md',
  'TRADEMARKS.md', 'docs/reference/E60-FORMAT.md', 'AGENTS.md', 'examples/e60/README.md', 'Dockerfile', 'compose.yaml',
  'tools/e60dump.py', 'tools/wire-proxy.cjs', 'docs/manual/MANUAL.md'];
const PLAIN = ['LICENSE', 'Dockerfile', 'compose.yaml', 'tools/e60dump.py', 'tools/wire-proxy.cjs'];
const requested = new URLSearchParams(location.search).get('doc');
const doc = DOCS.includes(requested) ? requested : uiLang() === 'de' ? 'README.de.md' : 'README.md';
const isReadme = doc.startsWith('README');
fetch('./' + doc)
  .then(r => {
    if (!r.ok) throw new Error('HTTP ' + r.status);
    return r.text();
  })
  .then(md => {
    const content = document.getElementById('content');
    if (PLAIN.includes(doc)) {
      content.innerHTML = '<p><a href="readme.html">&larr; README</a></p><pre style="white-space:pre-wrap"></pre>';
      content.querySelector('pre').textContent = md;
      return;
    }
    content.innerHTML = marked.parse(md.replace(/<p align="center">\s*<img src="docs\/banner.svg"[^>]*>\s*<\/p>/, '').replace('src="docs/logo.svg"', 'src="img/plcdock-icon.svg"'));
    // Pictures are relative to the document too (the manual lives in docs/manual)
    content.querySelectorAll('img[src]').forEach(img => {
      const src = img.getAttribute('src');
      if (!/^(https?:|\/|img\/)/.test(src)) img.setAttribute('src', new URL(src, location.origin + '/' + doc).pathname.slice(1));
    });
    // Links are relative to the document; the ones to the other documents open in this page
    content.querySelectorAll('a[href]').forEach(a => {
      const target = new URL(a.getAttribute('href'), location.origin + '/' + doc);
      const name = target.pathname.slice(1);
      if (target.origin !== location.origin || a.getAttribute('href').startsWith('#')) return;
      if (DOCS.includes(name)) a.setAttribute('href', 'readme.html?doc=' + name);
      // The rest of the repository (the source folder, ...) is not part of the console: keep the text, drop the link
      else if (name) a.replaceWith(...a.childNodes);
    });
    if (!isReadme) content.insertAdjacentHTML('afterbegin', '<p><a href="readme.html">&larr; README</a></p>');
    // The example projects named in the example list can be downloaded
    if (doc === 'examples/e60/README.md') {
      content.querySelectorAll('code').forEach(code => {
        const name = code.textContent.trim();
        if (/^[\w-]+\.e60$/.test(name) && name !== 'empty-easy819.e60' && !code.closest('a')) {
          const link = document.createElement('a');
          link.href = 'examples/e60/' + name;
          link.download = name;
          code.replaceWith(link);
          link.appendChild(code);
        }
      });
    }
  })
  .catch(err => {
    document.getElementById('content').innerHTML =
      '<p style="color:#f85149">Failed to load README: ' + err.message + '</p>';
  });
