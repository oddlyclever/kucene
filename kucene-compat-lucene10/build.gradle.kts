import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.multiplatformLibrary)
    alias(libs.plugins.mavenPublish)
}

group = libs.versions.group.get()
version = libs.versions.versionName.get()
description = "Reads and writes Apache Lucene 10 indexes with Kucene."

kotlin {
    explicitApi()
    jvmToolchain(libs.versions.javaVersion.get().toInt())

    jvm()

    android {
        namespace = "${libs.versions.namespace.get()}.kucene.compat.lucene10"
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
                api(projects.kuceneCompatLucene)
                // The writer takes core documents, analyzers and column batches (ADR-0008).
                api(projects.kuceneCore)
                // Lucene 10.0 and 10.1 indexes use the Lucene 9 block tree (and 10.0 the 9.12 postings).
                implementation(projects.kuceneCompatLucene9)
            }
        }
        commonTest {
            dependencies {
                implementation(libs.kotlin.test)
                // Runs kucene-core's IndexSearcher over Lucene 10 segments through the store bridge.
                implementation(projects.kuceneCore)
            }
        }
        jvmTest {
            dependencies {
                implementation(libs.lucene.core)
                implementation(libs.lucene.codecs)
                implementation(libs.lucene.backward.codecs)
                implementation(libs.lucene.facet)
                implementation(libs.lucene.grouping)
                implementation(libs.lucene.queries)
                implementation(libs.lucene.join)
                implementation(libs.lucene.expressions)
                implementation(libs.lucene.sandbox)
                implementation(libs.lucene.misc)
                implementation(libs.lucene.monitor)
            }
        }
    }
}
