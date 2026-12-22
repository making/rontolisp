// dispatch-bench.mjs MODULE ITERATIONS [ROUNDS]: each dispatcher's bench in turn, per mode, the least ms of ROUNDS.
import { readFile } from 'node:fs/promises';
const bytes = await readFile(process.argv[2]);
const iters = Number(process.argv[3] ?? 20000000);
const rounds = Number(process.argv[4] ?? 5);
const { instance } = await WebAssembly.instantiate(bytes, {});
const names = ['brtable', 'typed', 'funcref', 'callref', 'clamped'];
for (const mode of [0, 1, 2]) {
  const best = {}; const sums = {};
  for (let r = 0; r < rounds; r++) {
    for (const name of names) {
      const t = performance.now();
      sums[name] = instance.exports['bench_' + name](iters, mode);
      const d = performance.now() - t;
      best[name] = Math.min(best[name] ?? Infinity, d);
    }
  }
  console.log(`mode ${mode}: ` + names.map((n) => `${n} ${best[n].toFixed(0)} ms (${(best[n] / iters * 1e6).toFixed(2)} ns)`).join(', ') + `; sums equal ${new Set(Object.values(sums).map(String)).size === 1}`);
}
