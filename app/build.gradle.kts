import com.android.build.api.dsl.ApplicationExtension
import com.google.gms.googleservices.GoogleServicesPlugin.MissingGoogleServicesStrategy
import java.security.MessageDigest
import javax.inject.Inject
import org.gradle.process.CommandLineArgumentProvider

plugins {
    id("com.android.application")
    id("com.google.devtools.ksp")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.gms.google-services")
}

// The app builds without Firebase; AI features stay unavailable until the config is added.
googleServices {
    missingGoogleServicesStrategy = MissingGoogleServicesStrategy.IGNORE
}

configure<ApplicationExtension> {
    compileSdk {
        version = release(37) {
            minorApiLevel = 2
        }
    }

    defaultConfig {
        applicationId = "com.example.mymaser"
        minSdk = 30
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            // What phones have: for each of an emulator's or some Chromebooks', ONNX Runtime alone
            // would add 35 MB.
            //noinspection ChromeOsAbiSupport
            ndk { abiFilters += listOf("arm64-v8a", "armeabi-v7a") }
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    sourceSets {
        getByName("androidTest").assets.directories.add("$projectDir/schemas")
    }
    namespace = "com.example.mymaser"
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

kotlin {
    jvmToolchain(17)
}

dependencies {

    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.appcompat)
    implementation(libs.material)
    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)
    implementation(libs.androidx.sqlite.framework)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.material.icons.extended)
    implementation(libs.androidx.animation)
    implementation(libs.androidx.ui.tooling.preview)
    debugImplementation(libs.androidx.ui.tooling)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.navigation.compose)
    implementation(libs.androidx.datastore.preferences)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.ai)
    implementation(libs.firebase.appcheck.playintegrity)
    debugImplementation(libs.firebase.appcheck.debug)
    implementation(libs.mlkit.document.scanner)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.play.services.auth)
    implementation(libs.pdfbox.android)
    implementation(libs.sqlcipher.android)
    implementation(libs.onnxruntime.android)

    testImplementation(libs.junit)
    testImplementation(libs.org.json)
    // The same as on the phone, with the native code of computers.
    testImplementation(libs.onnxruntime)
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
    androidTestImplementation(libs.androidx.room.testing)
}

/** The models that read photos and scans on the phone. They're too large for git. */
val ocrModels: Configuration = configurations.create("ocrModels") {
    isCanBeConsumed = false
    isTransitive = false
}

dependencies {
    ocrModels(libs.heocr) { artifact { type = "whl" } }
}

/** Copies some files out of a zip, after checking that each is exactly the one expected. */
abstract class ExtractModels @Inject constructor(private val archives: ArchiveOperations) :
    DefaultTask() {
    @get:InputFiles
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val zip: ConfigurableFileCollection

    /** The path of each file in the zip, and its SHA-256. */
    @get:Input
    abstract val files: MapProperty<String, String>

    /** The assets, with the models in a folder of their own. */
    @get:OutputDirectory
    abstract val assets: DirectoryProperty

    @TaskAction
    fun extract() {
        val found = archives.zipTree(zip.singleFile).matching { include(files.get().keys) }
        // A model that was replaced by another would be packaged with it.
        val folder = assets.dir("ocr").get().asFile.apply {
            deleteRecursively()
            mkdirs()
        }
        files.get().forEach { (path, expected) ->
            val bytes = found.matching { include(path) }.singleFile.readBytes()
            val sha256 = MessageDigest.getInstance("SHA-256").digest(bytes)
                .joinToString("") { "%02x".format(it) }
            if (sha256 != expected) throw GradleException("$path isn't the expected file: $sha256")
            folder.resolve(path.substringAfterLast('/')).writeBytes(bytes)
        }
    }
}

val extractOcrModels = tasks.register<ExtractModels>("extractOcrModels") {
    description = "Takes the models that read photos and scans out of HeOCR's package."
    zip.from(ocrModels)
    files = mapOf(
        "heocr/models_data/ppocrv5_mobile_det.onnx" to
            "a431985659dc921974177a95adcfbb90fd9e51989a5e04d70d0b75f597b6e61d",
        "heocr/models_data/heocr_lines_modern.onnx" to
            "e046c16fda0c3e34742eb8c97c26761621a1771e260a321ff3771068a0fe0a87",
        "heocr/models_data/NOTICE.ppocrv5_mobile_det" to
            "0808e5625003dfe6f97cbdda9db4fbc1f6b1bdb6079c44ecacaded36159d56ab",
        "heocr/models_data/LICENSE.ppocrv5_mobile_det" to
            "da0d7089f8a95029e024c7f09e7172220b7525244d9076dfea0b309be661fb62",
        "heocr/models_data/NOTICE.heocr_lines_modern" to
            "f9f86c8eb91b08aca6a92bf4af0746989efbd142a07f51b3fa9a8dc263704e61",
        "heocr/models_data/LICENSE.heocr_lines_modern" to
            "da0d7089f8a95029e024c7f09e7172220b7525244d9076dfea0b309be661fb62",
        "heocr/models_data/CREDITS.heocr_lines_modern.txt" to
            "047f58def15917a183ada746d6af8b370f823b35846c57cecac81d0336dd4073"
    )
    assets = layout.buildDirectory.dir("ocrModels")
}

androidComponents {
    onVariants { variant ->
        variant.sources.assets?.addGeneratedSourceDirectory(extractOcrModels, ExtractModels::assets)
    }
}

// The tests read a drawn statement with the same models.
tasks.withType<Test>().configureEach {
    val models = extractOcrModels.flatMap { it.assets }
    inputs.dir(models).withPathSensitivity(PathSensitivity.RELATIVE).withPropertyName("ocrModels")
    jvmArgumentProviders.add(
        CommandLineArgumentProvider { listOf("-DocrModels=${models.get()}/ocr") }
    )
}
