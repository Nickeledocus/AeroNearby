import java.util.Properties

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

val keystoreFile = rootProject.file("keystore.properties")
val keystore = Properties().apply {
    if (keystoreFile.exists()) keystoreFile.inputStream().use { load(it) }
}

android {
    namespace = "nl.aeronearby"
    compileSdk = 35

    defaultConfig {
        applicationId = "nl.aeronearby"
        minSdk = 31
        targetSdk = 35
        versionCode = 4
        versionName = "1.3"
    }
    // Optioneel: onderteken met een eigen sleutel. Zonder keystore.properties gebruikt
    // Android Studio de standaard debugsleutel van je computer.
    signingConfigs {
        if (keystoreFile.exists()) {
            getByName("debug") {
                storeFile = rootProject.file(keystore.getProperty("storeFile"))
                storePassword = keystore.getProperty("storePassword")
                keyAlias = keystore.getProperty("keyAlias")
                keyPassword = keystore.getProperty("keyPassword")
            }
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
