#!/usr/bin/env node
// Simulated EASY controller behind a serial-to-Ethernet adapter, for risk-free tests.
//
//   node tools/plc-simulator.cjs [--port 1101] [--host 127.0.0.1] [--mode raw|rfc2217]
//                                [--unknown error|ok] [--device 0x0204]
//
// Point PlcDock, the capture endpoint or a virtual COM port driver at this port instead of a real adapter. Nothing
// here can switch a real machine. The simulator answers the telegrams PlcDock knows (identification, clock, marker
// image, program start/stop) from a small in-memory state. Every other request is printed as UNKNOWN and answered with an
// error status (--unknown error, default) or with OK and no data (--unknown ok), which lets longer sequences continue;
// --device sets the device code reported on identification, so other models can be played through, so you can see what a client sends that is not implemented here yet. Answers come from this
// simulator and are not evidence for the behaviour of a real controller.
'use strict';
const net = require('node:net');

function args() {
  const out = { port: '1101', host: '127.0.0.1', mode: 'raw', unknown: 'error', device: '0x0204' };
  const argv = process.argv.slice(2);
  for (let i = 0; i < argv.length; i += 2) out[argv[i].replace(/^--/, '')] = argv[i + 1];
  if (!['raw', 'rfc2217'].includes(out.mode)) { console.error('mode must be raw or rfc2217'); process.exit(2); }
  if (!['error', 'ok'].includes(out.unknown)) { console.error('unknown must be error or ok'); process.exit(2); }
  return out;
}
const opts = args();

const IAC = 255, SB = 250, SE = 240, COM_PORT = 44;
const state = { deviceCode: Number(opts.device), clock: [13, 45, 29, 11, 26], markers: Buffer.alloc(16), running: true };

function crc(b, from, length) {
  let c = 0;
  for (let i = from; i < from + length; i++) {
    c ^= b[i];
    for (let k = 0; k < 8; k++) c = (c >>> 1) ^ ((c & 1) ? 0xa001 : 0);
  }
  return c;
}

function frame(status, data) {
  const length = 4 + data.length;
  const out = Buffer.alloc(length + 2);
  out[0] = 0x65; out[1] = length; out[2] = status; out.set(data, 4);
  out.writeUInt16LE(crc(out, 1, length - 1), length);
  return out;
}
const ok = data => frame(0, Buffer.from(data));
const error = code => frame(1, Buffer.from([code]));

function unknown(b) {
  console.log(`UNKNOWN request: ${Array.from(b, x => x.toString(16).padStart(2, '0')).join(' ')}`);
  return opts.unknown === 'ok' ? ok([]) : error(2);
}

function handle(b) {
  const length = b[1];
  if (crc(b, 1, length - 1) !== b.readUInt16LE(length)) return null; // damaged telegram: stay silent
  const mode = b[2] >> 5, command = b[4];
  const argument = mode === 2 ? 0 : b.readUInt16LE(5);
  if ((b[2] & 0x0f) !== 0) return error(6);
  if (mode === 0) {
    if (command === 0x80) return ok([state.deviceCode & 255, state.deviceCode >> 8]);
    if (command === 0x1b) return ok(state.clock);
    if (command === 4) return ok(state.markers);
  }
  if (mode === 1 && command === 4 && argument < state.markers.length && length === 8) { state.markers[argument] = b[7]; return ok([]); }
  return unknown(b);
}

/** Cuts request telegrams out of a byte stream. */
function telegrams(buffer, onFrame) {
  for (;;) {
    let start = buffer.indexOf(0x45);
    if (start < 0) return Buffer.alloc(0);
    buffer = buffer.subarray(start);
    if (buffer.length < 2 || buffer.length < buffer[1] + 2) return buffer;
    const total = buffer[1] + 2;
    onFrame(buffer.subarray(0, total));
    buffer = buffer.subarray(total);
  }
}

net.createServer(socket => {
  console.log(`client ${socket.remoteAddress}`);
  let pending = Buffer.alloc(0);
  let telnet = 0; let sub = []; let escape = false;
  if (opts.mode === 'rfc2217') socket.write(Buffer.from([IAC, 253, 0, IAC, 251, 0, IAC, 253, COM_PORT, IAC, 251, COM_PORT]));
  socket.on('data', chunk => {
    const data = [];
    for (const byte of chunk) {
      if (opts.mode !== 'rfc2217') { data.push(byte); continue; }
      if (telnet === 0) { if (byte === IAC) telnet = 1; else data.push(byte); }
      else if (telnet === 1) {
        if (byte === IAC) { data.push(IAC); telnet = 0; }
        else if (byte === SB) { sub = []; telnet = 3; }
        else if (byte >= 251 && byte <= 254) telnet = 2;
        else telnet = 0;
      } else if (telnet === 2) telnet = 0;
      else if (telnet === 3) { if (byte === IAC) telnet = 4; else sub.push(byte); }
      else if (telnet === 4) {
        if (byte === SE) {
          if (sub[0] === COM_PORT && sub.length >= 2) {
            const echo = [IAC, SB, COM_PORT, 100 + sub[1]];
            for (const v of sub.slice(2)) { echo.push(v); if (v === IAC) echo.push(IAC); }
            socket.write(Buffer.from([...echo, IAC, SE]));
          }
          telnet = 0;
        } else { sub.push(IAC); telnet = 3; }
      }
    }
    pending = telegrams(Buffer.concat([pending, Buffer.from(data)]), request => {
      const response = handle(request);
      if (!response) return;
      socket.write(opts.mode === 'rfc2217'
        ? Buffer.from(Array.from(response).flatMap(v => (v === IAC ? [IAC, IAC] : [v])))
        : response);
    });
  });
  socket.on('error', () => {});
  socket.on('close', () => console.log('client gone'));
}).listen(Number(opts.port), opts.host, () => console.log(`simulated EASY controller on ${opts.host}:${opts.port} (${opts.mode})`));
