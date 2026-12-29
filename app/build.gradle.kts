import java.util.Properties

plugins { id("com.android.application") }

android {
    namespace = "com.lazyexec.sift"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.lazyexec.sift"
        minSdk = 26
        targetSdk = 36
        versionCode = 3
        versionName = "0.1.2"
        // -Pbeside=.test builds a copy that installs next to the real app.
        manifestPlaceholders["icon"] = "android.intent.category.LAUNCHER"
        findProperty("beside")?.let {
            applicationIdSuffix = it.toString()
            manifestPlaceholders["icon"] = "android.intent.category.DEFAULT"
        } // without a second icon
    }
    // Lists the languages found in res/values-* in the phone's settings, by itself.
    androidResources { generateLocaleConfig = true }
    buildFeatures {
        aidl = true
        buildConfig = true
    }
    // Release signing comes from environment variables (repository secrets in CI):
    //   SIFT_KEYSTORE (path), SIFT_KEYSTORE_PASSWORD, SIFT_KEY_ALIAS, SIFT_KEY_PASSWORD
    // Without them a release build uses the debug key, so a local `assembleRelease` still installs.
    val releaseKeystore = System.getenv("SIFT_KEYSTORE")?.let { file(it) }?.takeIf { it.isFile }
    signingConfigs {
        if (releaseKeystore != null)
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("SIFT_KEYSTORE_PASSWORD")
                keyAlias = System.getenv("SIFT_KEY_ALIAS")
                keyPassword = System.getenv("SIFT_KEY_PASSWORD")
            }
    }
    buildTypes {
        // The made-up languages en-XA and ar-XB show text that is not in the resources or does not fit.
        debug { isPseudoLocalesEnabled = true }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            signingConfig = signingConfigs.findByName("release") ?: signingConfigs.getByName("debug")
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    // The collector is an executable: it must exist as a real file in nativeLibraryDir.
    packaging {
        jniLibs {
            useLegacyPackaging = true
            keepDebugSymbols += "**/*.so"
        }
    }
    sourceSets["main"].jniLibs.directories.add("build/collector")
}

dependencies {
    implementation("androidx.recyclerview:recyclerview:1.4.0")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
    testImplementation("junit:junit:4.13.2")
}

val sdkDir =
    Properties()
        .apply { rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) } }
        .getProperty("sdk.dir") ?: System.getenv("ANDROID_HOME") ?: error("Set sdk.dir in local.properties")

val buildCollector =
    tasks.register("buildCollector") {
        val src = file("src/main/cpp/collector.cpp")
        val out = file("build/collector")
        val version = "29.0.14206865" // fixed, so every build ships the same collector
        val ndk =
            file("$sdkDir/ndk/$version").takeIf { it.isDirectory }
                ?: error("Install the NDK: sdkmanager \"ndk;$version\"")
        inputs.file(src)
        outputs.dir(out)
        doLast {
            mapOf(
                    "arm64-v8a" to "aarch64-linux-android",
                    "armeabi-v7a" to "armv7a-linux-androideabi",
                    "x86_64" to "x86_64-linux-android",
                )
                .forEach { (abi, triple) ->
                    val dir = File(out, abi).apply { mkdirs() }
                    val host = File(ndk, "toolchains/llvm/prebuilt").listFiles()!!.first()
                    val cmd =
                        listOf(
                            "$host/bin/clang++",
                            "--target=${triple}26",
                            "-std=c++20",
                            "-O2",
                            "-Wall",
                            "-Wextra",
                            "-Werror",
                            "-fno-exceptions",
                            "-fno-rtti",
                            "-fPIE",
                            "-pie",
                            "-static-libstdc++",
                            "-s",
                            "-Wl,--gc-sections",
                            "-Wl,-z,max-page-size=16384",
                            src.path,
                            "-o",
                            "$dir/libsift.so",
                        )
                    val p = ProcessBuilder(cmd).redirectErrorStream(true).start()
                    val log = p.inputStream.bufferedReader().readText()
                    check(p.waitFor() == 0) { log }
                }
        }
    }

tasks.named("preBuild") { dependsOn(buildCollector) }
