# Minecraft VR

Plays an old version of Minecraft Bedrock (Pocket Edition) in a phone headset such as Google Cardboard, in stereo, with head
tracking, and Joy-Cons or an ordinary gamepad. It is made for a Galaxy Note 4 with Android 6, **with or without root**.

This repository has no part of Minecraft. The app uses **your own copy**. Without root, it makes a second APK from it on your phone,
with the VR added. With root, it exchanges one library file of the installed game while you play, and puts it back after. The game's own code, sign-in and purchase check are not changed. Not an official Minecraft product; not approved by or associated with Mojang or Microsoft.

> **State: with root, Minecraft can be played in VR on one phone. The way without root has not been tried yet.** The drawing was tested on a PC with a stand-in for the game, and the
> aiming and controllers with unit tests. See [what is tested](#what-is-tested).

## What you need

- A phone with Android 6 (7 to 9 may work too) and a 32-bit ARM version of Minecraft (`armeabi-v7a`).
- Minecraft **0.12.1 to 1.18.12**, bought by you. Controllers came with 0.12.1. From 1.18.30 on, the game draws in another way.
  For a Note 4, start with **1.1.5**: it is lighter than later ones and has the simpler way of drawing.
- Joy-Cons (a pair), or any gamepad that Android knows: Xbox, DualShock 4, DualSense, Pro Controller and others.

**Getting an old version that you own.** Google Play only offers the version it thinks fits your phone. If you have the APK of an older
version from a phone of yours, install that. The Linux launcher [mcpelauncher](https://minecraft-linux.github.io) can download
older versions with a Google account that owns the game; whether its files can be installed on a phone was not tried. Do not use
APKs from download sites: they are not legal copies and are often changed. Back up your worlds before you install an older version.

## Play

1. Open `android/` in Android Studio, and install the app on the phone. Android Studio downloads the NDK and CMake that it asks for.
2. In Minecraft's settings turn **View Bobbing off**, set the **field of view** as wide as it goes, and do not invert the controller.
   The game leaves out what it believes is out of sight, so a narrow view shows holes at the edges.
3. Pair the controllers in Android. Joy-Cons that react slowly on a Note 4: use Fix Joy-Cons in OpenCardboardLink once.
4. Open **Minecraft VR**, allow storage, and follow [Without root](#without-root) once, or [With root](#with-root).
5. Choose your viewer and press **Start in VR**.
6. Put the phone in the headset. Menus hang in front of you; move in them with the stick or D-pad.

It is also listed as a VR app in OpenCardboardLink.

### Without root

The start screen leads through this:

1. **Make the VR copy** from the installed game or from an APK file of yours. The original APK and the worlds on the shared storage are
   saved in the folder `MinecraftVR` first.
2. **Remove the original.** Android does not install a changed app over it, as the signature differs. This deletes what the game keeps in
   its private storage: the sign-in, and worlds if its settings say that they are stored in the app. Those cannot be saved from
   outside, so copy or export them in the game before.
3. **Install the VR copy.** Android asks to allow apps from unknown sources.

- The game still checks your purchase and sign-in as always. It may refuse to in a copy with another signature. Then only the way with
  root is left: this project does not get around such a check.
- Google Play cannot update the copy. Opened from its own icon, it is the ordinary game without VR.
- To go back, remove it and install `MinecraftVR/Minecraft-original-….apk`.
- Keep this app installed: the key that signs the copy goes with it, and a copy with a new key cannot replace the old one.
- Do not share the copy. It is Minecraft.

### With root

Keep the installed game and press **With root: start the original in VR**. Only this way can Joy-Cons point: Android gives
their motion to nobody else.

| | Joy-Cons | Gamepad |
| --- | --- | --- |
| Aim | look; with root, point the right Joy-Con | look |
| Break, attack | ZR; with root, also swing the right Joy-Con | right trigger |
| Place, use | ZL | left trigger |
| Hotbar | L and R | shoulder buttons |
| Walk, where you look | left stick (without root in 8 directions, at full speed) | left stick |
| Turn | right stick, in steps of 45 degrees or smoothly | the same |
| Jump, and others | A, B, X, Y as in the game's controller settings | the same |
| Pause | + | Start |
| Face ahead again | Capture | |
| Leave | Home | Home |

## Not like QuestCraft

QuestCraft runs Minecraft Java with the Vivecraft mod, which knows VR. Here the game does not know that it is in VR:

- You turn your head and hands, but do not lean or reach: phones and Joy-Cons only measure rotation.
- There is one hand, the game's own. It moves with where you aim.
- No room-scale walking, physical crouching, drawing a bow with two hands or teleporting.
- The controller's crosshair follows your aim with a small delay. The view itself does not wait for it.

## Problems

- **Gradle sync fails in Android Studio**: open the folder `android/`, not the repository's main folder. If the error names a license, the NDK or
  CMake, install them under Tools > SDK Manager > SDK Tools > Show Package Details: NDK (Side by side) `27.0.12077973` and CMake `3.22.1`.
After a start with root, **Share the log of the last start** in the app gives what Android said about it. `adb logcat -s MinecraftVR` shows what the app, its helper and the part inside the game say.

- **"The VR copy was not made"**: the message says why. "This version draws in another way" means that it cannot work with that version.
- **"VR did not start in it"**: Android did not load the library. The log of `adb logcat | grep -i -E "linker|minecraftpe|avc"` tells why.
- **Two pictures, but the head does nothing**: look for `Head tracking with` in the log.
- **`World not found` while you are in a world**: this version's shaders are different. Please report the version and that line.
- **You look one way and the crosshair stays**: press any button. After a menu, aiming starts with the next press.
- **The stick moves the menu but A does nothing**: only the left Joy-Con is connected. Press a button on the right one. If it does not come back,
  connect it in Android's Bluetooth settings. The app says so too.
- **Slow**: lower Sharpness, and Minecraft's render distance. Everything is drawn twice.
- **Controllers do nothing without root**: look for `Controllers without root` in the log. This version of the game may read them in another way.
- Starting Minecraft from its own icon is always without VR.

## What is tested

| Part | State |
| --- | --- |
| Two eyes, lens correction, menus on a panel, head turned against the game | Tested on a PC with Mesa, OpenGL ES 2 and 3, and a stand-in for the game |
| Finding the camera, aiming with the virtual stick | Unit tests with simulated games of different speeds |
| Making the VR copy: the changed library names, signature and alignment | Unit tests, Android's own `apksigner` and `zipalign`, and a library made with the NDK. Not with Minecraft's APK |
| Finding our library first in a VR copy | Tested on a PC, whose linker looks in the same order as Android's |
| Reading Joy-Cons and gamepads, buttons, swing | Unit tests. The Joy-Con code comes from OpenCardboardLink, where it works on a Note 4 |
| Starting with root | On a Galaxy Note 4 (6.0.1) with Minecraft 1.1.5.1: the library loads, head tracking starts and the game runs. The menu is shown, at about 60 pictures a second. A world opens, and walking and pointing with the Joy-Cons work in it. Its speed was not measured |
| The picture in Minecraft, other versions of it, speed, sensors, installing the copy, the key, controllers with and without root | **Not tried on a phone** |

Unit tests: `./gradlew testDebugUnitTest` in `android/`, and in `android/app/src/test/cpp/`:

```bash
cmake -S . -B build && cmake --build build && ctest --test-dir build --output-on-failure
```

How it works: [docs/HOW_IT_WORKS.md](docs/HOW_IT_WORKS.md). License: [MIT](LICENSE).
