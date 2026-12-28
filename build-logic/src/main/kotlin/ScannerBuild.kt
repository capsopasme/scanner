import org.gradle.api.JavaVersion
import org.gradle.api.Project
import org.gradle.api.artifacts.MinimalExternalModuleDependency
import org.gradle.api.artifacts.VersionCatalogsExtension
import org.gradle.api.provider.Provider
import org.gradle.kotlin.dsl.getByType

/** Values every Android module shares. */
object ScannerBuild {
    const val COMPILE_SDK = 37
    const val COMPILE_SDK_MINOR = 2
    const val TARGET_SDK = 37

    /** From API 29 up, saving and sharing files needs no storage permission. */
    const val MIN_SDK = 29

    /** Newest platform image Robolectric can run. */
    const val HOST_TEST_SDK = 36

    val javaVersion = JavaVersion.VERSION_21
}

/** Looks a library up in the version catalog, which precompiled scripts cannot reach through `libs`. */
fun Project.library(alias: String): Provider<MinimalExternalModuleDependency> =
    extensions.getByType<VersionCatalogsExtension>().named("libs").findLibrary(alias).get()
