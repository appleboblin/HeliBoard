import com.android.build.api.variant.ApplicationVariant
import heliboard.manifest.EnglishModelManifest
import java.security.MessageDigest
import org.gradle.api.tasks.testing.Test

/**
 * Copies the Zhuyin data from the `zhuyin-engine` submodule into the app's
 * assets at build time. The tables are ~12 MB; keeping one copy in the engine
 * and generating `assets/zhuyin/` from it avoids committing them twice and
 * keeps the app's copy from drifting when the submodule is bumped. The engine
 * checkout is already required by `includeBuild` in `settings.gradle`.
 */
abstract class CopyZhuyinAssets : DefaultTask() {
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val dataDirectory: DirectoryProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val licenseFile: RegularFileProperty

    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val noticeFile: RegularFileProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun copyAssets() {
        val target = outputDirectory.get().asFile.resolve("zhuyin")
        target.deleteRecursively()
        target.mkdirs()
        // Every file in the engine's data/ is shipped: the two tables and the
        // data licences. The engine's LICENSE and NOTICE follow as well.
        dataDirectory.get().asFile.listFiles().orEmpty().forEach { source ->
            source.copyTo(File(target, source.name), overwrite = true)
        }
        licenseFile.get().asFile.copyTo(File(target, "ZHUYIN_ENGINE_LICENSE.txt"), overwrite = true)
        noticeFile.get().asFile.copyTo(File(target, "NOTICE"), overwrite = true)
    }
}

/**
 * Copies the English model files into the app's assets when `englishModel.dir`
 * or `ENGLISH_MODEL_DIR` points at keyboard-model's gguf directory. Each file
 * is checked against the sha256 list in `english-model-files.txt` first. With
 * no directory set, the generated assets stay empty and the model falls back.
 */
