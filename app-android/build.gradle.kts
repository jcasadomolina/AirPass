import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}
dependencies {
    implementation(project(":shared"))
    implementation(project(":core"))

    implementation(libs.androidx.activity.compose)
    implementation(libs.compose.foundation)
    implementation(libs.compose.material3)
    implementation(libs.playServices.codeScanner)

    implementation(libs.compose.uiToolingPreview)
    debugImplementation(libs.compose.uiTooling)

    androidTestImplementation(libs.androidx.testRunner)
    androidTestImplementation(libs.androidx.testExt.junit)
    androidTestImplementation(libs.kotlin.testJunit)
}

android {
    namespace = "com.jcasadomolina.airpass"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.jcasadomolina.airpass"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = 1
        versionName = "1.0.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }
    // Los tests en el móvil usan el mismo corpus de ficheros que los de core.
    sourceSets {
        getByName("androidTest") {
            assets.directories.add("../core/src/test/resources")
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
    // La firma de las versiones publicadas. El almacén de claves y sus contraseñas se leen de local.properties, que
    // no se sube al repositorio; sin ellos, el APK release sale sin firmar.
    val firma = Properties().apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
    signingConfigs {
        create("publicacion") {
            storeFile = firma.getProperty("airpass.firma.almacen")?.let { file(it) }
            storePassword = firma.getProperty("airpass.firma.contrasena")
            keyAlias = firma.getProperty("airpass.firma.alias")
            keyPassword = firma.getProperty("airpass.firma.contrasena")
        }
    }
    buildTypes {
        release {
            signingConfig = signingConfigs.getByName("publicacion").takeIf { it.storeFile != null }
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
}