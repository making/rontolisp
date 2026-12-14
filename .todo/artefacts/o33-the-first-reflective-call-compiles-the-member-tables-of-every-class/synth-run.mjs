// synth-run.mjs WASM: compile, instantiate and call f once (its lazy compile is traced).
import { readFile } from 'node:fs/promises';
const bytes = await readFile(process.argv[2]);
const m = new WebAssembly.Module(bytes);
const i = new WebAssembly.Instance(m, { m: { g: (a, b) => a } });
const s = performance.now();
i.exports.f(null, null);
console.log(`first call ${(performance.now() - s).toFixed(2)} ms`);
