<div align="center">

<img src="assets/icon.png" alt="A laughing battery that is also an alarm clock" width="112">

# Balarmi

Rings when your battery reaches the level you choose, so you can unplug in time.

<a href="https://github.com/petchvm/Balarmi/releases/latest/download/Balarmi.apk"><img src="assets/download.png" alt="Download for Android" height="56"></a><br>
<sub>Android 8 or newer, under 100 KB, no internet access</sub>

<img src="assets/demo.webp" alt="A 20-second demo. The alarm level is dragged from 90% to 80%, the battery charges, the alarm rings at 80%, and unplugging stops it." width="360">

<img src="assets/charging.png" alt="Charging at 66%. It rings at 80%, in about 20 min." width="30%">&nbsp;&nbsp;
<img src="assets/alarm.png" alt="The alarm at 80%, with a big Stop button." width="30%">&nbsp;&nbsp;
<img src="assets/off.png" alt="Switched off, in light mode." width="30%">

</div>

Set the level once. Balarmi then waits for the charger by itself and watches every charge, even after the phone restarts.

> [!NOTE]
> Coming from 2.1 or older? Uninstall it first, because 3.0 is signed with a new key and Android won't install it over the old one. You only have to do this once.

## How it works

- Drag the round handle on the battery to choose when it rings, from 50% to 100%.
- Unplugging stops the alarm. So does the Stop button.
- If nobody stops it, it rings again every 5 minutes, up to 3 more times. Then it leaves a note with the time.
- If your chosen sound can't be played, it uses another one instead of staying silent.
- If your phone stops charging before it gets to your level, Balarmi tells you.

Android only lets an app stay ready if it shows a notification, so Balarmi has a small silent one. It says when the alarm will ring, with a bar while you charge. The switch at the top of the app turns everything off.

Some phones close apps to save battery. If Balarmi shows a card about this, follow it once.

If you force stop Balarmi in your phone's settings, Android keeps it off until you open it again.

## Building it yourself

Open the project in Android Studio Rabbit 2 (2026.2.2) or newer. Or, with JDK 17 or newer and the Android SDK for Android 17 (API 37), run:

```
./gradlew testDebugUnitTest assembleRelease
```

This puts an unsigned APK in `app/build/outputs/apk/release`. Sign it with your own key before installing it.

The rules for when to ring are in `app/src/main/java/com/balarmi/core/Engine.kt`, and are tested without a phone.
