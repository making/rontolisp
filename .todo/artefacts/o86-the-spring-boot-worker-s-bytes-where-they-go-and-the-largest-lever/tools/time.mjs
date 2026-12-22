// time.mjs IMAGE BASE MODULE...: instantiates each module in turn ROUNDS times (a fresh compile each),
// checks its memory against IMAGE at BASE, prints the median instantiate time and CPU.
import fs from 'node:fs';
const [image, baseText, ...modules] = process.argv.slice(2);
const expected = fs.readFileSync(image);
const base = Number(baseText);
const rounds = Number(process.env.ROUNDS ?? 9);
for (const path of modules) {
  const bytes = fs.readFileSync(path);
  const wall = [];
  const cpu = [];
  let ok = true;
  for (let i = 0; i < rounds; i++) {
    const module = new WebAssembly.Module(bytes);
    const c0 = process.cpuUsage();
    const t0 = performance.now();
    const instance = new WebAssembly.Instance(module, {});
    const t1 = performance.now();
    const c1 = process.cpuUsage(c0);
    wall.push(t1 - t0);
    cpu.push((c1.user + c1.system) / 1000);
    const memory = new Uint8Array(instance.exports.memory.buffer, base, expected.length);
    ok &&= Buffer.compare(Buffer.from(memory.buffer, memory.byteOffset, memory.length), expected) === 0;
  }
  wall.sort((a, b) => a - b);
  cpu.sort((a, b) => a - b);
  console.log(`${path.split('/').pop()}: ${bytes.length} B, memory ${ok ? 'equal' : 'DIFFERS'}, instantiate median ${wall[rounds >> 1].toFixed(1)} ms (min ${wall[0].toFixed(1)}), cpu median ${cpu[rounds >> 1].toFixed(1)} ms`);
}
