# aivrelon-129: what was done

`ChangeSets`, `ProposalWindow`, `Jobs`, `AffectedTests`, and the commands `propose`, `proposals`, `show`, `test`.
Tests: `ChangeSetsTest`, `CliTest`. Not tried: a real Maven or Gradle run through the command line.

Limits: the choice of tests is by files (a test is chosen when it names a changed file), not by methods; the queue serves
the MCP server and is not shown in the window.
