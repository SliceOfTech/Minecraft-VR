# Rules for agents

- Read README.md and docs/HOW_IT_WORKS.md first.
- Never add code, shaders, textures, sounds or other files of Minecraft, and never bypass its purchase check or sign-in.
- Baseline: Android 6 (API 23), 32-bit ARM, Galaxy Note 4. Without root comes first (the maintainer's wish); the way with root stays. targetSdk stays 23.
- No emulator. The maintainer builds the APK in Android Studio. Run both sets of unit tests that README.md names.
- Say plainly what has not run on a phone, and keep "What is tested" in README.md true.
- Code that runs in the game must not log, wait or allocate for each draw call.
- `Motion.kt`, `JoyConRadio.kt` and `Viewer.kt` come from OpenCardboardLink's Android client. Fix problems in both.
- Android plugin 8.13.2 goes with Gradle 9.5.1. Gradle 9.6 breaks it, and Android Studio's sync of the C++ part fails with older plugins on Gradle 9. A build on the command line does not show the latter. OpenCardboardLink has no C++, so its versions do not fit here.
