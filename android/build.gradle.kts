import java.nio.ByteBuffer
import java.nio.ByteOrder

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val gdxVersion = "1.14.2"

val natives: Configuration by configurations.creating {
    isCanBeConsumed = false
    isCanBeResolved = true
    isTransitive = false
}

android {
    namespace = "com.jb.hoops3v3"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.jb.hoops3v3"
        minSdk = 24
        targetSdk = 35
        versionCode = 14
        versionName = "0.14.0"
        ndk {
            abiFilters += listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")
        }
    }

    sourceSets.getByName("main") {
        jniLibs.srcDirs("libs")
        assets.srcDirs("assets")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    // Sin comprimir y alineadas a 16 KB: Android 15 o superior las carga directamente desde el APK.
    packaging {
        jniLibs {
            useLegacyPackaging = false
        }
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    // Lint solo hace falta en desarrollo: no bloquea ni alarga cada APK.
    lint {
        checkReleaseBuilds = false
    }

    buildTypes {
        // Firmado con la clave de depuración pero sin la marca de depurable: ART compila el código a pleno rendimiento.
        getByName("debug") {
            isDebuggable = false
        }
        getByName("release") {
            isMinifyEnabled = false
        }
    }
}

dependencies {
    implementation(project(":core"))
    implementation("com.badlogicgames.gdx:gdx-backend-android:$gdxVersion")
    // libGDX pide androidx.core 1.17, que exige compileSdk 36 y AGP 8.9.
    implementation("androidx.core:core") {
        version { strictly("1.15.0") }
    }

    natives("com.badlogicgames.gdx:gdx-platform:$gdxVersion:natives-armeabi-v7a")
    natives("com.badlogicgames.gdx:gdx-platform:$gdxVersion:natives-arm64-v8a")
    natives("com.badlogicgames.gdx:gdx-platform:$gdxVersion:natives-x86")
    natives("com.badlogicgames.gdx:gdx-platform:$gdxVersion:natives-x86_64")
    natives("com.badlogicgames.gdx:gdx-freetype-platform:$gdxVersion:natives-armeabi-v7a")
    natives("com.badlogicgames.gdx:gdx-freetype-platform:$gdxVersion:natives-arm64-v8a")
    natives("com.badlogicgames.gdx:gdx-freetype-platform:$gdxVersion:natives-x86")
    natives("com.badlogicgames.gdx:gdx-freetype-platform:$gdxVersion:natives-x86_64")
}

/** Menor alineación de los segmentos PT_LOAD de una biblioteca ELF de 64 bits. */
fun loadAlignment(library: File): Long {
    val elf = ByteBuffer.wrap(library.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
    val table = elf.getLong(0x20).toInt()
    val size = elf.getShort(0x36).toInt()
    val count = elf.getShort(0x38).toInt()
    return (0 until count).map { table + it * size }.filter { elf.getInt(it) == 1 }.minOf { elf.getLong(it + 0x30) }
}

val copyAndroidNatives by tasks.registering {
    description = "Descomprime los .so de libGDX en android/libs/<abi>/"
    val outputRoot = layout.projectDirectory.dir("libs").asFile
    inputs.files(natives)
    outputs.dir(outputRoot)
    doLast {
        // Fuera cualquier .so de una versión anterior de libGDX.
        delete(outputRoot)
        natives.files.forEach { jar ->
            val abi = jar.nameWithoutExtension.substringAfter("natives-")
            copy {
                from(zipTree(jar))
                into(outputRoot.resolve(abi))
                include("*.so")
            }
        }
        for (abi in listOf("armeabi-v7a", "arm64-v8a", "x86", "x86_64")) for (library in listOf("libgdx.so", "libgdx-freetype.so")) {
            val file = outputRoot.resolve("$abi/$library")
            check(file.isFile) { "Falta $library para $abi" }
            if (abi == "arm64-v8a" || abi == "x86_64") check(loadAlignment(file) >= 16384L) { "$abi/$library no admite páginas de 16 KB" }
        }
    }
}

tasks.named("preBuild") {
    dependsOn(copyAndroidNatives)
}
