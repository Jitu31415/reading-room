package app.readingroom.ui.theme

/**
 * The web app's CSS variables, as plain data so both Compose (Theme.kt) and the HTML shown in
 * WebViews (ArticleHtml) are driven by the same values. Colours are 0xAARRGGBB.
 */
data class Tokens(
    val name: String,
    val dark: Boolean,
    val bg: Long,
    val surface: Long,
    val fg: Long,
    val muted: Long,
    val rule: Long,
    val card: Long,
    val accent: Long,
    val ok: Long = 0xFF2F9E6F,
    val err: Long = 0xFFC0392B,
) {
    fun hex(argb: Long): String = "#%06X".format(argb and 0xFFFFFF)
}

object Themes {
    val Light = Tokens("light", false, 0xFFFBFAF6, 0xFFFFFFFF, 0xFF1F1D1A, 0xFF6F6A60, 0xFFE4DFD3, 0xFFF1EDE2, 0xFFA3411C)
    val Sepia = Tokens("sepia", false, 0xFFF3EAD6, 0xFFF8F0DD, 0xFF3B2F20, 0xFF7A6A52, 0xFFDCCDAE, 0xFFEADFC4, 0xFF8A4B12)
    val Dark = Tokens("dark", true, 0xFF151412, 0xFF1D1B18, 0xFFE9E5DC, 0xFF9B958A, 0xFF2C2A26, 0xFF24221F, 0xFFE7A35F)

    /** [name] is the saved preference: "system" follows the device's dark-mode setting. */
    fun resolve(name: String, systemDark: Boolean): Tokens = when (name) {
        "light" -> Light
        "sepia" -> Sepia
        "dark" -> Dark
        else -> if (systemDark) Dark else Light
    }
}
