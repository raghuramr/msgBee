plugins {
    kotlin("jvm") version "2.3.21"
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

dependencies {
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.9.0")
    testImplementation(kotlin("test"))
}

tasks.test { useJUnitPlatform() }

// Runs a fake phone against a relay, for end-to-end tests of the web app.
tasks.register<JavaExec>("simulatePhone") {
    classpath = sourceSets["test"].runtimeClasspath
    mainClass.set("com.msgbee.core.PhoneSimulatorKt")
    standardInput = System.`in`
}

tasks.register("printSimulatorClasspath") {
    val runtime = sourceSets["test"].runtimeClasspath
    dependsOn("testClasses")
    doLast { println(runtime.asPath) }
}
