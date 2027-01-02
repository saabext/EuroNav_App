plugins {
    kotlin("multiplatform") version "2.2.21"
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.21"
    id("org.jetbrains.compose") version "1.9.3"
}

/**
 * Az Android-app forrásai változtatás nélkül; csak az kell iPhone-ra külön, ami itt ki van hagyva
 * (src/iosMain/kotlin/app). Az Android- és Java-hívások megfelelői: src/iosMain/kotlin/{android,java,lib}.
 */
val sharedSources = tasks.register<Sync>("sharedSources") {
    from("../app/src/main/java")
    exclude("**/Speaker.kt", "**/PhoneStyle.kt", "**/WifiMonitor.kt")
    into(layout.buildDirectory.dir("shared/main"))
}
val sharedTests = tasks.register<Sync>("sharedTests") {
    from("../app/src/test/java")
    into(layout.buildDirectory.dir("shared/test"))
}

kotlin {
    listOf(iosArm64(), iosSimulatorArm64()).forEach {
        it.binaries.framework {
            baseName = "EuroNavKit"
            isStatic = true
            binaryOption("bundleId", "com.euronav.kit")
        }
    }
    compilerOptions {
        optIn.addAll(
            "kotlinx.cinterop.ExperimentalForeignApi",
            "kotlinx.cinterop.BetaInteropApi",
            "kotlin.experimental.ExperimentalNativeApi",
        )
    }
    sourceSets {
        iosMain {
            kotlin.srcDir(sharedSources)
            dependencies {
                implementation(compose.runtime)
                implementation(compose.foundation)
                implementation(compose.material3)
                implementation(compose.ui)
                implementation("org.jetbrains.kotlinx:kotlinx-coroutines-core:1.10.2")
                implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
            }
        }
        iosTest {
            kotlin.srcDir(sharedTests)
            dependencies { implementation(kotlin("test")) }
        }
    }
}
