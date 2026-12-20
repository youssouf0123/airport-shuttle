#!/bin/bash
set -euo pipefail

PROJECT_ROOT="$(cd "$(dirname "$0")" && pwd)"
cd "$PROJECT_ROOT"

API_BASE="${AIRPORT_API_BASE:-https://managetransportation.com}"

[[ "$API_BASE" =~ ^https://[A-Za-z0-9.-]+$ ]] || { echo "Expected an HTTPS API origin" >&2; exit 1; }
if [[ $# -gt 0 && ( "$1" != "--check" || $# -gt 1 ) ]]; then exit 2; fi
if [[ "${1:-}" != "--check" ]]; then
  command -v firebase >/dev/null 2>&1 || { echo "Firebase CLI is required." >&2; exit 1; }
fi
stage=$(mktemp -d /tmp/shuttle-hosting.XXXXXX)
trap 'rm -rf "$stage"' EXIT
for role in passenger dispatcher driver; do
  npm run build --prefix "$role-ui"
  mkdir -p "$stage/$role"
  cp -R "$role-ui/dist/browser/." "$stage/$role/"
  perl -0pi -e 's#<base href="/'"$role"'/">#<base href="/">#' "$stage/$role/index.html"
  printf '%s\n' "globalThis.__AIRPORT_API_BASE__ = '$API_BASE';" > "$stage/$role/config.js"
  config_file="$stage/$role.json"
  grep -q '<base href="/">' "$stage/$role/index.html"
  grep -q 'config.js' "$stage/$role/index.html"
  cat > "$config_file" <<EOF
{
  "hosting": {
    "public": "$stage/$role",
    "ignore": ["firebase.json", "**/.*", "**/node_modules/**"],
    "cleanUrls": true,
    "rewrites": [{"source": "**", "destination": "/index.html"}]
  }
}
EOF
  node -e 'JSON.parse(require("fs").readFileSync(process.argv[1],"utf8"))' "$config_file"
done
if [[ "${1:-}" == "--check" ]]; then echo "All three hosting bundles validated locally."; exit 0; fi
for role in passenger dispatcher driver; do
  firebase deploy --config "$stage/$role.json" --project "airport-shuttle-$role-ui" --only hosting
done
echo "All three Airport Shuttle Firebase UIs deployed."
