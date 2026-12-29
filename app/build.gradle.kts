plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
    alias(libs.plugins.kotlin.compose)
    alias(libs.plugins.ksp)
}

android {
    namespace = "de.kilian.applimit"
    compileSdk = 36
    buildToolsVersion = "36.0.0"

    defaultConfig {
        applicationId = "de.kilian.applimit"
        minSdk = 36
        targetSdk = 36
        versionCode = 10
        versionName = "1.2"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    // Android accepts an update only with the key of the installed app. Put that key here;
    // without the file, Gradle uses the default debug key of the computer.
    signingConfigs.getByName("debug") {
        rootProject.file("debug.keystore").takeIf { it.exists() }?.let { storeFile = it }
    }

    // Android uninstalls the tested app after a run. With its own id, that never hits the real app.
    buildTypes.create("e2e") {
        initWith(buildTypes.getByName("debug"))
        applicationIdSuffix = ".e2e"
    }
    testBuildType = "e2e"

    buildFeatures {
        compose = true
    }
}

kotlin {
    jvmToolchain(17)
}

dependencies {
    implementation(libs.androidx.core.ktx)
    implementation(libs.androidx.activity.compose)
    implementation(libs.androidx.lifecycle.runtime.compose)

    implementation(libs.androidx.room.runtime)
    implementation(libs.androidx.room.ktx)
    implementation(libs.androidx.work.runtime)
    ksp(libs.androidx.room.compiler)

    implementation(platform(libs.androidx.compose.bom))
    implementation(libs.androidx.compose.ui)
    implementation(libs.androidx.compose.material3)

    testImplementation(libs.junit)
    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.junit)
}
