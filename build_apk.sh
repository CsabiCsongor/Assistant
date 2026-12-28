#!/usr/bin/env bash
set -euo pipefail

WORKSPACE="$(cd "$(dirname "$0")" && pwd)"
TOOLCHAIN="$WORKSPACE/.toolchain"

export JAVA_HOME="$TOOLCHAIN/jdk/Contents/Home"
export ANDROID_HOME="$TOOLCHAIN/android-sdk"
export ANDROID_SDK_ROOT="$TOOLCHAIN/android-sdk"
export ANDROID_USER_HOME="$TOOLCHAIN/android-user"
export GRADLE_USER_HOME="$TOOLCHAIN/gradle-home"
export TMPDIR="$TOOLCHAIN/tmp"
export HOME="$TOOLCHAIN/fake-home"
export PATH="$JAVA_HOME/bin:$TOOLCHAIN/gradle-8.7/bin:$ANDROID_HOME/cmdline-tools/latest/bin:$ANDROID_HOME/platform-tools:$PATH"
export GRADLE_OPTS="-Djava.io.tmpdir=$TOOLCHAIN/tmp -Duser.home=$TOOLCHAIN/fake-home"

mkdir -p "$TMPDIR" "$HOME" "$GRADLE_USER_HOME" "$ANDROID_USER_HOME"

cd "$WORKSPACE"
gradle --no-daemon \
  "-Dorg.gradle.jvmargs=-Xmx2048m -Dfile.encoding=UTF-8 -Duser.home=$TOOLCHAIN/fake-home -Djava.io.tmpdir=$TOOLCHAIN/tmp" \
  "$@"
