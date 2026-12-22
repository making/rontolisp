// requests.mjs DIR REQUESTS [ROUNDS]: the Worker of DIR (worker.js, worker.wasm) answering each
// "METHOD PATH [BODY]" line in turn; prints status and body, and the first request's time and CPU
// (the instance is made in it). With ROUNDS > 1, fresh modules in turn and the medians.
import { readFile } from 'node:fs/promises';
import { pathToFileURL } from 'node:url';
import path from 'node:path';
const [dir, requests, roundsText] = process.argv.slice(2);
const rounds = Number(roundsText ?? 1);
const lines = (await readFile(requests, 'utf8')).split('\n').filter((l) => l);
const { worker } = await import(pathToFileURL(path.join(path.resolve(dir), 'worker.js')).href);
const bytes = await readFile(path.join(dir, 'worker.wasm'));
const quiet = { log() {}, error() {} };
const firstWall = [];
const firstCpu = [];
// the instance's making apart: the data decoded and the start function run
const made = [];
const Instance = WebAssembly.Instance;
WebAssembly.Instance = function (module, imports) {
  const t0 = performance.now();
  const instance = new Instance(module, imports);
  made.push(performance.now() - t0);
  return instance;
};
for (let round = 0; round < rounds; round++) {
  const log = console.log;
  const app = worker(new WebAssembly.Module(bytes));
  let first = true;
  for (const line of lines) {
    const [method, target] = line.split(' ', 2);
    const rest = line.substring(method.length + target.length + 2);
    const init = { method };
    const typed = /^@(\S+) (.*)$/.exec(rest);
    if (rest) { init.body = typed ? typed[2] : rest; init.headers = { 'Content-Type': typed ? typed[1] : 'application/json' }; }
    const c0 = process.cpuUsage();
    const t0 = performance.now();
    // the application's own log lines are not what is compared
    console.log = quiet.log; const error = console.error; console.error = quiet.error;
    const response = await app.fetch(new Request('http://localhost' + target, init), {}, {});
    const text = await response.text();
    console.log = log; console.error = error;
    const t1 = performance.now();
    const c1 = process.cpuUsage(c0);
    if (first) { firstWall.push(t1 - t0); firstCpu.push((c1.user + c1.system) / 1000); first = false; }
    if (round === 0) {
      console.log(`${line} -> ${response.status} ${JSON.stringify(text.replace(/"timestamp":"[^"]+"/, '"timestamp":"..."').slice(0, 120))}`);
    }
  }
}
firstWall.sort((a, b) => a - b);
firstCpu.sort((a, b) => a - b);
made.sort((a, b) => a - b);
console.error(`instance made: median ${made[made.length >> 1].toFixed(1)} ms (min ${made[0].toFixed(1)}) over ${made.length}`);
console.error(`first request: wall median ${firstWall[rounds >> 1].toFixed(1)} ms (min ${firstWall[0].toFixed(1)}), cpu median ${firstCpu[rounds >> 1].toFixed(1)} ms over ${rounds} fresh instances`);
