# aivrelon-177: One source of requirements with adapters (F5)

Problem: a task of aivrelon has two descriptions (`Specs` requirements and the pipeline's `spec.md`/`tasks.md`), and
projects that keep their requirements in OpenSpec, GitHub Spec Kit or Kiro cannot use the Passport or the pipeline
with them. F5 of the AI-first roadmap (`specs/aivrelon-175/roadmap.md`, R-5.1 to R-5.4).

What changes:
- `SpecFormats`: one model of features, requirements and criteria, read through an adapter per format: `Specs`
  (built in), OpenSpec, Spec Kit and Kiro. Criteria keep a stable `AC-N.M` identity through an identity record in
  `.aivrelon/specs/` (in Git); edits made outside aivrelon are found and shown as a diff; what a format cannot carry
  is named as a loss.
- The OpenSpec adapter reads `openspec/specs` and the deltas of active changes, writes a change and archives it as
  OpenSpec does, without the `openspec` program.
- The project is offered the format it already uses; with several, the person chooses (Passport).
- The Passport and the pipeline's propose stage go through the adapter: propose writes the requirements into the
  project's format, and there is one editable document per task.

How we check: `SpecFormatsTest`, `OpenSpecTest`, `SpecKitTest`, `KiroTest` (the same scenario for each adapter:
change one criterion through aivrelon, edit it outside, the identity stays, only its checks are out of date),
`PassportTest`, `PipelineWorkTest`; `scripts/check.sh SpecFormats OpenSpec SpecKit Kiro Passport PipelineWork`, then
`scripts/check.sh --all`.
