// Regenerates the example projects from empty-easy819.e60 (an empty project with one device, saved with easySoft;
// not part of this repository, save your own) with the writer functions in src/main/resources/static/js/console.js. Run: node examples/e60/generate.cjs
const fs = require('node:fs');
const path = require('node:path');
const repo = path.resolve(__dirname, '../..');
const code = fs.readFileSync(path.join(repo, 'src/main/resources/static/js/console.js'), 'utf8');
const parser = code.slice(code.indexOf('const OPERAND_PREFIX'), code.indexOf('let selectedProjectDevice'));
const { addProjectStation, addProjectRung, scanProjectLayout, scanDeviceRecords, editProjectOperand, shiftProjectRows, addProjectBranch } = new Function(parser + '\nreturn { addProjectStation, addProjectRung, scanProjectLayout, scanDeviceRecords, editProjectOperand, shiftProjectRows, addProjectBranch };')();
const raw = fs.readFileSync(path.join(__dirname, 'empty-easy819.e60'));
const base = raw.buffer.slice(raw.byteOffset, raw.byteOffset + raw.length);
const save = (name, buffer) => fs.writeFileSync(path.join(__dirname, name), Buffer.from(buffer));
const rung = (buffer, net, contacts, coil, comment) => addProjectRung(buffer, net, { contacts, coil, comment });

// A second station, nothing else
save('net2.e60', addProjectStation(base, 2));
// The spare grid appears when a station skips NET-IDs (NET-ID 5 leaves NET-ID 2 as spare)
save('net5.e60', addProjectStation(base, 5));
// One rung I01 -> Q01 on the single device, and on NET-ID 5
save('single-rung.e60', rung(base, 0, [{ type: 1, number: 1 }], { type: 3, number: 1, fn: 1 }));
save('net5-rung.e60', rung(addProjectStation(base, 5), 5, [{ type: 1, number: 1 }], { type: 3, number: 1, fn: 1 }));
// Coil functions, negation, parallel contacts and comments
let coils = addProjectStation(base, 5);
// The operands carry names, so that the circuit diagram, the objects and the display pages of the manual show the same names
coils = rung(coils, 5, [{ type: 1, number: 1, label: 'Button hall' }], { type: 3, number: 1, fn: 1, label: 'Hall light' }, { text: 'Contactor' });
coils = rung(coils, 5, [{ type: 1, number: 2, label: 'Button stairs' }], { type: 3, number: 2, fn: 2, label: 'Stairs light' }, { text: 'Impulse relay', bold: true });
coils = rung(coils, 5, [{ type: 1, number: 3, label: 'Dusk sensor' }], { type: 6, number: 1, fn: 3, label: 'Night mode' });
coils = rung(coils, 5, [{ type: 1, number: 4, negated: true, label: 'Day switch' }], { type: 6, number: 1, fn: 4, label: 'Night mode' }, { text: 'Reset', italic: true });
coils = rung(coils, 5, [{ type: 3, number: 1, label: 'Hall light' }, { type: 6, number: 1, label: 'Night mode' }], { type: 3, number: 3, fn: 1, label: 'Outside light' });
// The first station has named operands as well (the display pages of the manual open on NET-ID 1)
coils = rung(coils, 1, [{ type: 1, number: 1, label: 'Garage button' }], { type: 3, number: 1, fn: 1, label: 'Garage light' });
coils = rung(coils, 1, [{ type: 1, number: 2, label: 'Thermostat' }], { type: 3, number: 2, fn: 1, label: 'Heater' });
coils = rung(coils, 1, [{ type: 1, number: 3, label: 'Gate sensor' }], { type: 6, number: 1, fn: 3, label: 'Gate open' });
save('net5-coils-comments.e60', coils);
// Operand names (stored in the cells and in the name table) and a device name
let names = addProjectStation(base, 5, { name: 'Hall' });
names = rung(names, 5, [{ type: 1, number: 1, label: 'Button hall' }], { type: 3, number: 1, fn: 1, label: 'Hall light' }, { text: 'Hall light' });
save('net5-names.e60', names);

// Several rungs on the single device: parallel contacts, negated contact, set and reset coils, operand names, comments
let single = rung(base, 0, [{ type: 1, number: 1, label: 'Switch' }, { type: 1, number: 2, label: 'Button' }], { type: 3, number: 1, fn: 1, label: 'Lamp' }, { text: 'Lamp: switch or button' });
single = rung(single, 0, [{ type: 1, number: 3, negated: true }], { type: 6, number: 1, fn: 3 }, { text: 'Set marker' });
single = rung(single, 0, [{ type: 6, number: 1 }], { type: 3, number: 2, fn: 2, label: 'Pulse' }, { text: 'Impulse relay', bold: true });
single = rung(single, 0, [{ type: 1, number: 4 }, { type: 6, number: 1 }, { type: 3, number: 1 }], { type: 3, number: 3, fn: 4 }, { text: 'Reset', italic: true });
save('single-rungs.e60', single);

// Structure edits of single-rungs.e60 (rows: 1-2 Lamp rung with a parallel contact, 3 negated I03 -> SM01, 4 M01 -> Q02,
// 5-7 three parallel contacts -> RQ03). Each file changes one thing, so that the original and the copy compare directly.
const edit = (name, make) => save(name, make(single));
const series = editProjectOperand(single, 0, 3, 2, { type: 1, number: 5, label: 'Series' }, { place: true });
edit('edit-series.e60', b => editProjectOperand(b, 0, 3, 2, { type: 1, number: 5, label: 'Series' }, { place: true }));
edit('edit-branch.e60', b => addProjectBranch(b, 0, 3, 0, { type: 6, number: 2 }));
save('edit-branch-series.e60', addProjectBranch(series, 0, 3, 2, { type: 6, number: 2 }));
edit('edit-remove-branch.e60', b => shiftProjectRows(b, 0, 2, -1));
edit('edit-delete-rung.e60', b => shiftProjectRows(b, 0, 3, -1));
edit('edit-insert-row.e60', b => shiftProjectRows(b, 0, 3, 1));
edit('edit-remove-contact.e60', b => editProjectOperand(b, 0, 3, 0, null));
edit('edit-wire-gap.e60', b => editProjectOperand(editProjectOperand(b, 0, 3, 3, undefined, { wires: { right: 0 } }), 0, 3, 4, undefined, { wires: { left: 0 } }));

// Texts in the CString fields of the second device record (fields 1-3, and fields 4-5 in a second file).
// The record grows by the text bytes; nothing else moves inside it.
function withTexts(file, texts) {
  const buffer = addProjectStation(base, 2);
  const src = new Uint8Array(buffer);
  const layout = scanProjectLayout(buffer);
  const record = scanDeviceRecords(layout, layout.listsEnd).at(-1);
  const cstring = text => Uint8Array.from([0xff, 0xfe, 0xff, text.length, ...[...text].flatMap(char => [char.charCodeAt(0), 0])]);
  const parts = [src.subarray(0, record.start)];
  let at = record.start;
  record.strings.forEach(([from, to], index) => {
    if (!texts[index]) return;
    parts.push(src.subarray(at, from), cstring(texts[index]));
    at = to;
  });
  parts.push(src.subarray(at));
  save(file, Buffer.concat(parts));
}
withTexts('net2-texts.e60', ['Text one', 'Text two', 'Text three']);
withTexts('net2-texts-45.e60', [null, null, null, 'Text four', 'Text five']);
