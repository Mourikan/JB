pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        // gdx-gltf 2.2.1 compilado de su etiqueta oficial contra libGDX 1.14.2: se compila sin red ni JitPack.
        maven(rootDir.resolve("libs/maven")) {
            content { includeGroup("com.github.mgsx-dev.gdx-gltf") }
        }
        google()
        mavenCentral()
        maven("https://jitpack.io") {
            content { includeGroupByRegex("com\\.github\\..*") }
        }
    }
}

rootProject.name = "hoops3v3"

include(":core")
include(":android")
