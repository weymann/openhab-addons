#!/usr/bin/env bash
# Gets the SingleKey ID authorization code for the openHAB "Bosch Thermotechnology" binding (macOS).
# It asks for the authUrl of the account bridge, opens it in the browser, and catches the redirect
# with a temporary AppleScript application (current user only) for the com.buderus.tt.dashtt:// scheme (removed afterward).
# The printed code, which is also copied to the clipboard, goes into the bridge field
# "pasteAuthorizationRedirectUrl".

set -u
SCHEME="com.buderus.tt.dashtt"
WORK="$(mktemp -d -t buderus-login)"
APP="$WORK/BuderusLoginHelper.app"
OUT="$WORK/redirect.txt"
LSREG="/System/Library/Frameworks/CoreServices.framework/Frameworks/LaunchServices.framework/Support/lsregister"

read -r -p "Paste the authUrl from the openHAB bridge: " AUTH_URL
[ -n "$AUTH_URL" ] || { echo "No URL given."; exit 1; }

cleanup() {
  "$LSREG" -u "$APP" >/dev/null 2>&1
  rm -rf "$WORK"
}
trap cleanup EXIT INT TERM

# AppleScript application that writes the redirect to a file
osacompile -o "$APP" \
  -e 'on open location theURL' \
  -e "do shell script \"printf %s \" & quoted form of theURL & \" > \" & quoted form of \"$OUT\"" \
  -e 'end open location' || { echo "osacompile failed."; exit 1; }

# Register the URL scheme in Info.plist
PL="$APP/Contents/Info.plist"
PB=/usr/libexec/PlistBuddy
"$PB" -c "Add :CFBundleURLTypes array" "$PL"
"$PB" -c "Add :CFBundleURLTypes:0 dict" "$PL"
"$PB" -c "Add :CFBundleURLTypes:0:CFBundleURLName string BuderusLogin" "$PL"
"$PB" -c "Add :CFBundleURLTypes:0:CFBundleURLSchemes array" "$PL"
"$PB" -c "Add :CFBundleURLTypes:0:CFBundleURLSchemes:0 string $SCHEME" "$PL"
"$PB" -c "Add :LSUIElement bool true" "$PL"

codesign --force --sign - "$APP" >/dev/null 2>&1
"$LSREG" -f "$APP"

echo "Opening the browser. Log in and, if asked whether to open an application, confirm."
open "$AUTH_URL"
echo "Waiting for the redirect (5 minutes max) ..."

for _ in $(seq 1 300); do
  [ -s "$OUT" ] && break
  sleep 1
done

if [ ! -s "$OUT" ]; then
  echo "Timed out: no redirect received."
  exit 1
fi
sleep 0.3
URL="$(cat "$OUT")"

CODE="$(printf '%s' "$URL" | sed -n 's/.*[?&]code=\([^&]*\).*/\1/p')"
if [ -z "$CODE" ]; then
  ERR="$(printf '%s' "$URL" | sed -n 's/.*[?&]error=\([^&]*\).*/\1/p')"
  if [ -n "$ERR" ]; then echo "Login failed: $ERR"; else echo "No code found in the redirect: $URL"; fi
  exit 1
fi
CODE="$(printf '%b' "${CODE//%/\\x}")"   # URL-decode

printf '%s' "$CODE" | pbcopy
echo
echo "Code (copied to the clipboard):"
echo "$CODE"
