plugins {
    alias(libs.plugins.android)
    alias(libs.plugins.kotlin)
    alias(libs.plugins.compose)
}

android {
    lint { disable += "ViewConstructor" }
    namespace = "ua.serials.client"
    compileSdk = 35
    defaultConfig {
        applicationId = "ua.serials.client"
        minSdk = 23
        targetSdk = 35
        versionCode = 10
        versionName = "1.9"
    }
    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}

dependencies {
    implementation(platform(libs.bom))
    implementation(libs.material)
    implementation(libs.icons)
    implementation(libs.activity)
    implementation(libs.runtime)
    implementation(libs.viewmodel)
    implementation(libs.coil)
    implementation(libs.jsoup)
    implementation(libs.preferences)
    implementation(libs.profile)
    implementation(libs.recycler)
    testImplementation(libs.junit)
    testImplementation(libs.coroutinesTest)
}
