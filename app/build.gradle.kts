import java.util.Properties
import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.kotlin.serialization)
    alias(libs.plugins.ksp)
    alias(libs.plugins.google.services)
}

// The Drive-sync web OAuth client ID isn't a secret, but it's environment-specific setup
// (created by whoever runs this build in their own Google Cloud project), so it's read from
// local.properties — same file that already holds sdk.dir — rather than hardcoded in source.
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val googleWebClientId: String = localProperties.getProperty("GOOGLE_WEB_CLIENT_ID", "")

// Bob's Managed Agent IDs, written by managed-agents/setup.sh into a gitignored ids.env. They're
// account-specific rather than secret; a build without the file has blank IDs and Bob says he
// isn't set up.
val bobIds = Properties().apply {
    val file = rootProject.file("managed-agents/ids.env")
    if (file.exists()) file.inputStream().use { load(it) }
}
fun bobId(key: String): String = bobIds.getProperty(key, "").trim()

// The release signing key and its passwords, in a gitignored keystore.properties beside the
// gitignored .jks (see RELEASE_SIGNING.md). Lose them and published installs can never be updated.
// Without the file, release builds fall back to the debug key so they can still be built and tested.
val keystoreProperties = Properties().apply {
    val file = rootProject.file("keystore.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}
val hasReleaseKey = keystoreProperties.getProperty("storeFile")?.let { rootProject.file(it).exists() } == true

android {
    namespace = "com.garagelog.app"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        // com.garagelog.app was already taken on Play. Can never change once published.
        applicationId = "com.createak.garagelog"
        minSdk = 26
        targetSdk = 37
        versionCode = 1
        versionName = "1.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"$googleWebClientId\"")
        buildConfigField("String", "BOB_AGENT_ID", "\"${bobId("BOB_AGENT_ID")}\"")
        buildConfigField("String", "BOB_ENVIRONMENT_ID", "\"${bobId("BOB_ENVIRONMENT_ID")}\"")
        buildConfigField("String", "BOB_NOTES_STORE_ID", "\"${bobId("BOB_MEMORY_STORE_ID")}\"")
        buildConfigField("String", "BOB_DATA_STORE_ID", "\"${bobId("BOB_DATA_STORE_ID")}\"")
        // The garage's Bob server (functions/index.js, build step 6), used while in a shared garage.
        buildConfigField("String", "BOB_PROXY_URL", "\"https://us-central1-garage-log-1d7b1.cloudfunctions.net/bob\"")
        // Garage Log Plus purchase check (functions/billing.js verifyPurchase).
        buildConfigField("String", "PLUS_VERIFY_URL", "\"https://us-central1-garage-log-1d7b1.cloudfunctions.net/verifyPurchase\"")
    }

    signingConfigs {
        if (hasReleaseKey) {
            create("release") {
                storeFile = rootProject.file(keystoreProperties.getProperty("storeFile"))
                storePassword = keystoreProperties.getProperty("storePassword")
                keyAlias = keystoreProperties.getProperty("keyAlias")
                keyPassword = keystoreProperties.getProperty("keyPassword")
            }
        }
    }

    buildTypes {
        release {
            // R8 (full mode by default since AGP 8) strips unused code and resources: most of the
            // material-icons-extended library, for one. Every library here ships its own keep rules,
            // and the app avoids reflection (Firestore through maps, generated serializers).
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            // Google sign-in needs this key's SHA-1 registered in Firebase too (RELEASE_SIGNING.md).
            signingConfig = signingConfigs.getByName(if (hasReleaseKey) "release" else "debug")
            // The published app reaches Bob only through the garage server, which swaps in the real
            // ids (functions/index.js), so release builds carry none of the account's ids.
            buildConfigField("String", "BOB_AGENT_ID", "\"\"")
            buildConfigField("String", "BOB_ENVIRONMENT_ID", "\"\"")
            buildConfigField("String", "BOB_NOTES_STORE_ID", "\"\"")
            buildConfigField("String", "BOB_DATA_STORE_ID", "\"\"")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

// Debug builds keep the app's original id, so they still update the copies installed before the
// Play release, and can sit beside the Play version (a different signing key can't replace it).
androidComponents {
    onVariants(selector().withBuildType("debug")) { it.applicationId.set("com.garagelog.app") }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    // Garage Log Plus subscriptions (data/plus/BillingManager).
    implementation(libs.billing)

    // Shared garages (multi-user). No Analytics, deliberately.
    implementation(platform(libs.firebase.bom))
    implementation(libs.firebase.auth)
    implementation(libs.firebase.firestore)
    implementation(libs.firebase.storage)
    implementation(libs.androidx.core)
    implementation(libs.androidx.core.splashscreen)
    implementation(libs.androidx.lifecycle.runtime)
    implementation(libs.androidx.lifecycle.viewmodel.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)
    implementation(libs.androidx.activity.compose)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.ui)
    implementation(libs.androidx.ui.graphics)
    implementation(libs.androidx.material3)
    implementation(libs.androidx.material.icons.extended)

    implementation(libs.androidx.room.runtime)
    ksp(libs.androidx.room.compiler)

    implementation(libs.kotlinx.serialization.json)
    implementation(libs.coil.compose)

    implementation(libs.androidx.credentials)
    implementation(libs.androidx.credentials.play.services.auth)
    implementation(libs.googleid)
    implementation(libs.play.services.auth)
    implementation(libs.androidx.work.runtime)
    implementation(libs.okhttp)
    implementation(libs.androidx.glance.appwidget)

    testImplementation(libs.junit)

    // Tests that need a real database run on an emulator: gradlew connectedDebugAndroidTest.
    // It uninstalls the app afterwards, so never run it with a phone holding real records attached.
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}
