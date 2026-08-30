plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("com.google.devtools.ksp")
}

android {
    namespace = "com.guidedview.reader"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.guidedview.reader"
        minSdk = 26          // Android 8.0 -- covers virtually every Android e-reader in use, including the BigMe B6 Color
        targetSdk = 34
        versionCode = 1
        versionName = "0.1.0"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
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
    }
    composeOptions {
        kotlinCompilerExtensionVersion = "1.5.14"
    }
}

dependencies {
    implementation("androidx.core:core-ktx:1.13.1")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.8.1")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.4")
    implementation("androidx.activity:activity-compose:1.9.1")

    implementation(platform("androidx.compose:compose-bom:2024.06.00"))
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.foundation:foundation")

    // Real CBR (RAR archive) support -- this is the thing the browser demo
    // could never do. Junrar is a pure-Java/Kotlin RAR reader (no native
    // libraries, no license issues bundling it).
    // HARD LIMITATION: RAR4 and earlier ONLY -- no RAR5 support at all.
    // See README.txt "Known limitations: CBR / RAR5".
    implementation("com.github.junrar:junrar:7.5.5")

    // Persistencia real: "continuar leyendo" y biblioteca de recientes.
    // A diferencia del demo web (que necesitaba duplicar el archivo entero
    // en IndexedDB), acá alcanza con guardar el Uri con permiso persistente
    // -- Android ya nos deja reabrir el mismo archivo directo.
    implementation("androidx.room:room-runtime:2.6.1")
    implementation("androidx.room:room-ktx:2.6.1")
    ksp("androidx.room:room-compiler:2.6.1")

    // CBZ needs nothing extra -- java.util.zip (in the JDK/Android runtime) reads it.
    // PDF needs nothing extra -- android.graphics.pdf.PdfRenderer is built into Android.
}
