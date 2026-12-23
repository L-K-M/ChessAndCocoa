# Chess & Cocoa on iOS

The iPhone and iPad app uses SwiftUI, runs offline and targets iOS 17 or
later on Apple silicon. The app has one Stockfish 19 engine per process.
The Android and Apple builds use the same chess rules, UCI client, coach,
session, evidence replays, budgets and JSON game format. Games and
practice positions live in Application Support and settings in UserDefaults.
Saves stay on the device.

## Build

Use Xcode, XcodeGen, JDK 17 or newer and the repository's Gradle wrapper
on an Apple silicon Mac. Run from the repository root. Choose a separate
absolute build directory for each checkout. The following example uses
a writable scratch directory supplied in `SCRATCH`.

```sh
export DERIVED_DATA="$(mktemp -d "$SCRATCH/chess-ios.XXXXXXXX")"
ios/build.sh test
ios/build.sh simulator
ios/build.sh device CODE_SIGNING_ALLOWED=NO
```

The test command runs the production Swift storage and transport, Kotlin/Native
session and embedded engine on macOS. It exercises legal moves, progressive
hints, both sides, cancellation, save and resume, evidence and alternatives,
promotion, takebacks, review, practice, resignation and storage failures. It
writes only to a disposable test directory and preference suite. Simulator and device
commands build the full app. An unsigned app cannot run on an iPhone.

For development signing with a paired device, select its identifier from
the device list. Use a team with an available App ID and a valid development
certificate. The project defaults to automatic signing for team 293A48LC7B
and bundle ID `ch.lkmc.chessandcocoa`.

```sh
xcrun devicectl list devices
export DEVICE='<paired device identifier>'
ios/build.sh device -allowProvisioningUpdates -allowProvisioningDeviceRegistration
APP_PATH="$DERIVED_DATA/Build/Products/Debug-iphoneos/ChessAndCocoa.app"
BUNDLE_ID=ch.lkmc.chessandcocoa
xcrun devicectl device install app --device "$DEVICE" "$APP_PATH"
xcrun devicectl device info apps --device "$DEVICE" --bundle-id "$BUNDLE_ID"
xcrun devicectl device process launch --device "$DEVICE" "$BUNDLE_ID"
```

## Source layout

- `core` is a standalone Gradle build. Kotlin/Native compiles the existing
  Kotlin source directories plus Apple-specific adapters. The Android
  build needs no Apple SDK. The JVM keeps its blocking reader thread while
  Apple platforms poll the Stockfish pipe on the analyst's worker.
- `Engine` uses the non-JNI portion of Android's in-process bridge. The
  build embeds the same verified NNUE network in the executable.
- `App` contains the SwiftUI views, app lifecycle and Foundation adapters.
  The Swift board displays the moves and defenders from the shared session.
- `assets.sh` generates the asset catalog from the Android ceramic sprites,
  hero image, original vector pieces and icon. It takes the text font with
  all its weights from `media-sources/fonts`, because bold text needs more
  than the regular one. Both fonts, the GPL and third-party notices ship in
  the app.
- `project.yml` is the XcodeGen source. Run `ios/build.sh` to regenerate the
  project, build the static framework and pass its location to xcodebuild.
