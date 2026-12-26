import java.util.Properties
plugins {
    id("com.android.application")
    // Kotlin est intégré à l'outil de compilation Android depuis sa version 9 : plus de module Kotlin à part.
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
    id("androidx.room")
}
android {
    namespace = "fr.vintedassistant.mobile"
    // Android 17, révision 37.2 (QPR2) : exigée par les bibliothèques Compose de novembre 2026.
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }
    defaultConfig {
        applicationId = "fr.vintedassistant.mobile"
        minSdk = 26
        targetSdk = 37
        versionCode = 188
        versionName = "1.85.0"
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        // Seuils du bénéfice net et estimation d'impôt : valeurs personnelles, lues dans local.properties (jamais
        // versionné). Absentes : 0, l'alerte reste éteinte jusqu'à saisie dans Réglages.
        val local = Properties().apply {
            rootProject.file("local.properties").takeIf { it.exists() }?.inputStream()?.use { load(it) }
        }
        buildConfigField("int", "NET_FLOOR_BP", local.getProperty("etal.net.floorBp", "0"))
        buildConfigField("int", "NET_TARGET_BP", local.getProperty("etal.net.targetBp", "0"))
        buildConfigField("long", "NET_TAX_FREE_CENTS", local.getProperty("etal.net.taxFreeCents", "0") + "L")
    }
    // Clé de débogage fixe, versionnée : chaque APK de test a la même signature et
    // s'installe par-dessus la précédente sans perdre les données. Ne sert qu'aux builds de test.
    signingConfigs {
        getByName("debug") {
            storeFile = file("keystore/debug.keystore")
            storePassword = "android"
            keyAlias = "androiddebugkey"
            keyPassword = "android"
        }
    }
    // APK livrée : non débogable (Compose bien plus fluide, données inaccessibles par « run-as »), signée avec la même
    // clé que les précédentes, donc installable par-dessus. Sans réduction de code (R8) pour l'instant : rien à
    // deviner dans le diagnostic, et aucun risque de classe retirée à tort.
    buildTypes {
        getByName("release") {
            isMinifyEnabled = false
            signingConfig = signingConfigs.getByName("debug")
        }
    }
    buildFeatures { compose = true; buildConfig = true }
    // Captures d'écran sur la JVM (Robolectric) : les ressources Android doivent être disponibles aux tests.
    testOptions { unitTests { isIncludeAndroidResources = true } }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}
// kotlinOptions est une erreur depuis Kotlin 2.2 : on passe par compilerOptions.
kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}
// Captures d'écran (Robolectric + Roborazzi) : seulement avec -Petal.screens=true, pour regarder un écran avant
// de le livrer. Jamais en CI : ces tests sont exclus des tests habituels.
val etalScreens = providers.gradleProperty("etal.screens").orNull == "true"
tasks.withType<Test>().configureEach {
    if (etalScreens) {
        systemProperty("roborazzi.test.record", "true")
        // Robolectric télécharge Android (gros fichiers) : miroir de Maven Central si besoin (limite par adresse IP).
        providers.gradleProperty("etal.mirror").orNull?.let { systemProperty("robolectric.dependency.repo.url", it) }
        providers.gradleProperty("etal.backup").orNull?.let { systemProperty("etal.backup", it) }
        filter { includeTestsMatching("*ScreensTest*") }
    } else {
        exclude("**/ScreensTest*")
    }
}
// Schéma de la base exporté et versionné : indispensable pour écrire et tester les migrations.
room {
    schemaDirectory("$projectDir/schemas")
}
dependencies {
    implementation(platform("androidx.compose:compose-bom:2026.11.01"))
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material:material-icons-core")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.11.1")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.1")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.1")

    implementation("androidx.room:room-runtime:2.8.5")
    implementation("androidx.room:room-ktx:2.8.5")
    ksp("androidx.room:room-compiler:2.8.5")

    // Rappel quotidien de republication (tâche différable, survit au redémarrage).
    implementation("androidx.work:work-runtime-ktx:2.12.0")

    // IA sur le téléphone : Gemini Nano via ML Kit (gratuit, hors ligne). API en bêta.
    implementation("com.google.mlkit:genai-prompt:1.0.0-beta4")
    // Détourage des photos sur le téléphone (gratuit ; modèle fourni par Google Play services).
    implementation("com.google.android.gms:play-services-mlkit-subject-segmentation:16.0.0-beta1")
    // Lecture du code produit sur l'étiquette des sachets (texte, sur le téléphone, gratuit).
    implementation("com.google.android.gms:play-services-mlkit-text-recognition:19.0.1")

    debugImplementation("androidx.compose.ui:ui-tooling")

    testImplementation("junit:junit:4.13.2")
    // Captures d'écran sur la JVM (voir etal.screens plus haut).
    testImplementation(platform("androidx.compose:compose-bom:2026.11.01"))
    testImplementation("androidx.compose.ui:ui-test-junit4")
    testImplementation("org.robolectric:robolectric:4.18.1")
    testImplementation("io.github.takahirom.roborazzi:roborazzi:1.81.0")
    testImplementation("io.github.takahirom.roborazzi:roborazzi-compose:1.81.0")
    // Activité de test des captures : seulement quand on les prend, jamais dans l'APK livré.
    if (etalScreens) debugImplementation("androidx.compose.ui:ui-test-manifest")
    // Vraie implémentation de org.json pour les tests JVM (celle d'Android n'existe pas hors appareil).
    testImplementation("org.json:json:20240303")

    // Tests sur émulateur : base Room réelle et migration 1 → 2.
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test:runner:1.7.0")
    androidTestImplementation("androidx.test:core-ktx:1.7.0")
}
