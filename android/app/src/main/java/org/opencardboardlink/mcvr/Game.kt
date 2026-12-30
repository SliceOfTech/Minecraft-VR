package org.opencardboardlink.mcvr

/** Which versions of the game can be shown in VR. No Android dependencies, so it is unit tested. */
object Game {
    const val PACKAGE = "com.mojang.minecraftpe"
    /** Read by Android when it starts the game. Names of properties have at most 31 letters before Android 8. */
    const val PROPERTY = "wrap.$PACKAGE"
    private const val LONGEST_PROPERTY = 91

    enum class Fit { GOOD, NO_CONTROLLERS, NEW_RENDERER, UNKNOWN }

    fun fit(version: String?): Fit {
        val numbers = version?.let { Regex("^(\\d+)\\.(\\d+)(?:\\.(\\d+))?").find(it) }?.groupValues?.drop(1)
            ?.map { if (it.isEmpty()) 0 else it.toIntOrNull() ?: return Fit.UNKNOWN } ?: return Fit.UNKNOWN
        fun before(major: Int, minor: Int, patch: Int) =
            compareValuesBy(numbers, listOf(major, minor, patch), { it[0] }, { it[1] }, { it[2] }) < 0
        return when {
            before(0, 12, 1) -> Fit.NO_CONTROLLERS
            before(1, 18, 30) -> Fit.GOOD
            else -> Fit.NEW_RENDERER // RenderDragon, whose shaders have other matrices
        }
    }

    fun explain(fit: Fit, version: String?) = when (fit) {
        Fit.GOOD -> "Minecraft $version is installed."
        Fit.NO_CONTROLLERS -> "Minecraft $version is too old: controllers work since 0.12.1."
        Fit.NEW_RENDERER -> "Minecraft $version is too new: it draws in another way since 1.18.30. Install an older version that you own."
        Fit.UNKNOWN -> "Minecraft has an unknown version: $version."
    }

    /** What makes Android load [library] into the game, or null if the path is too long or unusual. */
    fun preload(library: String) = "LD_PRELOAD=$library"
        .takeIf { it.length <= LONGEST_PROPERTY && Regex("[A-Za-z0-9/._=-]+").matches(library) }
}
