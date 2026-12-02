plugins {
    java
    `maven-publish`
}

group = "fr.vorace"
version = providers.gradleProperty("version").get()
val paperApi = providers.gradleProperty("paperApi").get()

repositories {
    mavenCentral()
    maven("https://repo.papermc.io/repository/maven-public/")
    maven("https://jitpack.io") // vorace-core
}

// vorace-core : le .jar indiqué par -PvoraceCore=<chemin> (CI, compilation locale), sinon la version publiée sur JitPack
val voraceCore = providers.gradleProperty("voraceCore")
val core: Any = if (voraceCore.isPresent) files(voraceCore.get())
    else "com.github.VoracePlugin:vorace-core:${providers.gradleProperty("voraceCoreVersion").get()}"

dependencies {
    compileOnly("io.papermc.paper:paper-api:$paperApi")
    compileOnly(core)
    testImplementation("io.papermc.paper:paper-api:$paperApi")
    testImplementation(core)
}

java {
    toolchain.languageVersion = JavaLanguageVersion.of(providers.gradleProperty("jdk").orElse("25").get().toInt())
    withSourcesJar()
    disableAutoTargetJvm()
}

tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.release = 21
}

tasks.processResources {
    val v = project.version.toString()
    inputs.property("version", v)
    filesMatching("plugin.yml") { expand("version" to v) }
}

// Les tests sont des programmes simples lancés par la tâche "tests" (pas JUnit)
tasks.test { enabled = false }

tasks.jar { archiveFileName = "VoraceMob-${project.version}.jar" }

tasks.named<Jar>("sourcesJar") { destinationDirectory = layout.buildDirectory.dir("sources") }

tasks.register<JavaExec>("tests") {
    group = "verification"
    description = "Tests sans serveur du cerveau, des troupeaux et des volants"
    classpath = sourceSets.test.get().runtimeClasspath
    mainClass = "fr.vorace.mobs.TestMobs"
}

// Dépendance pour les autres plugins (JitPack) : compileOnly("com.github.VoracePlugin:vorace-mob:<version>")
publishing {
    publications {
        create<MavenPublication>("voraceMob") {
            groupId = "com.github.VoracePlugin"
            artifactId = "vorace-mob"
            from(components["java"])
        }
    }
}

// ---- Tests « joueur » (couche 1 du testeur de Babel) : MockBukkit + JUnit, « gradle testsJoueur ».
// Ce qu'un joueur basique fait et qui ne doit jamais rater. Un échec n'arrête pas la compilation : le bilan est lu à part.
val joueur: SourceSet by sourceSets.creating {
    compileClasspath += sourceSets.main.get().output
    runtimeClasspath += sourceSets.main.get().output
}
configurations[joueur.implementationConfigurationName].extendsFrom(configurations.compileOnly.get())
dependencies {
    "joueurImplementation"("org.mockbukkit.mockbukkit:mockbukkit-v1.21:4.43.1")
    "joueurImplementation"("org.junit.jupiter:junit-jupiter:5.11.4")
    "joueurRuntimeOnly"("org.junit.platform:junit-platform-launcher:1.11.4")
    "joueurImplementation"("org.xerial:sqlite-jdbc:3.46.1.3")
}
tasks.register<Test>("testsJoueur") {
    group = "verification"
    description = "Tests joueur (MockBukkit) : ce qu'un joueur basique fait et qui ne doit jamais rater"
    testClassesDirs = joueur.output.classesDirs
    classpath = joueur.runtimeClasspath
    useJUnitPlatform()
    ignoreFailures = true
    testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
