// Draws screens on the host with Robolectric, so their look can be checked without a phone.
// Pictures land in build/outputs/screenshots.

extensions.configure<com.android.build.api.dsl.LibraryExtension> {
    testOptions.unitTests.all {
        it.systemProperty("robolectric.graphicsMode", "NATIVE")
        it.systemProperty("robolectric.pixelCopyRenderMode", "hardware")
        it.systemProperty("roborazzi.test.record", "true")
        it.systemProperty("roborazzi.output.dir", layout.buildDirectory.dir("outputs/screenshots").get().asFile.path)
    }
}

dependencies {
    "testImplementation"(library("robolectric"))
    "testImplementation"(library("roborazzi"))
    "testImplementation"(library("roborazzi-compose"))
    "testImplementation"(library("compose-ui-test-junit4"))
    "testImplementation"(library("androidx-test-junit"))
    "testImplementation"(library("kotlinx-coroutines-test"))
    "debugImplementation"(library("compose-ui-test-manifest"))
}
