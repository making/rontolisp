// The Worker. The program reads the address of its database as the setting
// DATABASE_URL (wasi:config), whose settings are the Worker's env: here the
// Hyperdrive binding's connection string is added to them under that name. With
// no binding, a secret DATABASE_URL is the setting itself.

import module from "./worker.wasm";
import { worker } from "./worker.js";

export default worker(module, {
  config: (env) => (env.HYPERDRIVE ? { ...env, DATABASE_URL: env.HYPERDRIVE.connectionString } : env),
});
