// cover.mjs DIR WASM NAMES REQUESTS OUT: the Worker of DIR/worker.js over an instrumented
// WASM (tools/cover.py): each "METHOD PATH [BODY]" line fetched in turn, its status printed
// with how many functions it entered (the instance's start not counted), and OUT the
// functions any request entered, "bytes<TAB>requests<TAB>name" a line
import { readFile, writeFile } from 'node:fs/promises';
import { pathToFileURL } from 'node:url';
import path from 'node:path';
const [dir, wasm, names, requests, out] = process.argv.slice(2);
const rows = (await readFile(names, 'utf8')).split('\n').filter((l) => l).map((l) => l.split('\t'));
const lines = (await readFile(requests, 'utf8')).split('\n').filter((l) => l);
let cov = null;
const Instance = WebAssembly.Instance;
WebAssembly.Instance = function (module, imports) {
  const instance = new Instance(module, imports);
  cov = instance.exports.cov;
  const initialize = instance.exports._initialize;
  return { exports: { ...instance.exports, _initialize: () => { initialize(); new Uint8Array(cov.buffer).fill(0); } } };
};
const { worker } = await import(pathToFileURL(path.join(path.resolve(dir), 'worker.js')).href);
const app = worker(new WebAssembly.Module(await readFile(wasm)));
const hits = new Map();
for (const line of lines) {
  const [method, target] = line.split(' ', 2);
  const rest = line.substring(method.length + target.length + 2);
  const init = { method };
  // a body of another type: @TYPE before it
  const typed = /^@(\S+) (.*)$/.exec(rest);
  if (rest) { init.body = typed ? typed[2] : rest; init.headers = { 'Content-Type': typed ? typed[1] : 'application/json' }; }
  const response = await app.fetch(new Request('http://localhost' + target, init), {}, {});
  const text = await response.text();
  const marks = new Uint8Array(cov.buffer);
  let n = 0, bytes = 0;
  for (const [index, size, name] of rows) {
    if (marks[+index]) { n++; bytes += +size; const h = hits.get(name) ?? [0, +size]; h[0]++; hits.set(name, h); }
  }
  marks.fill(0);
  console.log(`${line} -> ${response.status} ${JSON.stringify(text.slice(0, 80))} entered ${n} functions, ${bytes} B`);
}
let total = 0; for (const [, h] of hits) total += h[1];
console.log(`any request: ${hits.size} functions, ${total} B of ${rows.length}, ${rows.reduce((a, r) => a + +r[1], 0)} B`);
await writeFile(out, [...hits].sort().map(([name, h]) => `${h[1]}\t${h[0]}\t${name}`).join('\n') + '\n');
