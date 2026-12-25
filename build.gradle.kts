import com.vanniktech.maven.publish.MavenPublishBaseExtension

plugins {
    alias(libs.plugins.kotlinMultiplatform) apply false
    alias(libs.plugins.multiplatformLibrary) apply false
    alias(libs.plugins.mavenPublish) apply false
}

// Publishing to Maven Central, shared by every module. Each module sets its own `description`.
subprojects {
    // The licences of the work Kucene is derived from ask for their notices to travel with it.
    val notices = rootProject.files("LICENSE", "LICENSE-THIRD-PARTY", "NOTICE")
    tasks.withType<org.gradle.jvm.tasks.Jar>().matching { it.name == "jvmJar" || it.name.endsWith("ourcesJar") }.configureEach {
        from(notices) { into("META-INF") }
    }

    // Each module's agent skill travels in its sources jars, so whoever resolves a version gets the guidance for it.
    tasks.withType<Zip>()
        .matching { it.name == "sourcesJar" || it.name.endsWith("SourcesJar") }
        .configureEach {
            from("src/commonMain/skills") {
                include("*/SKILL.md", "*/references/**", "*/assets/**")
                into("commonMain/skills")
            }
        }

    pluginManager.withPlugin("com.vanniktech.maven.publish") {
        extensions.configure<MavenPublishBaseExtension> {
            // Central is a target, and artifacts are signed, only when the project's signing key is passed in, as the
            // release workflow does (ORG_GRADLE_PROJECT_signingInMemoryKey). A `signing.*` key or Central token that a
            // developer keeps in ~/.gradle/gradle.properties for other projects is therefore never used by accident.
            if (providers.gradleProperty("signingInMemoryKey").isPresent) {
                // Releases the deployment as soon as Central has validated it. A released version can't be withdrawn.
                publishToMavenCentral(automaticRelease = true)
                signAllPublications()
            }

            pom {
                name.set(project.name)
                description.set(
                    provider {
                        "${project.description} Part of Kucene, an independent, open-source community port of " +
                            "Apache Lucene to Kotlin Multiplatform."
                    },
                )
                inceptionYear.set("2026")
                url.set("https://github.com/oddlyclever/kucene")
                licenses {
                    license {
                        name.set("Apache-2.0")
                        url.set("https://www.apache.org/licenses/LICENSE-2.0.txt")
                        distribution.set("repo")
                    }
                }
                developers {
                    developer {
                        id.set("bpappin")
                        name.set("bpappin")
                        url.set("https://github.com/bpappin")
                        organization.set("Oddly Clever")
                        organizationUrl.set("https://github.com/oddlyclever")
                    }
                }
                scm {
                    url.set("https://github.com/oddlyclever/kucene")
                    connection.set("scm:git:https://github.com/oddlyclever/kucene.git")
                    developerConnection.set("scm:git:ssh://git@github.com/oddlyclever/kucene.git")
                }
            }
        }
    }
}
