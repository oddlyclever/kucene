import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.multiplatformLibrary)
    alias(libs.plugins.mavenPublish)
}

group = libs.versions.group.get()
version = libs.versions.versionName.get()
description = "Pure-Kotlin OpenNLP sentence detection, tokenization, POS tagging, chunking, lemmatization and NER for Kucene."

kotlin {
    explicitApi()
    jvmToolchain(libs.versions.javaVersion.get().toInt())

    jvm()

    android {
        namespace = "${libs.versions.namespace.get()}.kucene.analysis.opennlp"
        compileSdk {
            version = release(libs.versions.android.compileSdk.get().toInt()) {
                minorApiLevel = libs.versions.android.compileSdkMinor.get().toInt()
            }
        }
        minSdk = libs.versions.android.minSdk.get().toInt()

        compilerOptions {
            jvmTarget.set(JvmTarget.fromTarget(libs.versions.javaVersion.get()))
        }
    }

    macosArm64()
    linuxX64()
    linuxArm64()
    mingwX64()

    iosArm64()
    iosSimulatorArm64()

    js {
        browser()
    }

    @OptIn(ExperimentalWasmDsl::class)
    wasmJs {
        browser()
    }

    sourceSets {
        commonMain {
            dependencies {
                api(projects.kuceneCore)
                api(projects.kuceneAnalysis)
            }
        }
        commonTest {
            dependencies {
                implementation(libs.kotlin.test)
            }
        }
        jvmTest {
            dependencies {
                implementation(libs.lucene.core)
                implementation(libs.lucene.analysis.common)
                implementation(libs.lucene.analysis.opennlp)
            }
        }
    }
}
