plugins {
    id("scanner.android-library")
    id("scanner.hilt")
}

android {
    sourceSets {
        // The same pipeline tests run on a device and, given a desktop build of OpenCV, on the host.
        // See docs/testing.md.
        getByName("test").kotlin.directories.add("src/sharedTest/kotlin")
        getByName("androidTest").kotlin.directories.add("src/sharedTest/kotlin")
    }
    // ExifInterface only touches the platform for logging here.
    testOptions.unitTests.isReturnDefaultValues = true
    testOptions.unitTests.all { test ->
        providers.environmentVariable("OPENCV_DESKTOP_LIB").orNull?.let { test.systemProperty("opencv.desktop.lib", it) }
    }
}

dependencies {
    api(projects.core.model)
    implementation(libs.opencv)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.exifinterface)
    implementation(libs.kotlinx.coroutines.android)

    testImplementation(libs.kotlinx.coroutines.test)
    androidTestImplementation(libs.truth)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.kotlinx.coroutines.test)
}
