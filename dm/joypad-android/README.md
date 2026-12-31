# NX Pad for Android

The Android version of [NX Pad](../joypad/README.md), in Kotlin and Jetpack Compose: a phone that plays as Joy-Cons for a game nxnative runs on the Mac. It is the iPhone app again, with the same screens, game profiles, layouts, motion, vibration and protocol; that app's page says how to pair, play and change a game's controller. This one says what differs, and how to build and test it.

Status: its layouts, profiles, keys, sticks, vibration, motion and packets give the iPhone app's numbers; pairing, playing and joining again are tried against [pad_listen.py](../joypad/tools/pad_listen.py), and every screen is drawn and driven by the tests on the Mac. Not yet run on a phone: the feel of the vibration, the motion sensors, the camera and the network's game list are untried.

- [What you need](#what-you-need)
- [Build and install](#build-and-install)
- [What differs from the iPhone](#what-differs-from-the-iphone)
- [Tests](#tests)
- [Files](#files)

## What you need

- A phone with Android 8.0 or later, on the same Wi-Fi network as the Mac. A gyroscope for aiming and swings (without one, tilting and shaking still work, and the app says so in the settings), and a vibration motor whose strength can be set for rumble worth the name.
- The Android SDK with platform 37 (Android Studio brings it), and a JDK, 17 or later. Its folder goes in `local.properties` (`sdk.dir=…`; git ignores it) or in `ANDROID_HOME`.
- A game packed with a host that has the NX Pad receiver, as for the iPhone.

## Build and install

1. On the phone, turn on USB debugging (Settings > About phone, tap **Build number** seven times; then Developer options > **USB debugging**) and connect it.
2. In this folder:

   ```
   ./gradlew installRelease
   ```

   `./gradlew assembleRelease` only builds it, to `app/build/outputs/apk/release/app-release.apk`, which you can copy to a phone and open there.

A release build is signed with the Android debug key unless `signing.properties` (git ignores it) names one of your own: `storeFile`, `storePassword`, `keyAlias`, `keyPassword`. Android installs an update only over an app signed with the same key, so keep to one.

The Wii Menu's typeface is optional, as on the iPhone: a font in [../joypad/Resources/Fonts](../joypad/README.md#install-the-app-on-the-iphone) goes into both apps. Without it the app uses the system's.

The app asks for the camera when you scan a QR code, and on an Android that guards the local network, for that access when it first looks for games.

## What differs from the iPhone

- The vibration: an iPhone's Taptic Engine takes a strength and a sharpness; most Android motors take a strength only, and some just on and off. The app uses what the phone has: strength where it can be set, the short click primitives for hits where the motor has them, and for a motor that is only on or off a hit as long as it is hard (26 to 64 ms) and a buzz as a share of the time (`BuzzPlanner`, `RumblePlayer`). How good it feels depends on the phone.
- The motion: the accelerometer and the gyroscope at 100 samples a second, turned to match the way the screen is. Some cheap phones have no gyroscope (a Galaxy J6, for one): the app works out the tilting from the accelerometer (`TiltRate`), so steering follows the hand; a turn to the sides comes from the compass where the phone has one (`CompassRate`: about 0.2 s late, no drift, nothing during a swing), and cannot be known without. A gyroscope that reads a slow turn while the phone lies still makes the aim creep: the app learns that error while the phone lies still for two seconds and takes it off (`GyroRest`; an iPhone does this itself, and the Mac does it only for the controllers it reads itself).
- Standing the phone up for an upright Joy-Con: the app asks Android for portrait and draws it in portrait, also with the rotation lock on.
- The system's back and home gestures: the screen's edges are kept for the sticks as far as Android allows; a swipe from the edge shows the system bars first.
- Updates: the app looks for a newer version by itself, when it opens and at most once an hour, in this repository's [releases](https://github.com/Manuekle/nxnative/releases) (`nx-pad-v<version>-android`), and says so on the games screen, never over a game. **Update** downloads the APK, checks its size and SHA-256, and opens Android's installer, which asks first; Settings > About > **Look for updates** does it at once. It sends GitHub nothing but the request. An app signed with a key of your own does not look: Android would not install the published APK over it. The first version that can do this is 0.6.5.
- The keys of the paired Macs are sealed by the Android Keystore and left out of backups; the settings and the profiles are in them.

## Tests

```
./gradlew testDebugUnitTest lintDebug
```

They need no phone and no emulator. `ParityTest` holds the Kotlin code to [vectors.json](../joypad/profiles/vectors.json), which the iPhone app's code writes: after a change to the layout, the input or the protocol, change both apps and run `../joypad/tools/vectors.sh`. `LinkTest` pairs and plays with `pad_listen.py` over the Mac's own network. `InputTest` covers the fingers, the motor's commands, the motion test and the QR code. `UpdatesTest` takes an update from the list of releases to the installer. `ScreensTest` goes through the app as a player would and leaves a picture of every screen in `app/build/screens`, some in Spanish too. `WordsTest` checks that every text of the app has its Spanish.

## Files

- `app/src/main/java/io/github/nxnative/pad`: the folders are the iPhone app's: `app` (the model, the phone's services), `link`, `model`, `input`, `layout`, `ui`. A file has its Swift counterpart's name where it has one.
- `app/build.gradle.kts`: takes the version from the iPhone app's `project.yml`, and `games.json`, the Spanish words (`Localizable.xcstrings`) and the fonts from its folder.
- `app/Updates.kt`: the updates. It takes the release's tag, the asset's name (`NX-Pad-<version>-android.apk`) and the digest GitHub gives for it, and only on an app signed with the published key, whose certificate it names: a release named otherwise is not offered.
- `model/Words.kt`: `tr("English text")` says it in the phone's language.
- `ui/Icons.kt`: shapes from Google's Material icons (Apache License 2.0). The app's icon is the iPhone app's: Nintendo's mark, fine on your own phone, not for an app published to others.
