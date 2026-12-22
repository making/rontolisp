// check.mjs DIR: every module Fuzz wrote instantiated, its memory compared with its image.
import fs from 'node:fs';
const dir = process.argv[2];
let bad = 0, n = 0, packed = 0;
for (const line of fs.readFileSync(`${dir}/index.txt`, 'utf8').split('\n').filter((l) => l)) {
  const [id, base, isPacked] = line.split(' ').map(Number);
  const expected = fs.readFileSync(`${dir}/${id}.bin`);
  let ok = false;
  try {
    const instance = new WebAssembly.Instance(new WebAssembly.Module(fs.readFileSync(`${dir}/${id}.wasm`)), {});
    const memory = Buffer.from(instance.exports.memory.buffer, base, expected.length);
    ok = Buffer.compare(memory, expected) === 0;
    // nothing written outside the span
    const all = new Uint8Array(instance.exports.memory.buffer);
    for (let i = 0; i < base && ok; i++) ok = all[i] === 0;
    for (let i = base + expected.length; i < all.length && ok; i++) ok = all[i] === 0;
  } catch (e) {
    console.log(`${id}: ${e}`);
  }
  n++; packed += isPacked;
  if (!ok) { bad++; console.log(`${id}: DIFFERS (base ${base}, ${expected.length} B)`); }
}
console.log(`${n} modules (${packed} packed), ${bad} bad`);
