// Build-time inventory of what is installed in the runtime layer of the Docker image: the system packages (their
// copyright files, which cover the base image's fonts and libraries) and the Java runtime's legal notices.
// The Maven dependencies of the application are listed separately (MAVEN-THIRD-PARTY.txt).
//   node license-inventory.mjs [root] [output]
// writes <output> (default <root>/app/legal/components.json): a JSON list of {name, version, license, text}.
import fs from 'node:fs';
import path from 'node:path';

const root = process.argv[2] ?? '/';
const at = file => path.join(root, file);
const output = process.argv[3] ?? at('/app/legal/components.json');
const read = file => fs.readFileSync(file, 'utf8');
const names = dir => (fs.existsSync(dir) ? fs.readdirSync(dir).sort() : []);

const entries = [];

// The fonts of the PDF manual (third-party/fonts, copied to /app/fonts by the Dockerfile): SIL Open Font License 1.1
for (const [name, version, file] of [['Space Grotesk', '2.000', 'OFL-SpaceGrotesk.txt'], ['Inter', '4.001', 'OFL-Inter.txt'], ['JetBrains Mono', '2.211', 'OFL-JetBrainsMono.txt']]) {
  const text = at('/app/fonts/' + file);
  if (!fs.existsSync(text)) continue;
  const readme = at('/app/fonts/README.md');
  entries.push({ name: `Font · ${name}`, version, license: 'OFL-1.1', text: (fs.existsSync(readme) ? read(readme) + `\n\n${file}\n\n` : '') + read(text) });
}

// Debian/Ubuntu: one copyright file per installed package
const statusFile = at('/var/lib/dpkg/status');
if (fs.existsSync(statusFile)) {
  for (const stanza of read(statusFile).split(/\n\s*\n/)) {
    if (!/^Status: install ok installed$/m.test(stanza)) continue;
    const name = stanza.match(/^Package: (.+)$/m)?.[1];
    if (!name) continue;
    const version = stanza.match(/^Version: (.+)$/m)?.[1] ?? '';
    const file = path.join(at('/usr/share/doc'), name, 'copyright');
    const available = fs.existsSync(file) && fs.statSync(file).isFile();
    entries.push({
      name: `System · ${name}`, version,
      license: available ? 'See installed copyright & license notices' : 'No copyright file in installed package',
      text: available ? read(file) : 'No copyright file was bundled with this installed package. Consult the package distributor.'
    });
  }
}

// The Java runtime's legal folder holds one notice per module and file
const legal = at('/opt/java/openjdk/legal');
function legalFiles(dir) {
  for (const name of names(dir)) {
    const file = path.join(dir, name);
    if (fs.statSync(file).isDirectory()) legalFiles(file);
    else entries.push({
      name: `Java runtime · ${path.relative(legal, file)}`, version: process.env.JAVA_VERSION ?? '',
      license: 'Bundled runtime notice', text: read(file)
    });
  }
}
legalFiles(legal);

entries.sort((a, b) => a.name.localeCompare(b.name) || a.version.localeCompare(b.version));
fs.mkdirSync(path.dirname(output), { recursive: true });
fs.writeFileSync(output, JSON.stringify(entries));
console.log(`Generated notices for ${entries.length} installed components.`);
