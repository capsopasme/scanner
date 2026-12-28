import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = ScannerBuild.javaVersion
    targetCompatibility = ScannerBuild.javaVersion
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_21
        allWarningsAsErrors = true
    }
}

dependencies {
    testImplementation(library("junit"))
    testImplementation(library("truth"))
}
