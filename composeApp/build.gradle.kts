import org.jetbrains.compose.desktop.application.dsl.TargetFormat
import org.jetbrains.kotlin.gradle.dsl.JvmTarget
import java.security.MessageDigest
import java.util.HexFormat

plugins {
    id("org.jetbrains.kotlin.multiplatform")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.compose")
    id("com.android.application")
}

val sqliteAndroidNatives by configurations.creating
val internalMpvBundle = providers.gradleProperty("mpvInternalTestBundle").orNull == "true"
val internalOutput = layout.buildDirectory.dir(
    providers.gradleProperty("internalPackageOutputDir").getOrElse("compose-internal")
)
// Keep real-device acceptance fixtures and NAS settings separate from an installed app.
val androidVerificationBuild = providers.gradleProperty("androidVerification").orNull == "true"
val emptyVerificationBuild = androidVerificationBuild && providers.gradleProperty("androidEmptyLibrary").orNull == "true"
val androidLibVlc = providers.gradleProperty("androidLibVlcAar").orNull?.let { location ->
    require(androidVerificationBuild && !emptyVerificationBuild) { "LibVLC requires the isolated Android verification build." }
    val aar = rootProject.file(location)
    require(aar.isFile) { "The pinned LibVLC 3.7.0 AAR is missing." }
    val digest = MessageDigest.getInstance("SHA-256")
    aar.inputStream().use { input ->
        val bytes = ByteArray(64 * 1024)
        while (true) {
            val count = input.read(bytes)
            if (count < 0) break
            digest.update(bytes, 0, count)
        }
    }
    val actual = HexFormat.of().formatHex(digest.digest())
    require(actual == "963a121dcc2059d9bd836e1d3d609358d3aa74da42f1d6163a9830765f197af0") {
        "LibVLC 3.7.0 AAR SHA-256 mismatch."
    }
    aar
}
val mpvResources = if (internalMpvBundle) layout.buildDirectory.dir("internalMpvResources").get().asFile
    else layout.projectDirectory.dir("src/desktopMain/appResources").asFile
// Gate Windows packaging without executing any candidate runtime binary.
val verifyMpvBundle by tasks.registering(Exec::class) {
    onlyIf { System.getProperty("os.name").startsWith("Windows", ignoreCase = true) }
    commandLine("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "RemoteSigned", "-File",
        rootProject.file("scripts/Test-MpvBundle.ps1").absolutePath,
        "-BundleDirectory", mpvResources.resolve("common/mpv").absolutePath)
    if (internalMpvBundle) args("-AllowInternalTest")
}
tasks.matching { it.name == "prepareAppResources" }.configureEach { dependsOn(verifyMpvBundle) }
tasks.matching { it.name == "desktopTest" }.configureEach {
    inputs.property("mpvTestExecutable", providers.environmentVariable("FRAMEFLOW_TEST_MPV").orElse(""))
    inputs.property("ffmpegTestExecutable", providers.environmentVariable("FRAMEFLOW_TEST_FFMPEG").orElse(""))
    val liveNasSource = providers.environmentVariable("FRAMEFLOW_TEST_NAS_SOURCE").orElse("")
    val historyEvaluation = providers.environmentVariable("FRAMEFLOW_EVALUATE_HISTORY").orElse("")
    val migrationSnapshot = providers.environmentVariable("FRAMEFLOW_TEST_MIGRATION_DB").orElse("")
    inputs.property("liveNasEnabled", liveNasSource.map { it.isNotEmpty() })
    inputs.property("historyEvaluationEnabled", historyEvaluation.map { it.isNotEmpty() })
    inputs.property("migrationSnapshotEnabled", migrationSnapshot.map { it.isNotEmpty() })
    outputs.upToDateWhen { liveNasSource.get().isEmpty() && historyEvaluation.get().isEmpty() && migrationSnapshot.get().isEmpty() }
}
dependencies {
    sqliteAndroidNatives("org.xerial:sqlite-jdbc:3.53.4.0:natives-android") { isTransitive = false }
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
}
abstract class SqliteNativeSync : Sync() {
    @get:OutputDirectory abstract val nativeOutput: DirectoryProperty
    init { into(nativeOutput) }
}
val unpackSqliteAndroid by tasks.registering(SqliteNativeSync::class) {
    from(sqliteAndroidNatives.incoming.artifacts.artifactFiles.elements.map { entries -> entries.map { zipTree(it.asFile) } })
    include("org/sqlite/native/Linux-Android/**/*.so")
    eachFile {
        val architecture = relativePath.segments[4]
        val abi = when (architecture) { "aarch64" -> "arm64-v8a"; "arm" -> "armeabi-v7a"; else -> architecture }
        path = "$abi/$name"
    }
    includeEmptyDirs = false
    nativeOutput.set(layout.buildDirectory.dir("generated/sqliteJni"))
}
androidComponents.onVariants { variant ->
    variant.sources.jniLibs?.addGeneratedSourceDirectory(unpackSqliteAndroid, SqliteNativeSync::nativeOutput)
}

