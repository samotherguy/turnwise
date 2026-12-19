# Turnwise for iOS

An iPhone client to the Turnwise server. The screens are Compose Multiplatform, shared with the Android app through the `shared` module in [`../android/shared`](../android/shared); this folder only holds the Xcode wrapper around them.

Step one is a client to the server: notes list, a note, chat, record and upload, folders, and the waker. The rolling recorder, call capture and on-device models stay Android only.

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

## Testing on the simulator

The simulator uses the Mac's network, so it reaches the server when the Mac is on the tailnet. `./gradlew :shared:iosSimulatorArm64Test` runs the shared unit tests in a stripped-down simulator process that cannot make HTTPS connections at all; test anything that talks to the server in the app itself.
