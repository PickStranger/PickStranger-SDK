plugins {
    kotlin("jvm") version "2.2.21"
    id("maven-publish")
}

group = "io.github.pickstranger"
version = "0.0.1-SNAPSHOT"
description = "pickstranger"

java {
    toolchain {
        languageVersion = JavaLanguageVersion.of(21)
    }
}

repositories {
    mavenCentral()
}

dependencies {
    implementation("org.slf4j:slf4j-api:2.0.17")
    implementation("tools.jackson.core:jackson-databind:3.1.0")
    testImplementation("org.jetbrains.kotlin:kotlin-test-junit5")
    testImplementation("org.junit.jupiter:junit-jupiter:6.0.3")
    testRuntimeOnly("org.junit.platform:junit-platform-launcher:6.0.3")
    testRuntimeOnly("ch.qos.logback:logback-classic:1.5.32")
}

kotlin {
    compilerOptions {
        freeCompilerArgs.addAll("-Xjsr305=strict", "-Xannotation-default-target=param-property")
    }
}

publishing {
    publications {
        create<MavenPublication>("maven") {
            from(components["java"])
        }
    }
    repositories {
        maven {
            name = "GitHubPackages"
            url = uri("https://maven.pkg.github.com/PickStranger/PickStranger-SDK")
            // GitHubPackagesUsername, GitHubPackagesPassword Gradle 속성에서 읽는다.
            credentials(PasswordCredentials::class)
        }
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}
