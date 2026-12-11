import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.MessageDigest
import java.time.Duration
import java.util.Base64
import java.util.HexFormat

plugins {
    kotlin("jvm") version "2.2.21"
    id("maven-publish")
}

group = "io.github.pickstranger"
version = "0.1.0"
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

// Gradle이 정식 버전의 체크섬을 올리면 GitHub Packages가 409로 거절하므로, 체크섬은 GitHub가 만들게 하고 파일만 올린다.
// 이미 올라간 파일은 건너뛰어 중간에 끊긴 배포를 이어서 할 수 있다.
if (!version.toString().endsWith("-SNAPSHOT")) {
    tasks.named<PublishToMavenRepository>("publishMavenPublicationToGitHubPackagesRepository") {
        val jarFile = tasks.jar.flatMap { it.archiveFile }
        val metadataDir = layout.buildDirectory.dir("publications/maven")
        inputs.file(jarFile)
        actions = emptyList()
        doLast {
            val base = publication.run { "${repository.url}/${groupId.replace('.', '/')}/$artifactId/$version/$artifactId-$version" }
            val login = repository.credentials.run { "$username:$password" }
            val http = HttpClient.newHttpClient()
            fun request(url: String) = HttpRequest.newBuilder(uri(url)).timeout(Duration.ofMinutes(1))
                .header("Authorization", "Basic " + Base64.getEncoder().encodeToString(login.toByteArray()))

            // pom이 있어야 내려받을 수 있으므로 마지막에 올린다.
            val files = listOf(
                "jar" to jarFile.get().asFile,
                "module" to metadataDir.get().file("module.json").asFile,
                "pom" to metadataDir.get().file("pom-default.xml").asFile,
            )
            for ((extension, file) in files) {
                val url = "$base.$extension"
                val uploaded = http.send(request("$url.sha1").build(), HttpResponse.BodyHandlers.ofString())
                if (uploaded.statusCode() == 200) {
                    val sha1 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-1").digest(file.readBytes()))
                    check(uploaded.body().trim() == sha1) { "이미 다른 내용으로 배포된 버전이므로 버전을 올려야 합니다: $url" }
                    continue
                }
                check(uploaded.statusCode() == 404) { "배포 상태 확인 실패: HTTP ${uploaded.statusCode()} $url" }
                val put = request(url).PUT(HttpRequest.BodyPublishers.ofFile(file.toPath())).build()
                val status = http.send(put, HttpResponse.BodyHandlers.discarding()).statusCode()
                check(status in 200..299) { "업로드 실패: HTTP $status $url" }
            }
        }
    }
}

tasks.withType<Test> {
    useJUnitPlatform()
}
