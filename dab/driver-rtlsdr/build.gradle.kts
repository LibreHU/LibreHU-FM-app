plugins {
    alias(libs.plugins.kotlin.jvm)
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}
kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    api(project(":tuner-api"))
    implementation(project(":dab-core"))      // FIC: where the sub-channels are and how they are protected
    testImplementation(libs.kotlin.test)
}

tasks.test {
    // aRecordedStation only (host/README.md): the library with the made-up dongle
    System.getenv("RTLDAB_LIB_DIR")?.let { systemProperty("java.library.path", it) }
    testLogging { events("passed", "skipped", "failed"); showStandardStreams = true }
}
