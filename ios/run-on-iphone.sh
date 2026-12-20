#!/bin/bash
# Builds Turnwise, signs it with your team and installs it on a connected iPhone, then opens it.
# Needs: your Apple ID in Xcode › Settings › Accounts, ios/Signing.xcconfig (see the .example),
# and the iPhone paired with this Mac with Developer Mode on. Pass a device name or id to pick one.
set -euo pipefail
cd "$(dirname "$0")"

if ! grep -qE '^DEVELOPMENT_TEAM *= *[A-Z0-9]{10}' Signing.xcconfig 2>/dev/null; then
  echo "No team set. Copy Signing.xcconfig.example to Signing.xcconfig and put your team ID in it." >&2
  exit 1
fi

# The first real iPhone devicectl knows about, or the one named on the command line.
list=$(mktemp); trap 'rm -f "$list"' EXIT
xcrun devicectl list devices --json-output "$list" >/dev/null
device=$(python3 - "$list" "${1:-}" <<'PY'
import json, sys
want = sys.argv[2]
for d in json.load(open(sys.argv[1]))["result"]["devices"]:
    hw, props = d.get("hardwareProperties", {}), d.get("deviceProperties", {})
    if hw.get("reality") != "physical" or hw.get("platform") != "iOS":
        continue
    if want and want not in (props.get("name"), d.get("identifier"), hw.get("udid")):
        continue
    print(hw.get("udid") or d["identifier"]); break
PY
)
if [ -z "$device" ]; then
  echo "No iPhone found. Connect it with a cable, unlock it and tap Trust, then try again." >&2
  exit 1
fi

[ -d Turnwise.xcodeproj ] || xcodegen
xcodebuild -project Turnwise.xcodeproj -scheme Turnwise -configuration Debug \
  -destination "id=$device" -derivedDataPath build/iphone -allowProvisioningUpdates build | grep -E "error:|warning: .*sign|\*\* BUILD"

app=build/iphone/Build/Products/Debug-iphoneos/Turnwise.app
bundle=$(/usr/libexec/PlistBuddy -c "Print CFBundleIdentifier" "$app/Info.plist")
xcrun devicectl device install app --device "$device" "$app"
xcrun devicectl device process launch --device "$device" "$bundle"
