#!/usr/bin/env python3
"""Calls the exported functions of a DLL from a scenario file and writes a call log with timestamps.

The DLL is loaded at run time from a path you give; it is not part of this repository. Function names and signatures
come only from the scenario, which you write from the vendor's public header or documentation. The harness does not
inspect the code of the DLL.

  python tools/dll-harness.py exports  <dll>
  python tools/dll-harness.py run      <dll> <scenario.json> [--calls calls.log] [--convention stdcall|cdecl]

exports  prints the names in the public export table (like `dumpbin /exports`); works on any operating system.
run      loads the DLL (Windows only) and executes the calls of the scenario one after another.

Scenario (JSON):
  {"pause_ms": 200,
   "calls": [
     {"name": "SomeFunction", "restype": "int",
      "args": [{"type": "int", "value": 1}, {"type": "str", "value": "COM3"}, {"type": "buffer", "size": 64}]}
   ]}
Argument types: int, uint, short, ushort, byte, double, str (ANSI), wstr (UTF-16), buffer (output buffer of "size"
bytes, passed as pointer, its content is logged after the call), pint (pointer to an int, "value" is the start value,
the value after the call is logged). Result types: int, uint, short, ushort, byte, double, void.

The call log has one JSON line per event (call start, call end with result and buffers) with an ISO timestamp, so the
analyzer can assign the telegrams of a capture to the call that caused them. It can contain passwords you put in the
scenario; keep it private.
"""
import argparse
import ctypes
import datetime
import json
import struct
import sys
import time


def export_names(path):
    """Reads the export directory of a PE file. Only the public name table is read."""
    with open(path, 'rb') as f:
        data = f.read()
    if data[:2] != b'MZ':
        raise SystemExit('not a PE file')
    pe = struct.unpack_from('<I', data, 0x3c)[0]
    if data[pe:pe + 4] != b'PE\0\0':
        raise SystemExit('not a PE file')
    sections_count, = struct.unpack_from('<H', data, pe + 6)
    optional_size, = struct.unpack_from('<H', data, pe + 20)
    optional = pe + 24
    magic, = struct.unpack_from('<H', data, optional)
    directory = optional + (96 if magic == 0x10b else 112)
    export_rva, export_size = struct.unpack_from('<II', data, directory)
    if export_rva == 0:
        return []
    sections = []
    table = optional + optional_size
    for i in range(sections_count):
        name, vsize, va, rawsize, raw = struct.unpack_from('<8sIIII', data, table + 40 * i)
        sections.append((va, max(vsize, rawsize), raw))

    def offset(rva):
        for va, size, raw in sections:
            if va <= rva < va + size:
                return raw + rva - va
        raise SystemExit('bad RVA in export table')

    base = offset(export_rva)
    count, = struct.unpack_from('<I', data, base + 24)
    names_rva, = struct.unpack_from('<I', data, base + 32)
    names = offset(names_rva)
    out = []
    for i in range(count):
        name_rva, = struct.unpack_from('<I', data, names + 4 * i)
        start = offset(name_rva)
        out.append(data[start:data.index(b'\0', start)].decode('ascii', 'replace'))
    return sorted(out)


SCALARS = {
    'int': ctypes.c_int, 'uint': ctypes.c_uint, 'short': ctypes.c_short, 'ushort': ctypes.c_ushort,
    'byte': ctypes.c_ubyte, 'double': ctypes.c_double,
}


def build_argument(spec):
    kind = spec['type']
    if kind in SCALARS:
        return SCALARS[kind](spec['value']), None
    if kind == 'str':
        return ctypes.c_char_p(spec['value'].encode('latin-1')), None
    if kind == 'wstr':
        return ctypes.c_wchar_p(spec['value']), None
    if kind == 'buffer':
        buffer = ctypes.create_string_buffer(int(spec['size']))
        return buffer, ('buffer', buffer)
    if kind == 'pint':
        cell = ctypes.c_int(spec.get('value', 0))
        return ctypes.byref(cell), ('pint', cell)
    raise SystemExit('unknown argument type ' + kind)


def run(dll_path, scenario_path, calls_path, convention):
    if sys.platform != 'win32':
        raise SystemExit('run needs Windows; "exports" works everywhere')
    loader = ctypes.WinDLL if convention == 'stdcall' else ctypes.CDLL
    library = loader(dll_path)
    with open(scenario_path, encoding='utf-8') as f:
        scenario = json.load(f)
    pause = float(scenario.get('pause_ms', 200)) / 1000
    with open(calls_path, 'w', encoding='utf-8') as log:
        def emit(event):
            event['time'] = datetime.datetime.now(datetime.timezone.utc).isoformat()
            log.write(json.dumps(event) + '\n')
            log.flush()

        for index, call in enumerate(scenario['calls']):
            function = getattr(library, call['name'])
            function.restype = None if call.get('restype', 'int') == 'void' else SCALARS[call.get('restype', 'int')]
            prepared = [build_argument(a) for a in call.get('args', [])]
            emit({'event': 'call', 'index': index, 'name': call['name'], 'args': call.get('args', [])})
            try:
                result = function(*[value for value, _ in prepared])
                error = None
            except Exception as failure:  # keep going: one failing call must not hide the others
                result, error = None, str(failure)
            outputs = []
            for _, extra in prepared:
                if extra and extra[0] == 'buffer':
                    outputs.append({'buffer': extra[1].raw.hex()})
                elif extra and extra[0] == 'pint':
                    outputs.append({'pint': extra[1].value})
            emit({'event': 'return', 'index': index, 'name': call['name'], 'result': result, 'error': error, 'outputs': outputs})
            time.sleep(pause)


def main():
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    sub = parser.add_subparsers(dest='command', required=True)
    exports = sub.add_parser('exports')
    exports.add_argument('dll')
    runner = sub.add_parser('run')
    runner.add_argument('dll')
    runner.add_argument('scenario')
    runner.add_argument('--calls', default='calls.log')
    runner.add_argument('--convention', choices=['stdcall', 'cdecl'], default='stdcall')
    args = parser.parse_args()
    if args.command == 'exports':
        print('\n'.join(export_names(args.dll)))
    else:
        run(args.dll, args.scenario, args.calls, args.convention)


if __name__ == '__main__':
    main()
