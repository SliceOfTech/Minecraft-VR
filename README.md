# Minecraft VR

Plays an old version of Minecraft Bedrock (Pocket Edition) in a phone headset such as Google Cardboard, in stereo, with head
tracking, Joy-Cons that aim, or an ordinary gamepad. It is made for a rooted Galaxy Note 4 with Android 6.

This repository has no part of Minecraft. The app starts **your own installed copy** with its own files, sign-in and purchase check
untouched, and adds the VR while it runs. Not an official Minecraft product; not approved by or associated with Mojang or Microsoft.

> **State: it has not run with Minecraft or on a phone yet.** The drawing was tested on a PC with a stand-in for the game, and the
> aiming and controllers with unit tests. See [what is tested](#what-is-tested).

## What you need

- A **rooted** phone with Android 6 or 7 and a 32-bit ARM version of Minecraft (`armeabi-v7a`).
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
4. Leave your world and open **Minecraft VR**. Choose your viewer and press **Start in VR**. Allow root.
5. Put the phone in the headset. Menus hang in front of you; move in them with the stick or D-pad.

It is also listed as a VR app in OpenCardboardLink.

| | Joy-Cons | Gamepad |
| --- | --- | --- |
| Aim | point the right Joy-Con | look |
| Break, attack | ZR, or swing the right Joy-Con | right trigger |
| Place, use | ZL | left trigger |
| Hotbar | L and R | shoulder buttons |
| Walk | left stick | left stick |
| Turn | right stick, in steps of 45 degrees or smoothly | the same |
| Jump, and others | A, B, X, Y as in the game's controller settings | the same |
| Pause | + | Start |
| Point the Joy-Con ahead again | Capture | |
| Leave | Home | Home |

## Not like QuestCraft

QuestCraft runs Minecraft Java with the Vivecraft mod, which knows VR. Here the game does not know that it is in VR:

- You turn your head and hands, but do not lean or reach: phones and Joy-Cons only measure rotation.
- There is one hand, the game's own. It moves with where you aim.
- No room-scale walking, physical crouching, drawing a bow with two hands or teleporting.
- The controller's crosshair follows your aim with a small delay. The view itself does not wait for it.

## Problems

`adb logcat -s MinecraftVR` shows what the app, its helper and the part inside the game say.

- **"VR did not start in it"**: Android did not load the library. The log of `adb logcat | grep -i -E "linker|minecraftpe|avc"` tells why.
- **Two pictures, but the head does nothing**: look for `Head tracking with` in the log.
- **`World not found` while you are in a world**: this version's shaders are different. Please report the version and that line.
- **You look one way and the crosshair stays**: press any button. After a menu, aiming starts with the next press.
- **Slow**: lower Sharpness, and Minecraft's render distance. Everything is drawn twice.
- Starting Minecraft from its own icon is always without VR.

## What is tested

| Part | State |
| --- | --- |
| Two eyes, lens correction, menus on a panel, head turned against the game | Tested on a PC with Mesa, OpenGL ES 2 and 3, and a stand-in for the game |
| Finding the camera, aiming with the virtual stick | Unit tests with simulated games of different speeds |
| Reading Joy-Cons and gamepads, buttons, swing | Unit tests. The Joy-Con code comes from OpenCardboardLink, where it works on a Note 4 |
| Loading into Minecraft, any version of it, speed, sensors, the virtual controller, root | **Not tried on a phone** |

Unit tests: `./gradlew testDebugUnitTest` in `android/`, and in `android/app/src/test/cpp/`:

```bash
cmake -S . -B build && cmake --build build && ctest --test-dir build --output-on-failure
```

How it works: [docs/HOW_IT_WORKS.md](docs/HOW_IT_WORKS.md). License: [MIT](LICENSE).
