import java.time.Duration
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.library")
}

android {
    // :core:vision -> com.capsopasme.scanner.core.vision
    namespace = "com.capsopasme.scanner" + path.replace(':', '.')
    compileSdk {
        version = release(ScannerBuild.COMPILE_SDK) { minorApiLevel = ScannerBuild.COMPILE_SDK_MINOR }
    }
    defaultConfig {
        minSdk = ScannerBuild.MIN_SDK
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    compileOptions {
        sourceCompatibility = ScannerBuild.javaVersion
        targetCompatibility = ScannerBuild.javaVersion
    }
    testOptions {
        targetSdk = ScannerBuild.TARGET_SDK
        unitTests.isIncludeAndroidResources = true
        unitTests.all {
            it.maxHeapSize = "2g"
            // A test that hangs should fail here, not block CI until its own limit.
            it.timeout = Duration.ofMinutes(5)
        }
    }
    lint {
        warningsAsErrors = true
        abortOnError = true
        checkDependencies = false
        // Versions are pinned on purpose and reviewed together; a new release must not break the build.
        disable += setOf("GradleDependency", "AndroidGradlePluginVersion", "NewerVersionAvailable", "OldTargetApi")
    }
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
