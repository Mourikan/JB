plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val gdxVersion = "1.12.1"

val natives: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

android {
    namespace = "com.jb.hoops3v3"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.jb.hoops3v3"
        minSdk = 24
        targetSdk = 34
        versionCode = 4
        versionName = "0.4.0"
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
        }
    }

    sourceSets.getByName("main").jniLibs.srcDirs("libs")

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation("com.badlogicgames.gdx:gdx-backend-android:$gdxVersion")

    natives("com.badlogicgames.gdx:gdx-platform:$gdxVersion:natives-armeabi-v7a")
    natives("com.badlogicgames.gdx:gdx-platform:$gdxVersion:natives-arm64-v8a")
    natives("com.badlogicgames.gdx:gdx-platform:$gdxVersion:natives-x86")
    natives("com.badlogicgames.gdx:gdx-platform:$gdxVersion:natives-x86_64")
    natives("com.badlogicgames.gdx:gdx-freetype-platform:$gdxVersion:natives-armeabi-v7a")
    natives("com.badlogicgames.gdx:gdx-freetype-platform:$gdxVersion:natives-arm64-v8a")
    natives("com.badlogicgames.gdx:gdx-freetype-platform:$gdxVersion:natives-x86")
    natives("com.badlogicgames.gdx:gdx-freetype-platform:$gdxVersion:natives-x86_64")
}

val copyAndroidNatives by tasks.registering {
    description = "Descomprime los .so de libGDX en android/libs/<abi>/"
    val outputRoot = layout.projectDirectory.dir("libs").asFile
    inputs.files(natives)
    outputs.dir(outputRoot)
    doLast {
        natives.files.forEach { jar ->
            val abi = jar.nameWithoutExtension.substringAfter("natives-")
            copy {
                from(zipTree(jar))
                into(outputRoot.resolve(abi))
                include("*.so")
            }
        }
        for (abi in listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")) for (library in listOf("libgdx.so", "libgdx-freetype.so")) {
            check(outputRoot.resolve("$abi/$library").isFile) { "Falta $library para $abi" }
        }
    }
}

tasks.named("preBuild") {
    dependsOn(copyAndroidNatives)
}
