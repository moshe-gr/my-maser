pluginManagement {
    repositories {
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Only for the models that read photos. PyPI has no Gradle metadata, so what's in the file is
        // checked against its known SHA-256 when it's taken out: see app/build.gradle.kts.
        exclusiveContent {
            forRepository {
                ivy("https://files.pythonhosted.org/packages/") {
                    patternLayout {
                        artifact(
                            "d2/64/151cc83cb692899123d45369a982b860e929f3fc3ae8a86ec288a0294fa7/" +
                                "[module]-[revision]-py3-none-any.[ext]"
                        )
                    }
                    metadataSources { artifact() }
                }
            }
            filter { includeModule("org.heocr", "heocr") }
        }
        // jcenter() // Warning: this repository is going to shut down soon - removing deprecated jcenter
    }
}
rootProject.name = "My Maser"
include(":app")
