plugins {
    id("scanner.android-library")
    id("scanner.compose")
}

android {
    // Icons are shared by the feature modules through this one.
    resourcePrefix = "ic_"
}

dependencies {
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
}
