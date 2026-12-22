plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    id("org.jetbrains.compose")
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

tasks.withType<JavaCompile>().configureEach {
    sourceCompatibility = "17"
    targetCompatibility = "17"
}

dependencies {
    implementation(project(":core"))
    implementation(compose.desktop.currentOs)
    implementation(compose.material3)
    implementation(compose.materialIconsExtended)
    implementation(libs.serialization.json)
    implementation(libs.coroutines.core)
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-swing:1.10.2")
    implementation(libs.okhttp)
    testImplementation(libs.junit)
}

tasks.test {
    if (providers.gradleProperty("cleanpveHeadless").orNull == "true") {
        systemProperty("java.awt.headless", "true")
    }
}

compose.desktop {
    application {
        mainClass = "dev.pvesimple.MainKt"
        nativeDistributions {
            targetFormats(
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Dmg,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Msi,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Exe,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Deb,
                org.jetbrains.compose.desktop.application.dsl.TargetFormat.Rpm,
            )
            packageName = "CleanPVE"
            packageVersion = "1.1.0"
            description = "Clean Proxmox VE cluster manager, monitor, and alerts"
            vendor = "CleanPVE"
            macOS {
                bundleID = "dev.cleanpve.app"
            }
            windows {
                menuGroup = "CleanPVE"
                upgradeUuid = "8f3c2a10-6b44-4d2e-9c1a-7e5b0d4a91c2"
            }
            linux {
                // Debian and RPM package names stay lowercase; the menu entry is CleanPVE.
                packageName = "cleanpve"
                shortcut = true
                menuGroup = "System"
                appCategory = "admin"
                appRelease = "1"
                // jpackage writes Maintainer as "<vendor> <debMaintainer>", so this is the email only.
                debMaintainer = "cleanpve@users.noreply.github.com"
                rpmLicenseType = "Proprietary"
                iconFile.set(project.file("src/main/resources/cleanpve.png"))
            }
        }
    }
}
