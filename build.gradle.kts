plugins {
    `java-library`
    `maven-publish`
}

group = "io.github.vernearth"
version = "1.5.2"

repositories {
    mavenCentral()
    maven("https://repo.codemc.io/repository/maven-public/")
}

/** Paralithic as it was published: the tests compare this fork with it. */
val legacy: Configuration by configurations.creating

dependencies {
    compileOnlyApi("org.jetbrains:annotations:24.0.1")
    api("org.ow2.asm:asm:9.7")
    // The server has it
    compileOnlyApi("it.unimi.dsi:fastutil:8.5.18")
    testImplementation("it.unimi.dsi:fastutil:8.5.18")
    testImplementation("org.junit.jupiter:junit-jupiter:5.11.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
    legacy("com.dfsek:paralithic:0.8.1")
}

java {
    withSourcesJar()
}

tasks.withType<JavaCompile>().configureEach {
    options.release = 21 // the common modules of Terra are for 21
    options.encoding = "UTF-8"
}

tasks.test {
    useJUnitPlatform()
    systemProperty("junit.jupiter.execution.parallel.enabled", true)
    systemProperty("junit.jupiter.execution.parallel.mode.default", "concurrent")
    val jars: FileCollection = legacy
    jvmArgumentProviders.add(CommandLineArgumentProvider { listOf("-Dlegacy=" + jars.files.joinToString(File.pathSeparator)) })
}

/** ./gradlew bench benchLegacy: how long terrains take, here and in the original. */
tasks.register<JavaExec>("bench") {
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "com.dfsek.paralithic.Bench"
}
tasks.register<JavaExec>("benchLegacy") {
    classpath = sourceSets.test.get().output + legacy
    mainClass = "com.dfsek.paralithic.Bench"
}

publishing {
    publications.create<MavenPublication>("maven") { from(components["java"]) }
}
