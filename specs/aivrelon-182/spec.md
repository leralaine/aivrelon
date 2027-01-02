# aivrelon-182: Level of control and questions that matter

F4 of the roadmap (`specs/aivrelon-175/roadmap.md` on branch `aivrelon-175`). Built on aivrelon-173 (local tasks) and
aivrelon-174 (AI mode), which this branch contains.

Problem: a run's control is a switch per stage. Nothing says how much control the person wants for the whole task.
The AI of a local task may ask up to three questions at once, about anything. A question does not say what each answer
would change or what the AI would do by default.

What changes:

- R1 Three levels of control, `Pipeline.Control`:
  - **Fast**: explore, propose and apply go on by themselves. Questions are not asked: the AI's default is recorded as
    an assumption, shown in the dialog, the questions box and the requirements.
  - **Approved** (the default): propose waits until the person accepts the requirements and the plan, and apply
    waits after its work, as before.
  - **Step by step**: every stage waits for the person before it starts and again after its work. Apply gets one round
    and no automatic retries.

  `Run.control` holds the level. `Pipeline.control(run, level)` sets it and the trust of the stages that have not
  passed. The level is saved with the run; old files read as Approved.
- R2 The level is a setting of the project (`.aivrelon/pipelines/level`, `Store.level` and `Store.keepLevel`) and a
  task may override it: a new task takes the project's level; the New task box of the AI screen and the task row of the
  Issue to Pull Request window choose a level for the new task, and may keep it as the project's level.
- R3 Each level shows its stages before the task starts (`Pipeline.plan(level)`: every stage with what happens at that
  level), under the level chooser.
- R4 A question is asked only where the answer changes the result. It carries:
  - its kind: behaviour, compatibility, data access or cost; a question of another kind is not asked and the journal
    says so;
  - its options, each with what it would change;
  - a default, one of the options (the first when the AI names none).

  The prompt asks the AI to study the project first and to ask only such questions, in this form. Answers in the old
  form (a list of option words) still parse.
- R5 At most one open question at a time. `Run.question` is the first open one, and only that one can be answered.
  The others wait in a list the person can see. An assumption or a decision can still be changed at any time.
- R6 The format of the requirements stays the same at every level: `requirements.md` as `Specs` reads it.

How we check (tests by name, `scripts/check.sh ...`):

- `PipelineTest`:
  - Fast skips the approval of requirements and records its assumptions;
  - Approved waits;
  - Step by step waits before each write and after it;
  - one open question at a time, kinds and defaults;
  - the level of a project, the level of a run and old files.
- `PipelineWorkTest`: the new question form parses, the old one too; step by step makes one apply round.
- `AiScreenTest`: the level chooser shows the stages of the chosen level; a step-by-step task waits to start; the
  waiting questions are listed.
- `scripts/check.sh --all`, `scripts/format.sh --test`.
