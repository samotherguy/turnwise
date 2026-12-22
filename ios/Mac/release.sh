#!/bin/bash
# Turnwise Dictation as a download: builds it, signs it with the Developer ID certificate in the keychain, has Apple
# check (notarize) it through the account signed in to Xcode, and leaves the zip in the folder given (default ./build/mac).
# Usage: Mac/release.sh [folder], from ios/, after xcodegen.
set -euo pipefail
cd "$(dirname "$0")/.."
out=${1:-build/mac}; mkdir -p "$out"
team=$(xcodebuild -project Turnwise.xcodeproj -target TurnwiseMac -showBuildSettings 2>/dev/null | awk '$1=="DEVELOPMENT_TEAM"{print $3}')
xcodebuild -project Turnwise.xcodeproj -scheme TurnwiseMac -configuration Release -destination 'generic/platform=macOS' \
  -archivePath "$out/app.xcarchive" -allowProvisioningUpdates archive -quiet
options() { cat > "$out/$1.plist" <<P
<?xml version="1.0" encoding="UTF-8"?><plist version="1.0"><dict>
<key>method</key><string>developer-id</string><key>destination</key><string>$1</string><key>teamID</key><string>$team</string>
<key>signingStyle</key><string>manual</string><key>signingCertificate</key><string>Developer ID Application</string>
</dict></plist>
P
}
options upload
xcodebuild -exportArchive -archivePath "$out/app.xcarchive" -exportPath "$out/upload" -exportOptionsPlist "$out/upload.plist" -allowProvisioningUpdates
# Apple's answer usually takes a few minutes; the export below works once it is there.
rm -rf "$out/app"
for i in $(seq 60); do
  xcodebuild -exportNotarizedApp -archivePath "$out/app.xcarchive" -exportPath "$out/app" > "$out/notarized.log" 2>&1 && break
  sleep 20
done
app="$out/app/Turnwise Dictation.app"
xcrun stapler validate "$app"
spctl --assess --type execute -v "$app"
ditto -c -k --keepParent "$app" "$out/Turnwise-Dictation.zip"
echo "Ready: $out/Turnwise-Dictation.zip"
