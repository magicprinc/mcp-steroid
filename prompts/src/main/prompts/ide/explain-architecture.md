IDE: Explain architecture from an entry point
[IU;>=263,<=263]
Trace one call to its implementation and tests. Summarize actual dependencies as a small diagram.

For every step use `modal=non_modal` with no dialog open. Do not save files or dismiss dialogs.
Start with a saved symbol or position. Fetch only the next missing fact.
The following steps read project indexes. Wait for project import and smart mode.
Return a clear reason if the editor or index is unavailable. An empty search during indexing is inconclusive.

- [Go to Definition](mcp-steroid://lsp/go-to-definition) resolves the symbol. Check the owning module.
- [Call Hierarchy](mcp-steroid://ide/call-hierarchy) finds references. Keep at most 20.
  Check the enclosing method and the call expression. An import or comment alone proves no call.
  Identify a test method with a real call or report that none was found in the returned page.
- [Type Hierarchy](mcp-steroid://ide/type-hierarchy) distinguishes interfaces from implementations in Java.
  Distinguish dynamic dispatch candidates from confirmed targets.
- [Project Dependencies](mcp-steroid://ide/project-dependencies) gives declared edges between modules.
  A declared dependency alone does not establish a runtime call.

Explain one path in a few sentences. Cite the file and 1-based line for each verified edge.
Include the revision for a review. Label inference, missing evidence and truncated pages.
For a diagram, emit plain Mermaid source with short labels, for example
`flowchart LR` followed by `Test --> Entry --> Implementation`. Do not send project data
to a renderer or print source bodies to the execution log.

# See also

- [Inspection Summary](mcp-steroid://ide/inspection-summary) - Find configured inspections
- [Document Symbols](mcp-steroid://lsp/document-symbols) - Locate declarations in a file
