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
// MockBukkit fait une sous-classe de la classe principale du plugin : elle ne doit pas être « final ». On en pose une copie
// sans « final » devant le reste, pour les tests seulement (le jar livré ne change pas).
val classesDefinalisees = layout.buildDirectory.dir("classes-joueur-definalisees")
val dossiersMain = sourceSets.main.get().output.classesDirs
val pluginYml = file("src/main/resources/plugin.yml")
val classpathCompile = configurations.compileClasspath
fun definaliserOctets(b: ByteArray, nom: String): ByteArray {
        fun u2(i: Int) = ((b[i].toInt() and 0xff) shl 8) or (b[i + 1].toInt() and 0xff)
        val n = u2(8)
        var i = 10
        var k = 1
        while (k < n) {
            val tag = b[i].toInt() and 0xff
            i += 1
            when (tag) {
                1 -> i += 2 + u2(i)
                3, 4, 9, 10, 11, 12, 17, 18 -> i += 4
                5, 6 -> { i += 8; k++ }
                7, 8, 16, 19, 20 -> i += 2
                15 -> i += 3
                else -> throw GradleException("classe $nom illisible (tag $tag)")
            }
            k++
        }
        b[i + 1] = (b[i + 1].toInt() and 0xef).toByte()   // ACC_FINAL (0x0010) retiré
        return b
}
val definaliser by tasks.registering {
    dependsOn(tasks.named("classes"))
    outputs.dir(classesDefinalisees)
    doLast {
        val nom = pluginYml.readLines().first { it.startsWith("main:") }.substringAfter(":").trim().trim('"', '\'')
        val classes = mutableMapOf<String, ByteArray>()
        val chemin = nom.replace('.', '/') + ".class"
        classes[chemin] = dossiersMain.files.map { File(it, chemin) }.first { it.exists() }.readBytes()
        // Vorace (vorace-item, vorace-mob en dépendent) : sa classe principale aussi, prise dans son jar
        for (jar in classpathCompile.get().files.filter { it.name.endsWith(".jar") }) {
            java.util.zip.ZipFile(jar).use { z ->
                z.getEntry("fr/vorace/Vorace.class")?.let { e -> classes["fr/vorace/Vorace.class"] = z.getInputStream(e).readBytes() }
            }
        }
        for ((c, octets) in classes) {
            val cible = classesDefinalisees.get().file(c).asFile
            cible.parentFile.mkdirs()
            cible.writeBytes(definaliserOctets(octets, c))
        }
    }
}
tasks.register<Test>("testsJoueur") {
    dependsOn(definaliser)
    group = "verification"
    description = "Tests joueur (MockBukkit) : ce qu'un joueur basique fait et qui ne doit jamais rater"
    testClassesDirs = joueur.output.classesDirs
    classpath = files(classesDefinalisees) + joueur.runtimeClasspath
    useJUnitPlatform()
    ignoreFailures = true
    testLogging {
        events("passed", "failed", "skipped")
        exceptionFormat = org.gradle.api.tasks.testing.logging.TestExceptionFormat.FULL
    }
}
