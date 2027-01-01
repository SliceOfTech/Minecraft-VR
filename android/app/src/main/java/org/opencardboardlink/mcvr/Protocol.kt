package org.opencardboardlink.mcvr

import java.io.File

/** The helper listens here, on this phone only. Also in platform_android.cpp. */
const val PORT = 38918
const val FROM_GAME = "G"
const val FROM_APP = "A"

/** What the helper is started with. No Android dependencies, so it is unit tested. */
class Options(
              /** Tells this helper from one that is still ending. */
              val session: String, val component: String, val gameUid: Int, val appUid: Int, val libraries: String,
              /** Where the installed game's own libraries are. */
              val gameLibraries: String,
              /** Degrees of one turn with the stick, or 0 to turn smoothly. */
              val snap: Int, val swing: Boolean, val leftHanded: Boolean,
              /** Passed on to the game's process, each "name=value". */
              val settings: List<String>) {
    fun arguments() = listOf(session, component, "$gameUid", "$appUid", libraries, gameLibraries, "$snap", "$swing", "$leftHanded") + settings

    companion object {
        fun parse(arguments: Array<String>) = Options(arguments[0], arguments[1], arguments[2].toInt(), arguments[3].toInt(), arguments[4],
            arguments[5], arguments[6].toInt(), arguments[7].toBoolean(), arguments[8].toBoolean(), arguments.drop(9))

        /** For a shell. */
        fun quote(text: String) = "'" + text.replace("'", "'\\''") + "'"
    }
}

/** The user ID of the app on this phone that has connected from [clientPort], or -1. */
internal fun uidOf(clientPort: Int): Int {
    val local = String.format(":%04X", clientPort)
    val remote = String.format(":%04X", PORT)
    for (path in listOf("/proc/net/tcp", "/proc/net/tcp6")) for (line in File(path).readLines()) {
        val f = line.trim().split(Regex("\\s+"))
        if (f.size > 7 && f[1].endsWith(local) && f[2].endsWith(remote)) return f[7].toInt()
    }
    return -1
}
