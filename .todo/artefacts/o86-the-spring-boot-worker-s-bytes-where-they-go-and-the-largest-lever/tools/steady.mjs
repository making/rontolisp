// steady.mjs DIR [N]: the Worker of DIR warmed by 300 requests of each path, then N rounds of
// the paths: thread CPU ms a round (median, min) -- the run time once the engine's optimizing
// tier has the functions.
import { readFile } from 'node:fs/promises';
import { pathToFileURL } from 'node:url';
import path from 'node:path';
const dir = path.resolve(process.argv[2]);
const n = Number(process.argv[3] ?? 300);
const paths = ['/', '/hello/Spring', '/hello/Spring?greeting=Hi', '/add?a=2&b=3', '/greeting/Spring', '/nope'];
const { worker } = await import(pathToFileURL(path.join(dir, 'worker.js')).href);
const app = worker(new WebAssembly.Module(await readFile(path.join(dir, 'worker.wasm'))));
const ask = async (p) => { const r = await app.fetch(new Request('http://localhost' + p), {}, {}); await r.text(); return r.status; };
const cpu = () => { const t = process.threadCpuUsage(); return (t.user + t.system) / 1000; };
for (let i = 0; i < 300; i++) for (const p of paths) await ask(p);
await new Promise((r) => setTimeout(r, 1500));
for (let i = 0; i < 100; i++) for (const p of paths) await ask(p);
const rounds = [];
for (let i = 0; i < n; i++) {
  const s = cpu();
  for (const p of paths) await ask(p);
  rounds.push(cpu() - s);
}
rounds.sort((a, b) => a - b);
console.log(`${path.basename(path.dirname(dir))}/${path.basename(dir)}: a round of ${paths.length} requests: median ${rounds[n >> 1].toFixed(3)} ms, min ${rounds[0].toFixed(3)}, p90 ${rounds[Math.floor(n * 0.9)].toFixed(3)}`);
