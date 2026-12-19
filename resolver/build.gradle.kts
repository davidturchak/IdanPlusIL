plugins {
    alias(libs.plugins.kotlin.jvm)
    alias(libs.plugins.kotlin.serialization)
}

kotlin {
    jvmToolchain(17)
    compilerOptions {
        freeCompilerArgs.add("-opt-in=kotlin.time.ExperimentalTime")
    }
}

// The bundled channel config IS the published one. Copying it into the
// resources at build time keeps the cold-start floor identical to the file the
// TVs fetch, with no hand-mirrored copy to forget.
tasks.processResources {
    from(rootProject.file("config/channels.json"))
}

sourceSets {
    // Live channel-health harness. Run on demand, never part of `check`.
    create("liveCheck") {
        compileClasspath += sourceSets["main"].output
        runtimeClasspath += sourceSets["main"].output
    }
}

val liveCheckImplementation: Configuration by configurations.getting {
    extendsFrom(configurations.implementation.get())
}
val liveCheckRuntimeOnly: Configuration by configurations.getting {
    extendsFrom(configurations.runtimeOnly.get())
}

dependencies {
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.jsoup)

    testImplementation(kotlin("test"))
    testImplementation(libs.junit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
}

tasks.register<JavaExec>("liveCheck") {
    group = "verification"
    description = "Resolves every visible channel against the live network and reports OK / DEGRADED / FAIL."
    mainClass.set("com.idanplusil.resolver.livecheck.LiveCheckMainKt")
    classpath = sourceSets["liveCheck"].runtimeClasspath
    // Never cache: the whole point is to hit the network.
    outputs.upToDateWhen { false }
}

tasks.register<JavaExec>("vodCheck") {
    group = "verification"
    description = "Walks one programme -> season -> episode -> manifest path per VOD provider against the live sites."
    mainClass.set("com.idanplusil.resolver.livecheck.VodCheckMainKt")
    classpath = sourceSets["liveCheck"].runtimeClasspath
    // Pass -Pprovider=<id> to check one provider.
    providers.gradleProperty("provider").orNull?.let { args("--provider=$it") }
    outputs.upToDateWhen { false }
}

tasks.test {
    useJUnit()
    testLogging { events("passed", "skipped", "failed") }
}
