# aivrelon-130: MCP server with permissions

Stage 3 of [the plan](../aivrelon-128/spec.md). `aivrelon --mcp <folder> [--allow propose,run]` over standard input and
output. Reading tools always; proposing and running tests only with the permission; no tool applies a change. The bounds
of the command line hold: the named folder only, no hidden or ignored files.
