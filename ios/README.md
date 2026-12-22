# Turnwise for iOS

The iPhone app. Its screens are Compose Multiplatform, shared with the Android app through the `shared` module in [`../android/shared`](../android/shared). This folder holds the Xcode project around them, written in Swift: the app, the Turnwise keyboard, and the Listen widget.

## What it does

- **Notes, Ask, Record, folders and the waker**, the same screens as on Android: a note with its transcript and summary, the chat over all recordings, recording or picking a file to upload, and the Wake and Off buttons for the GPU box.
- **Copy and share.** Copy a whole transcript or press and hold to pick some turns, share a note as a Markdown file to any app, and copy an answer in Ask with its sources.
- **Listen**, the always-on recorder: the microphone into a rolling buffer of 30-second chunks, in the same layout as the Android app, so you can send a conversation after it happened. A call or Siri pauses it. iOS gives an app no way to start recording again after it is swiped away or the phone restarts, so opening the app does that. The Home Screen widget and the Control Center toggle start and stop it.
- **The Turnwise keyboard** for talking instead of typing in any app. A keyboard on iOS may not use the microphone, so the first time in a while it opens the Turnwise app, which keeps the microphone ready in the background for an hour (5 minutes, or until you end it, in Settings), and you go back to where you were. After that the keyboard's mic button works straight away. Each burst is transcribed on the phone with Apple's recogniser and tidied with Apple's on-device model where the phone has one. With "Transcribe on: Turnwise AI" in Settings, it goes to the server's `/api/dictate` first and falls back to the phone. See [`docs/specs/dictation-endpoint.md`](../docs/specs/dictation-endpoint.md).
- **Onboarding**: five short pages on first launch.

Call capture, the Cardputer and the on-device meeting models stay Android only.

| Folder | What is in it |
| --- | --- |
| `Turnwise/` | The app: SwiftUI shell around the shared Compose screens, and the dictation service the keyboard uses |
| `Keyboard/` | The keyboard extension, with Frito and Ramona |
| `Widget/` | The Listen widget and Control Center toggle |
| `Common/` | What the three share through the App Group: Listen state, dictation hand-off, the clean-up rules |
| `../android/shared/src/iosMain` | The Kotlin side for iOS: the listener, player, settings store, share sheet, and the Listen screen |

## Build

Needs Xcode, JDK 17 and the Android SDK (the shared module is also an Android library, so Gradle wants the SDK even for an iOS build). The server address comes from the same gitignored `android/local.properties` the Android build reads (`turnwise.url=https://…`); a build phase copies it and `waker.url` into the app. Settings in the app can change the server address afterwards.

```bash
cd ios
xcodegen            # only after editing project.yml
open Turnwise.xcodeproj
```

Or from the command line:

```bash
xcodebuild -project ios/Turnwise.xcodeproj -scheme Turnwise -sdk iphonesimulator -destination 'platform=iOS Simulator,name=iPhone 18 Pro' build
```

The first build runs `./gradlew :shared:embedAndSignAppleFrameworkForXcode`, which downloads Kotlin/Native and takes a few minutes.

### Store builds

Release builds are store builds (`TURNWISE_STORE` in `Config.xcconfig`, and the Swift flag `STORE`). None of your addresses go in: the app opens on the public demo server in [`../demo`](../demo), which has made-up meetings and a smaller AI, and people point it at their own server in Settings. Debug builds use your addresses as above. To try a store build in the simulator, add `TURNWISE_STORE=YES OTHER_SWIFT_FLAGS='$(inherited) -DSTORE'` to the `xcodebuild` line.

## iPad and Mac

The same app runs on iPad and, on Apple silicon, on the Mac as a "Designed for iPad" app. The layout follows the window, not the device (`Wide.kt`): tabs move to the side from 600 points wide, and Notes and Ask show the list beside the open item from 800. macOS draws iPad apps at 77% size, so the Mac version scales its text and controls up a little (`uiScale`). The Mac has no Turnwise keyboard, because macOS does not run iPhone and iPad keyboards.

To build for the Mac:

```bash
xcodebuild -project ios/Turnwise.xcodeproj -scheme Turnwise -destination 'platform=macOS,arch=arm64,variant=Designed for iPad' -allowProvisioningUpdates build
```

## Turnwise Dictation for the Mac

A separate menu bar app (`Mac/`, scheme `TurnwiseMac`, macOS 26 on Apple silicon). Hold Right Option and talk, and the text lands at the cursor in any app. Tap the key twice to keep listening without holding it, and once more to finish; Esc cancels. To change what it wrote, say so ("change Friday to Monday", with Turnwise AI), or hold Shift as well and say what to change: that works on the selected text, or what it just wrote, or the whole box. ⌘Z undoes it. It asks for Microphone, and for Accessibility, which it needs to notice the key and to paste.

The recorder, the recogniser and the server calls are the iPhone's (`Turnwise/DictationEngine.swift`). The clean-up rules are the phones' Kotlin, built for the Mac by `../android/mac`. It pastes through the clipboard and puts back what was there. Debug builds can be tested without hands; see `Mac/DebugHooks.swift`. `Mac/release.sh` makes the signed and notarized download; it needs a Developer ID Application certificate in the keychain.

## Testing on the simulator

The simulator uses the Mac's network, so it reaches the server when the Mac is on the tailnet. It has no real microphone behaviour and shows no third-party keyboards reliably, so test Listen, recording and the keyboard on a phone. `./gradlew :shared:iosSimulatorArm64Test` runs the shared unit tests in a stripped-down simulator process that cannot make HTTPS connections at all; test anything that talks to the server in the app itself.

## Running on an iPhone

Signing needs an Apple ID in Xcode. A paid Apple Developer account lasts a year; a free Apple ID ("Personal Team") works too, but the app stops opening after 7 days until it is installed again.

1. Xcode › Settings › Accounts: add your Apple ID.
2. `cp Signing.xcconfig.example Signing.xcconfig` and put in your team ID (shown under your account in that same window). The file is gitignored. Change the bundle identifier there if Xcode says it is taken.
3. On the iPhone: Settings › Privacy & Security › Developer Mode, turn it on and restart. Connect it to the Mac with a cable, unlock it and tap Trust.
4. `./run-on-iphone.sh` builds, signs, installs and opens the app. The first time, the iPhone may refuse to open it until you trust the developer under Settings › General › VPN & Device Management.
5. For the keyboard: Settings › General › Keyboard › Keyboards › Add New Keyboard › Turnwise, then turn on Allow Full Access (it needs it to talk to the app). Switch to it with the globe key.

The phone reaches your server over Tailscale, so the Tailscale app must be connected on it.
