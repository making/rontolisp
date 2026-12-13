// first-request.mjs DIR [PATH...]: the Worker of DIR (worker.wasm, worker.js) in this node
// process: the module compiled, then each path fetched once and "/" again, with the time
// each took. The first fetch makes the instance, as the first request of an isolate does:
// the time of the instance's creation and of its _initialize are told apart from it.
// A Request and a Response are made before anything is timed: node loads its fetch classes
// at their first use, 35-45 ms no Worker's host spends there.
import { readFile } from 'node:fs/promises';
import { pathToFileURL } from 'node:url';
import path from 'node:path';

const dir = path.resolve(process.argv[2]);
const paths = process.argv.length > 3 ? process.argv.slice(3) : ['/', '/hello/Spring', '/hello/Spring?greeting=Hi', '/nope', '/'];
const Instance = WebAssembly.Instance;
WebAssembly.Instance = function (module, imports) {
  const s = performance.now();
  const instance = new Instance(module, imports);
  console.log(`instance in ${(performance.now() - s).toFixed(1)} ms`);
  const initialize = instance.exports._initialize;
  return {
    exports: {
      ...instance.exports,
      _initialize: () => {
        const t = performance.now();
        initialize();
        console.log(`_initialize in ${(performance.now() - t).toFixed(1)} ms`);
      },
    },
  };
};
new Request('http://localhost/warm');
await new Response('warm').text();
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