kotlin {
    androidTarget {
        compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
    }

    jvm("desktop") {
        compilerOptions.jvmTarget.set(JvmTarget.JVM_17)
    }

    sourceSets {
        commonMain.dependencies {
            implementation(compose.runtime)
            implementation(compose.foundation)
            implementation(compose.material3)
            implementation(compose.ui)
            implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }

        val jvmSharedMain by creating {
            dependsOn(commonMain.get())
            dependencies {
                implementation("eu.agno3.jcifs:jcifs-ng:2.1.10")
                implementation("org.slf4j:slf4j-simple:2.0.17")
                implementation("org.xerial:sqlite-jdbc:3.53.4.0")
            }
        }

        val androidMain by getting {
            dependsOn(jvmSharedMain)
            kotlin.srcDir(if (androidLibVlc == null) "src/androidMedia3/kotlin" else "src/androidLibVlc/kotlin")
            dependencies {
                implementation("androidx.activity:activity-compose:1.10.1")
                implementation("androidx.core:core-ktx:1.16.0")
                implementation("androidx.media3:media3-exoplayer:1.8.0")
                implementation("androidx.media3:media3-ui:1.8.0")
                implementation("androidx.media3:media3-session:1.8.0")
                implementation("androidx.work:work-runtime-ktx:2.10.1")
                if (androidLibVlc != null) implementation(files(androidLibVlc))
            }
        }
        val desktopMain by getting {
            dependsOn(jvmSharedMain)
            dependencies {
                implementation(compose.desktop.currentOs)
                implementation("net.java.dev.jna:jna-platform:5.17.0")
                implementation("uk.co.caprica:vlcj:4.11.0")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
            }
        }
        val androidInstrumentedTest by getting {
            dependencies {
                implementation("androidx.test:runner:1.6.2")
                implementation("androidx.test.ext:junit:1.2.1")
            }
        }
    }
}

android {
    namespace = "jp.local.smbvideo"
    compileSdk = 35
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    defaultConfig {
        applicationId = when {
            androidLibVlc != null -> "jp.local.smbvideo.verification.vlc"
            emptyVerificationBuild -> "jp.local.smbvideo.verification.empty"
            androidVerificationBuild -> "jp.local.smbvideo.verification"
            else -> "jp.local.smbvideo"
        }
        manifestPlaceholders["appLabel"] = when {
            androidLibVlc != null -> "SMB Video LibVLC 検証"
            androidVerificationBuild -> "SMB Video 検証"
            else -> "SMB Video Library"
        }
        minSdk = 26
        targetSdk = 35
        versionCode = 40
        versionName = "0.3.37"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    packaging {
        resources.excludes += "/META-INF/{AL2.0,LGPL2.1}"
        resources.excludes += "/org/sqlite/native/**"
    }

    lint {
        // API 35環境との互換性を保つため、API 36必須の最新版候補は意図的に保留する。
        disable += setOf("AndroidGradlePluginVersion", "GradleDependency")
    }
}

compose.desktop {
    application {
        mainClass = "jp.local.smbvideo.DesktopMainKt"
        // Keep popup menus above the native video surface when the player overlaps them.
        jvmArgs += listOf("-Dfile.encoding=UTF-8", "-Djna.encoding=UTF-8", "-Dcompose.layers.type=WINDOW")
        if (internalMpvBundle) jvmArgs += "-Dframeflow.internalBundle=true"
        nativeDistributions {
            if (internalMpvBundle) outputBaseDir.set(internalOutput)
            // A reviewed mpv distribution can be placed under
            // src/desktopMain/appResources/common/mpv without changing application code.
            appResourcesRootDir.set(mpvResources)
            // jdeps/suggestRuntimeModules: SQLite, jcifs authentication and JNA use these at runtime.
            modules("java.instrument", "java.naming", "java.prefs", "java.security.jgss", "java.sql", "jdk.httpserver", "jdk.unsupported", "jdk.charsets")
            targetFormats(TargetFormat.Msi, TargetFormat.Exe)
            packageName = "SMB Video Library"
            packageVersion = "0.4.76"
            windows.menuGroup = "SMB Video Library"
            windows.upgradeUuid = "9564A9A7-5BA4-4B43-B869-F77753C4CE7B"
        }
    }
}

// Opt in explicitly because these checks open and move a real desktop window.
if (internalMpvBundle && System.getProperty("os.name").startsWith("Windows")) {
    tasks.register<Exec>("windowsGuiTest") {
        group = "verification"
        description = "Test the packaged library menu, window controls and silent mpv playback."
        dependsOn("createDistributable")
        commandLine("powershell.exe", "-NoProfile", "-NonInteractive", "-ExecutionPolicy", "RemoteSigned",
            "-File", rootProject.file("scripts/Test-WindowsFloatingControls.ps1").absolutePath,
            "-JavaHome", System.getProperty("java.home"),
            "-AppDirectory", internalOutput.get().dir("main/app/SMB Video Library").asFile.absolutePath,
            "-WithVideo")
    }
}
