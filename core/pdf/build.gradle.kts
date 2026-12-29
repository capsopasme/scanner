plugins {
    id("scanner.jvm-library")
}

dependencies {
    api(projects.core.model)

    testImplementation(libs.pdfbox)
}
