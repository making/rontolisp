// fresh.mjs IMAGE BASE MODULE: one instance in this process; prints "wall cpu ok" (ms).
import fs from 'node:fs';
const [image, baseText, path] = process.argv.slice(2);
const expected = fs.readFileSync(image);
const base = Number(baseText);
const bytes = fs.readFileSync(path);
const module = new WebAssembly.Module(bytes);
const c0 = process.cpuUsage();
const t0 = performance.now();
const instance = new WebAssembly.Instance(module, {});
const t1 = performance.now();
const c1 = process.cpuUsage(c0);
const memory = new Uint8Array(instance.exports.memory.buffer, base, expected.length);
const ok = Buffer.compare(Buffer.from(memory.buffer, memory.byteOffset, memory.length), expected) === 0;
console.log(`${(t1 - t0).toFixed(2)} ${((c1.user + c1.system) / 1000).toFixed(2)} ${ok ? 'equal' : 'DIFFERS'}`);
