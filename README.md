# Intruder Alert (Android, Kotlin)

On every wrong lock-screen PIN/pattern/password:
1. Takes a front-camera photo (saved in Android/data/com.example.intruderalert/files/intruders/)
2. Plays the alarm sound at max volume (looping, auto-stops after 60 s)
3. Shows a high-priority notification with the photo and a "Stop alarm" button

## Setup
1. Android Studio -> New Project -> "Empty Views Activity", package `com.example.intruderalert`, Kotlin, min SDK 29.
2. Replace the generated AndroidManifest.xml, MainActivity.kt and app/build.gradle.kts with these files.
3. Copy AdminReceiver.kt and IntruderService.kt into the same package folder, and res/xml/device_admin.xml into res/xml.
4. Run on your phone, tap buttons 1 and 2, then use button 3 to test.
5. Test for real: lock phone, enter a wrong PIN.

## Known limits
- Detection relies on the Device Admin "watch-login" policy; behaviour varies by Android version/manufacturer.
- Newer Android versions restrict starting camera access from the background; on some phones the alarm
  will work but the photo may fail. Disable battery optimization for the app and test on your device.
- Android only. iOS does not let apps detect lock-screen failures.

## Get an APK without Android Studio (GitHub builds it for you)
1. Create a free account at github.com, then New repository (any name, Public or Private).
2. Click "uploading an existing file" and drag in everything INSIDE the IntruderAlert folder
   (app, build.gradle.kts, settings.gradle.kts, gradle.properties, README.md).
3. Add file -> Create new file. Name it `.github/workflows/build.yml` (typing the slashes creates the folders)
   and paste the contents of `build.yml.copy-this-into-github`. Commit.
4. Open the Actions tab, wait ~5 minutes for "Build APK" to finish (green tick).
5. Open the run, download `IntruderAlert-apk` from Artifacts, unzip, and install `app-debug.apk` on your phone
   (allow "Install unknown apps" when asked).