abstract class CopyEnglishModelAssets : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val manifestFile: RegularFileProperty

    @get:Optional
    @get:InputDirectory
    @get:PathSensitive(PathSensitivity.RELATIVE)
    abstract val modelDirectory: DirectoryProperty

    @get:OutputDirectory
    abstract val outputDirectory: DirectoryProperty

    @TaskAction
    fun copyAssets() {
        val output = outputDirectory.get().asFile
        val target = File(output, "english_model")
        target.deleteRecursively()
        if (!output.exists() && !output.mkdirs()) {
            throw GradleException("could not create English model assets directory $output")
        }
        val directory = modelDirectory.orNull?.asFile ?: return
        if (!target.mkdirs()) {
            throw GradleException("could not create English model assets directory $target")
        }
        val manifest = manifestFile.get().asFile
        val parsed = try {
            EnglishModelManifest.parse(manifest.readText())
        } catch (error: IllegalArgumentException) {
            throw GradleException("${error.message}: $manifest", error)
        }
        parsed.sha256.forEach { (name, expected) ->
            val source = File(directory, name)
            if (!source.isFile) {
                throw GradleException("English model file '$name' is missing from ${directory.absolutePath}")
            }
            val actual = sha256(source)
            if (!actual.equals(expected, ignoreCase = true)) {
                throw GradleException(
                    "English model file '$name' sha256 $actual does not match $expected in $manifest"
                )
            }
            source.copyTo(File(target, name), overwrite = true)
        }
        manifest.copyTo(File(target, "english-model.txt"), overwrite = true)
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

plugins {
    id("com.android.application")
    kotlin("plugin.serialization") version "2.4.0"
    kotlin("plugin.compose") version "2.4.0"
}

android {
    compileSdk = 37

    defaultConfig {
        applicationId = "helium314.keyboard"
        minSdk = 21
        targetSdk = 37
        versionCode = 4301
        versionName = "4.3-beta2"
        ndk {
            abiFilters.clear()
            abiFilters.addAll(listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64"))
        }
        proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = false
            isDebuggable = false
            isJniDebuggable = false
        }
        create("nouserlib") { // same as release, but does not allow the user to provide a library
            isMinifyEnabled = true
            isShrinkResources = false
            isDebuggable = false
            isJniDebuggable = false
            matchingFallbacks += listOf("release")
        }
        debug {
            // "normal" debug has minify for smaller APK to fit the GitHub 25 MB limit when zipped
            // and for better performance in case users want to install a debug APK
            isMinifyEnabled = true
            isJniDebuggable = false
            applicationIdSuffix = ".debug"
        }
        create("runTests") { // build variant for running tests on CI that skips tests known to fail
            isMinifyEnabled = false
            isJniDebuggable = false
            matchingFallbacks += listOf("debug")
        }
        create("debugNoMinify") { // for faster builds in IDE
            isDebuggable = true
            isMinifyEnabled = false
            isJniDebuggable = false
            signingConfig = signingConfigs.getByName("debug")
            applicationIdSuffix = ".debug"
            matchingFallbacks += listOf("debug")
            //isDefault = true // would be nice as default, but breaks unit test handling in Android Studio
        }

        androidComponents.onVariants { variant: ApplicationVariant ->
            if (variant.buildType == "debug") {
                // got a little too big for GitHub after some dependency upgrades, so we remove the largest dictionary
                variant.androidResources.ignoreAssetsPatterns = listOf("main_ro.dict")
                variant.proguardFiles = emptyList()
                //noinspection ProguardAndroidTxtUsage we intentionally use the "normal" file here
                variant.proguardFiles.add(project.layout.buildDirectory.file(project.buildFile.parent + "/dontoptimize.pro"))
                variant.proguardFiles.add(project.layout.buildDirectory.file(project.buildFile.parent + "/proguard-rules.pro"))
            }
            variant.outputs.forEach { output ->
                if (output is com.android.build.api.variant.impl.VariantOutputImpl) {
                    output.outputFileName = "HeliBoard_${defaultConfig.versionName}-${variant.buildType}.apk"
                }
            }
        }
    }

    buildFeatures {
        viewBinding = true
        buildConfig = true
        compose = true
    }

    externalNativeBuild {
        ndkBuild {
            path = File("src/main/jni/Android.mk")
        }
    }
    ndkVersion = "28.0.13004108"

    androidResources {
        // The English model files are copied out once, so keep them uncompressed in the APK.
        // Name only these files; a bare "json" would store every layout JSON uncompressed.
        noCompress.addAll(listOf("gguf", "f32", "letter-embeddings.json"))
    }

    packaging {
        jniLibs {
            // shrinks APK by 3 MB, zipped size unchanged
            useLegacyPackaging = true
        }
    }

    sourceSets {
        // The debug-only clipboard test screen is also compiled into the runTests build type,
        // so its unit tests run with the normal test task.
        getByName("debug") {
            java.srcDir("src/clipboardTest/java")
            kotlin.srcDir("src/clipboardTest/java")
        }
        getByName("runTests") {
            java.srcDir("src/clipboardTest/java")
            kotlin.srcDir("src/clipboardTest/java")
        }
    }

    testOptions {
        unitTests {
            isIncludeAndroidResources = true
        }
    }

    // The full suite builds many keyboards and Robolectric sandboxes in one test worker, so the
    // default 512 MB heap ran out locally (CI's 1 GB also ran out at 655 tests). Give the worker
    // 1536 MB and restart it every 25 test classes so memory stays flat as the suite grows, at
    // the cost of a few JVM start-ups. CI's init script sets the same values.
    tasks.withType<Test>().configureEach {
        maxHeapSize = "1536m"
        forkEvery = 25
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // see https://github.com/HeliBorg/HeliBoard/issues/477
    dependenciesInfo {
        includeInApk = false
        includeInBundle = false
    }

    namespace = "helium314.keyboard.latin"
    lint {
        abortOnError = true
    }
}

val englishModelDirectory: File? = (
    providers.gradleProperty("englishModel.dir").orNull?.takeIf { it.isNotBlank() }
        ?: providers.environmentVariable("ENGLISH_MODEL_DIR").orNull?.takeIf { it.isNotBlank() }
    )?.let { rootProject.layout.projectDirectory.dir(it).asFile }

androidComponents.onVariants { variant ->
    val copyZhuyinAssets = tasks.register<CopyZhuyinAssets>(
        "generate${variant.name.replaceFirstChar { it.uppercase() }}ZhuyinAssets"
    ) {
        dataDirectory.set(rootProject.layout.projectDirectory.dir("zhuyin-engine/data"))
        licenseFile.set(rootProject.layout.projectDirectory.file("zhuyin-engine/LICENSE"))
        noticeFile.set(rootProject.layout.projectDirectory.file("zhuyin-engine/NOTICE"))
        outputDirectory.set(layout.buildDirectory.dir("generated/zhuyinAssets/${variant.name}"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(copyZhuyinAssets, CopyZhuyinAssets::outputDirectory)

    val copyEnglishModelAssets = tasks.register<CopyEnglishModelAssets>(
        "generate${variant.name.replaceFirstChar { it.uppercase() }}EnglishModelAssets"
    ) {
        manifestFile.set(layout.projectDirectory.file("english-model-files.txt"))
        englishModelDirectory?.let { modelDirectory.set(it) }
        outputDirectory.set(layout.buildDirectory.dir("generated/englishModelAssets/${variant.name}"))
    }
    variant.sources.assets?.addGeneratedSourceDirectory(
        copyEnglishModelAssets, CopyEnglishModelAssets::outputDirectory
    )
}

dependencies {
    // The English language model's native runtime.
    implementation(project(":model"))

    // Zhuyin engine, built from the zhuyin-engine git submodule (see settings.gradle).
    implementation("io.github.appleboblin.zhuyin:android")

    // androidx
    implementation("androidx.core:core-ktx:1.17.0") // 1.18.0 requires minSdk 23
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("androidx.autofill:autofill:1.3.0")
    implementation("androidx.viewpager2:viewpager2:1.1.0")

    // kotlin
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

    // compose
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    implementation(platform("androidx.compose:compose-bom:2025.11.01")) // newer requires minSdk 23
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.ui:ui-tooling-preview")
    debugImplementation("androidx.compose.ui:ui-tooling")
    "debugNoMinifyImplementation"("androidx.compose.ui:ui-tooling")
    implementation("androidx.navigation:navigation-compose:2.9.8")
    implementation("sh.calvin.reorderable:reorderable:3.1.0") // for easier re-ordering
    implementation("com.github.skydoves:colorpicker-compose:1.1.3") // for user-defined colors, newer requires minSdk 23

    // test
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit")
    testImplementation("org.mockito:mockito-core:5.23.0")
    testImplementation("org.robolectric:robolectric:4.16.1")
    testImplementation("androidx.test:runner:1.7.0")
    testImplementation("androidx.test:core:1.7.0")
}
