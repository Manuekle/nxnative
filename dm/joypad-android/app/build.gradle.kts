import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

// What the two apps share: the games' profiles, the numbers both are held to, and a font the developer supplies.
val joypad = rootDir.resolve("../joypad")

/** The iPhone app's version, from its project.yml: the two are released together. */
val padVersion = Regex("MARKETING_VERSION: \"([0-9.]+)\"").find(providers.fileContents(layout.projectDirectory.file(joypad.resolve("project.yml").path)).asText.get())!!.groupValues[1]

val signing = rootDir.resolve("signing.properties").takeIf { it.exists() }?.let { f -> Properties().apply { f.inputStream().use(::load) } }

android {
    namespace = "io.github.nxnative.pad"
    compileSdk = 37

    defaultConfig {
        applicationId = "io.github.nxnative.pad"
        minSdk = 26
        targetSdk = 37
        versionName = padVersion
        versionCode = padVersion.split(".").fold(0) { all, part -> all * 100 + part.toInt() }
    }
    signingConfigs {
        if (signing != null) create("release") {
            storeFile = rootDir.resolve(signing.getProperty("storeFile"))
            storePassword = signing.getProperty("storePassword")
            keyAlias = signing.getProperty("keyAlias")
            keyPassword = signing.getProperty("keyPassword")
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"))
            // Without a key of your own the release build is signed as a debug one: good for your own phone, not for a store
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true }
    testOptions {
        unitTests {
            isIncludeAndroidResources = true
            all {
                it.systemProperty("nxpad.vectors", joypad.resolve("profiles/vectors.json").path)
                it.systemProperty("nxpad.screens", layout.buildDirectory.dir("screens").get().asFile.path)
                it.systemProperty("robolectric.graphicsMode", "NATIVE")
                it.inputs.file(joypad.resolve("profiles/vectors.json"))
                it.maxHeapSize = "3g"
            }
        }
    }
}

/** games.json and the string catalog are one file for both apps, and so is Resources/Fonts (git ignores it: dm/joypad/README.md). */
abstract class SharedAssets : DefaultTask() {
    @get:InputFiles abstract val files: ConfigurableFileCollection
    @get:OutputDirectory abstract val out: DirectoryProperty

    @TaskAction fun copy() {
        val dir = out.get().asFile
        dir.deleteRecursively()
        dir.mkdirs()
        for (f in files) f.copyTo(dir.resolve(f.name))
    }
}

val sharedAssets = tasks.register<SharedAssets>("sharedAssets") {
    files.from(joypad.resolve("profiles/games.json"), joypad.resolve("Resources/Localizable.xcstrings"), fileTree(joypad.resolve("Resources/Fonts")) { include("*.otf", "*.ttf") })
}
androidComponents.onVariants { it.sources.assets?.addGeneratedSourceDirectory(sharedAssets, SharedAssets::out) }

dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.09.00"))
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.activity:activity-compose:1.13.1")
    implementation("androidx.camera:camera-camera2:1.7.0")
    implementation("androidx.camera:camera-lifecycle:1.7.0")
    implementation("androidx.camera:camera-view:1.7.0")
    implementation("com.google.zxing:core:3.6.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("androidx.test.espresso:espresso-core:3.7.0")   // the one ui-test brings does not know Android 16
    debugImplementation("androidx.compose.ui:ui-test-manifest")
}
