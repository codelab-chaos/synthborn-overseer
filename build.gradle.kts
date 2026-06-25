plugins {
    java
}

group = "com.codelabchaos"
version = "0.1.0"

repositories {
    mavenCentral()
    maven("https://maven.hytale.com/release/")
}

dependencies {
    // Pin to the server build you run (game boot banner: "Booting up HytaleServer - Version: ...").
    // Keep this in sync with the "ServerVersion" range in src/main/resources/manifest.json.
    compileOnly("com.hypixel.hytale:Server:0.5.6")

    // Embedded Lua engine for the Overseer Scene DSL (overseer-docs/dsl-research.md §12.5-12.6).
    // Pure Java, ~500KB, zero transitive deps. Bundled into the plugin jar by the fatJar task
    // below (shades all of runtimeClasspath), so no shadow plugin / relocation needed.
    implementation("org.luaj:luaj-jse:3.0.1")
    implementation("com.fasterxml.jackson.core:jackson-databind:2.17.2")

    testImplementation(platform("org.junit:junit-bom:5.10.0"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testImplementation("com.hypixel.hytale:Server:0.5.6")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")

    // Test-only JSON Schema validator. Used to pin BuildingSpec v1's contract — valid samples
    // pass, deliberately-broken samples fail at the expected JSON Pointer. Production code
    // does NOT validate at runtime in v1; the LLM provider enforces the schema as a tool-call
    // parameter constraint (Story 4.5). If we ever need defense-in-depth at request boundaries,
    // we can promote this to `implementation` then.
    testImplementation("com.networknt:json-schema-validator:1.5.4")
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

    // Opt-in integration tests:  ./gradlew :SynthOverseer:test -Poverseer.it=true
    // Requires OVERSEER_LLM_BASE_URL, OVERSEER_LLM_API_KEY, OVERSEER_LLM_MODEL in env.
    findProperty("overseer.it")?.let { systemProperty("overseer.it", it as String) }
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
// The Hytale UserData base is resolved per-OS so plain `./gradlew deploy` works on both
// macbookpro and windowsMSI; on Windows it resolves to the same %APPDATA% path as before.
// Override per-invocation: ./gradlew deploy -PmodsDir="/path/to/other/save/mods"
// SynthOverseer runs on its own save so the other crew's SynthUnits work on synthtest-02 is undisturbed.
val saveName = "overseer-test"
val osName = System.getProperty("os.name").lowercase()
val hytaleSaves = when {
    osName.contains("win") -> "${System.getenv("APPDATA")}/Hytale/UserData/Saves"
    osName.contains("mac") -> "${System.getProperty("user.home")}/Library/Application Support/Hytale/UserData/Saves"
    else -> "${System.getProperty("user.home")}/.local/share/Hytale/UserData/Saves"
}
val modsDir = (findProperty("modsDir") as String?) ?: "$hytaleSaves/$saveName/mods"

// Builds the fat jar, then copies it, the example config, and (if present locally) the
// real overseer-config.json into the save's mods folder.
//   ./gradlew deploy
//
// The example config is always refreshed so the canonical schema is visible on the server.
// The real overseer-config.json is gitignored — it's the developer's locally-edited copy
// and includes credentials. Deploy ships it to the server alongside the jar. If you haven't
// created one locally, deploy quietly skips it and the plugin falls back to env vars /
// system properties / defaults.
tasks.register<Copy>("deploy") {
    group = "distribution"
    description = "Builds the plugin jar and copies it (plus configs) into the Hytale save's mods folder."

    val fatJar = tasks.named<Jar>("fatJar")
    dependsOn(fatJar)

    val realConfig = file("overseer-config.json")

    // Jar at the top of mods/ — Hytale's PluginManager scans for it there.
    from(fatJar.flatMap { it.archiveFile })

    // Configs and any future plugin state live in mods/synthoverseer/ so Hytale's
    // AssetModule doesn't try to load them as asset packs and pollute the logs.
    into("synthoverseer") {
        from("overseer-config.example.json")
        if (realConfig.exists()) {
            from(realConfig)
        }
    }

    into(modsDir)

    doLast {
        logger.lifecycle("Deployed ${fatJar.get().archiveFileName.get()} -> $modsDir")
        logger.lifecycle("Deployed overseer-config.example.json -> $modsDir/synthoverseer/")
        if (realConfig.exists()) {
            logger.lifecycle("Deployed overseer-config.json -> $modsDir/synthoverseer/ (real config; gitignored locally)")
        } else {
            logger.lifecycle("No overseer-config.json in repo — server will use env vars / system properties / defaults.")
        }
    }
}
