plugins {
    java
}

group = "com.ccnef"
version = "0.1.0"

repositories {
    mavenCentral()
    maven("https://maven.hytale.com/release/")
}

dependencies {
    // Pin to the server build you run (game boot banner: "Booting up HytaleServer - Version: ...").
    // Keep this in sync with the "ServerVersion" range in src/main/resources/manifest.json.
    compileOnly("com.hypixel.hytale:Server:0.5.1")

    testImplementation(platform("org.junit:junit-bom:5.10.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("com.hypixel.hytale:Server:0.5.1")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java {
    toolchain {
        languageVersion.set(JavaLanguageVersion.of(25))
    }
}

tasks.withType<JavaCompile>().configureEach {
    options.release.set(25)
}

tasks.test {
    useJUnitPlatform()
    systemProperty("java.util.logging.manager", "com.hypixel.hytale.logger.backend.HytaleLogManager")
}

tasks.register<Jar>("fatJar") {
    archiveBaseName.set("SynthOverseer")
    archiveVersion.set(version.toString())
    archiveClassifier.set("")

    duplicatesStrategy = DuplicatesStrategy.EXCLUDE
    from(sourceSets.main.get().output)
    from(configurations.runtimeClasspath.get().map { if (it.isDirectory) it else zipTree(it) })
}

tasks.build {
    dependsOn("fatJar")
}

// Destination Hytale "mods" folder for the save under test.
// Override per-invocation: ./gradlew deploy -PmodsDir="C:/path/to/other/save/mods"
val modsDir = (findProperty("modsDir") as String?)
    ?: "C:/Users/ccnef/AppData/Roaming/Hytale/UserData/Saves/synth-test-01/mods"

// Builds the fat jar, then copies it into the save's mods folder.
//   ./gradlew deploy
tasks.register<Copy>("deploy") {
    group = "distribution"
    description = "Builds the plugin jar and copies it into the Hytale save's mods folder."

    val fatJar = tasks.named<Jar>("fatJar")
    dependsOn(fatJar)

    from(fatJar.flatMap { it.archiveFile })
    into(modsDir)

    doLast {
        logger.lifecycle("Deployed ${fatJar.get().archiveFileName.get()} -> $modsDir")
    }
}
