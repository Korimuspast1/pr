#!/bin/sh
# MonoScan3D Gradle launcher.
#
# The Gradle wrapper jar is a binary artifact and is intentionally not vendored.
# Android Studio (or `gradle wrapper --gradle-version 8.11.1`) generates it.
# Until then this script delegates to a locally installed Gradle 8.11.x.
set -e
DIR=$(cd "$(dirname "$0")" && pwd)
JAR="$DIR/gradle/wrapper/gradle-wrapper.jar"
if [ -f "$JAR" ]; then
    exec java -classpath "$JAR" org.gradle.wrapper.GradleWrapperMain "$@"
fi
if command -v gradle >/dev/null 2>&1; then
    exec gradle "$@"
fi
echo "error: gradle/wrapper/gradle-wrapper.jar is missing and no system Gradle was found." >&2
echo "Open the project in Android Studio, or run: gradle wrapper --gradle-version 8.11.1" >&2
exit 1
