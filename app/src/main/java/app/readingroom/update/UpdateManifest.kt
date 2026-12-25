package app.readingroom.update

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/** `update.json`, attached to every GitHub release next to the APK (written by the `buildUpdate` Gradle task). */
@Serializable
data class UpdateManifest(
    val versionCode: Int,
    val versionName: String,
    val size: Long,
    /** Lower-case hex SHA-256 of the APK. */
    val sha256: String,
    val notes: String = "",
) {
    fun isNewerThan(installedCode: Int): Boolean = versionCode > installedCode

    companion object {
        private const val MAX_APK_BYTES = 200L * 1024 * 1024
        private val HEX64 = Regex("^[0-9a-f]{64}$")
        private val json = Json { ignoreUnknownKeys = true }

        /** Throws [IllegalArgumentException] when the text is not a usable manifest. */
        fun parse(text: String): UpdateManifest {
            val m = json.decodeFromString<UpdateManifest>(text).let { it.copy(sha256 = it.sha256.lowercase()) }
            require(m.versionCode > 0 && m.versionName.isNotBlank()) { "update.json has no version" }
            require(m.size in 1..MAX_APK_BYTES) { "update.json has an invalid size" }
            require(HEX64.matches(m.sha256)) { "update.json has an invalid checksum" }
            return m
        }
    }
}
