# How it works

## Why this way

Minecraft Bedrock is compiled code without a mod interface, so there is nothing like Vivecraft for it. Three ways were considered:

| Way | Why (not) |
| --- | --- |
| Change functions inside the game | The addresses differ in each version, and each would need work of its own |
| Load the game's library in an app of ours, as BlockLauncher does | Its purchase check and sign-in belong to its own app and would have to be replaced |
| **Stand between the game and OpenGL** | Works with many versions, as their shaders use the same names. The game stays as it is |

QuestCraft's way, Minecraft Java with Vivecraft, does not fit a Note 4: its launcher needs Android 10 and a 64-bit system, and it plays
Minecraft 1.19.2 and later.

## Loading

`Helper.kt` runs as root. It sets Android's property `wrap.com.mojang.minecraftpe` to `LD_PRELOAD=…/libmcvr.so` and starts the game. Android
starts a process with such a property through a shell, and its linker puts the preloaded library before all others. The property is
cleared once the game has started. A property holds 91 letters, which limits this to Android versions with short app folders (6 and 7).

## Two eyes (`hook.cpp`, `stereo.h`)

`libmcvr.so` has functions with the names of OpenGL ES and EGL. Calls that do not come from `libminecraftpe.so` go straight on.

- The game draws into a texture in place of the screen, with both eyes side by side. `eglSwapBuffers` shows it through the lens correction.
- Each draw call to the screen is done once for each eye. The shaders get their place from `WORLDVIEWPROJ`, or from `WORLDVIEW` and `PROJ`.
  Only the first and the last are changed.
- The last row of the matrix tells perspective (the world) from flat drawing (menus). For the world, the projection is split
  off, and the eye's own projection, the eye's offset and the turn from the game's view to the head's are put in its place.
  Menus go on a panel in front of the world.
- One matrix cannot tell a small flat item from a narrower field of view, so the field of view is the one most draw calls have (`LensFinder`).

## Looking and aiming (`follow.h`)

The camera's rotation is the most common one among the draw calls (`CameraFinder`). The world is then drawn as the head sees it,
whatever the game's camera does. So the head has no delay, and the game's camera is free to follow the aim: the Joy-Con, or else the head.

`Follower` steers the game's camera like a player with a stick. It learns the game's speed and dead zone. If the game does not turn
for 0.7 seconds a menu must be open: it lets go, and tries again after the next button.

## Controllers (`Helper.kt`, `Gamepads.kt`, `Mixer.kt`, `Motion.kt`)

The helper takes all controllers for itself and makes an Xbox 360 controller with `/dev/uinput`, the only one the game sees.
Its right stick is `Follower`'s. Joy-Cons are read through their raw device, as in OpenCardboardLink, whose code this is. Up to Android 11
only an app can send them the command that switches motion on, so `HelperService` stays connected and does that.

The helper listens on `127.0.0.1:38918` and accepts only the user IDs of the game and of this app. Lines of text:

| From, to | Line | Meaning |
| --- | --- | --- |
| both to helper | `G` or `A` | First line: the game's side, or the app |
| helper to game | `S name=value` | A setting of `config.h` |
| | `T angle` | Turn the user, in radians, to the right |
| | `A yaw pitch`, `A` | The controller points there; it is gone |
| | `C`, `B` | Point the controller ahead; a button was pressed |
| game to helper | `L x y on` | The stick that aims, up is positive, and whether the game can be turned now |
| helper to app | `V session`, `S text`, `Q` | Which helper this is; a message; the end |
| | `H controller hex` | A command for a Joy-Con |

## What to check first on a phone

1. The log says `Drawing for two eyes` and `Head tracking with`.
2. The line every 10 seconds: `World found` in a world, and few `guessed`.
3. The head turns the world the right way, also with the phone the other way round.
4. The crosshair settles where you aim and does not swing. If it does, `GAIN` in `follow.h` is too high for the game's delay.
5. Pictures a second. Two draw calls for each one of the game's may be too much for the processor.
