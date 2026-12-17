#!/usr/bin/env bash
# Prepares a throwaway folder for the VHS demo (scripts/demo.tape) and prints its path.
# The CLI writes packet_analysis_log.txt into its working directory, so the demo runs in a temp
# copy of the jar and never touches the tracked logs in the repository.
# Build the jar first: mvn -q package -DskipTests
set -euo pipefail
repo="$(cd "$(dirname "${BASH_SOURCE[0]}")/.." && pwd)"
jar="$repo/target/NetPackSys-1.0-SNAPSHOT-jar-with-dependencies.jar"
[ -f "$jar" ] || { echo "Build the jar first: mvn -q package -DskipTests" >&2; exit 1; }
dir="$(mktemp -d)"
cp "$jar" "$dir/netpacksys.jar"
echo "$dir"
