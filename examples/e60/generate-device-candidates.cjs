// Creates one minimal, synthetic candidate project for every known device code.
// Input: your own ignored base projects saved with easySoft, one per device family:
// empty-easy500.e60, empty-easy600.e60, empty-easy700.e60 and empty-easy819.e60 (also used
// for the other 9-column families). A family without a base project is skipped.
// Output: examples/e60/candidates/*.e60. Open and save every output in easySoft
// before treating it as an accepted fixture or adding it to Git.
const fs = require('node:fs');
const path = require('node:path');

const examples = __dirname;
const repo = path.resolve(examples, '../..');
const output = path.join(examples, 'candidates');
const baseFile = { easy500: 'empty-easy500.e60', easy600: 'empty-easy600.e60', easy700: 'empty-easy700.e60', easy800: 'empty-easy819.e60', 'mfd-titan': 'empty-easy819.e60' };
const consoleSource = fs.readFileSync(path.join(repo, 'src/main/resources/static/js/console.js'), 'utf8');
const parser = consoleSource.slice(consoleSource.indexOf('const OPERAND_PREFIX'), consoleSource.indexOf('let selectedProjectDevice'));
const { scanProjectLayout, scanDeviceRecords } = new Function(`${parser}\nreturn { scanProjectLayout, scanDeviceRecords };`)();
const devices = JSON.parse(fs.readFileSync(path.join(repo, 'src/main/resources/e60/devices.json'), 'utf8')).devices;
const bases = {};
function baseFor(device) {
  const file = baseFile[device.family];
  if (!file || !fs.existsSync(path.join(examples, file))) return null;
  if (!bases[file]) {
    const raw = fs.readFileSync(path.join(examples, file));
    const buffer = raw.buffer.slice(raw.byteOffset, raw.byteOffset + raw.length);
    bases[file] = { buffer, bytes: new Uint8Array(buffer) };
  }
  return bases[file];
}

function cstring(text) {
  const chars = [...text];
  if (chars.length >= 0xff) throw new Error(`Model name is too long: ${text}`);
  const out = new Uint8Array(4 + chars.length * 2);
  out.set([0xff, 0xfe, 0xff, chars.length]);
  const view = new DataView(out.buffer);
  chars.forEach((character, index) => view.setUint16(4 + index * 2, character.charCodeAt(0), true));
  return out;
}

function candidateFor(device, base, baseBytes) {
  const layout = scanProjectLayout(base);
  const records = scanDeviceRecords(layout, layout.listsEnd);
  if (records.length !== 1) throw new Error('The base project must contain exactly one device record');
  const record = records[0];
  const oldModel = baseBytes.subarray(record.start + 8, record.start + record.me);
  const model = cstring(device.model);
  const out = new Uint8Array(baseBytes.byteLength - oldModel.length + model.length);
  out.set(baseBytes.subarray(0, record.start + 4));
  new DataView(out.buffer).setUint32(record.start + 4, device.code, true);
  out.set(model, record.start + 8);
  out.set(baseBytes.subarray(record.start + record.me), record.start + 8 + model.length);
  // The standalone project occupies slot 1, whose table entry must name the same device.
  new DataView(out.buffer).setUint32(layout.tableAt, device.code, true);

  const checked = scanProjectLayout(out.buffer);
  const checkedRecord = scanDeviceRecords(checked, checked.listsEnd)[0];
  const code = new DataView(out.buffer).getUint32(checkedRecord.start + 4, true);
  if (code !== device.code || checked.table[0] !== device.code) {
    throw new Error(`Could not verify ${device.model} (${device.code})`);
  }
  return out;
}

const slug = text => text.toLowerCase().replace(/[^a-z0-9]+/g, '-').replace(/^-|-$/g, '');
fs.mkdirSync(output, { recursive: true });
let created = 0;
for (const device of devices) {
  const base = baseFor(device);
  if (!base) { console.log(`Skipped ${device.model} (${device.code}): no base project for family ${device.family}`); continue; }
  const name = `${String(device.code).padStart(4, '0')}-${slug(device.model)}.e60`;
  fs.writeFileSync(path.join(output, name), Buffer.from(candidateFor(device, base.buffer, base.bytes)));
  created++;
}
console.log(`Created ${created} candidates in ${path.relative(repo, output)}/`);
