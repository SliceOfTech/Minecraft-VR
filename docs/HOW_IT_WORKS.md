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

### Without root (`Apk.kt`, `Elf.kt`, `VrCopy.kt`)

The app copies the user's APK and changes three names in the list of libraries that `libminecraftpe.so` asks for. The new names are as
long as the old ones, so nothing else in the file changes:

| The game asks for | Now for | Which is |
| --- | --- | --- |
| `libGLESv2.so`, `libGLESv3.so` | `libGLESvr.so` | The VR, which asks for the real ones |
| `libEGL.so` | `libEGv.so` | Empty. Asks for `libGLESvr.so` and the real one |
| `libandroid.so` | `libandroiv.so` | The same |

Minecraft 1.1.5 does not name OpenGL ES at all. It looks each function up with `dlsym` over all of the system's libraries, which does not find ours, and
keeps the addresses in variables. `takePointers` in `hook.cpp` finds those variables by what is in them and puts ours there. For versions that ask
`eglGetProcAddress`, that function is ours too.

Android's linker looks for a function in the libraries that the game names before the ones that those name. So it finds ours
first, and the rest of OpenGL behind it. The copy is signed with a key from Android's key store (signature scheme 1, which Android 6
knows). The package name stays, as the game and its services depend on it, so the original has to be removed first.

`HelperService` then runs `Host.kt`, which does the helper's work in the app: it waits for the game's side and gives it the settings.
Until those come, the library passes everything on, so the copy opened by itself is the ordinary game.

### With root

`Helper.kt` runs as root. While the game is played, it exchanges the installed `libminecraftpe.so` for one with the same three changed names, and
puts our libraries beside it (`InPlace.kt`). The game's own file waits there as `libminecraftpe.so.original`, and is put back once the game has
ended. The APK is not touched, so its signature stays Mojang's. If the helper is killed, the exchanged file stays until the next
start with root. The game opened from its own icon is then still the ordinary one.

Before, this was done with `LD_PRELOAD` and Android's `wrap.` property. On a Galaxy Note 4 (SM-N910T, 6.0.1) Samsung's system calls
`setregid` in every process started that way, which an app may not do, and the game died before any of its code ran.

## Two eyes (`hook.cpp`, `stereo.h`)

`libGLESvr.so` has functions with the names of OpenGL ES and EGL. Calls that do not come from `libminecraftpe.so` go straight on.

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

## Controllers (`Gamepads.kt`, `Mixer.kt`)

`Mixer` makes one Xbox controller of all real ones. Its right stick is `Follower`'s.

**Without root** (`input_game.cpp`, `WindowPad.kt`, `Host.kt`): only the window in front gets controller events. The library has the function
`AInputQueue_getEvent`, with which the game asks for them. It keeps those of controllers and sends them to the app. What `Mixer` makes of them
comes back and is put into the game's window with Android's hidden `InputManager.injectInputEvent`, which needs no permission for a
process's own windows. These events carry a mark, so that they are not taken again, and the number of a real controller, so
that the game finds it. Joy-Cons only have buttons here, and the stick as a D-pad.

**With root** (`Helper.kt`, `Motion.kt`): the helper takes all controllers for itself and makes an Xbox 360 controller with `/dev/uinput`, the only one the game sees.
Joy-Cons are read through their raw device, as in OpenCardboardLink, whose code this is. Up to Android 11
only an app can send them the command that switches motion on, so `HelperService` stays connected and does that.

The helper, or `Host` in its place, listens on `127.0.0.1:38918` and accepts only the user IDs of the game and of this app. Lines of text:

| From, to | Line | Meaning |
| --- | --- | --- |
| both to helper | `G` or `A` | First line: the game's side, or the app |
| helper to game | `S name=value` | A setting of `config.h` |
| | `T angle` | Turn the user, in radians, to the right |
| | `A yaw pitch`, `A` | The controller points there; it is gone |
| | `C`, `B` | Point the controller ahead; a button was pressed |
| game to helper | `L x y on ahead` | The stick that aims, up is positive, whether the game can be turned now, and how far to the right of the game's view the user looks: walking is turned by that |
| only without root: to game | `I`, `D number` | Take the controllers' events; the number to give ours |
| | `E type code value …` | Changes of the one controller, as Linux numbers them |
| from game | `K device number key down` | A button: Linux's number and Android's |
| | `J device` and 12 values | X Y Z RZ RX RY HAT_X HAT_Y LTRIGGER RTRIGGER GAS BRAKE |
| helper to app | `V session`, `S text`, `Q` | Which helper this is; a message; the end |
| | `H controller hex` | A command for a Joy-Con |
| | `L`, `L text` | A new log of the start; a line of it |

## What to check first on a phone

1. The log says `Drawing for two eyes` and `Head tracking with`.
2. The line every 10 seconds: `World found` in a world, and few `guessed`.
3. The head turns the world the right way, also with the phone the other way round.
4. The crosshair settles where you aim and does not swing. If it does, `GAIN` in `follow.h` is too high for the game's delay.
5. Pictures a second. Two draw calls for each one of the game's may be too much for the processor.
