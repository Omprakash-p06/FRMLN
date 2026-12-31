import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.detekt)
    alias(libs.plugins.ktlint)
}

val keystorePropsFile = rootProject.file("keystore.properties")
val keystoreProps =
    Properties().apply {
        if (keystorePropsFile.exists()) {
            keystorePropsFile.inputStream().use { load(it) }
        }
    }

fun signingProp(
    propKey: String,
    envKey: String,
): String? =
    keystoreProps.getProperty(propKey)?.takeIf { it.isNotBlank() }
        ?: System.getenv(envKey)?.takeIf { it.isNotBlank() }

val releaseStorePath = signingProp("storeFile", "FRMLN_KEYSTORE_PATH")
val releaseStorePassword = signingProp("storePassword", "FRMLN_STORE_PASSWORD")
val releaseKeyAlias = signingProp("keyAlias", "FRMLN_KEY_ALIAS")
val releaseKeyPassword = signingProp("keyPassword", "FRMLN_KEY_PASSWORD")
val releaseStoreFile: File? =
    releaseStorePath?.let { path ->
        File(path).let { if (it.isAbsolute) it else rootProject.file(path) }
    }
val hasReleaseSigning =
    releaseStoreFile?.exists() == true &&
        releaseStorePassword != null &&
        releaseKeyAlias != null &&
        releaseKeyPassword != null

fun escapedBuildConfig(
    propKey: String,
    envKey: String,
): String =
    signingProp(propKey, envKey)
        .orEmpty()
        .replace("\\", "\\\\")
        .replace("\"", "\\\"")

val updateFeed = escapedBuildConfig("updateFeed", "FRMLN_UPDATE_FEED")
val c2paTsaUrl = escapedBuildConfig("c2paTsaUrl", "FRMLN_C2PA_TSA_URL")
val attestationBaseUrl = escapedBuildConfig("attestationBaseUrl", "FRMLN_ATTESTATION_BASE_URL")

android {
    namespace = "com.frmln.camera"
    compileSdk = 36 // Required by c2pa-android:0.1.2 (and androidx.core 1.17.0); targetSdk stays 35

    defaultConfig {
        applicationId = "com.frmln.camera"
        minSdk = 28 // Required by c2pa-android (API 28+) and androidx.webgpu (API 26+)
        targetSdk = 35
        versionCode = 28
        versionName = "1.0.0"
        buildConfigField("String", "UPDATE_FEED", "\"$updateFeed\"")
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
        buildConfigField("String", "FRMLN_C2PA_TSA_URL", "\"$c2paTsaUrl\"")
        buildConfigField("String", "FRMLN_ATTESTATION_BASE_URL", "\"$attestationBaseUrl\"")
        buildConfigField(
            "String",
            "FRMLN_GPU_RUNTIME_VERSION",
            "\"androidx.webgpu:${libs.versions.webgpu.get()}\"",
        )
    }

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = releaseStoreFile
                storePassword = releaseStorePassword
                keyAlias = releaseKeyAlias
                keyPassword = releaseKeyPassword
            }
        }
    }

    buildTypes {
        release {
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro",
            )
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    kotlinOptions {
        jvmTarget = "17"
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }

    lint {
        abortOnError = true
        warningsAsErrors = false
    }
}

detekt {
    buildUponDefaultConfig = true
    config.setFrom(files("$rootDir/config/detekt/detekt.yml"))
}

dependencies {
    implementation(project(":modules:core-imaging"))
    implementation(project(":modules:editor"))
    implementation("androidx.work:work-runtime-ktx:2.10.1")
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.lifecycle.runtime.ktx)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.activity.compose)
    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.ui.graphics)
    implementation(libs.androidx.compose.ui.tooling.preview)
    implementation(libs.androidx.compose.material3)
    implementation(libs.androidx.exifinterface)
    implementation(libs.androidx.webgpu)
    implementation(libs.c2pa.android)
    implementation("org.bouncycastle:bcpkix-jdk18on:1.81")
    implementation(libs.kotlinx.coroutines.android)

    debugImplementation(libs.androidx.compose.ui.tooling)
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
    androidTestImplementation(libs.androidx.junit)
    androidTestImplementation(libs.androidx.espresso.core)
}
