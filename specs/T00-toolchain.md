# T00 — Toolchain + dependencies baseline
Status: TODO | Depends: – | RQ: – | Size: S

## Goal
Make tests runnable locally and add the two libraries the LLM layer needs.

## Scope
- Manual (user): install JDK 21 (e.g. Temurin) and Maven 3.9+, both on PATH.
- Modify: `pom.xml` (root) — add `org.xerial:sqlite-jdbc` and `com.fasterxml.jackson.core:jackson-databind`
  (latest stable, pinned exact versions).
- Out of scope: any source change.

## Contract
- `java -version` reports 21; `mvn -v` reports 3.9+.
- Root `mvn -q test` result is recorded as the baseline (pass count, any pre-existing failures).

## Acceptance tests
- `src/tests/core/DependencySmokeTest.java`
  1. Opens `jdbc:sqlite::memory:`, runs `SELECT 1`, gets 1.
  2. Jackson round-trips `Map.of("a", 1)` to JSON and back.

## Done when
- [ ] `mvn -q test -Dtest=DependencySmokeTest` green
- [ ] `mvn -q test` (root) green, or baseline failures listed in Handoff
- [ ] `mvn -q install -DskipTests` then `mvn -q test` in `src/ui-fx` green
- [ ] Memory note "No JDK on machine" updated/removed

## Context
`pom.xml`

## Handoff
