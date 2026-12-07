#!/usr/bin/env bash
# Robust toolchain installer v3.
# Key fix: large downloads via this proxy drop partway -> use curl -C - (resume)
# in a retry loop until the file reaches its full Content-Length.
LOG=/tmp/setup3.log
exec > >(tee -a "$LOG") 2>&1
STEP() { echo; echo "===== STEP: $1 [$(date +%H:%M:%S)] ====="; }

BASE=/c/Users/Administrator
JAVA_DIR=$BASE/Java
SDK=$BASE/AppData/Local/Android/Sdk
mkdir -p "$JAVA_DIR" /tmp/dl

PROXY_HOST=127.0.0.1
PROXY_PORT=51987
case "$HTTPS_PROXY" in
  *//*:*) PROXY_HOST="${HTTPS_PROXY#*//}"; PROXY_HOST="${PROXY_HOST%:*}"; PROXY_PORT="${HTTPS_PROXY##*:}"; PROXY_PORT="${PROXY_PORT%%/*}";;
esac
echo "Proxy: $PROXY_HOST:$PROXY_PORT"

# Expected size (last Content-Length after redirects)
expected_size() {
  curl -sIL --max-time 40 "$1" | tr -d '\r' |
    awk 'tolower($1)=="content-length:"{v=$2} END{print v+0}'
}

# Resume-capable fetch: retry until size >= expected
fetch() {
  local url="$1" out="$2" exp cur i=1
  exp=$(expected_size "$url")
  echo "expect=$exp target=$out"
  while [ "$i" -le 40 ]; do
    cur=$(stat -c%s "$out" 2>/dev/null || echo 0)
    # Complete if: known size reached, OR the zip passes an integrity test
    # (a truncated/incomplete zip FAILS unzip -t).
    if { [ -n "$exp" ] && [ "$exp" -gt 0 ] && [ "$cur" -ge "$exp" ]; } \
       || unzip -t "$out" >/dev/null 2>&1; then
      echo "OK complete: $cur bytes (attempt $i)"; return 0
    fi
    echo "attempt $i: have $cur / $exp"
    curl -sL -C - --max-time 240 -o "$out" "$url" || true
    i=$((i+1))
  done
  cur=$(stat -c%s "$out" 2>/dev/null || echo 0)
  if unzip -t "$out" >/dev/null 2>&1; then echo "OK complete(final): $cur"; return 0; fi
  echo "FAIL incomplete/invalid: $cur / $exp"; return 1
}

unzip_to() { # zipfile destdir fixedname
  local zip="$1" dest="$2" name="$3" tmp="/tmp/x_$name"
  rm -rf "$tmp" && mkdir -p "$tmp"
  unzip -q -o "$zip" -d "$tmp" || { echo "UNZIP FAIL"; return 1; }
  local src; src=$(ls "$tmp" | head -1)
  echo "extracted top: $src"
  rm -rf "$dest/$name" && mkdir -p "$dest"
  mv "$tmp/$src" "$dest/$name" || { echo "MV FAIL"; return 1; }
  "$dest/$name/bin/java" -version 2>&1 | head -1
}

STEP "1. JDK 21"
if [ ! -x "$JAVA_DIR/jdk21/bin/java" ]; then
  fetch "https://aka.ms/download-jdk/microsoft-jdk-21.0.6-windows-x64.zip" /tmp/dl/jdk21.zip || exit 1
  unzip_to /tmp/dl/jdk21.zip "$JAVA_DIR" jdk21 || exit 1
else echo "present"; fi
[ -x "$JAVA_DIR/jdk21/bin/java" ] || { echo "JDK21 MISSING"; exit 1; }

STEP "2. JDK 17"
if [ ! -x "$JAVA_DIR/jdk17/bin/java" ]; then
  fetch "https://aka.ms/download-jdk/microsoft-jdk-17.0.14-windows-x64.zip" /tmp/dl/jdk17.zip || exit 1
  unzip_to /tmp/dl/jdk17.zip "$JAVA_DIR" jdk17 || exit 1
else echo "present"; fi
[ -x "$JAVA_DIR/jdk17/bin/java" ] || { echo "JDK17 MISSING"; exit 1; }

STEP "3. cmdline-tools -> latest"
rm -rf "$SDK/cmdline-tools"
mkdir -p "$SDK/cmdline-tools"
unzip -q -o /tmp/dl/cmdline.zip -d "$SDK/cmdline-tools"
mv "$SDK/cmdline-tools/cmdline-tools" "$SDK/cmdline-tools/latest"
ls "$SDK/cmdline-tools/latest/bin/sdkmanager.bat"

STEP "4. sdkmanager install packages"
export JAVA_HOME="$JAVA_DIR/jdk21"
export PATH="$JAVA_DIR/jdk21/bin:$SDK/cmdline-tools/latest/bin:$PATH"
export _JAVA_OPTIONS="-Dhttp.proxyHost=$PROXY_HOST -Dhttp.proxyPort=$PROXY_PORT -Dhttps.proxyHost=$PROXY_HOST -Dhttps.proxyPort=$PROXY_PORT"
SDKM="$SDK/cmdline-tools/latest/bin/sdkmanager.bat"
yes | "$SDKM" --sdk_root="$SDK" --licenses >/dev/null 2>&1 || true
for attempt in 1 2 3 4 5; do
  echo "sdkmanager attempt $attempt"
  "$SDKM" --sdk_root="$SDK" "platform-tools" "platforms;android-36" "build-tools;36.0.0" && break
  echo "retrying..."
done
echo "SDK contents:"; ls "$SDK"

STEP "5. Patch properties"
PROJ=$BASE/Desktop/DiaryNative
sed -i 's#^org.gradle.java.home=.*#org.gradle.java.home=C:/Users/Administrator/Java/jdk21#' "$PROJ/gradle.properties"
sed -i 's#^org.gradle.java.installations.paths=.*#org.gradle.java.installations.paths=C:/Users/Administrator/Java/jdk17,C:/Users/Administrator/Java/jdk21#' "$PROJ/gradle.properties"
grep -E 'org.gradle.java' "$PROJ/gradle.properties"
printf 'sdk.dir=C:\\\\Users\\\\Administrator\\\\AppData\\\\Local\\\\Android\\\\Sdk\n' > "$PROJ/local.properties"
cat "$PROJ/local.properties"
ls "$SDK/platforms" "$SDK/build-tools" 2>/dev/null

STEP "DONE: toolchain ready"
