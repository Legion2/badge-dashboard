# badge-dashboard
Show stats from different source on badge

## Features by platform

| Feature | Android | iOS | Desktop macOS | Desktop Windows | Desktop Linux | Web |
|---|---|---|---|---|---|---|
| App starts | ✅ | ⚠️ | ✅ | ⚠️ | ❌ no Bluetooth engine | ❌ not wired up |
| Stream dashboards to the badge over Bluetooth | ✅ | ⚠️ | ✅ | ⚠️ | ❌ | ❌ |
| Badge firmware that requires pairing | ⚠️ left to Android | ⚠️ left to iOS | ✅ | ⚠️ left to Windows | ❌ | ❌ |
| Paced Bluetooth writes | ⚠️ left to the Bluetooth engine | ⚠️ left to the Bluetooth engine | ✅ by the app | ⚠️ left to the Bluetooth engine | ❌ | ❌ |
| Microphone (spectrum dashboard) | ✅ | ❌ | ✅ | ⚠️ | ❌ | ❌ |
| Orientation sensor (cube, water wave, Tetris) | ✅ | ❌ stub | ❌ stub | ❌ stub | ❌ | ❌ |
| Step counter | ✅ | ❌ always 0 | ❌ always 0 | ❌ always 0 | ❌ | ❌ |
| Keeps streaming in the background | ✅ foreground service | ❌ | ✅ while the window is open | ⚠️ while the window is open | ❌ | ❌ |
| Simulate badge programs (WebAssembly) | ⚠️ | ⚠️ | ✅ tests only | ⚠️ | ⚠️ | ❌ |
| Settings survive a restart | ✅ | ⚠️ | ✅ | ⚠️ | ❌ | ❌ |

✅ implemented, ⚠️ code exists but it has not been run, ❌ missing. Dashboards that need a missing
sensor still render, with the sensor value stuck at its default.

The table is read from the source. Only the macOS desktop column was checked on a real device.
On iOS the audio input and the service are not registered for dependency injection yet, so the
app may fail to start there.

### Desktop notes

- Settings are stored in `~/.badge-dashboard/config.json`.
- macOS asks for Bluetooth and microphone access the first time they are used. When the app is
  started from a terminal or an IDE, macOS asks for and remembers the access for that program,
  not for the app. If the audio settings report only silence, allow it under
  System Settings > Privacy & Security > Microphone.
- The macOS Bluetooth engine cannot tell the app when a write went out, so the app spaces writes
  out itself: about 20 frames per second when the badge accepts writes without response, about
  2.5 when it only accepts writes with response.

### Pairing with the badge

