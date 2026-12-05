// Makes the endpoint part of the REST API reference of the manual (docs/manual) from the Swagger description of the
// REST API, so the manual and the API page cannot drift apart. The text before the endpoints (address, sign-in, answers)
// is docs/manual/API-INTRO.md; scripts/manual-pdf.sh puts both together.
//   node tools/docs/api-reference.mjs src/main/resources/static/openapi.yaml > api-endpoints.md
import { readFileSync } from 'node:fs';
import { parse } from 'yaml';

const spec = parse(readFileSync(process.argv[2] || 'src/main/resources/static/openapi.yaml', 'utf8'));

function ref(node) {
  if (!node || !node.$ref) return node;
  const path = node.$ref.replace(/^#\//, '').split('/');
  return ref(path.reduce((value, key) => value?.[key], spec));
}

// A schema with allOf merged into one object schema.
function resolve(node) {
  node = ref(node);
  if (!node) return {};
  if (!node.allOf) return node;
  const merged = { type: 'object', properties: {}, required: [] };
  for (const part of node.allOf.map(resolve)) {
    Object.assign(merged.properties, part.properties || {});
    merged.required.push(...(part.required || []));
  }
  return merged;
}

function typeName(schema) {
  const base = schema.type === 'array' ? 'array of ' + (typeName(resolve(schema.items)) || 'values') : schema.type || 'object';
  const range = schema.minimum !== undefined || schema.maximum !== undefined ? ' (' + (schema.minimum ?? '') + '–' + (schema.maximum ?? '') + ')' : '';
  return base + range + (schema.nullable ? ' or null' : '');
}

// The fields of a schema, nested objects and arrays of objects flattened with dotted names.
const named = new Set();
function fields(schema, prefix = '', required = []) {
  schema = resolve(schema);
  const rows = [];
  for (const [name, raw] of Object.entries(schema.properties || {})) {
    const property = resolve(raw);
    const label = prefix + name;
    if (raw.$ref?.includes('/schemas/')) {
      const typeLabel = raw.$ref.split('/').pop();
      named.add(typeLabel);
      rows.push({ name: label, type: typeLabel + (property.nullable ? ' or null' : ''), required: (schema.required || required).includes(name), note: '', example: undefined });
      continue;
    }
    const note = [property.description, property.enum ? 'One of: ' + property.enum.map(v => '`' + v + '`').join(', ') + '.' : '']
      .filter(Boolean).join(' ').replace(/\s+/g, ' ').trim();
    rows.push({ name: label, type: typeName(property), required: (schema.required || required).includes(name), note, example: property.example });
    if (property.type === 'object' && property.properties) rows.push(...fields(property, label + '.', property.required || []));
    if (property.type === 'array' && resolve(property.items).properties) rows.push(...fields(resolve(property.items), label + '[].'));
  }
  return rows;
}

function sample(schema) {
  schema = resolve(schema);
  if (schema.example !== undefined) return schema.example;
  if (schema.enum) return schema.enum[0];
  switch (schema.type) {
    case 'integer': case 'number': return 0;
    case 'boolean': return true;
    case 'array': return [sample(schema.items)];
    case 'string': return '…';
    default: {
      const out = {};
      for (const [name, property] of Object.entries(resolve(schema).properties || {})) out[name] = sample(property);
      return out;
    }
  }
}

const cell = text => String(text ?? '').replace(/\\/g, '\\\\').replace(/\|/g, '\\|').replace(/\n/g, ' ');
// Pretty JSON where an object or array of plain values stays on one line when it is short.
function pretty(value, level = 0) {
  const pad = '  '.repeat(level);
  if (value === null || typeof value !== 'object') return JSON.stringify(value);
  const plain = Object.values(value).every(v => v === null || typeof v !== 'object');
  const flat = Array.isArray(value) ? '[' + value.map(v => JSON.stringify(v)).join(', ') + ']'
    : '{ ' + Object.entries(value).map(([k, v]) => JSON.stringify(k) + ': ' + JSON.stringify(v)).join(', ') + ' }';
  if (plain && flat.length + pad.length <= 88) return flat;
  const inner = '  '.repeat(level + 1);
  return Array.isArray(value)
    ? '[\n' + value.map(v => inner + pretty(v, level + 1)).join(',\n') + '\n' + pad + ']'
    : '{\n' + Object.entries(value).map(([k, v]) => inner + JSON.stringify(k) + ': ' + pretty(v, level + 1)).join(',\n') + '\n' + pad + '}';
}
const json = (value, indent) => (indent ? pretty(value) : JSON.stringify(value));
const code = text => '```\n' + text + '\n```\n';

function table(headers, weights, rows) {
  const dashes = weights.map(w => '-'.repeat(w));
  return ['| ' + headers.join(' | ') + ' |', '|' + dashes.join('|') + '|', ...rows.map(row => '| ' + row.map(cell).join(' | ') + ' |')].join('\n') + '\n';
}

function curl(method, path, params, body) {
  let url = path;
  for (const param of params) {
    if (param.in === 'path') url = url.replace('{' + param.name + '}', String(param.example ?? 1));
  }
  const query = params.filter(p => p.in === 'query' && p.example !== undefined).map(p => p.name + '=' + p.example).join('&');
  const lines = ['curl -u USER:PASSWORD' + (method === 'GET' ? '' : ' -X ' + method)];
  if (body !== undefined) lines.push("  -H 'Content-Type: application/json'", "  -d '" + json(body) + "'");
  lines.push("  'http://HOST:8083/FOLDER/api/v1" + url + (query ? '?' + query : '') + "'");
  return code(lines.join(' \\\n'));
}

const out = [];
const tags = (spec.tags || []).map(tag => tag.name);
const operations = [];
for (const [path, item] of Object.entries(spec.paths)) {
  for (const method of ['get', 'put', 'post', 'delete']) {
    if (!item[method]) continue;
    operations.push({ path, method: method.toUpperCase(), op: item[method], shared: item.parameters || [] });
  }
}

for (const tag of tags) {
  const members = operations.filter(entry => (entry.op.tags || [])[0] === tag);
  if (!members.length) continue;
  const meta = spec.tags.find(t => t.name === tag);
  out.push(`### ${tag}\n\n${meta.description ? meta.description + '.\n' : ''}`);
  for (const { path, method, op, shared } of members) {
    out.push(`#### \`${method} ${path}\`\n\n**${op.summary}.** ${(op.description || '').trim()}\n`);
    const params = [...shared, ...(op.parameters || [])].map(ref);
    if (params.length) {
      out.push('**Parameters**\n');
      out.push(table(['Name', 'In', 'Type', 'Description'], [12, 6, 10, 50], params.map(p => [
        '`' + p.name + '`', p.in, typeName(resolve(p.schema || {})),
        [p.description ? p.description.replace(/\.?$/, '.') : '', p.example !== undefined ? 'Example: `' + p.example + '`.' : ''].filter(Boolean).join(' ')])));
    }
    const content = ref(op.requestBody)?.content?.['application/json'];
    let body;
    if (content) {
      out.push('**Request body** (JSON)\n');
      out.push(table(['Field', 'Type', 'Required', 'Description'], [26, 12, 8, 40],
        fields(content.schema).map(f => ['`' + f.name + '`', f.type, f.required ? 'yes' : 'no', f.note])));
      for (const example of Object.values(content.examples || {})) {
        out.push(`${example.summary}:\n`);
        out.push(code(json(example.value, 2)));
        body ??= example.value;
      }
      body ??= sample(content.schema);
    }
    out.push(curl(method, path, params, body));
    for (const [status, raw] of Object.entries(op.responses || {})) {
      const response = ref(raw);
      const schema = response.content?.['application/json']?.schema;
      if (status === '400') continue; // missing or invalid parameters: described once in the introduction
      if (status !== '200') {
        out.push(`**Answer ${status}:** ${response.description || ''}.\n`);
        continue;
      }
      const answer = resolve(schema);
      const result = resolve(answer.properties?.result);
      const wrapped = result.properties ? result : answer;
      const rows = fields(wrapped).filter(f => !['ok'].includes(f.name));
      if (!rows.length) {
        out.push('**Answer:** `{ "ok": true }`\n');
        continue;
      }
      out.push(result.properties ? '**Answer** (`result`)\n' : '**Answer**\n');
      if (rows.length) {
        out.push(table(['Field', 'Type', 'Description'], [42, 11, 30], rows.map(f => ['`' + f.name + '`', f.type, f.note])));
      }
      const examples = op['x-answer-examples'] || [{ summary: 'Example', value: result.properties ? { ok: true, result: sample(result) } : sample(answer) }];
      for (const example of examples) {
        if (examples.length > 1 || op['x-answer-examples']) out.push(`${example.summary}:\n`);
        out.push(code(json(example.value, 2)));
      }
    }
  }
}

if (named.size) {
  out.push('### Data types\n\nObjects that several calls share.\n');
  for (const name of Object.keys(spec.components.schemas).filter(n => named.has(n))) {
    const schema = resolve(spec.components.schemas[name]);
    out.push(`#### ${name}\n\n${(schema.description || '').trim()}\n`);
    out.push(table(['Field', 'Type', 'Description'], [42, 11, 30], fields(schema).map(f => ['`' + f.name + '`', f.type, f.note])));
  }
}
process.stdout.write(out.join('\n') + '\n');
