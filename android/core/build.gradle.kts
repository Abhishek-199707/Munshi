import org.jetbrains.kotlin.gradle.dsl.JvmTarget

// The rules every platform shares (../../core/README.md), with no Android in them, so the tests run on a PC.
plugins { id("org.jetbrains.kotlin.jvm") }

java { sourceCompatibility = JavaVersion.VERSION_17; targetCompatibility = JavaVersion.VERSION_17 }
kotlin { compilerOptions { jvmTarget = JvmTarget.JVM_17 } }

// The Fix and Polish instructions are used straight from the shared folder.
sourceSets.main { resources.srcDir("../../core/prompts") }

dependencies {
    compileOnly("org.json:json:20240303") // part of Android itself
    testImplementation("org.json:json:20240303")
    testImplementation(kotlin("test"))
}
tasks.test {
    useJUnitPlatform()
    testLogging { events("failed", "skipped") }
}
