import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("org.jetbrains.kotlin.jvm")
    `java-library`
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api("com.badlogicgames.gdx:gdx:1.14.2")
    api("com.badlogicgames.gdx:gdx-freetype:1.14.2")

    // Solo para la prueba de escritorio: nada de esto llega al APK.
    testImplementation("com.badlogicgames.gdx:gdx-backend-lwjgl3:1.14.2")
    testImplementation("com.badlogicgames.gdx:gdx-platform:1.14.2:natives-desktop")
    testImplementation("com.badlogicgames.gdx:gdx-freetype-platform:1.14.2:natives-desktop")
}

/** Esculpe los cuerpos de los jugadores durante la compilación: en el móvil solo hay que leerlos. */
val bakeBodies by tasks.registering(JavaExec::class) {
    val baked = layout.buildDirectory.dir("generated/bodies")
    classpath = files(tasks.named("compileKotlin"), configurations.runtimeClasspath)
    mainClass.set("com.jb.hoops3v3.render.BodyLibrary")
    args(baked.get().asFile.path)
    outputs.dir(baked)
    outputs.cacheIf { false }
    doFirst { delete(baked) }
}

sourceSets.main {
    resources.srcDir(bakeBodies)
}

/**
 * Recorre el juego entero como en un móvil de 2400x1080: arranque, menús, partido rápido, carrera, toques, faltas y
 * pausas, y falla ante cualquier excepción o si se supera el presupuesto de dibujo. Sin pantalla: xvfb-run ./gradlew phoneTest
 */
tasks.register<JavaExec>("phoneTest") {
    group = "verification"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass.set("com.jb.hoops3v3.PhoneTest")
    maxHeapSize = "1g"
    val results = layout.buildDirectory.dir("phoneTest").get().asFile
    systemProperty("shots", results.path)
    // El sintetizador guarda sus sonidos en la carpeta de trabajo.
    workingDir = results
    doFirst { results.mkdirs() }
}
