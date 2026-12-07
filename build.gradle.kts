plugins {
    java
}

group = "com.ledat"
version = "1.0.0"

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
}

val ledatApiJar: String = (findProperty("ledatApiJar") as String?) ?: "libs/ledat-platform-api-1.0.0.jar"
val turtleTutorialApiJar: String = (findProperty("turtleTutorialApiJar") as String?) ?: "libs/TurtleTutorial-api.jar"

dependencies {
    compileOnly("io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT")
    compileOnly("com.zaxxer:HikariCP:5.1.0")
    compileOnly(files(ledatApiJar))   // KHÔNG shade: LeDatPlatform cung cấp lúc runtime
    compileOnly(files(turtleTutorialApiJar))

    testImplementation("io.papermc.paper:paper-api:1.21.4-R0.1-SNAPSHOT")
    testImplementation("com.zaxxer:HikariCP:5.1.0")
    testImplementation(files(ledatApiJar))
    testImplementation(files(turtleTutorialApiJar))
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
