plugins {
    java
    id("com.gradleup.shadow") version "9.3.1"
}

group = "com.ledat"
version = "1.0.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://repo.tcoded.com/releases")
    maven("https://jitpack.io")
}

val ledatApiJar: String = (findProperty("ledatApiJar") as String?) ?: "libs/ledat-platform-api-1.0.0.jar"
val turtleTutorialApiJar: String = (findProperty("turtleTutorialApiJar") as String?) ?: "libs/TurtleTutorial-api.jar"

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT")
    compileOnly("com.zaxxer:HikariCP:5.1.0")
    compileOnly(files(ledatApiJar))   // KHÔNG shade: LeDatPlatform cung cấp lúc runtime
    compileOnly(files(turtleTutorialApiJar))

    implementation("com.tcoded:FoliaLib:0.5.1")

    testImplementation("io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT")
    testImplementation("com.zaxxer:HikariCP:5.1.0")
    testImplementation(files(ledatApiJar))
    testImplementation(files(turtleTutorialApiJar))
    testImplementation("com.tcoded:FoliaLib:0.5.1")
    testImplementation("org.xerial:sqlite-jdbc:3.47.1.0")
    testImplementation(platform("org.junit:junit-bom:5.11.4"))
    testImplementation("org.junit.jupiter:junit-jupiter")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

tasks.test {
    useJUnitPlatform()
}

java {
    toolchain.languageVersion.set(JavaLanguageVersion.of(21))
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release.set(21)
    options.compilerArgs.addAll(listOf("-Xlint:all,-processing,-serial", "-Werror"))
}

tasks.processResources {
    filteringCharset = "UTF-8"
    filesMatching("plugin.yml") { expand("version" to project.version) }
}

tasks.jar {
    archiveClassifier.set("thin")
}

tasks.shadowJar {
    archiveClassifier.set("")
    relocate("com.tcoded.folialib", "com.ledat.funnel.libs.folialib")
}

// Jar nhỏ chỉ chứa com.ledat.funnel.api để plugin khác compileOnly, không kéo theo phần nội bộ.
val apiJar by tasks.registering(Jar::class) {
    archiveClassifier.set("api")
    from(sourceSets.main.get().output) { include("com/ledat/funnel/api/**") }
    includeEmptyDirs = false
}

val apiSourcesJar by tasks.registering(Jar::class) {
    archiveClassifier.set("api-sources")
    from(sourceSets.main.get().allJava) { include("com/ledat/funnel/api/**") }
    includeEmptyDirs = false
}

tasks.build {
    dependsOn(tasks.shadowJar, apiJar, apiSourcesJar)
}
