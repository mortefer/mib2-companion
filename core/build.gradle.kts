import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins { id("org.jetbrains.kotlin.jvm") }

java { sourceCompatibility = JavaVersion.VERSION_11; targetCompatibility = JavaVersion.VERSION_11 }
kotlin { compilerOptions { jvmTarget.set(JvmTarget.JVM_11) } }

dependencies {
    api("com.github.mwiede:jsch:2.28.10")
    testImplementation(kotlin("test-junit"))
}

// Set by testcar/run.sh: the port of the stand-in car, and a real build zip.
tasks.test {
    listOf("CAR_PORT", "CAR_KEY", "CAR_ZIP", "CAR_DIR").forEach { inputs.property(it, System.getenv(it) ?: "") }
    testLogging { events("passed", "failed", "skipped"); exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL }
}
