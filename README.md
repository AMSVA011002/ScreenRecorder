# Screen Recorder

A small Android app that records your screen together with the phone's sound and
your microphone, including while you are on a call. Android 10 or newer.

![The app while recording, and afterwards with the saved video](docs/screenshot.jpg)

## What gets recorded

| | Recorded? |
|---|---|
| Your screen, in any app | Yes. Apps that block screenshots (many banking and some streaming apps) show up black. |
| Sound from videos, music and games | Yes, unless that app forbids capture. |
| Your voice | Yes, through the microphone. |
| The other person on a phone or internet call | **Only through your speaker.** Turn speaker mode on. |

Android never hands call audio to apps, so the other side of a call is picked up
by the microphone as it plays from the speaker. With headphones or a Bluetooth
headset, only your own voice is recorded.

Android also mutes the microphone for ordinary apps during calls. The app has an
optional **call access** switch for this: an accessibility service that receives
no events and cannot read the screen. The app has no internet permission. Turn it
on before you need it, because Android may block that during a call.

Some phone makers mute the microphone during calls even then. Make a short test
call and play it back before you rely on it. The app warns you when Android
reports that it muted the microphone.

Android's Advanced Protection mode may block call access.

Recording calls is restricted by law in many places. Tell the other person when
you need to.

## Install

Install from a computer with `adb`, which comes with Google's
[SDK Platform-Tools](https://developer.android.com/tools/releases/platform-tools):

1. On GitHub, open **Actions**, pick the newest successful *Android CI* run and
   download **ScreenRecorder-apk** (you need to be signed in). Unzip it.
2. On the phone, tap *Build number* seven times (in *About phone*), then turn on
   *USB debugging* in *Developer options*.
3. Connect the phone and run `adb install ScreenRecorder-release.apk`.

Opening the APK on the phone itself usually fails: Google Play Protect blocks
apps with an accessibility service that come from a browser, chat app or file
manager, in Singapore and most other countries. Installs with `adb` are also
unaffected by Google's developer verification rules.

If you installed another way and Android says **Restricted setting** when you
turn on call access, open the app's *App info*, tap ⋮, choose *Allow restricted
settings* and try again.

Each CI build is signed with a new throwaway key. To update, uninstall the old
version first. Your recordings stay in the gallery.

## Use

- Tap the red button and allow screen capture. Android asks every time.
- Stop from the notification, the app, or the Quick Settings tile.
- Add the **Record screen** tile to start recording without leaving a call or
  another app. On Android 13+, tap *Add* in the app; on older versions, swipe
  down twice and edit the tiles.
- Videos are saved to `Movies/ScreenRecorder` and show up in your gallery.

The screen is kept on while recording. Locking the phone ends the recording on
Android 15 and newer, and what was recorded is saved. On Android 16, if you
start recording during a call, Android may ask when the call ends whether to
stop sharing your screen. *Stop sharing* saves the recording.

## Build

```sh
./gradlew assembleDebug        # needs JDK 17+ and the Android SDK
./gradlew testDebugUnitTest    # unit tests
./gradlew connectedDebugAndroidTest  # records on a connected device or emulator
```

The device tests play a tone and check that it is in the saved file. They also
place a phone call, which is meant for an emulator, and check the microphone with
call access on and off, and that the recording survives the end of a call and the
phone being locked. CI runs them on Android 10, 15 and 16 emulators, then records
with the release APK.

## Code map

| Path | What it does |
|---|---|
| `recorder/RecorderService.kt` | Foreground service that owns a recording |
| `recorder/CaptureSession.kt` | Screen to H.264 and audio to AAC, into one MP4 |
| `recorder/AudioCapture.kt` | Mixes microphone and device audio |
| `call/CallRecordingAccessibilityService.kt` | Keeps the microphone available in calls |
| `launch/` | Consent flow and the Quick Settings tile |
| `ui/` | The single screen, in Jetpack Compose |
