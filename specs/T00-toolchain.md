# T00 — Toolchain + dependencies baseline
Status: DONE | Depends: – | RQ: – | Size: S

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
- [x] `mvn -q test -Dtest=DependencySmokeTest` green
- [x] `mvn -q test` (root) green, or baseline failures listed in Handoff
- [x] `mvn -q install -DskipTests` then `mvn -q test` in `src/ui-fx` green
- [x] Memory note "No JDK on machine" updated/removed

## Context
`pom.xml`

## Handoff
- 2026-12-13: pom.xml now pins sqlite-jdbc 3.55.0.0 + jackson-databind 2.23.1 (latest on Maven Central today).
  Wrote `src/tests/core/DependencySmokeTest.java` (2 cases, as specified). No other source changes.
- Toolchain: Maven 3.9.16 installed to `%USERPROFILE%\tools\apache-maven-3.9.16` (SHA512 verified, on user PATH).
  JDK is Temurin **25**, not 21 (deviation from Contract; builds fine via `<release>21</release>`).
- Baseline, all green: DependencySmokeTest 2/2; root `mvn test` 64 tests, 0 fail; core install OK; ui-fx `mvn test` 26 tests, 0 fail.
- Warnings only: SLF4J NOP binder (pcap4j); JDK 25 native-access notice from sqlite-jdbc.
- Follow-up (not T00 scope): ui-fx JaCoCo 0.8.11 logs instrumentation errors on JDK 25 classes; `mvn verify`
  coverage gate untested. If it fails, bump JaCoCo to a JDK-25-capable version (0.8.14+) or use JDK 21.
