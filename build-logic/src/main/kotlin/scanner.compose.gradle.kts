plugins {
    id("org.jetbrains.kotlin.plugin.compose")
}

dependencies {
    val bom = platform(library("compose-bom"))
    "implementation"(bom)
    "androidTestImplementation"(bom)
    "testImplementation"(bom)
    "implementation"(library("compose-ui"))
    "implementation"(library("compose-foundation"))
    "implementation"(library("compose-material3"))
    "implementation"(library("compose-ui-tooling-preview"))
    "debugImplementation"(library("compose-ui-tooling"))
}
