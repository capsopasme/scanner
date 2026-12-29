import com.capsopasme.scanner.buildlogic.CheckPermissionsTask

plugins {
    id("scanner.android-application")
    id("scanner.compose")
    id("scanner.hilt")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// CI provides these from repository secrets. Without them, release builds are signed with the debug key.
val keystore = providers.environmentVariable("SIGNING_KEYSTORE_FILE").filter { it.isNotBlank() }

android {
    namespace = "com.capsopasme.scanner"

    defaultConfig {
        applicationId = "com.capsopasme.scanner"
        versionCode = providers.environmentVariable("VERSION_CODE").map(String::toInt).getOrElse(1)
        versionName = "0.6.0"
    }

    androidResources {
        // Lists both languages under Settings > Apps > Language.
        generateLocaleConfig = true
        localeFilters += setOf("en", "zh")
    }

    signingConfigs {
        if (keystore.isPresent) {
            create("release") {
                storeFile = file(keystore.get())
                storePassword = providers.environmentVariable("SIGNING_KEYSTORE_PASSWORD").get()
                keyAlias = providers.environmentVariable("SIGNING_KEY_ALIAS").get()
                keyPassword = providers.environmentVariable("SIGNING_KEY_PASSWORD").get()
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            // x86_64 is there for emulators only.
            ndk.abiFilters += setOf("arm64-v8a", "x86_64")
        }
        release {
            ndk.abiFilters += "arm64-v8a"
            // Lets CI try the shrunk build on an emulator. Never set for the APK that is handed out.
            providers.gradleProperty("scanner.emulatorAbi").orNull?.let { ndk.abiFilters += it }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }

    packaging {
        // Compressed libraries make the download less than half the size.
        jniLibs.useLegacyPackaging = true
        resources.excludes += setOf("META-INF/*.version", "META-INF/{AL2.0,LGPL2.1}", "DebugProbesKt.bin", "kotlin/**")
    }
}

androidComponents {
    onVariants(selector().withBuildType("release")) { variant ->
        val check = tasks.register<CheckPermissionsTask>("checkReleasePermissions") {
            manifest = variant.artifacts.get(com.android.build.api.artifact.SingleArtifact.MERGED_MANIFEST)
            allowed = setOf(
                "android.permission.CAMERA",
                // Declared by androidx.core for the app's own use; it gives access to nothing.
                "com.capsopasme.scanner.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION",
            )
        }
        tasks.named("check") { dependsOn(check) }
        tasks.matching { it.name == "assembleRelease" }.configureEach { dependsOn(check) }
    }
}

dependencies {
    implementation(projects.core.data)
    implementation(projects.core.ui)
    implementation(projects.feature.editor)
    implementation(projects.feature.library)
    implementation(projects.feature.reader)
    implementation(projects.feature.scan)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.navigation3)
    implementation(libs.androidx.navigation3.ui)
    implementation(libs.kotlinx.coroutines.android)
    implementation(libs.kotlinx.serialization.core)

    testImplementation(libs.junit)
    testImplementation(libs.truth)

    debugImplementation(libs.compose.ui.test.manifest)
    constraints {
        // The test libraries need these, and may not have others than the app they test.
        debugImplementation(libs.androidx.concurrent.futures.ktx)
        debugImplementation(libs.androidx.concurrent.futures)
        debugImplementation(libs.error.prone.annotations)
    }
    androidTestImplementation(libs.androidx.exifinterface)
    androidTestImplementation(libs.androidx.test.core)
    androidTestImplementation(libs.androidx.test.junit)
    androidTestImplementation(libs.androidx.test.rules)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.compose.ui.test.accessibility)
    androidTestImplementation(libs.compose.ui.test.junit4)
    androidTestImplementation(libs.truth)
}
