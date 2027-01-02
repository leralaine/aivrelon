# Arena: proposals, a judge and the person's decision

F9 of `specs/aivrelon-175/roadmap.md`, numbered here from 1 (R-1 is R-9.1 there).

## R-1. An arena takes a brief: questions, the code it concerns, and stances
- AC-1.1. Each contestant answers apart, in a read-only copy. It does not see the others.

## R-2. A judge decides, and corrects on its own
- AC-2.1. The judge checks every factual claim against the code and marks false premises with file and line.
- AC-2.2. The verdict says, for each question, what is proposed, why, and which contestant each part comes from. Choices
  left open get the judge's pick, marked as a pick.

## R-3. The person decides: approve, reject (the arena runs again, with the reason), or edit points
- AC-3.1. An approved verdict becomes tasks with requirements, one per independent part. Nothing is built before the
  approval.

## R-4. The arena keeps a record
- AC-4.1. The brief, the answers and the verdict are kept under the Flight Recorder's rule that no secrets go out.
