import com.github.gradle.node.npm.task.NpmTask

plugins {
    java
    alias(libs.plugins.spring.boot)
    alias(libs.plugins.dependency.management)
    alias(libs.plugins.node)
}

group = "ru.itmo.plugins"
version = "0.1.0"

repositories {
    mavenCentral()
    exclusiveContent {
        forRepository {
            maven {
                name = "GitHubPackages"
                url = uri("https://maven.pkg.github.com/dwspurpleteam/plugin-sdk-java")
                credentials {
                    username = providers.gradleProperty("gpr.user")
                        .orElse(providers.environmentVariable("GITHUB_ACTOR"))
                        .orElse(providers.environmentVariable("GITHUB_USERNAME")).orNull
                    password = providers.gradleProperty("gpr.key")
                        .orElse(providers.environmentVariable("GITHUB_TOKEN"))
                        .orElse(providers.environmentVariable("GH_TOKEN")).orNull
                }
            }
        }
        filter { includeModule("pluginsdk", "plugin-sdk") }
    }
}

dependencies {
    implementation(libs.plugin.sdk)
    for (starter in listOf("webmvc", "data-jpa", "validation", "security", "flyway", "actuator")) {
        implementation("org.springframework.boot:spring-boot-starter-$starter")
    }
    runtimeOnly("org.postgresql:postgresql")
    implementation("org.flywaydb:flyway-database-postgresql")
    testImplementation("org.springframework.boot:spring-boot-starter-test")
    testImplementation("org.springframework.boot:spring-boot-starter-webmvc-test")
    testImplementation("org.springframework.security:spring-security-test")
    testImplementation("org.testcontainers:testcontainers-postgresql")
    testImplementation("io.grpc:grpc-netty-shaded")
    testImplementation("io.grpc:grpc-protobuf")
    testImplementation("io.grpc:grpc-stub")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher")
}

java { toolchain { languageVersion = JavaLanguageVersion.of(25) } }
tasks.withType<JavaCompile>().configureEach {
    options.encoding = "UTF-8"
    options.compilerArgs.add("-parameters")
}
dependencyLocking { lockAllConfigurations() }

val frontendDir = layout.settingsDirectory.dir("../frontend")
node {
    download = true
    version = libs.versions.nodejs.get()
    workDir = layout.settingsDirectory.dir(".gradle/nodejs")
    nodeProjectDir = frontendDir
    npmInstallCommand = "ci"
}
val frontendTest = tasks.register<NpmTask>("frontendTest") {
    dependsOn(tasks.npmInstall)
    npmCommand = listOf("test")
}
val frontendBuild = tasks.register<NpmTask>("frontendBuild") {
    dependsOn(tasks.npmInstall)
    npmCommand = listOf("run", "build")
    inputs.dir(frontendDir.dir("src"))
    inputs.dir(frontendDir.dir("public"))
    inputs.dir(frontendDir.dir("vendor"))
    inputs.files(frontendDir.file("package-lock.json"), frontendDir.file("package.json"),
        frontendDir.file("tsconfig.json"), frontendDir.file("vite.config.ts"), frontendDir.file("index.html"))
    outputs.dir(frontendDir.dir("dist"))
}
tasks.check { dependsOn(frontendTest) }
tasks.clean { delete(frontendDir.dir("dist")) }
tasks.test {
    useJUnitPlatform { excludeTags("postgres") }
    jvmArgs("--enable-native-access=ALL-UNNAMED")
}
val postgresTest = tasks.register<Test>("postgresTest") {
    dependsOn(frontendBuild) // Browser integration exercises the packaged UI through an opaque sandbox.
    inputs.file(frontendDir.file("test/browser-integration.mjs"))
    inputs.dir(frontendDir.dir("dist"))
    description = "Requires Docker; verifies real PostgreSQL migrations, fencing and runtime."
    testClassesDirs = sourceSets.test.get().output.classesDirs
    classpath = sourceSets.test.get().runtimeClasspath
    useJUnitPlatform { includeTags("postgres") }
    jvmArgs("--enable-native-access=ALL-UNNAMED")
    shouldRunAfter(tasks.test)
}
tasks.check { dependsOn(postgresTest) }
springBoot { buildInfo { excludes = setOf("time") } }
tasks.bootJar {
    from(frontendBuild) { into("BOOT-INF/classes/static") }
    archiveFileName = "plugin-quiz.jar"
    manifest { attributes("Enable-Native-Access" to "ALL-UNNAMED") }
}
tasks.bootRun { jvmArgs("--enable-native-access=ALL-UNNAMED") }
tasks.jar { enabled = false }

// Isolated test peer only; excluded from runtime image and branch runtime artifact.
tasks.register<Jar>("networkFixtureJar") {
    dependsOn(tasks.testClasses)
    archiveFileName="quiz-network-fixture.jar"
    duplicatesStrategy=DuplicatesStrategy.EXCLUDE
    from(sourceSets.test.get().output)
    from(configurations.testRuntimeClasspath.get().map {if(it.isDirectory)it else zipTree(it)})
    exclude("META-INF/*.SF","META-INF/*.RSA","META-INF/*.DSA")
    manifest {attributes("Main-Class" to "ru.itmo.plugins.quiz.platform.NetworkFixtureMain")}
}
