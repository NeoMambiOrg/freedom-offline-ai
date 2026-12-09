// SPDX-License-Identifier: Apache-2.0
plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.androidKmpLibrary)
    alias(libs.plugins.kotlinSerialization)
    `maven-publish`
}

group = providers.gradleProperty("GROUP").get()
version = providers.gradleProperty("VERSION_NAME").get()

kotlin {
    android {
        namespace = "com.neomambi.freedom.offlineai"
        compileSdk = libs.versions.android.compileSdk.get().toInt()
        minSdk = libs.versions.android.minSdk.get().toInt()
        withHostTestBuilder {}
        compilerOptions {
            jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_11)
        }
    }

    iosArm64()
    iosSimulatorArm64()

    sourceSets {
        commonMain.dependencies {
            implementation(libs.kotlinx.coroutines.core)
            implementation(libs.kotlinx.serialization.json)
        }
        commonTest.dependencies {
            implementation(libs.kotlin.test)
        }
        androidMain.dependencies {
            implementation(libs.kotlinx.coroutines.android)
            implementation(libs.kotlinx.coroutines.play.services)
            implementation(libs.androidx.core.ktx)
            implementation(libs.androidx.work.runtime)
            implementation(libs.androidx.documentfile)
            implementation(libs.ktor.client.core)
            implementation(libs.ktor.client.okhttp)
            implementation(libs.litertlm)
            implementation(libs.play.services.tflite.java)
            implementation(libs.play.services.tflite.gpu)
            implementation(libs.mediapipe.tasks.text)
            implementation(libs.pdfbox.android)
        }
        matching { it.name.startsWith("ios") }.configureEach {
            languageSettings.optIn("kotlinx.cinterop.ExperimentalForeignApi")
            languageSettings.optIn("kotlinx.cinterop.BetaInteropApi")
        }
        getByName("androidHostTest").dependencies {
            implementation(libs.kotlin.test)
        }
    }
}

publishing {
    publications.withType<MavenPublication>().configureEach {
        pom {
            name.set("Freedom Offline AI SDK")
            description.set(
                "Kotlin Multiplatform SDK for on-device large language models: LiteRT-LM inference, " +
                    "resumable model downloads, model import and local document search (RAG) on Android and iOS.",
            )
            url.set("https://github.com/NeoMambiOrg/freedom-offline-ai")
            inceptionYear.set("2025")
            licenses {
                license {
                    name.set("Apache-2.0")
                    url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                    distribution.set("repo")
                }
            }
            organization {
                name.set("Neo Mambi, LLC")
                url.set("https://neomambi.com")
            }
            developers {
                developer {
                    id.set("OrelvisL")
                    name.set("OrelvisL")
                    email.set("orelvis15@gmail.com")
                    organization.set("Neo Mambi, LLC")
                }
            }
            scm {
                url.set("https://github.com/NeoMambiOrg/freedom-offline-ai")
                connection.set("scm:git:https://github.com/NeoMambiOrg/freedom-offline-ai.git")
                developerConnection.set("scm:git:ssh://git@github.com/NeoMambiOrg/freedom-offline-ai.git")
            }
            issueManagement {
                system.set("GitHub")
                url.set("https://github.com/NeoMambiOrg/freedom-offline-ai/issues")
            }
        }
    }
    repositories {
        // `./gradlew publishAllPublicationsToPagesRepository` writes a Maven
        // layout into build/maven; the release workflow copies it to gh-pages.
        maven {
            name = "pages"
            url = uri(layout.buildDirectory.dir("maven"))
        }
    }
}
