#!/usr/bin/env bash
# Corrected toolchain installer. Fixes:
#  - JDK from Adoptium (github reachable via API redirect); dirs renamed to fixed jdk21/jdk17.
#  - cmdline-tools: locate sdkmanager.bat and place under cmdline-tools/latest.
#  - sdkmanager.bat run with JAVA_OPTS proxy so it can reach dl.google.com.
set -e
LOG=/tmp/setup2.log
exec > >(tee -a "$LOG") 2>&1
STEP() { echo; echo "===== STEP: $1 [$(date +%H:%M:%S)] ====="; }

BASE=/c/Users/Administrator
JAVA_DIR=$BASE/Java
SDK=$BASE/AppData/Local/Android/Sdk
mkdir -p "$JAVA_DIR" /tmp/dl

# proxy (from environment) parsed for Java
PROXY_HOST=127.0.0.1
PROXY_PORT=51987
case "$HTTPS_PROXY" in
  http://*:*|https://*:*) PROXY_HOST="${HTTPS_PROXY#*//}"; PROXY_HOST="${PROXY_HOST%:*}"; PROXY_PORT="${HTTPS_PROXY##*:}"; PROXY_PORT="${PROXY_PORT%%/*}";;
esac
echo "Proxy: $PROXY_HOST:$PROXY_PORT"

STEP "1. Install JDK 21 (Adoptium -> github)"
if [ -x "$JAVA_DIR/jdk21/bin/java" ]; then
  echo "JDK21 present: $($JAVA_DIR/jdk21/bin/java -version 2>&1 | head -1)"
else
  rm -f /tmp/dl/jdk21.zip
  curl -sL --retry 3 --max-time 1200 -o /tmp/dl/jdk21.zip \
    "https://aka.ms/download-jdk/microsoft-jdk-21.0.6-windows-x64.zip"
  echo "jdk21.zip size: $(stat -c%s /tmp/dl/jdk21.zip 2>/dev/null)"
  rm -rf /tmp/j21 && mkdir -p /tmp/j21 && unzip -q /tmp/dl/jdk21.zip -d /tmp/j21
  SRC=$(ls /tmp/j21)
  echo "extracted: $SRC"
  rm -rf "$JAVA_DIR/jdk21" && mv "/tmp/j21/$SRC" "$JAVA_DIR/jdk21"
  echo "JDK21 installed: $($JAVA_DIR/jdk21/bin/java -version 2>&1 | head -1)"
fi

STEP "2. Install JDK 17 (Adoptium -> github)"
if [ -x "$JAVA_DIR/jdk17/bin/java" ]; then
  echo "JDK17 present: $($JAVA_DIR/jdk17/bin/java -version 2>&1 | head -1)"
else
  rm -f /tmp/dl/jdk17.zip
  curl -sL --retry 3 --max-time 1200 -o /tmp/dl/jdk17.zip \
    "https://aka.ms/download-jdk/microsoft-jdk-17.0.14-windows-x64.zip"
  echo "jdk17.zip size: $(stat -c%s /tmp/dl/jdk17.zip 2>/dev/null)"
  rm -rf /tmp/j17 && mkdir -p /tmp/j17 && unzip -q /tmp/dl/jdk17.zip -d /tmp/j17
  SRC=$(ls /tmp/j17)
  echo "extracted: $SRC"
  rm -rf "$JAVA_DIR/jdk17" && mv "/tmp/j17/$SRC" "$JAVA_DIR/jdk17"
  echo "JDK17 installed: $($JAVA_DIR/jdk17/bin/java -version 2>&1 | head -1)"
fi

STEP "3. Place cmdline-tools under latest/"
rm -rf "$SDK/cmdline-tools"
mkdir -p "$SDK/cmdline-tools"
unzip -q -o /tmp/dl/cmdline.zip -d "$SDK/cmdline-tools"
mv "$SDK/cmdline-tools/cmdline-tools" "$SDK/cmdline-tools/latest"
ls "$SDK/cmdline-tools/latest/bin" | head

STEP "4. Install SDK packages via sdkmanager.bat"
export JAVA_HOME="$JAVA_DIR/jdk21"
export PATH="$JAVA_DIR/jdk21/bin:$SDK/cmdline-tools/latest/bin:$PATH"
export _JAVA_OPTIONS="-Dhttp.proxyHost=$PROXY_HOST -Dhttp.proxyPort=$PROXY_PORT -Dhttps.proxyHost=$PROXY_HOST -Dhttps.proxyPort=$PROXY_PORT"
SDKM="$SDK/cmdline-tools/latest/bin/sdkmanager.bat"
echo "sdkmanager: $(ls -la "$SDKM")"
yes | "$SDKM" --sdk_root="$SDK" --licenses >/dev/null 2>&1 || true
"$SDKM" --sdk_root="$SDK" "platform-tools" "platforms;android-36" "build-tools;36.0.0"
echo "SDK packages:"; ls "$SDK"

STEP "5. Patch gradle.properties + local.properties"
PROJ=$BASE/Desktop/DiaryNative
sed -i 's#^org.gradle.java.home=.*#org.gradle.java.home=C:/Users/Administrator/Java/jdk21#' "$PROJ/gradle.properties"
sed -i 's#^org.gradle.java.installations.paths=.*#org.gradle.java.installations.paths=C:/Users/Administrator/Java/jdk17,C:/Users/Administrator/Java/jdk21#' "$PROJ/gradle.properties"
grep -E 'org.gradle.java' "$PROJ/gradle.properties"
printf 'sdk.dir=C:\\\\Users\\\\Administrator\\\\AppData\\\\Local\\\\Android\\\\Sdk\n' > "$PROJ/local.properties"
cat "$PROJ/local.properties"

STEP "DONE"
echo "Toolchain ready. JAVA_HOME=$JAVA_HOME SDK=$SDK"
