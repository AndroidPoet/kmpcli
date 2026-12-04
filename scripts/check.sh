#!/bin/bash
# The whole gate: formatting, compiler (warnings are errors), unit tests, and the end-to-end
# scripts against the debug and the release binary. Needs ktlint on the PATH.
set -euo pipefail
cd "$(dirname "$0")/.."

ktlint 'src/**/*.kt' '*.kts'
JAVA_HOME=$(/usr/libexec/java_home -v 21) ./gradlew --quiet \
    macosArm64Test linkDebugExecutableMacosArm64 linkReleaseExecutableMacosArm64

for build in debug release; do
    for script in scripts/e2e-*.sh; do
        echo "== $script ($build)"
        "$script" "build/bin/macosArm64/${build}Executable/kmpcli.kexe" | tail -1
    done
done
echo "check passed"
