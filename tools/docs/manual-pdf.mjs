// The PDF manual as HTML: pandoc turns the book (docs/manual/MANUAL.md and the reference chapters, put together by
// scripts/manual-pdf.sh) into one HTML page with the template, filter and look of docs/manual/style-html, Chromium
// (Playwright, as for the screenshots) lays it out with Paged.js and prints it.
//   node tools/docs/manual-pdf.mjs --in book.md --out target/plcdock-manual.pdf --version 0.1.0 --build "c45be6c, 2026-12-02"
// scripts/manual-pdf.sh runs it; PLAYWRIGHT_CHROMIUM (Chromium to use), PANDOC and FONTS_DIR are optional.
import {chromium} from 'playwright';
import {spawnSync} from 'node:child_process';
import {createServer} from 'node:http';
import {existsSync, mkdirSync, readFileSync, writeFileSync} from 'node:fs';
import {dirname, extname, join, normalize, resolve} from 'node:path';
import {fileURLToPath} from 'node:url';

const here = dirname(fileURLToPath(import.meta.url));
const root = resolve(here, '../..');
const manual = resolve(root, 'docs/manual');
const style = resolve(manual, 'style-html');
const fonts = resolve(process.env.FONTS_DIR || resolve(root, 'third-party/fonts'));
const args = process.argv.slice(2), opt = {}, extra = [];
for (let i = 0; i < args.length; i++) args[i].startsWith('--') ? (opt[args[i].slice(2)] = args[++i]) : extra.push(resolve(args[i]));
if (!opt.out || !opt.in) { console.error('--in book.md and --out file.pdf are needed'); process.exit(2); }
// The fonts are web fonts from third-party/fonts; without them Chromium would quietly take another font. Stop instead.
const missing = ['SpaceGrotesk', 'Inter', 'JetBrainsMono'].filter((name) => !existsSync(resolve(fonts, name + '.woff2')));
if (missing.length) { console.error(`Fonts missing in ${fonts}: ${missing.join(', ')} (third-party/fonts; the Docker build copies it)`); process.exit(2); }
const out = resolve(opt.out), work = resolve(dirname(out), 'manual-html');
mkdirSync(work, {recursive: true});

// A small local web server (Paged.js reads the style sheets with XHR, which file:// does not allow): /style, /fonts
// (third-party/fonts), /m (the manual's folder with its images) and /work (the generated HTML).
const roots = {'/style/': style, '/fonts/': fonts, '/m/': manual, '/work/': work};
const types = {'.html': 'text/html', '.css': 'text/css', '.png': 'image/png', '.svg': 'image/svg+xml', '.woff2': 'font/woff2', '.js': 'text/javascript'};
const server = createServer((req, res) => {
  const url = decodeURIComponent((req.url || '/').split('?')[0]);
  const prefix = Object.keys(roots).find((p) => url.startsWith(p));
  const file = prefix && normalize(join(roots[prefix], url.slice(prefix.length)));
  try {
    if (!file || !file.startsWith(roots[prefix])) throw new Error('outside');
    const body = readFileSync(file);
    res.writeHead(200, {'content-type': types[extname(file)] || 'application/octet-stream'}).end(body);
  } catch { res.writeHead(404).end(); }
}).listen(0, '127.0.0.1');
await new Promise((ok) => server.once('listening', ok));
const origin = `http://127.0.0.1:${server.address().port}`;
const html = resolve(work, 'manual.html');
// The book has its chapters as ## (the LaTeX design shifts them with pandoc); here a heading loses one # in the text itself,
// outside of code blocks, so that the filter of the design sees the chapters as level 1.
const book = resolve(work, 'book.md');
let fenced = false;
writeFileSync(book, readFileSync(resolve(opt.in), 'utf8').split('\n').map((line) => {
  if (/^\s*(```|~~~)/.test(line)) fenced = !fenced;
  return !fenced && /^#{2,6} /.test(line) ? line.slice(1) : line;
}).join('\n'));
const pandoc = spawnSync(process.env.PANDOC || 'pandoc', [
  book, '--from', 'markdown', '-M', `title=${opt.title || 'PlcDock user manual'}`, '-M', `subtitle=${opt.subtitle || ''}`, '-M', 'lang=en', '--to', 'html5', '--standalone',
  '--template', resolve(style, 'template.html'), '--lua-filter', resolve(style, 'manual.lua'),
  '--metadata-file', resolve(style, 'manual.yaml'), '--highlight-style', 'breezedark', '--wrap=none',
  '-V', `styledir=${origin}/style`, '-V', `base=${origin}/m/`,
  '-V', `version=${opt.version || 'dev'}`, '-V', `build=${opt.build || 'local'}`, '-V', 'icon=images/logo.png',
  '-V', `cover-art=${readFileSync(resolve(style, 'cover-art.html'), 'utf8')}`, '-o', html], {stdio: 'inherit'});
if (pandoc.status !== 0) { server.close(); process.exit(pandoc.status || 1); }

const polyfill = resolve(here, 'node_modules/pagedjs/dist/paged.polyfill.min.js');
const browser = await chromium.launch(process.env.PLAYWRIGHT_CHROMIUM ? {executablePath: process.env.PLAYWRIGHT_CHROMIUM} : {});
try {
  const page = await browser.newPage();
  await page.addInitScript(() => { window.PagedConfig = {auto: false}; });
  await page.goto(`${origin}/work/manual.html`, {waitUntil: 'load'});
  await page.evaluate(async () => { await document.fonts.ready; });
  const unloaded = await page.evaluate(async () => {
    const wanted = ['700 16px "Space Grotesk"', '400 16px "Inter"', '500 16px "JetBrains Mono"'];
    return (await Promise.all(wanted.map(async (f) => [f, (await document.fonts.load(f)).length]))).filter(([, n]) => !n).map(([f]) => f);
  });
  if (unloaded.length) throw new Error(`Fonts not loaded (404 from /fonts?): ${unloaded.join(', ')}`);
  await page.addScriptTag({path: polyfill});
  const pages = await page.evaluate(async () => (await window.PagedPolyfill.preview()).total);
  await page.pdf({path: out, preferCSSPageSize: true, printBackground: true, outline: true, tagged: true});
  console.log(`Manual (HTML design) in ${out}: ${pages} pages`);
} finally { await browser.close(); server.close(); }
