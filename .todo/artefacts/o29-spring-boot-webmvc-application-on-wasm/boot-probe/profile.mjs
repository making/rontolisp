// profile.mjs DIR OUT [PATH...]: the Worker of DIR in this node process under V8's sampling
// profiler (100 us): the profile of the paths' fetches, the first of which makes the
// instance, written to OUT as a .cpuprofile.
import { readFile, writeFile } from 'node:fs/promises';
import { pathToFileURL } from 'node:url';
import path from 'node:path';
import { Session } from 'node:inspector/promises';

const dir = path.resolve(process.argv[2]);
const out = process.argv[3];
const paths = process.argv.length > 4 ? process.argv.slice(4) : ['/'];
const Real = WebAssembly.Instance;
WebAssembly.Instance = function (module, imports) {
  const instance = new Real(module, imports);
  const initialize = instance.exports._initialize;
  return {
    exports: {
      ...instance.exports,
      _initialize: function theInitialize() {
        initialize();
      },
    },
  };
};
const { worker } = await import(pathToFileURL(path.join(dir, 'worker.js')).href);
const module = new WebAssembly.Module(await readFile(path.join(dir, 'worker.wasm')));
const app = worker(module);
const session = new Session();
session.connect();
await session.post('Profiler.enable');
await session.post('Profiler.setSamplingInterval', { interval: 100 });
await session.post('Profiler.start');
const lines = [];
for (const each of paths) {
  const s = performance.now();
  const response = await app.fetch(new Request('http://localhost' + each), {}, {});
  await response.text();
  lines.push(`${each} ${response.status} ${(performance.now() - s).toFixed(1)} ms`);
}
const { profile } = await session.post('Profiler.stop');
await writeFile(out, JSON.stringify(profile));
console.log(lines.join('; '));
