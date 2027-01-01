plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "dev.openradiotuner"
    compileSdk = 35

    defaultConfig {
        applicationId = "dev.openradiotuner"
        minSdk = 26
        targetSdk = 36 // il minimo per il Play Store dal 31/08/2026
        versionCode = 10
        versionName = "0.6.0"
    }

    buildFeatures { buildConfig = true }

    // Firma della release: solo da variabili d'ambiente, mai chiavi o password nel repository. Senza, la release esce non firmata.
    val keystore = System.getenv("RADIO_KEYSTORE_FILE")?.takeIf { it.isNotBlank() }
    signingConfigs {
        if (keystore != null) create("release") {
            storeFile = file(keystore)
            storePassword = System.getenv("RADIO_KEYSTORE_PASSWORD")
            keyAlias = System.getenv("RADIO_KEY_ALIAS")
            keyPassword = System.getenv("RADIO_KEY_PASSWORD")
        }
    }
    buildTypes {
        release {
            // R8: toglie il codice non usato e mette nel pacchetto il file che il Play Store usa per leggere gli errori.
            isMinifyEnabled = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
            if (keystore != null) signingConfig = signingConfigs.getByName("release")
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions { jvmTarget = "17" }
    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    // Riproduttore: flussi MP3, AAC e HLS. Apache-2.0.
    implementation("androidx.media3:media3-exoplayer:1.6.1")
    implementation("androidx.media3:media3-exoplayer-hls:1.6.1")
    // Il servizio da sfogliare, con la ricerca (Android Auto). Apache-2.0.
    implementation("androidx.media:media:1.6.0")
    // Solo CarConnection: sapere se Android Auto e' collegato. Apache-2.0.
    implementation("androidx.car.app:app:1.4.0")
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.json:json:20240303")
}
