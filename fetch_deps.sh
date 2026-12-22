#!/usr/bin/env bash
set -euo pipefail

ROOT_DIR="$(cd "$(dirname "$0")" && pwd)"
LIBS_DIR="$ROOT_DIR/libs"
mkdir -p "$LIBS_DIR" "$ROOT_DIR/lib/arm64-v8a" "$ROOT_DIR/lib/armeabi-v7a"

echo "Downloading DexKit & DexMaker runtime dependencies from Maven Central..."
curl -fsSL -o "$LIBS_DIR/dexkit-2.2.0.aar" \
  https://repo1.maven.org/maven2/org/luckypray/dexkit/2.2.0/dexkit-2.2.0.aar
curl -fsSL -o "$LIBS_DIR/flatbuffers-java-23.5.26.jar" \
  https://repo1.maven.org/maven2/com/google/flatbuffers/flatbuffers-java/23.5.26/flatbuffers-java-23.5.26.jar
curl -fsSL -o "$LIBS_DIR/kotlin-stdlib-1.5.0.jar" \
  https://repo1.maven.org/maven2/org/jetbrains/kotlin/kotlin-stdlib/1.5.0/kotlin-stdlib-1.5.0.jar
curl -fsSL -o "$LIBS_DIR/dexmaker-2.28.6.jar" \
  https://repo1.maven.org/maven2/com/linkedin/dexmaker/dexmaker/2.28.6/dexmaker-2.28.6.jar
curl -fsSL -o "$LIBS_DIR/dalvik-dx-9.0.0_r3.jar" \
  https://repo1.maven.org/maven2/com/jakewharton/android/repackaged/dalvik-dx/9.0.0_r3/dalvik-dx-9.0.0_r3.jar

unzip -p "$LIBS_DIR/dexkit-2.2.0.aar" classes.jar > "$LIBS_DIR/dexkit-2.2.0.jar"
unzip -p "$LIBS_DIR/dexkit-2.2.0.aar" jni/arm64-v8a/libdexkit.so > "$ROOT_DIR/lib/arm64-v8a/libdexkit.so"
unzip -p "$LIBS_DIR/dexkit-2.2.0.aar" jni/armeabi-v7a/libdexkit.so > "$ROOT_DIR/lib/armeabi-v7a/libdexkit.so"

echo "Downloading libxposed API 102 dependencies..."
curl -fsSL -o "$LIBS_DIR/api-102.0.0.aar" \
  https://repo1.maven.org/maven2/io/github/libxposed/api/102.0.0/api-102.0.0.aar
curl -fsSL -o "$LIBS_DIR/service-102.0.0.aar" \
  https://repo1.maven.org/maven2/io/github/libxposed/service/102.0.0/service-102.0.0.aar
curl -fsSL -o "$LIBS_DIR/interface-102.0.0.aar" \
  https://repo1.maven.org/maven2/io/github/libxposed/interface/102.0.0/interface-102.0.0.aar
unzip -p "$LIBS_DIR/api-102.0.0.aar" classes.jar > "$LIBS_DIR/api-102.0.0.jar"
unzip -p "$LIBS_DIR/service-102.0.0.aar" classes.jar > "$LIBS_DIR/service-102.0.0.jar"
unzip -p "$LIBS_DIR/interface-102.0.0.aar" classes.jar > "$LIBS_DIR/interface-102.0.0.jar"

echo "Done! Make sure you also place android.jar and r8.jar in libs/."
