#!/usr/bin/env bash
# Runs mvn with Maven + JDK on PATH, for Git Bash sessions where they aren't
# (the tools are installed under %USERPROFILE%\tools and are only on the
# Windows machine/user PATH, which Git Bash doesn't inherit the same way).
set -euo pipefail

MAVEN_BIN="/c/Users/shali/tools/apache-maven-3.9.16/bin"
JDK_BIN="/c/Users/shali/AppData/Local/Programs/Eclipse Adoptium/jdk-25.0.5.10002-hotspot/bin"

export PATH="$MAVEN_BIN:$JDK_BIN:$PATH"

exec mvn "$@"
