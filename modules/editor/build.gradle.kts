import java.io.File
import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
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

android {
    namespace = "com.frmln.editor"
    compileSdk = 36
    defaultConfig {
        applicationId = "com.frmln.editor"
        minSdk = 28
        targetSdk = 35
        versionCode = 22
        versionName = "1.0.0-rc.20"
        ndk { abiFilters += listOf("arm64-v8a") }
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

dependencies {
    implementation(project(":modules:core-imaging"))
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
    testImplementation(libs.junit)
    testImplementation("org.json:json:20240303")
}
