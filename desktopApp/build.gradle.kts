import org.jetbrains.compose.desktop.application.dsl.TargetFormat

plugins {
    alias(libs.plugins.kotlin.multiplatform)
    alias(libs.plugins.compose.multiplatform)
    alias(libs.plugins.compose.compiler)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvm {}
    sourceSets {
        jvmMain.dependencies {
            implementation(libs.bundles.compose)
            implementation(libs.coil.network.okhttp)
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.coroutines.swing)
            implementation(libs.kotlinx.collections.immutable)
            implementation(libs.kotlinx.serialization.json)
            implementation(libs.nicehttp)
            implementation("de.femtopedia.dex2jar:dex-translator:2.4.38")
            implementation("net.java.dev.jna:jna:5.15.0")
            implementation("net.java.dev.jna:jna-platform:5.15.0")
            implementation("net.sf.sevenzipjbinding:sevenzipjbinding:16.02-2.01")
            implementation("net.sf.sevenzipjbinding:sevenzipjbinding-all-platforms:16.02-2.01")
            implementation("com.squareup.okhttp3:okhttp-dnsoverhttps:5.3.2")
            implementation(compose.desktop.currentOs) {
                // compose.desktop.currentOs imports the wrong material 2, so we exclude it
                exclude(group = "org.jetbrains.compose.material", module = "material")
            }
            implementation(project(":shared"))
            implementation(project(":library"))
        }
    }
}

// java.lang.System::load has been called by org.jetbrains.skiko.LibraryLoader in an unnamed module
tasks.withType<JavaExec> {
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}

val bundleMpvRuntime by tasks.registering(Exec::class) {
    onlyIf { System.getProperty("os.name").lowercase().contains("win") }
    commandLine(
        "powershell",
        "-ExecutionPolicy", "Bypass",
        "-File", rootProject.file("scripts/bundle_libmpv.ps1").absolutePath,
    )
}

tasks.matching { it.name == "createDistributable" || it.name == "run" }.configureEach {
    dependsOn(bundleMpvRuntime)
}

compose.desktop {
    application {
        mainClass = "com.lagradost.cloudstream4.MainKt"
        jvmArgs += listOf(
            "-Xmx768m",
            "-XX:+UseG1GC",
            "-XX:MaxGCPauseMillis=100",
            "-XX:+UseStringDeduplication",
            "--enable-native-access=ALL-UNNAMED",
        )
        nativeDistributions {
            targetFormats(TargetFormat.Dmg, TargetFormat.Msi, TargetFormat.Exe, TargetFormat.Deb)
            packageName = "MicaReel"
            packageVersion = "1.0.0"
            description = "MicaReel — Windows 11 Fluent Media Player"
            vendor = "MicaReel"
            modules(
                "java.base",
                "java.desktop",
                "java.logging",
                "java.management",
                "java.naming",
                "java.net.http",
                "java.scripting",
                "java.sql",
                "java.xml",
                "jdk.charsets",
                "jdk.crypto.ec",
                "jdk.unsupported",
            )

            val iconsRoot = project.file("src/desktop-icons")
            macOS {
                // iconFile.set(iconsRoot.resolve("icon-mac.icns"))
            }
            windows {
                iconFile.set(iconsRoot.resolve("icon-windows.ico"))
                menuGroup = "MicaReel"
                shortcut = true
                dirChooser = true
                perUserInstall = true
                upgradeUuid = "8f3c6a2e-4b71-4e9c-9d1a-5c2b7e8a1042"
            }
            linux {
                iconFile.set(iconsRoot.resolve("icon-linux.png"))
            }
        }

        //buildTypes.release.proguard {
        //    configurationFiles.from(project.file("rules.pro"))
        //}
    }
}