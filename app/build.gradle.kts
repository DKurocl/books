plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

val robolectricSdk by configurations.creating

android {
    namespace = "dev.dkurocl.books"
    compileSdk = 36
    defaultConfig {
        applicationId = "dev.dkurocl.books"
        minSdk = 35
        targetSdk = 36
        versionCode = 10100
        versionName = "1.1.0"
    }
    buildTypes.getByName("release") {
        ndk.abiFilters += "arm64-v8a"
    }
    sourceSets.getByName("test").resources.srcDir("schemas")
    testOptions.unitTests {
        isIncludeAndroidResources = true
        all { test ->
            test.inputs.files(robolectricSdk)
            test.doFirst {
                test.systemProperty("robolectric.dependency.dir", robolectricSdk.singleFile.parent)
            }
        }
    }
    buildFeatures { compose = true }
    compileOptions {
        isCoreLibraryDesugaringEnabled = true
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
}
ksp { arg("room.schemaLocation", "$projectDir/schemas") }
dependencies {
    coreLibraryDesugaring("com.android.tools:desugar_jdk_libs:2.1.5")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
    testImplementation("androidx.compose.ui:ui-test-junit4:1.8.2")
    debugImplementation("androidx.compose.ui:ui-test-manifest:1.8.2")
    testImplementation("org.robolectric:robolectric:4.15.1")
    // The API 35 runtime used by our Robolectric 4.15 tests.
    robolectricSdk("org.robolectric:android-all-instrumented:15-robolectric-12650502-i7@jar")
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("androidx.activity:activity-compose:1.10.1")
    implementation("androidx.datastore:datastore-preferences:1.1.7")
    implementation("androidx.compose.material3:material3:1.5.0-alpha01")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.1")
    implementation("androidx.room:room-runtime:2.7.2")
    implementation("androidx.room:room-ktx:2.7.2")
    ksp("androidx.room:room-compiler:2.7.2")
    implementation("androidx.appcompat:appcompat:1.7.1")
    implementation("androidx.fragment:fragment-ktx:1.8.8")
    implementation("org.readium.kotlin-toolkit:readium-navigator:3.1.2")
    implementation("org.readium.kotlin-toolkit:readium-streamer:3.1.2")
}
