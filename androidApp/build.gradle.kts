import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.androidApplication)
    alias(libs.plugins.composeCompiler)
}

kotlin {
    compilerOptions {
        jvmTarget = JvmTarget.JVM_11
    }
}

dependencies {
    implementation(projects.shared)
    implementation(projects.core.model)
    implementation(projects.core.designsystem)
    implementation(projects.core.security)
    implementation(projects.core.database)
    implementation(projects.core.ssh)
    implementation(projects.core.terminal)
    // Phase 6: ContentResolver-backed transfer streams bound into Koin from the app module;
    // widget code still imports the staged-action type from feature:servers.
    implementation(projects.feature.files)
    implementation(projects.feature.servers)
    // MainActivity builds the SnippetScheduleHealth map passed into the shared App shell.
    implementation(projects.feature.settings)
    // Widget taps reuse the one gated-action decision rule; callbacks stay thin adapters.
    implementation(projects.feature.actionGate)

    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.appcompat)
    implementation(libs.androidx.biometric)
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.work.runtime.ktx)
    implementation(libs.androidx.lifecycle.process)
    implementation(libs.androidx.glance.appwidget)
    implementation(libs.androidx.glance.material3)
    implementation(libs.vico.compose.glance)
    implementation(libs.koin.android)
    implementation(libs.koin.compose)
    implementation(libs.kermit)

    // Kairn self-update stack. All of these are Android/JVM-only artifacts; the shared
    // module never references them (see AppUpdatesBridge in core:model).
    implementation(libs.kairn.core)
    implementation(libs.kairn.whatsnew)
    implementation(libs.kairn.http.okhttp)
    implementation(libs.kairn.source.github)
    implementation(libs.kairn.storage.datastore)
    implementation(libs.kairn.android)
    implementation(libs.kairn.ui.compose)

    implementation(libs.compose.uiToolingPreview)
    debugImplementation(libs.compose.uiTooling)

    testImplementation(libs.junit)
    testImplementation(libs.kotlin.test)
    testImplementation(libs.kotlin.testJunit)
    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.robolectric)
}

android {
    namespace = "com.raulshma.grack"
    compileSdk = libs.versions.android.compileSdk.get().toInt()

    val resolvedVersionName = (providers.gradleProperty("versionName").orNull
        ?: System.getenv("GLASSRACK_VERSION_NAME")
        ?: "0.0.3").removePrefix("v")
    val resolvedVersionCode = (providers.gradleProperty("versionCode").orNull
        ?: System.getenv("GLASSRACK_VERSION_CODE"))
        ?.toIntOrNull()
        ?: 1

    val keystorePath = providers.gradleProperty("signing.keystoreFile").orNull
        ?: System.getenv("ANDROID_KEYSTORE_PATH")
    val keystorePassword = providers.gradleProperty("signing.keystorePassword").orNull
        ?: System.getenv("ANDROID_KEYSTORE_PASSWORD")
    val releaseKeyAlias = providers.gradleProperty("signing.keyAlias").orNull
        ?: System.getenv("ANDROID_KEY_ALIAS")
    val releaseKeyPassword = providers.gradleProperty("signing.keyPassword").orNull
        ?: System.getenv("ANDROID_KEY_PASSWORD")

    defaultConfig {
        applicationId = "com.raulshma.grack"
        minSdk = libs.versions.android.minSdk.get().toInt()
        targetSdk = libs.versions.android.targetSdk.get().toInt()
        versionCode = resolvedVersionCode
        versionName = resolvedVersionName
        ndk {
            abiFilters += listOf("arm64-v8a")
        }
    }
    signingConfigs {
        if (!keystorePath.isNullOrBlank() &&
            !keystorePassword.isNullOrBlank() &&
            !releaseKeyAlias.isNullOrBlank() &&
            !releaseKeyPassword.isNullOrBlank()
        ) {
            val keystoreFile = file(keystorePath)
            if (keystoreFile.exists()) {
                create("release") {
                    storeFile = keystoreFile
                    storePassword = keystorePassword
                    keyAlias = releaseKeyAlias
                    keyPassword = releaseKeyPassword
                }
            }
        }
    }
    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/versions/9/OSGI-INF/MANIFEST.MF"
        }
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            signingConfig = signingConfigs.findByName("release")
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
    buildFeatures {
        compose = true
    }
    testOptions {
        unitTests.isIncludeAndroidResources = true
    }
}
