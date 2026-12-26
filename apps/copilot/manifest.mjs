// Publish only what the built module declares, after checking the device ABI.
import assert from "node:assert/strict";
import { createHash } from "node:crypto";
import { readFileSync, writeFileSync } from "node:fs";
import { join } from "node:path";

const folder = process.argv[2];
const path = "morpheus.wasm";
const bytes = readFileSync(join(folder, path));
assert(bytes.length <= 4 * 1024 * 1024, "Copilot limits each module to 4 MiB");
const version = /^version = "(.+)"$/m.exec(readFileSync("Cargo.toml", "utf8"))[1];

let tools;
function unexpected() {
  throw new Error("Listing tools should not need access to the device");
}
const copilot = {
  request: unexpected,
  random: unexpected,
  now: unexpected,
  send(pointer, length) {
    const answer = new Uint8Array(instance.exports.memory.buffer, pointer, length);
    tools = JSON.parse(new TextDecoder().decode(answer)).result.tools;
  },
};
const { instance } = await WebAssembly.instantiate(bytes, { copilot });
const request = new TextEncoder().encode(JSON.stringify({ jsonrpc: "2.0", id: 1, method: "tools/list" }));
const pointer = instance.exports.copilot_allocate(request.length);
new Uint8Array(instance.exports.memory.buffer, pointer, request.length).set(request);
instance.exports.copilot_receive(pointer, request.length);
assert.deepEqual(tools.map((tool) => tool.name).sort(), ["get_night", "list_alarms", "list_nights", "summarize_days"]);
assert(tools.every((tool) => tool.annotations.readOnlyHint && tool.inputSchema.additionalProperties === false));
assert(Buffer.byteLength(JSON.stringify(tools)) <= 64 * 1024);

const entry = {
  id: "morpheus",
  type: "wasm",
  name: "Morpheus",
  description: "Read sleep reports on this device. The session and key stay here. Results go to the chat.",
  version,
  path,
  sha256: createHash("sha256").update(bytes).digest("hex"),
  size: bytes.length,
  address: "Morpheus server address, for example https://sleep.example.com",
  secrets: [
    { name: "username", label: "Username" },
    { name: "password", label: "Password, used once to sign in", optional: true },
    { name: "passphrase", label: "Vault passphrase or recovery key, if needed", optional: true },
  ],
  tools,
};
const manifest = { schemaVersion: 1, name: "Morpheus", plugins: [entry] };
writeFileSync(join(folder, "copilot-plugins.json"), JSON.stringify(manifest, null, 2) + "\n");
