#!/usr/bin/env node
// Reads capture logs (wire-proxy.cjs or the PlcDock capture endpoint) and lists which EASY telegrams occurred.
//
//   node tools/analyze-capture.cjs --origin <origin> [--peer real|simulated] log1.log [log2.log ...] [--json]
//
// The origin must be stated because a log cannot know where it came from:
//   original-software   the vendor software talked to a real controller through the capture endpoint (counts as evidence)
//   plcdock-client      PlcDock's own client talked to a real controller (counts as evidence for the wire format only)
//   simulated           PlcDock against a simulated adapter (self-consistency check, NOT evidence)
// --peer says what answered: a real controller (default) or tools/plc-simulator.cjs. With a simulated peer, requests
// sent by the vendor software are still evidence of what that software sends; the responses are not.
// Per log it checks the CRC-16 of every telegram, strips Telnet / RFC 2217 negotiation, and counts requests by
// mode, command and argument together with the status of the matching response.
'use strict';
const fs = require('node:fs');

const ORIGINS = {
  'original-software': true,
  'plcdock-client': true,
  simulated: false,
};

function parseArgs() {
  const files = [];
  let origin = '';
  let json = false;
  let peer = 'real';
  const argv = process.argv.slice(2);
  for (let i = 0; i < argv.length; i++) {
    if (argv[i] === '--origin') origin = argv[++i] || '';
    else if (argv[i] === '--peer') peer = argv[++i] || '';
    else if (argv[i] === '--json') json = true;
    else files.push(argv[i]);
  }
  if (!(origin in ORIGINS) || !['real', 'simulated'].includes(peer) || files.length === 0) {
    console.error('usage: node tools/analyze-capture.cjs --origin original-software|plcdock-client|simulated [--peer real|simulated] [--json] log...');
    process.exit(2);
  }
  return { origin, peer, files, json };
}

/** Reassembles the byte streams per direction from the hex columns. */
function readLog(text) {
  const streams = { '>': [], '<': [] };
  let direction = null;
  for (const line of text.split('\n')) {
    if (line.startsWith('#') || line.trim() === '') continue;
    const head = line.match(/^\s*(\d+) ([<>]) +(\d+)  (.*)$/);
    const rest = head ? head[4] : line.startsWith(' '.repeat(17)) ? line.slice(19) : null;
    if (head) direction = head[2];
    if (rest === null || direction === null) continue;
    const hex = rest.split(' | ')[0].trim();
    if (hex) streams[direction].push(...hex.split(/\s+/).map(h => parseInt(h, 16)));
  }
  return streams;
}

/** Removes Telnet commands; returns data bytes and the number of negotiation sequences. */
function stripTelnet(bytes) {
  const data = [];
  let negotiations = 0;
  for (let i = 0; i < bytes.length; i++) {
    const b = bytes[i];
    if (b !== 255) { data.push(b); continue; }
    const next = bytes[++i];
    if (next === 255) data.push(255);
    else if (next === 250) {
      negotiations++;
      while (i < bytes.length - 1 && !(bytes[i] === 255 && bytes[i + 1] === 240)) i++;
      i++;
    } else if (next >= 251 && next <= 254) { negotiations++; i++; }
  }
  return { data, negotiations };
}

function crc(bytes, from, length) {
  let c = 0;
  for (let i = from; i < from + length; i++) {
    c ^= bytes[i];
    for (let k = 0; k < 8; k++) c = (c >>> 1) ^ ((c & 1) ? 0xa001 : 0);
  }
  return c;
}

/** Cuts telegrams (marker 0x45 requests, 0x65 responses); counts bytes that belong to no telegram. */
function frames(bytes, marker) {
  const out = [];
  let skipped = 0;
  for (let i = 0; i < bytes.length;) {
    if (bytes[i] !== marker || i + 1 >= bytes.length) { skipped++; i++; continue; }
    const length = bytes[i + 1];
    if (i + length + 2 > bytes.length) { skipped += bytes.length - i; break; }
    const body = bytes.slice(i, i + length + 2);
    const check = body[length] | (body[length + 1] << 8);
    out.push({ bytes: body, crcOk: crc(body, 1, length - 1) === check });
    i += length + 2;
  }
  return { out, skipped };
}

function analyze(file) {
  const streams = readLog(fs.readFileSync(file, 'utf8'));
  const up = stripTelnet(streams['>']);
  const down = stripTelnet(streams['<']);
  const requests = frames(up.data, 0x45);
  const responses = frames(down.data, 0x65);
  const table = new Map();
  requests.out.forEach((request, index) => {
    const b = request.bytes;
    const mode = b[2] >> 5;
    const net = b[2] & 0x0f;
    const command = b[4];
    const argument = mode === 2 ? 0 : b[5] | (b[6] << 8);
    const key = `${mode}/0x${command.toString(16).padStart(2, '0')}/0x${argument.toString(16).padStart(4, '0')}`;
    const row = table.get(key) || { mode, command, argument, count: 0, nets: new Set(), ok: 0, error: 0, noReply: 0 };
    row.count++;
    row.nets.add(net);
    const response = responses.out[index];
    if (!response) row.noReply++;
    else if (response.bytes[2] === 0) row.ok++;
    else row.error++;
    table.set(key, row);
  });
  return {
    file,
    negotiationSequences: up.negotiations + down.negotiations,
    requests: requests.out.length,
    responses: responses.out.length,
    badCrc: requests.out.filter(f => !f.crcOk).length + responses.out.filter(f => !f.crcOk).length,
    strayBytes: requests.skipped + responses.skipped,
    telegrams: [...table.values()].map(r => ({ ...r, nets: [...r.nets] })),
  };
}

const { origin, peer, files, json } = parseArgs();
const evidence = origin === 'simulated' ? 'none (simulated)'
  : peer === 'simulated' ? (origin === 'original-software' ? 'requests only (responses come from the simulator)' : 'none (simulated)')
  : 'requests and responses';
const reports = files.map(analyze);
if (json) {
  console.log(JSON.stringify({ origin, evidence, peer, reports }, null, 2));
} else {
  console.log(`Origin: ${origin}, peer: ${peer} - evidence: ${evidence}`);
  for (const r of reports) {
    console.log(`\n${r.file}\n  requests ${r.requests}, responses ${r.responses}, bad CRC ${r.badCrc}, stray bytes ${r.strayBytes}, Telnet sequences ${r.negotiationSequences}`);
    console.log('  mode/command/argument      count  ok  error  no reply  nets');
    for (const t of r.telegrams) {
      const key = `${t.mode}/0x${t.command.toString(16).padStart(2, '0')}/0x${t.argument.toString(16).padStart(4, '0')}`;
      console.log(`  ${key.padEnd(24)} ${String(t.count).padStart(6)} ${String(t.ok).padStart(3)} ${String(t.error).padStart(6)} ${String(t.noReply).padStart(9)}  ${t.nets.join(',')}`);
    }
  }
}
