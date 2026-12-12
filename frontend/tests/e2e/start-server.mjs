// Arranca el jar contra una base MySQL de pruebas dedicada, configurada en DB_URL, DB_USER y DB_PASSWORD.
import { spawn } from "node:child_process";
import { existsSync } from "node:fs";
import { dirname, resolve } from "node:path";
import { fileURLToPath } from "node:url";

const here = dirname(fileURLToPath(import.meta.url));
const jar = resolve(here, "../../../backend/target/papeleria-1.0.0.jar");
if (!existsSync(jar) || !process.env.DB_URL || !process.env.DB_PASSWORD) {
  console.error("Construye el jar y configura DB_URL, DB_USER y DB_PASSWORD para la base MySQL de E2E.");
  process.exit(1);
}
const child = spawn("java", ["-jar", jar, "--server.port=8080"], { stdio: "inherit" });
child.on("exit", (code) => process.exit(code ?? 0));
for (const signal of ["SIGINT", "SIGTERM"]) process.on(signal, () => child.kill());
