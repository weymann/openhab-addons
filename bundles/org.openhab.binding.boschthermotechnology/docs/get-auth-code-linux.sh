#!/usr/bin/env bash
# Gets the SingleKey ID authorization code for the openHAB "Bosch Thermotechnology" binding (Linux).
# It asks for the authUrl of the account bridge, opens it in the browser, and catches the redirect
# with a temporary handler (current user only) for the com.buderus.tt.dashtt:// scheme (removed afterward).
# The printed code, which is also copied to the clipboard, goes into the bridge field
# "pasteAuthorizationRedirectUrl".

set -u
SCHEME="com.buderus.tt.dashtt"
APPS_DIR="${XDG_DATA_HOME:-$HOME/.local/share}/applications"
DESKTOP="$APPS_DIR/buderus-login-helper.desktop"
HANDLER="$(mktemp -t buderus-handler.XXXXXX.sh)"
OUT="$(mktemp -t buderus-redirect.XXXXXX)"
rm -f "$OUT"

read -r -p "Paste the authUrl from the openHAB bridge: " AUTH_URL
[ -n "$AUTH_URL" ] || { echo "No URL given."; exit 1; }

cleanup() {
  rm -f "$DESKTOP" "$HANDLER" "$OUT"
  # Remove the association from mimeapps.list in case xdg-mime added it there
  for f in "${XDG_CONFIG_HOME:-$HOME/.config}/mimeapps.list"; do
    [ -f "$f" ] && sed -i "\#x-scheme-handler/$SCHEME=#d" "$f"
  done
  command -v update-desktop-database >/dev/null 2>&1 && update-desktop-database "$APPS_DIR" 2>/dev/null
}
trap cleanup EXIT INT TERM

# Helper script that writes the redirect to a file
cat > "$HANDLER" <<EOF
#!/bin/sh
printf '%s' "\$1" > "$OUT"
EOF
chmod +x "$HANDLER"

mkdir -p "$APPS_DIR"
cat > "$DESKTOP" <<EOF
[Desktop Entry]
Type=Application
Name=Buderus Login Helper
NoDisplay=true
Exec=$HANDLER %u
MimeType=x-scheme-handler/$SCHEME;
EOF
command -v update-desktop-database >/dev/null 2>&1 && update-desktop-database "$APPS_DIR" 2>/dev/null
xdg-mime default "$(basename "$DESKTOP")" "x-scheme-handler/$SCHEME"

echo "Opening the browser. Log in and, if asked whether to open an application, confirm."
xdg-open "$AUTH_URL" >/dev/null 2>&1 || echo "Could not start the browser, please open the URL manually."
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

if   command -v wl-copy >/dev/null 2>&1; then printf '%s' "$CODE" | wl-copy;                       COPIED=1
elif command -v xclip   >/dev/null 2>&1; then printf '%s' "$CODE" | xclip -selection clipboard;   COPIED=1
elif command -v xsel    >/dev/null 2>&1; then printf '%s' "$CODE" | xsel --clipboard --input;     COPIED=1
else COPIED=0; fi

echo
echo "Code:"
echo "$CODE"
[ "$COPIED" = 1 ] && echo "(copied to the clipboard)"
