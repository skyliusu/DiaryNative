#!/usr/bin/env bash
# One-shot toolchain installer for the DiaryNative (拾光/记忆助手) app.
# Installs: JDK 21 (Gradle daemon) + JDK 17 (project toolchain) + Android SDK.
LOG=/tmp/setup_toolchain.log
exec > >(tee -a "$LOG") 2>&1
STEP() { echo; echo "===== STEP: $1 [$(date +%H:%M:%S)] ====="; }

BASE=/c/Users/Administrator
JAVA_HOME_DIR=$BASE/Java
JDK21=$JAVA_HOME_DIR/jdk-21.0.2
JDK17=$JAVA_HOME_DIR/jdk-17.0.2
SDK=$BASE/AppData/Local/Android/Sdk

export JAVA_HOME=$JDK21
export PATH=$JDK21/bin:$PATH

STEP "1. Install JDK 21"
if [ -x "$JDK21/bin/java" ]; then
  echo "JDK21 already present: $($JDK21/bin/java -version 2>&1 | head -1)"
else
  mkdir -p "$JAVA_HOME_DIR" /tmp/dl
  curl -sL --retry 3 --max-time 600 -o /tmp/dl/jdk21.zip \
    "https://download.java.net/java/GA/jdk21.0.2/f2283984656d49d69e91c558476027ac/13/GPL/openjdk-21.0.2_windows-x64_bin.zip"
  unzip -q -o /tmp/dl/jdk21.zip -d "$JAVA_HOME_DIR"
  echo "JDK21 installed: $($JDK21/bin/java -version 2>&1 | head -1)"
fi

STEP "2. Install JDK 17"
if [ -x "$JDK17/bin/java" ]; then
  echo "JDK17 already present: $($JDK17/bin/java -version 2>&1 | head -1)"
else
  curl -sL --retry 3 --max-time 600 -o /tmp/dl/jdk17.zip \
    "https://download.java.net/java/GA/jdk17.0.2/8af57f19d14341e7b106c4c11edc7cdb/17/GPL/openjdk-17.0.2_windows-x64_bin.zip"
  unzip -q -o /tmp/dl/jdk17.zip -d "$JAVA_HOME_DIR"
  echo "JDK17 installed: $($JDK17/bin/java -version 2>&1 | head -1)"
fi

STEP "3. Download Android commandline-tools"
mkdir -p "$SDK/cmdline-tools"
if [ -x "$SDK/cmdline-tools/latest/bin/sdkmanager" ]; then
  echo "cmdline-tools already present"
else
  curl -sL --retry 3 --max-time 600 -o /tmp/dl/cmdline.zip \
    "https://dl.google.com/android/repository/commandlinetools-win-11076708_latest.zip"
  rm -rf "$SDK/cmdline-tools/latest"
  unzip -q -o /tmp/dl/cmdline.zip -d "$SDK/cmdline-tools"
  mv "$SDK/cmdline-tools/cmdline-tools" "$SDK/cmdline-tools/latest"
  echo "cmdline-tools installed"
fi

STEP "4. Accept licenses + install SDK packages"
export JAVA_HOME=$JDK21
export PATH=$JDK21/bin:$SDK/cmdline-tools/latest/bin:$PATH
yes | sdkmanager --licenses >/dev/null 2>&1 || true
sdkmanager --sdk_root="$SDK" "platform-tools" "platforms;android-36" "build-tools;36.0.0"
echo "SDK packages installed:"
ls "$SDK"

STEP "5. Patch gradle.properties + local.properties"
PROJ=$BASE/Desktop/DiaryNative
sed -i 's#^org.gradle.java.home=.*#org.gradle.java.home=C:/Users/Administrator/Java/jdk-21.0.2#' "$PROJ/gradle.properties"
sed -i 's#^org.gradle.java.installations.paths=.*#org.gradle.java.installations.paths=C:/Users/Administrator/Java/jdk-17.0.2,C:/Users/Administrator/Java/jdk-21.0.2#' "$PROJ/gradle.properties"
grep -E 'org.gradle.java' "$PROJ/gradle.properties"
echo "sdk.dir=C:\\\\Users\\\\Administrator\\\\AppData\\\\Local\\\\Android\\\\Sdk" > "$PROJ/local.properties"
echo "local.properties ->"; cat "$PROJ/local.properties"

STEP "DONE"
echo "Toolchain installation complete. JAVA_HOME=$JDK21 SDK=$SDK"
