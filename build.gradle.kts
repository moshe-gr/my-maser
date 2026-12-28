plugins {
    id("com.android.application") version "9.5.3" apply false
    id("com.google.devtools.ksp") version "2.3.16" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.5.0" apply false
    id("com.google.gms.google-services") version "4.6.0" apply false
    id("com.google.firebase.appdistribution") version "5.3.1" apply false
}

tasks.register<Delete>("clean") {
    description = ""
    delete(layout.buildDirectory.asFile)
}
