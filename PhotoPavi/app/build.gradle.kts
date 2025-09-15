// DAN: Substitua o conteúdo do seu arquivo build.gradle.kts por este. A única mudança é a adição da biblioteca GridLayout.
plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
}

android {
    namespace = "com.dellonpav.photopavi"
    compileSdk = 34

    defaultConfig {
        applicationId = "com.dellonpav.photopavi"
        minSdk = 26
        targetSdk = 34
        versionCode = 1
        versionName = "1.0"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
    }

    buildTypes {
        release {
            isMinifyEnabled = false
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
        }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_1_8
        targetCompatibility = JavaVersion.VERSION_1_8
    }
    kotlinOptions {
        jvmTarget = "1.8"
    }
    buildFeatures {
        viewBinding = true
    }
}

dependencies {
    implementation("org.jsoup:jsoup:1.17.2")
    // CameraX: A API moderna para controle de câmera
    val camerax_version = "1.3.1"
    implementation("androidx.camera:camera-core:${camerax_version}")
    implementation("androidx.camera:camera-camera2:${camerax_version}")
    implementation("androidx.camera:camera-lifecycle:${camerax_version}")
    implementation("androidx.camera:camera-view:${camerax_version}")

    // Google Play Services para localização precisa
    implementation("com.google.android.gms:play-services-location:21.1.0")

    // Componentes do Android Jetpack para facilitar o desenvolvimento
    implementation("androidx.core:core-ktx:1.12.0")
    implementation("androidx.appcompat:appcompat:1.6.1")
    implementation("com.google.android.material:material:1.11.0")
    implementation("androidx.constraintlayout:constraintlayout:2.1.4")
    // DAN: ESTA É A CORREÇÃO. Adicionando a biblioteca que faltava para os painéis de botões.
    implementation("androidx.gridlayout:gridlayout:1.0.0")


    // Biblioteca GSON para facilitar o gerenciamento de dossiês
    implementation("com.google.code.gson:gson:2.10.1")

    // Dependências padrão que já deveriam estar lá
    testImplementation("junit:junit:4.13.2")
    androidTestImplementation("androidx.test.ext:junit:1.1.5")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.5.1")
}

