#!/bin/bash
# Baixa JDK 21 (Temurin) e Android SDK command-line tools para o usuário atual (sem sudo, sem Homebrew).
set -euo pipefail
JDK_URL="https://github.com/adoptium/temurin21-binaries/releases/download/jdk-21.0.13%2B9/OpenJDK21U-jdk_x64_mac_hotspot_21.0.13_9.tar.gz"
JDK_SHA="9aa1d1c17ae5467a022679e7e0af5c00797d94ac462ed1a46f4db07a8a34a6dd"
CLT_URL="https://dl.google.com/android/repository/commandlinetools-mac-15641748_latest.zip"
JVM_DIR="$HOME/Library/Java/JavaVirtualMachines"
SDK="$HOME/Library/Android/sdk"
DL="$(mktemp -d)"
mkdir -p "$JVM_DIR" "$SDK/cmdline-tools"
if [ ! -x "$JVM_DIR/jdk-21.0.13+9/Contents/Home/bin/java" ]; then
  echo ">> JDK 21"; curl -fL --retry 3 -o "$DL/jdk.tar.gz" "$JDK_URL"
  echo "$JDK_SHA  $DL/jdk.tar.gz" | shasum -a 256 -c -
  tar -xzf "$DL/jdk.tar.gz" -C "$JVM_DIR"
fi
if [ ! -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  echo ">> Android command-line tools"; curl -fL --retry 3 -o "$DL/clt.zip" "$CLT_URL"
  unzip -q "$DL/clt.zip" -d "$DL/clt"
  rm -rf "$SDK/cmdline-tools/latest"; mv "$DL/clt/cmdline-tools" "$SDK/cmdline-tools/latest"
fi
rm -rf "$DL"
"$JVM_DIR/jdk-21.0.13+9/Contents/Home/bin/java" -version
ls "$SDK/cmdline-tools/latest/bin"
echo OK
