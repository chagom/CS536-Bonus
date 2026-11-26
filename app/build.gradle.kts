import java.util.Properties

plugins {
    alias(libs.plugins.android.application)
}

// Optional overrides from the git-ignored local.properties (no secrets: the model key stays
// on the laptop agent server).
val localProperties = Properties().apply {
    val file = rootProject.file("local.properties")
    if (file.exists()) file.inputStream().use { load(it) }
}

android {
    namespace = "com.goeum.bonusglass"
    compileSdk {
        version = release(37)
    }

    defaultConfig {
        applicationId = "com.goeum.bonusglass"
        minSdk = 26
        targetSdk = 36
        versionCode = 1
        versionName = "1.0"

        ndk {
            abiFilters += "arm64-v8a"
        }

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Laptop agent server; reachable over USB after `adb reverse tcp:8095 tcp:8095`.
        val agentServerUrl = localProperties.getProperty("agent.serverUrl", "http://127.0.0.1:8095")
        buildConfigField("String", "AGENT_SERVER_URL", "\"$agentServerUrl\"")
    }

    buildFeatures {
        buildConfig = true
    }

    // Field trials over HTTP/3 to the replay VM: its self-signed certificate lives in the
    // git-ignored src/vmquic (it carries the VM's address). Without that folder debug builds
    // trust only the system certificates, as before.
    val vmQuic = file("src/vmquic").exists()
    sourceSets.getByName("debug") { if (vmQuic) res.srcDir("src/vmquic/res") }
    buildTypes {
        getByName("debug") {
            manifestPlaceholders["networkSecurityConfig"] = if (vmQuic) "@xml/nsc_vmquic" else "@xml/nsc_default"
        }
        release {
            optimization {
                enable = true
                packageScope = setOf("androidx.**", "kotlin.**", "kotlinx.**")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_11
        targetCompatibility = JavaVersion.VERSION_11
    }
}

dependencies {
    implementation("org.opencv:opencv:4.13.0")
    implementation(libs.activity.ktx)
    implementation(libs.appcompat)
    implementation(libs.constraintlayout)
    implementation(libs.material)
    testImplementation(libs.junit)
    androidTestImplementation(libs.espresso.core)
    androidTestImplementation(libs.ext.junit)
}
