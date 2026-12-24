import java.util.Properties

plugins {
    kotlin("jvm") version "2.5.0"
    `maven-publish`
    signing
}

val pin = Properties().apply { rootProject.file("wgpu-pin.env").reader().use(::load) }
val wgpuVersion = pin.getProperty("WGPU_VERSION").trim()
val revision: String by project
val snapshot = providers.gradleProperty("snapshot").isPresent

group = "com.littlekt"

version = "$wgpuVersion.$revision" + if (snapshot) "-SNAPSHOT" else ""

val natives = rootProject.layout.projectDirectory.dir("natives")
val platforms =
    mapOf(
        "windows-x64" to "littlekt_wgpu.dll",
        "windows-arm64" to "littlekt_wgpu.dll",
        "macos-x64" to "liblittlekt_wgpu.dylib",
        "macos-arm64" to "liblittlekt_wgpu.dylib",
        "linux-x64" to "liblittlekt_wgpu.so",
        "linux-arm64" to "liblittlekt_wgpu.so",
    )

kotlin {
    explicitApi()
    jvmToolchain(25)
}

sourceSets.main { java.srcDir("src/generated/java") }

kotlin.sourceSets.main { kotlin.srcDir("src/generated/kotlin") }

java { withSourcesJar() }

dependencies { testImplementation(kotlin("test")) }

tasks.processResources {
    from(natives) { into("com/littlekt/wgpu/natives") }
    from(rootProject.files("LICENSE", "packaging/LICENSE-APACHE", "packaging/LICENSE-MIT")) {
        into("META-INF/licenses/littlekt-wgpu")
    }
}

tasks.named<Jar>("sourcesJar") { exclude("com/littlekt/wgpu/natives/**", "META-INF/**") }

tasks.test {
    useJUnitPlatform()
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    testLogging { events("passed", "failed", "skipped"); showStandardStreams = true }
}

val checkNatives by tasks.registering {
    val files = platforms.map { (platform, file) -> natives.file("$platform/$file").asFile }
    doLast {
        val missing = files.filterNot { it.exists() }
        check(missing.isEmpty()) { "Missing native libraries:\n${missing.joinToString("\n")}" }
    }
}

tasks.withType<PublishToMavenRepository>().configureEach { dependsOn(checkNatives) }

val javadocJar by tasks.registering(Jar::class) { archiveClassifier = "javadoc" }

publishing {
    repositories {
        maven {
            name = "sonatype"
            url =
                uri(
                    if (snapshot) "https://central.sonatype.com/repository/maven-snapshots/"
                    else "https://ossrh-staging-api.central.sonatype.com/service/local/staging/deploy/maven2/"
                )
            credentials {
                username = System.getenv("OSSRH_USERNAME")
                password = System.getenv("OSSRH_PASSWORD")
            }
        }
    }
    publications.register<MavenPublication>("wgpu") {
        from(components["java"])
        artifact(javadocJar)
        pom {
            name = "LittleKt wgpu"
            description = "JVM bindings & native libraries of wgpu for LittleKt"
            url = "https://github.com/littlektframework/littlekt-wgpu"
            licenses {
                license {
                    name = "MIT"
                    url = "https://github.com/littlektframework/littlekt-wgpu/blob/master/LICENSE"
                }
            }
            developers {
                developer {
                    id = "LeHaine"
                    name = "Colt Daily"
                    url = "https://lehaine.com"
                }
            }
            scm { url = "https://github.com/littlektframework/littlekt-wgpu" }
        }
    }
}

signing {
    val key = System.getenv("SIGNING_SECRET_KEY")
    isRequired = key != null
    if (key != null) useInMemoryPgpKeys(key, System.getenv("SIGNING_PASSWORD"))
    sign(publishing.publications)
}
