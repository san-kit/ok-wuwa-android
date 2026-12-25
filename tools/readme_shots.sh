#!/bin/sh
# Renders the README screenshots on the JVM from demo data (no device, no game frames, no account data) and copies
# them to docs/images. Source: app/src/test/java/com/okww/android/ui/ReadmeShotsTest.kt
set -e
cd "$(dirname "$0")/.."
./gradlew :app:testDebugUnitTest --tests '*ReadmeShotsTest*' --console=plain -q
mkdir -p docs/images
cp devshots/ui/readme/*.png docs/images/
ls -l docs/images
