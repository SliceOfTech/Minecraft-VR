package org.opencardboardlink.mcvr

/** Picks the lines of Android's log that say why VR did not start. No Android dependencies, so it is unit tested. */
object StartLog {
    private const val MOST = 400
    // In the form of `logcat -v time`: date, time, level/tag(process): text. All of these have to do with starting.
    private val LINE = Regex("^\\S+ \\S+ [VDIWEFA]/(.+?)\\s*\\(\\s*\\d+\\): (.*)")
    private val WHOLE = setOf("MinecraftVR", "DEBUG", "linker", "libc", "AndroidRuntime")
    private val NAMED = Regex("minecraftpe|mcvr|libGLESvr", RegexOption.IGNORE_CASE)
    private val SYSTEM = setOf("ActivityManager", "Zygote", "auditd", "audit", "SELinux", "art", "dalvikvm", "WindowManager", "PackageManager")

    fun of(log: List<String>) = log.filter { line ->
        val match = LINE.find(line)
        if (match == null) false else match.groupValues[1].let { it in WHOLE || it in SYSTEM && NAMED.containsMatchIn(match.groupValues[2]) || "avc:" in line && NAMED.containsMatchIn(line) }
    }.takeLast(MOST)
}
