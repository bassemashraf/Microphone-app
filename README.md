# Mic Speaker (Android)

Talk into the phone, hear yourself live on the phone speaker or a connected
Bluetooth speaker. Big Start/Stop, Mute, mic volume, noise gate, voice effects
(Echo, Robot, Chipmunk, Deep voice, Alien) and six funny sounds
(Air horn, Ba-dum-tss, Applause, Boing, Pew pew, Sad trombone).
All sounds are synthesized in code; no audio files, no external libraries.

- Android 8.0 or newer (minSdk 26), target SDK 35
- Kotlin, plain Android framework views, AudioRecord -> AudioTrack loop

## Build in Android Studio
1. File > Open > pick this folder. Let Gradle sync (it downloads what it needs).
2. Plug in the phone with USB debugging on, press Run. Or: Build > Build APK(s),
   then copy `app/build/outputs/apk/debug/app-debug.apk` to the phone.

## Build with GitHub (no Android Studio)
Push this folder to a GitHub repo. `.github/workflows/build-apk.yml` builds the APK
on every push to `main` and publishes it as a release (`MicSpeaker.apk`).

## Install on the phone
Open the APK on the phone, allow "Install unknown apps" for the browser/Files app
when Android asks, then install. First Start asks for microphone permission.

## Notes
- Bluetooth speakers add roughly 150-300 ms of delay; that's Bluetooth itself.
- Phone mic close to a loud speaker = howling feedback. Lower the volume, keep
  distance, or use a wired/headset mic. The noise gate helps a little.
- Keep the app open while talking (screen stays on while live).
- Debug builds from GitHub are signed with a new key each build, so uninstall the
  old one before installing a newer build.
