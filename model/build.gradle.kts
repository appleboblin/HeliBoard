import java.io.File

plugins {
    id("com.android.library")
}

fun sdkRoots(): List<String> = buildList {
    addAll(listOfNotNull(System.getenv("ANDROID_HOME"), System.getenv("ANDROID_SDK_ROOT")))
    val localProperties = rootProject.file("local.properties")
    if (localProperties.isFile) {
        localProperties.readLines().firstOrNull { it.startsWith("sdk.dir=") }?.let {
            add(it.substringAfter("sdk.dir=").trim())
        }
    }
}

fun findCmake(): String {
    val override = providers.gradleProperty("cmake").orNull ?: System.getenv("CMAKE")
    if (!override.isNullOrBlank()) {
        val file = File(override)
        if (file.canExecute()) {
            return file.absolutePath
        }
        throw GradleException("cmake from -Pcmake/CMAKE is not executable: $override")
    }
    for (directory in (System.getenv("PATH") ?: "").split(File.pathSeparator)) {
        val file = File(directory, "cmake")
        if (file.canExecute()) {
            return file.absolutePath
        }
    }
    for (root in sdkRoots()) {
        val cmakeDir = File(root, "cmake")
        val versions = cmakeDir.listFiles()
            ?.filter { File(it, "bin/cmake").canExecute() }
            ?.sortedBy { it.name }
            .orEmpty()
        if (versions.isNotEmpty()) {
            return File(versions.last(), "bin/cmake").absolutePath
        }
    }
    throw GradleException(
        "cmake not found on PATH or in the Android SDK; install CMake or pass -Pcmake=/path/to/cmake"
    )
}

fun installedSdkCmakeVersion(): String? {
    for (root in sdkRoots()) {
        val versions = File(root, "cmake").listFiles()
            ?.filter { File(it, "bin/cmake").canExecute() && File(it, "bin/ninja").canExecute() }
            ?.sortedBy { it.name }
            .orEmpty()
        if (versions.isNotEmpty()) {
            return versions.last().name
        }
    }
    return null
}

android {
    namespace = "helium314.keyboard.model"
    compileSdk = 37
    ndkVersion = "28.0.13004108"

    defaultConfig {
        minSdk = 21
        consumerProguardFiles("consumer-rules.pro")
        ndk {
            // Only the 64-bit ABIs ship the English model; the app's dictionary
            // engine (libjni_latinime) keeps all four.
            abiFilters.clear()
            abiFilters.addAll(listOf("arm64-v8a", "x86_64"))
        }
        externalNativeBuild {
            cmake {
                arguments += listOf(
                    // AGP passes CMAKE_BUILD_TYPE=Debug for debug app builds, which leaves
                    // llama.cpp and ggml at -O0. Build the model optimised in every build type.
                    "-DCMAKE_BUILD_TYPE=Release",
                    "-DGGML_OPENMP=OFF",
                    "-DGGML_BLAS=OFF",
                    "-DGGML_VULKAN=OFF",
                    "-DGGML_OPENCL=OFF",
                )
            }
        }
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
            installedSdkCmakeVersion()?.let { version = it }
        }
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

val hostCmakeDir = layout.buildDirectory.dir("host-cmake")
val hostNativeDir = layout.buildDirectory.dir("host-native")
val hostLibraryFile = layout.buildDirectory.file("host-native/liblatinime_model.so")
val cmakeExecutable = providers.provider { findCmake() }

val configureHostNative = tasks.register<Exec>("configureHostNative") {
    val cmake = cmakeExecutable.get()
    val source = file("src/main/cpp")
    commandLine(
        cmake,
        "-S", source.absolutePath,
        "-B", hostCmakeDir.get().asFile.absolutePath,
        "-DCMAKE_BUILD_TYPE=Release",
        "-DJAVA_HOME=${System.getProperty("java.home")}",
        "-DLLAMA_CPP_DIR=${rootProject.file("llama.cpp").absolutePath}",
        "-DCMAKE_LIBRARY_OUTPUT_DIRECTORY=${hostNativeDir.get().asFile.absolutePath}",
    )
    outputs.upToDateWhen { false }
}

val buildHostNative = tasks.register<Exec>("buildHostNative") {
    val cmake = cmakeExecutable.get()
    dependsOn(configureHostNative)
    commandLine(
        cmake,
        "--build", hostCmakeDir.get().asFile.absolutePath,
        "--target", "latinime_model",
        "--parallel",
    )
    outputs.upToDateWhen { false }
}

tasks.withType<Test>().configureEach {
    dependsOn(buildHostNative)
    systemProperty("englishModel.hostLibrary", hostLibraryFile.get().asFile.absolutePath)
    providers.gradleProperty("englishModel.referenceCases").orNull?.let {
        systemProperty("englishModel.referenceCases", it)
    }
    providers.environmentVariable("ENGLISH_MODEL_REFERENCE_CASES").orNull?.let {
        systemProperty("englishModel.referenceCases", it)
    }
    providers.gradleProperty("englishModel.dir").orNull?.let {
        systemProperty("englishModel.dir", it)
    }
    providers.environmentVariable("ENGLISH_MODEL_DIR").orNull?.let {
        systemProperty("englishModel.dir", it)
    }
    maxHeapSize = "1g"
    testLogging {
        events("passed", "skipped", "failed")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}

dependencies {
    testImplementation(kotlin("test"))
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit")
    testImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")

    androidTestImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core:1.7.0")
    androidTestImplementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.11.0")
}
