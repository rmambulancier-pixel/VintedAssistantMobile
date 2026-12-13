# Compiler Étal sur le téléphone avec Termux

But : obtenir un APK d'Étal et lancer les tests unitaires sans consommer de minutes GitHub Actions. Même méthode que MesHeures, qui se compile déjà dans Termux (aapt2 ARM dans `/root/tools/aapt2`).

Ce que ça remplace : la compilation et les tests unitaires (job `build` de la CI). Ce que ça ne remplace pas : les tests instrumentés (job `instrumented-tests`, émulateur), qui restent sur GitHub (voir « Tests instrumentés » plus bas).

## Valeurs propres à Étal

| Élément | Valeur (dev/reprise, version 1.59.0) |
|---|---|
| Branche à compiler | `dev/reprise` (le `main` ne contient que la documentation) |
| Java | 21 pour lancer Gradle (le code vise Java 17) |
| Gradle | 9.9.2, téléchargé par `./gradlew` |
| Plateforme Android | `platforms;android-37.2` |
| Outils de compilation | `build-tools;37.0.0` |
| Commande | `./gradlew assembleDebug testDebugUnitTest` |
| APK produit | `app/build/outputs/apk/debug/app-debug.apk` |
| Signature | clé de débogage versionnée `app/keystore/debug.keystore` : l'APK s'installe par-dessus celui de la CI sans perdre les données |

## Installation (une seule fois)

Si l'environnement de MesHeures existe déjà (distribution Linux de `proot-distro`, Java, SDK Android, aapt2 ARM), on le réutilise : passer directement à l'étape 4.

1. Termux (version F-Droid ou GitHub, pas celle du Play Store) : `pkg update && pkg install proot-distro && termux-setup-storage`.
2. Distribution Linux : `proot-distro install debian`, puis `proot-distro login debian`. Toutes les commandes suivantes se tapent dans cette session.
3. Outils : `apt update && apt install -y openjdk-21-jdk-headless git unzip wget`.
4. SDK Android, dans `/root/android-sdk` :
   ```sh
   mkdir -p /root/android-sdk/cmdline-tools && cd /root/android-sdk/cmdline-tools
   wget https://dl.google.com/android/repository/commandlinetools-linux-<version>_latest.zip
   unzip commandlinetools-linux-*_latest.zip && mv cmdline-tools latest
   export ANDROID_HOME=/root/android-sdk
   yes | latest/bin/sdkmanager --licenses > /dev/null
   latest/bin/sdkmanager "platforms;android-37.2" "build-tools;37.0.0"
   ```
   Le numéro `<version>` est celui affiché sur la page « Command line tools only » de developer.android.com. `sdkmanager` est écrit en Java : il fonctionne sur le processeur ARM du téléphone.
5. aapt2 ARM : les outils Android téléchargés sont prévus pour les PC (x86). Seul aapt2 pose problème à la compilation : on utilise une version ARM, la même que pour MesHeures, rangée dans `/root/tools/aapt2`. Si elle est trop ancienne pour la plateforme 37.2 (erreur aapt2 sur les ressources), prendre une version ARM plus récente.
6. Réglages Gradle de l'utilisateur, **hors du dépôt**, dans `/root/.gradle/gradle.properties` :
   ```properties
   android.aapt2FromMavenOverride=/root/tools/aapt2
   org.gradle.jvmargs=-Xmx3g -Dfile.encoding=UTF-8
   ```
   Ces réglages s'appliquent à tous les projets de la session sans rien modifier dans Étal : la CI continue d'utiliser l'aapt2 normal.

## Compiler

```sh
git clone https://github.com/rmambulancier-pixel/VintedAssistantMobile.git etal   # une seule fois, même accès GitHub que MesHeures
cd etal && git fetch origin && git checkout dev/reprise && git pull
echo "sdk.dir=/root/android-sdk" > local.properties    # une seule fois, fichier ignoré par Git
./gradlew --no-daemon assembleDebug testDebugUnitTest
cp app/build/outputs/apk/debug/app-debug.apk /sdcard/Download/Etal.apk
```

Pour essayer une pull request avant fusion : `git fetch origin <branche> && git checkout <branche>` puis la même commande.

Durée attendue : 10 à 20 minutes la première fois (téléchargement des dépendances), moins ensuite grâce au cache de Gradle. Si Android coupe Termux pendant la compilation : garder l'écran allumé, activer `termux-wake-lock` dans Termux, et ajouter `--max-workers=2` à la commande.

Avant d'installer : sauvegarde depuis l'application, comme pour un APK de la CI.

## Limites connues

- Tests d'écran (`ScreensTest`, Robolectric en mode graphique natif) : la bibliothèque native de Robolectric n'existe peut-être pas pour Linux ARM. S'ils échouent au chargement de cette bibliothèque, c'est une limite de l'environnement, pas une régression : ils restent vérifiés par la CI sur chaque pull request. Tous les autres tests unitaires doivent passer.
- La compilation locale ne remplace pas la CI des pull requests : elle évite surtout de relancer GitHub pour obtenir un APK ou pour corriger une erreur de compilation.

## Tests instrumentés : ne pas les lancer sur le téléphone de tous les jours

`./gradlew connectedDebugAndroidTest` installe l'APK de débogage d'Étal, **le même identifiant d'application que l'Étal installé**, puis **le désinstalle à la fin des tests**. Sur le téléphone de Mickaël, cela effacerait l'application et son stock. Ces tests (migration de la base, dépôt) restent donc sur GitHub, ou sur un autre appareil Android sans données (ancien téléphone, en débogage sans fil depuis Termux : `adb pair`, `adb connect`).
