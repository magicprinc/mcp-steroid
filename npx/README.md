# devrig npm launcher

This package is now only a thin launcher stub for the Kotlin `devrig` CLI.
It does not contain a TypeScript MCP proxy implementation.

Set `DEVRIG_KOTLIN_LAUNCHER` to the Kotlin devrig executable and run:

```bash
npx devrig --help
```

## Build and test

Use the installed pnpm 12.29.0 in this directory. The bundled launcher targets Node 18 or later.

```sh
pnpm install --frozen-lockfile --ignore-scripts
pnpm test
```

The Gradle tasks `:npx:check` and `:npx:assemble` also verify the distribution ZIP.

## What devrig does

devrig is a stateless stdio MCP server + CLI that discovers running
IntelliJ instances on the host and routes MCP tool calls to them.
The command grammar, aliases, schema-generated direct-tool help, recovery behavior,
and human/JSON output contracts are specified in
[`docs/devrig-cli-contract.md`](../docs/devrig-cli-contract.md). Project/backend
identifiers and routing are specified separately in
[`docs/devrig-naming.md`](../docs/devrig-naming.md), with the rationale for
on-demand rather than background scanning in
[`docs/devrig-scanning-research.md`](../docs/devrig-scanning-research.md).
