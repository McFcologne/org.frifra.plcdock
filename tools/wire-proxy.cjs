#!/usr/bin/env node
// Capture proxy for serial-over-TCP traffic.
//
// Sits between a client (for example a virtual COM port driver or PlcDock) and a serial-to-Ethernet adapter. It
// forwards every byte unchanged in both directions, so Telnet / RFC 2217 negotiation and raw TCP work alike, and
// writes a timestamped hex and text log of each connection.
//
//   node tools/wire-proxy.cjs --target 192.168.1.50:100 [--listen 0.0.0.0:1100] [--log-dir wire-logs]
//
// Point the client at the proxy instead of the adapter. One log file per connection:
//   wire-logs/2026-11-29T13-20-05-123Z-<client>.log   columns: elapsed ms, direction, length, hex | text
//   > client to adapter     < adapter to client
// Telnet commands (IAC sequences) appear in the hex column like all other bytes.
//
// The logs can contain passwords and project data sent to the PLC. Keep them private (wire-logs/ is git-ignored).
'use strict';
const net = require('node:net');
const fs = require('node:fs');
const path = require('node:path');

function args() {
  const out = { listen: '0.0.0.0:1100', 'log-dir': 'wire-logs', width: '16' };
  const argv = process.argv.slice(2);
  for (let i = 0; i < argv.length; i++) {
    const key = argv[i].replace(/^--/, '');
    if (!argv[i].startsWith('--') || i + 1 >= argv.length) usage();
    out[key] = argv[++i];
  }
  if (!out.target) usage();
  return out;
}
function usage() {
  console.error('usage: node tools/wire-proxy.cjs --target host:port [--listen [host:]port] [--log-dir dir] [--width bytes]');
  process.exit(2);
}
function endpoint(text, defaultHost) {
  const m = /^(?:(.+):)?(\d{1,5})$/.exec(text);
  if (!m) usage();
  return { host: m[1] || defaultHost, port: Number(m[2]) };
}

const opts = args();
const listen = endpoint(opts.listen, '0.0.0.0');
const target = endpoint(opts.target, '');
if (!target.host) usage();
const width = Math.max(4, Math.min(64, Number(opts.width) || 16));
fs.mkdirSync(opts['log-dir'], { recursive: true });

function format(elapsed, dir, buf) {
  const lines = [];
  for (let at = 0; at < buf.length; at += width) {
    const chunk = buf.subarray(at, at + width);
    const hex = Array.from(chunk, b => b.toString(16).padStart(2, '0')).join(' ').padEnd(width * 3 - 1);
    const text = Array.from(chunk, b => (b >= 0x20 && b < 0x7f ? String.fromCharCode(b) : '.')).join('');
    const head = at === 0 ? `${String(elapsed).padStart(9)} ${dir} ${String(buf.length).padStart(5)}` : ' '.repeat(17);
    lines.push(`${head}  ${hex} | ${text}`);
  }
  return lines.join('\n') + '\n';
}

net.createServer(client => {
  const stamp = new Date().toISOString().replace(/[:.]/g, '-');
  const who = `${client.remoteAddress || 'client'}`.replace(/[^0-9a-zA-Z.-]/g, '_');
  const file = path.join(opts['log-dir'], `${stamp}-${who}.log`);
  const log = fs.createWriteStream(file, { flags: 'a' });
  const started = Date.now();
  const note = text => log.write(`# ${new Date().toISOString()} ${text}\n`);
  note(`client ${client.remoteAddress}:${client.remotePort} -> ${target.host}:${target.port}`);
  console.log(`connection from ${client.remoteAddress}, logging to ${file}`);

  const upstream = net.connect(target.port, target.host);
  upstream.setNoDelay(true);
  client.setNoDelay(true);
  const pending = [];
  let up = false;
  upstream.on('connect', () => { up = true; note('adapter connected'); pending.splice(0).forEach(b => upstream.write(b)); });
  client.on('data', buf => { log.write(format(Date.now() - started, '>', buf)); up ? upstream.write(buf) : pending.push(buf); });
  upstream.on('data', buf => { log.write(format(Date.now() - started, '<', buf)); client.write(buf); });
  let closed = false;
  const close = why => {
    if (closed) return;
    closed = true;
    note(`closed: ${why}`);
    log.end();
    client.destroy();
    upstream.destroy();
  };
  client.on('close', () => close('client'));
  upstream.on('close', () => close('adapter'));
  client.on('error', err => close('client error ' + err.message));
  upstream.on('error', err => close('adapter error ' + err.message));
}).listen(listen.port, listen.host, () => {
  console.log(`wire proxy listening on ${listen.host}:${listen.port}, forwarding to ${target.host}:${target.port}`);
});
