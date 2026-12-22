// worker-host.mjs DIR: serves the Worker of DIR (worker.wasm, worker.js) over node:http, as the corpus's reactor host does
import { createServer } from "node:http";
import { readFileSync } from "node:fs";
import { pathToFileURL } from "node:url";
import { resolve } from "node:path";

const dir = resolve(process.argv[2]);
const { worker } = await import(pathToFileURL(dir + "/worker.js").href);
const module = new WebAssembly.Module(readFileSync(dir + "/worker.wasm"));
const served = worker(module, {});
const server = createServer(async (request, response) => {
  const chunks = [];
  for await (const chunk of request) chunks.push(chunk);
  const headers = new Headers();
  for (let i = 0; i < request.rawHeaders.length; i += 2) headers.append(request.rawHeaders[i], request.rawHeaders[i + 1]);
  const init = { method: request.method, headers };
  if (chunks.length > 0) init.body = Buffer.concat(chunks);
  const ctx = { waitUntil: (promise) => promise.catch((error) => console.error(error)) };
  const started = process.cpuUsage();
  const answer = await served.fetch(new Request("http://" + request.headers.host + request.url, init), {}, ctx);
  const fields = [];
  answer.headers.forEach((value, name) => fields.push([name, value]));
  response.writeHead(answer.status, fields.flat());
  response.end(Buffer.from(await answer.arrayBuffer()));
  const used = process.cpuUsage(started);
  console.error("cpu " + Math.round((used.user + used.system) / 1000) + " ms " + request.method + " " + request.url);
});
server.listen(0, "127.0.0.1", () => console.log("listening " + server.address().port));
