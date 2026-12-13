import java.io.File
import org.gradle.api.file.DirectoryProperty
import org.gradle.api.file.RegularFileProperty
import org.gradle.api.tasks.InputFile
import org.gradle.api.tasks.OutputDirectory
import org.gradle.api.tasks.PathSensitive
import org.gradle.api.tasks.PathSensitivity
import org.gradle.api.tasks.TaskAction

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

abstract class StageDgisKey : DefaultTask() {
    @get:InputFile
    @get:PathSensitive(PathSensitivity.NONE)
    abstract val keyFile: RegularFileProperty

    @get:OutputDirectory
    abstract val assetsDirectory: DirectoryProperty

    @TaskAction
    fun stage() {
        keyFile.get().asFile.copyTo(
            assetsDirectory.file("dgissdk.key").get().asFile,
            overwrite = true,
        )
    }
}

val appProjectDirectory = rootProject.layout.projectDirectory.asFile
val dgisKeyFile = providers.gradleProperty("dgisSdkKeyFile")
    .orElse(providers.environmentVariable("DGIS_SDK_KEY_FILE"))
    .orElse(providers.fileContents(rootProject.layout.projectDirectory.file("dgis-key.local")).asText.map(String::trim))
    .orElse("dgissdk.key")
    .map { path -> appProjectDirectory.resolve(File(path)) }

android {
    namespace = "kz.uralsk.citymap"
    compileSdk = 37

    defaultConfig {
        applicationId = "kz.uralsk.citymap"
        minSdk = 26
        targetSdk = 36
        versionCode = 2
        versionName = "0.2"
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    buildFeatures {
        compose = true
    }

    androidResources {
        ignoreAssetsPatterns.addAll(listOf("places-LICENSE.txt", "city-mask.geojson"))
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

androidComponents {
    onVariants { variant ->
        val stageKey = tasks.register<StageDgisKey>("stage${variant.name.replaceFirstChar(Char::uppercaseChar)}DgisKey") {
            keyFile.fileProvider(dgisKeyFile)
        }
        variant.sources.assets?.addGeneratedSourceDirectory(stageKey, StageDgisKey::assetsDirectory)
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.15.0")
    implementation(platform("androidx.compose:compose-bom:2025.12.01"))
    implementation("androidx.activity:activity-compose:1.12.2")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.compose.material3:material3")

    implementation("ru.dgis.sdk:sdk-map:14.3.0")
}