Badge firmware with pairing (https://github.com/Legion2/badgemagic-firmware/pull/1) only accepts
frames from a paired device. The app has no pairing screen of its own, the operating system asks
for the code:

1. Hold KEY2 on the badge until the display shows `PAIR`. New devices can pair for one minute.
2. Start streaming in the app. The badge shows a six-digit code, and the operating system opens
   its pairing dialog.
3. Type the code into the dialog. Later connections need neither the button nor a code.

To pair again after the badge forgot its devices (`UNPAIR` on the display), first remove
"LED Badge Magic" from the Bluetooth settings of the phone or computer. Until a device is paired
the badge drops the connection after 30 seconds, which the app shows as a reconnect loop.

### Badge programs

Badge firmware with a WebAssembly runtime (https://github.com/iceychris/badgemagic-firmware/pull/7)
runs animations on the badge itself. The Programs tab is where they are written and tried:

1. The list shows your programs and four examples (Ripple, Life, Rain and Snake). The plus button
   starts a new program with a blank one that sweeps a bar across the display, and any program,
   also an example, can be copied as a starting point. Deleting can be undone.
2. A program is WebAssembly in its text format. The app compiles it as you type and reports what
   the badge would do: where the text is wrong, whether the badge accepts the program, how long
   the slowest frame takes, how much fuel it uses and the frame rate that results. The preview
   plays the draft with the badge's frame times, and says under itself that it is only a preview.
   A hint warns when the frames look odd for an animation: never lit, every LED lit, the picture
   never changes or stops changing, frames that are dark, steps that are uneven because they are
   derived from the time instead of counted in frames.
3. Nothing of a draft reaches a badge on its own. The editor has two buttons:
   "Run on badge" stores the program on the badges selected in the settings, which needs firmware
   with the program upload. The badge checks the program, plays it by itself without the app, and
   reports back whether it runs; the app then holds its dashboards back until you press
   "Stream dashboards again", because the badge shows a frame it is sent instead of its program.
   "Stream from app" plays the program in the app and sends each frame over Bluetooth, which stops
   when the app or the connection does and can skip frames. Both replace the other on the display.
4. The status card says what the badge really does: running a program on the badge itself,
   streaming frames from this app, not connected, no badge selected, or nothing that can be told.
   On a badge whose firmware reports its state, the card says which program the badge keeps as
   the badge names it by its checksum, and whether the program in the editor is that version.
5. With an OpenRouter API key entered in the settings, a program can be written or changed from
   a description. A model writes it, sees what the compiler and the simulated badge make of it,
   and corrects it until it runs or a limit of steps, tokens or time is reached. It cannot send
   anything to the badge. What it does is shown step by step: what you asked, what it thought and
   said, every tool it used in plain words with the program or change and the check result, and
   why the run ended (finished, step, token or time limit, stuck, stopped, or the model could not
   be reached). The conversation can go on with feedback in your own words, "Fix this" hands the
   problem the check found to the model, "Start over" tries again from nothing, what you type
   while the model works is passed on with its next step, and "Undo AI change" puts the program
   back as it was before the last run. The runs of a program are kept with it, cut down to a size
   that stays small, so that a run that went wrong can be looked at later, and "Copy log" puts
   them on the clipboard together with the program for a bug report. The request, the program and
   its test results go to OpenRouter and the model's provider; the key is never part of what is
   kept. The key is kept encrypted through the Android Keystore on Android, in a file only your
   user can read on the desktop, and with the app's settings on iOS.

The compiler in `composeApp/src/commonMain/.../wasm/Wat.kt` covers the integers-only subset the
badge runs and is tested to produce the same bytes as wabt's `wat2wasm` for the firmware's programs.
`RealModelEval` in the JVM tests tries the assistant against the real model; it only runs when
asked to, see its comment.

The simulator is a small interpreter in `composeApp/src/commonMain/.../wasm`. It applies the
firmware's limits and charges fuel as the firmware does; its tests compare it frame by frame with
recordings of the firmware's interpreter. Frame times are estimates fitted to measurements on one
badge. Whether a program fits the badge's memory is only estimated from its size. The simulator is
stricter than the badge in some places: it has no tables, no indirect calls and no bulk memory
instructions.

## Project structure

This is a Kotlin Multiplatform project targeting Android, iOS, Web, Desktop (JVM).

* [/composeApp](./composeApp/src) is for code that will be shared across your Compose Multiplatform applications.
  It contains several subfolders:
  - [commonMain](./composeApp/src/commonMain/kotlin) is for code that’s common for all targets.
  - Other folders are for Kotlin code that will be compiled for only the platform indicated in the folder name.
    For example, if you want to use Apple’s CoreCrypto for the iOS part of your Kotlin app,
    the [iosMain](./composeApp/src/iosMain/kotlin) folder would be the right place for such calls.
    Similarly, if you want to edit the Desktop (JVM) specific part, the [jvmMain](./composeApp/src/jvmMain/kotlin)
    folder is the appropriate location.

* [/iosApp](./iosApp/iosApp) contains iOS applications. Even if you’re sharing your UI with Compose Multiplatform,
  you need this entry point for your iOS app. This is also where you should add SwiftUI code for your project.

### Build and Run Android Application

To build and run the development version of the Android app, use the run configuration from the run widget
in your IDE’s toolbar or build it directly from the terminal:
- on macOS/Linux
  ```shell
  ./gradlew :androidApp:assembleDebug
  ```
- on Windows
  ```shell
  .\gradlew.bat :androidApp:assembleDebug
  ```

### Release the Android Application

Pushing a tag such as `v1.2.0` runs the [release workflow](./.github/workflows/release.yml). It builds
the release APK with that version, signs it and attaches it to a new
[GitHub release](https://github.com/Legion2/badge-dashboard/releases).

```shell
git tag v1.2.0 && git push origin v1.2.0
```

The workflow needs two repository secrets:

| Secret | Content |
|---|---|
| `ANDROID_KEYSTORE_BASE64` | The PKCS12 keystore, base64 encoded. Its key has the alias `release`. |
| `ANDROID_KEYSTORE_PASSWORD` | The password of the keystore. |

Create the keystore once and keep a copy: Android only installs an update over an app that was signed
with the same key.

```shell
keytool -genkeypair -keystore release.p12 -storetype PKCS12 -alias release \
  -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Badge Dashboard"
base64 < release.p12 | gh secret set ANDROID_KEYSTORE_BASE64
gh secret set ANDROID_KEYSTORE_PASSWORD
```

### Build and Run Desktop (JVM) Application

To build and run the development version of the desktop app, use the run configuration from the run widget
in your IDE’s toolbar or run it directly from the terminal:
- on macOS/Linux
  ```shell
  ./gradlew :composeApp:run
  ```
- on Windows
  ```shell
  .\gradlew.bat :composeApp:run
  ```

### Build and Run Web Application

To build and run the development version of the web app, use the run configuration from the run widget
in your IDE's toolbar or run it directly from the terminal:
- for the Wasm target (faster, modern browsers):
  - on macOS/Linux
    ```shell
    ./gradlew :composeApp:wasmJsBrowserDevelopmentRun
    ```
  - on Windows
    ```shell
    .\gradlew.bat :composeApp:wasmJsBrowserDevelopmentRun
    ```
- for the JS target (slower, supports older browsers):
  - on macOS/Linux
    ```shell
    ./gradlew :composeApp:jsBrowserDevelopmentRun
    ```
  - on Windows
    ```shell
    .\gradlew.bat :composeApp:jsBrowserDevelopmentRun
    ```

### Build and Run iOS Application

To build and run the development version of the iOS app, use the run configuration from the run widget
in your IDE’s toolbar or open the [/iosApp](./iosApp) directory in Xcode and run it from there.

---

Learn more about [Kotlin Multiplatform](https://www.jetbrains.com/help/kotlin-multiplatform-dev/get-started.html),
[Compose Multiplatform](https://github.com/JetBrains/compose-multiplatform/#compose-multiplatform),
[Kotlin/Wasm](https://kotl.in/wasm/)…

We would appreciate your feedback on Compose/Web and Kotlin/Wasm in the public Slack channel [#compose-web](https://slack-chats.kotlinlang.org/c/compose-web).
If you face any issues, please report them on [YouTrack](https://youtrack.jetbrains.com/newIssue?project=CMP).