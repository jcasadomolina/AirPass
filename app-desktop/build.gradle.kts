import java.nio.file.Files
import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlinJvm)
    alias(libs.plugins.composeMultiplatform)
    alias(libs.plugins.composeCompiler)
}

dependencies {
    implementation(project(":shared"))
    implementation(project(":core"))

    implementation(compose.desktop.currentOs)
    implementation(libs.kotlinx.coroutinesSwing)
    implementation(libs.zxing.core)

    implementation(libs.compose.material3)
    implementation(libs.compose.uiToolingPreview)
}

compose.desktop {
    application {
        mainClass = "com.jcasadomolina.airpass.MainKt"

        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Deb)
            packageName = "com.jcasadomolina.airpass"
            packageVersion = "1.0.0"
            windows {
                iconFile.set(project.file("icono/airpass.ico"))
            }
        }
    }
}
// En Windows, el runtime que genera jlink trae carpetas de solo lectura y la siguiente createDistributable no puede
// borrarlas. Antes de empezar se les quita ese atributo.
tasks.matching { it.name == "createDistributable" }.configureEach {
    val binarios = project.layout.buildDirectory.dir("compose/binaries")
    doFirst {
        binarios.get().asFile.walkBottomUp().forEach {
            runCatching { Files.setAttribute(it.toPath(), "dos:readonly", false) }
        }
    }
}
