plugins {
    id("scanner.android-library")
    id("scanner.compose")
}

dependencies {
    implementation(projects.core.model)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
}
