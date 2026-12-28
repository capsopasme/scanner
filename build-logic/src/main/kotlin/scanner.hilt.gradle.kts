plugins {
    id("com.google.devtools.ksp")
    id("com.google.dagger.hilt.android")
}

dependencies {
    "implementation"(library("hilt-android"))
    "ksp"(library("hilt-compiler"))
}
