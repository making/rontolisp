// first-request.mjs DIR [PATH...]: the Worker of DIR (worker.wasm, worker.js) in this node
// process: the module compiled, then each path fetched once and "/" again, with the time
// each took. The first fetch makes the instance, as the first request of an isolate does.
import { readFile } from 'node:fs/promises';
import { pathToFileURL } from 'node:url';
import path from 'node:path';

const dir = path.resolve(process.argv[2]);
const paths = process.argv.length > 3 ? process.argv.slice(3) : ['/', '/hello/Spring', '/hello/Spring?greeting=Hi', '/nope', '/'];
const { worker } = await import(pathToFileURL(path.join(dir, 'worker.js')).href);
const bytes = await readFile(path.join(dir, 'worker.wasm'));
const c0 = performance.now();
const module = new WebAssembly.Module(bytes);
console.log(`compiled in ${(performance.now() - c0).toFixed(0)} ms`);
const app = worker(module);
for (const each of paths) {
  const s = performance.now();
  const response = await app.fetch(new Request('http://localhost' + each), {}, {});
  const text = await response.text();
  const ms = (performance.now() - s).toFixed(1);
  console.log(`GET ${each} -> ${response.status} ${response.headers.get('content-type')} [${ms} ms]\n${text}`);
}
