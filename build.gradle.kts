import org.jetbrains.kotlin.gradle.targets.native.tasks.KotlinNativeTest

plugins {
    kotlin("multiplatform") version "2.4.21"
    kotlin("plugin.serialization") version "2.4.21"
}

version = "0.7.47"

kotlin {
    compilerOptions {
        allWarningsAsErrors.set(true)
    }

    macosArm64 {
        compilations["main"].cinterops.create("spawn")
        binaries.executable {
            baseName = "kmpcli"
            entryPoint = "dev.androidpoet.kmpcli.main"
        }
    }

    sourceSets {
        commonMain.dependencies {
            implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.13.0")
        }
        commonTest.dependencies {
            implementation(kotlin("test"))
        }
    }
}

tasks.withType<KotlinNativeTest>().configureEach {
    environment("KMPCLI_FIXTURES", layout.projectDirectory.dir("src/nativeTest/resources").asFile.path)
}

// Copies the release binary to ~/.local/bin/kmpcli.
tasks.register<Copy>("install") {
    from(tasks.named("linkReleaseExecutableMacosArm64"))
    include("kmpcli.kexe")
    rename { "kmpcli" }
    into(providers.systemProperty("user.home").map { "$it/.local/bin" })
}
