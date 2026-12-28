import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application")
}

android {
    compileSdk {
        version = release(ScannerBuild.COMPILE_SDK) { minorApiLevel = ScannerBuild.COMPILE_SDK_MINOR }
    }
    defaultConfig {
        minSdk = ScannerBuild.MIN_SDK
        targetSdk = ScannerBuild.TARGET_SDK
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = ScannerBuild.javaVersion
        targetCompatibility = ScannerBuild.javaVersion
    }
    lint {
        warningsAsErrors = true
        abortOnError = true
        // Versions are pinned on purpose and reviewed together; a new release must not break the build.
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable", "OldTargetApi")
        // The app is made for arm64 phones; Chromebooks are not a target.
        disable += "ChromeOsAbiSupport"
    }
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_21
        allWarningsAsErrors = true
    }
}
