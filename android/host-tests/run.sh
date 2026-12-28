#!/usr/bin/env bash
# Host tests of the importer (GameImporter.java): the refusal paths. Needs a JDK (javac, java) and no Android SDK.
# The happy path needs the real default.xex (10166272 bytes, SHA-1 8591ADA2...) and is checked on the device.
set -euo pipefail
here="$(cd "$(dirname "$0")" && pwd)"
src="$here/../app/src/main/java/com/sa2/xbla/GameImporter.java"
out="$(mktemp -d)"
javac -d "$out" "$src" "$here/com/sa2/xbla/ImporterCheck.java"
java -cp "$out" com.sa2.xbla.ImporterCheck | tee "$out/result.txt"
! grep -q '^FAIL' "$out/result.txt"
