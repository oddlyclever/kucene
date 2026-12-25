import org.jetbrains.kotlin.gradle.ExperimentalWasmDsl
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.kotlinMultiplatform)
    alias(libs.plugins.multiplatformLibrary)
    alias(libs.plugins.mavenPublish)
}

group = libs.versions.group.get()
version = libs.versions.versionName.get()
description = "2D and temporal spatial strategies, prefix trees, bounding-box and point-vector indexing for Kucene."

kotlin {
    explicitApi()
    jvmToolchain(libs.versions.javaVersion.get().toInt())

    jvm()

    android {
        namespace = "${libs.versions.namespace.get()}.kucene.spatial"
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
                api(projects.kuceneSpatial3d)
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
                implementation(libs.lucene.spatial.extras)
                implementation(libs.lucene.spatial3d)
                implementation(projects.kuceneCompatLucene10)
            }
        }
    }
}
