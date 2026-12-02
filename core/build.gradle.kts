plugins {
    alias(libs.plugins.kotlinJvm)
}

dependencies {
    testImplementation(libs.kotlin.test)
    implementation(project(":crypto"))
    // WebDAV necesita el método PROPFIND, que HttpURLConnection no admite ni en el escritorio ni en Android.
    implementation(libs.okhttp)
}