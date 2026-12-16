const assert = require("node:assert/strict");
const { spawnSync } = require("node:child_process");
const { join } = require("node:path");
const { test } = require("node:test");

const launcher = join(__dirname, "../dist/index.js");

function run(target, ...args) {
  return spawnSync(process.execPath, [launcher, ...args], {
    env: { ...process.env, DEVRIG_KOTLIN_LAUNCHER: target },
    encoding: "utf8",
  });
}

test("forwards arguments verbatim and returns the child exit status", () => {
  const args = ["a b", "Я", "--json", "x&y"];
  const result = run(process.execPath, "-e",
    "console.log(JSON.stringify(process.argv.slice(1))); process.exitCode = 17", "--", ...args);
  assert.equal(result.status, 17, result.stderr);
  assert.deepEqual(JSON.parse(result.stdout), args);
});

test("supports a successful child process", () => {
  const result = run(process.execPath, "--version");
  assert.equal(result.status, 0, result.stderr);
  assert.equal(result.stdout.trim(), process.version);
});

test("missing and invalid launchers report a usage error", () => {
  const missing = run("");
  assert.equal(missing.status, 64);
  assert.match(missing.stderr, /DEVRIG_KOTLIN_LAUNCHER/);
  const invalid = run(join(__dirname, "nonexistent-devrig"));
  assert.equal(invalid.status, 64);
  assert.match(invalid.stderr, /Failed to start/);
});
