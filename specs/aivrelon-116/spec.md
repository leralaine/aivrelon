# aivrelon-116: suggestions from libraries and two Git details

## Task

Compare suggestions, settings, code style, plugins, build and Git with IntelliJ IDEA and add what is missing. The person's example: on `li` there should be offered `java.util.List`, `List` from other packages and lists from well-known libraries.

## What we do

1. In suggestions, all packages of one name, the familiar one first.
2. Classes of libraries named in `pom.xml`, Gradle and lying in `lib`, `libs`; only from jars on this computer.
3. Git → Amend Last Commit; before changing a pushed commit, a question.
4. A question before a commit without a branch (detached HEAD).

The other differences are written in the [comparison](../../docs/intellij-comparison.md) and wait for the person's decision.
