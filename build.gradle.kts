import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    id("com.android.application") version "8.13.2"
    id("org.jetbrains.kotlin.android") version "2.3.10"
}

// The release key: the workflow writes release.keystore from the GitHub secret KEYSTORE_B64.
// Without it the build still works, signed with a temporary debug key (fine for testing,
// but an APK signed that way cannot be updated over later ones signed with the real key).
val releaseKeystore = File(rootDir, "release.keystore")

android {
    namespace = "com.kandel.browser"
    compileSdk = 36

    defaultConfig {
        applicationId = "com.kandel.browser"
        minSdk = 26
        targetSdk = 35
        versionCode = 1
        versionName = "0.1"
        // Where the Kandel engine runs: one line in kandel-url.txt. It can also be changed inside the app.
        val serverUrl = File(rootDir, "kandel-url.txt").takeIf { it.exists() }
            ?.readLines()?.firstOrNull()?.trim().orEmpty().replace("\"", "")
        buildConfigField("String", "DEFAULT_SERVER_URL", "\"${serverUrl.ifEmpty { "http://127.0.0.1:3180" }}\"")
    }

    signingConfigs {
        if (releaseKeystore.exists()) {
            create("release") {
                storeFile = releaseKeystore
                storePassword = System.getenv("KEYSTORE_PASSWORD")
                keyAlias = System.getenv("KEY_ALIAS")
                keyPassword = System.getenv("KEY_PASSWORD")
            }
        }
    }

    buildTypes {
        release {
            // Small app: no shrinking, so there is nothing to break the WebView at runtime
            isMinifyEnabled = false
            signingConfig = if (releaseKeystore.exists()) signingConfigs.getByName("release")
                            else signingConfigs.getByName("debug")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    buildFeatures {
        buildConfig = true
    }
}

kotlin {
    compilerOptions { jvmTarget.set(JvmTarget.JVM_17) }
}
