// first-request.mjs DIR [PATH...]: the Worker of DIR (worker.wasm, worker.js) in this node process:
// the module compiled, then each path fetched once. The first fetch makes the instance, as
// the first request of an isolate does; the instance's creation and its _initialize are
// told apart from it. Each phase: wall ms, this thread's CPU ms, the process's CPU ms
// (the engine's compile threads included). A Request and a Response are made before
// anything is timed: node loads its fetch classes at their first use.
// Lines "_initialize in" and "GET " mark the phases for trace-report.py when the process
// runs under --trace-wasm-compilation-times (stdout line-buffered: stdbuf -oL), and the
// last line, RESULT and the phases as JSON, is what summary.py reads.
import { readFile } from 'node:fs/promises';
import { writeSync } from 'node:fs';
import { pathToFileURL } from 'node:url';
import path from 'node:path';

const dir = path.resolve(process.argv[2]);
const paths = process.argv.length > 3 ? process.argv.slice(3) : ['/', '/hello/Spring', '/greeting/Spring', '/nope', '/'];
const say = (s) => writeSync(1, s + '\n');
const now = () => {
  const t = process.threadCpuUsage();
  const p = process.cpuUsage();
  return { wall: performance.now(), thread: (t.user + t.system) / 1000, process: (p.user + p.system) / 1000 };
};
const took = (a, b = now()) => ({ wall: +(b.wall - a.wall).toFixed(1), thread: +(b.thread - a.thread).toFixed(1), process: +(b.process - a.process).toFixed(1) });
const fmt = (d) => `${d.wall} ms wall, ${d.thread} thread CPU, ${d.process} process CPU`;
const result = { dir, phases: {} };
const Real = WebAssembly.Instance;
WebAssembly.Instance = function (module, imports) {
  const s = now();
  const instance = new Real(module, imports);
  result.phases.instance = took(s);
  say(`instance in ${fmt(result.phases.instance)}`);
  const initialize = instance.exports._initialize;
  return {
    exports: {
      ...instance.exports,
      _initialize: () => {
        const t = now();
        initialize();
        result.phases.initialize = took(t);
        say(`_initialize in ${fmt(result.phases.initialize)}`);
      },
    },
  };
};
new Request('http://localhost/warm');
await new Response('warm').text();
const { worker } = await import(pathToFileURL(path.join(dir, 'worker.js')).href);
const bytes = await readFile(path.join(dir, 'worker.wasm'));
const c0 = now();
const module = new WebAssembly.Module(bytes);
result.phases.compile = took(c0);
say(`compiled in ${fmt(result.phases.compile)}`);
const app = worker(module);
result.requests = [];
for (const each of paths) {
  const s = now();
  const response = await app.fetch(new Request('http://localhost' + each), {}, {});
  const text = await response.text();
  const d = took(s);
  result.requests.push({ path: each, status: response.status, ...d, body: text.slice(0, 80) });
  say(`GET ${each} -> ${response.status} [${fmt(d)}] ${JSON.stringify(text.slice(0, 60))}`);
}
// What the engine's threads still do after the last answer (the optimizing tier).
const s = now();
await new Promise((r) => setTimeout(r, Number(process.env.SETTLE_MS ?? 400)));
result.settle = took(s);
const first = result.requests[0];
result.firstRequestOnly = {
  wall: +(first.wall - result.phases.instance.wall - result.phases.initialize.wall).toFixed(1),
  thread: +(first.thread - result.phases.instance.thread - result.phases.initialize.thread).toFixed(1),
};
say('RESULT ' + JSON.stringify(result));
