# Remplacer la clé de signature d'Étal

Statut : préparé, rien n'est fait. La clé actuelle est inchangée. À exécuter en session interactive avec Mickaël, sur son accord explicite.

## Pourquoi

La clé qui signe Étal est dans ce dépôt, avec son mot de passe, et le dépôt a été public. Repasser le dépôt en privé n'efface pas les copies déjà faites : la clé doit être tenue pour connue. Tant qu'elle signe seule, un APK fabriqué par quelqu'un d'autre peut remplacer Étal, si on l'installe sur le téléphone.

## Le principe

L'ancienne clé signe une attestation, la lignée : « la nouvelle clé me succède ». L'APK porte cette lignée. Android l'accepte alors comme une mise à jour ordinaire d'Étal. La nouvelle clé reste privée, hors de tout dépôt.

## Ce qui se passe à l'installation par-dessus

- Android affiche une mise à jour. Le stock, les photos, les ventes, les réglages et les jetons restent en place : ils appartiennent à l'application installée, pas au certificat. Aucune désinstallation, aucune migration.
- Si Android refuse l'APK, rien ne change : l'ancienne version reste installée avec ses données. **Ne jamais désinstaller pour contourner un refus.**
- Ensuite, seul un APK portant la lignée et signé par la nouvelle clé peut mettre Étal à jour. Un APK signé par l'ancienne clé seule est refusé, y compris celui que produit `./gradlew assembleDebug` sans l'étape de signature ci-dessous.

## Ce que voient les autres applications

Coffre, MoneyPilot et MesHeures reconnaissent Étal avec `hasSigningCertificate` et l'empreinte de l'ancienne clé. Cette fonction accepte aussi les anciens certificats de la lignée. **Aucune de ces applications n'est à modifier ni à mettre à jour avant la rotation**, et leurs échanges continuent. Dans l'autre sens, Étal vérifie leurs certificats, qui ne changent pas.

Plus tard, chacune pourra épingler la nouvelle empreinte à la place de l'ancienne. Ce n'est à faire qu'une fois l'Étal tourné installé : avant, elles le refuseraient. Centre n'a pas été vérifié ici.

## Vérifié et non vérifié

| Vérifié | Comment |
|---|---|
| ancienne clé vers clé tournée : accepté | classes d'Android 17 (`SigningDetails`, règle de `verifySignatures`), clés jetables |
| clé tournée vers ancienne clé seule, ou vers une lignée fabriquée avec l'ancienne clé : refusé | idem |
| nouvelle clé sans lignée : refusé | idem |
| empreinte de l'ancienne clé toujours reconnue après rotation | idem (`hasSha256Certificate`, appelé par `hasSigningCertificate`) |
| signature, lignée et garde-fous des scripts | `outils/rotation-cle/essai.sh`, avec `apksigner` 0.9 |

Non vérifié : l'installation réelle sur le Pixel (c'est le but de l'essai à blanc), et les scripts avec l'`apksigner` du SDK récent.

## Procédure

1. **Sauvegarde.** Dans Étal, faire une sauvegarde complète, puis en copier le fichier hors du téléphone. Elle ne sert qu'en dernier recours.
2. **Essai à blanc**, avec une application vide et des clés jetables : `ANDROID_JAR=… outils/rotation-cle/essai.sh <dossier vide>`. Installer les APK 1, 2 et 3 dans l'ordre : chacun remplace le précédent. Le 4 doit être refusé. Désinstaller ensuite « Essai de clé » (`fr.vintedassistant.essai`), et seulement elle.
3. **Nouvelle clé**, créée hors du dépôt, avec un mot de passe choisi par Mickaël et saisi au clavier :
   ```sh
   keytool -genkeypair -keystore etal.jks -storetype PKCS12 -alias etal -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=Etal"
   ```
4. **Lignée** : `outils/rotation-cle/signer.sh lignee`, avec `NOUVELLE_CLE`, `NOUVEAU_MDP` et `LIGNEE` définies.
5. **Deux copies** de la clé, de la lignée et du mot de passe, hors du téléphone et hors de GitHub, relues avant de continuer. Clé perdue après la rotation : plus aucune mise à jour possible sans désinstaller.
6. **Version de rotation** : le code exact de la version installée, avec seulement `versionCode` et `versionName` augmentés. Aucune autre nouveauté, aucune migration.
   ```sh
   ./gradlew testDebugUnitTest
   ./gradlew assembleDebug
   outils/rotation-cle/signer.sh signer app/build/outputs/apk/debug/app-debug.apk <hors du dépôt>/etal-signe.apk
   ```
7. **Installer** par-dessus. Contrôler le stock, une photo, les ventes, puis la ligne d'Étal dans Coffre et MoneyPilot.
8. **Ensuite**, signer chaque version d'Étal avec `signer.sh signer`, et l'inscrire dans `CLAUDE.md`.

## Revenir en arrière

| Moment | Que faire |
|---|---|
| Essai à blanc raté | s'arrêter : Étal n'a pas été touché |
| Android refuse l'APK d'Étal | rien à défaire : la version précédente et ses données sont intactes |
| Étal installé mais défaillant | installer une version corrigée, `versionCode` supérieur, signée par la **nouvelle** clé avec sa lignée ; les données restent |
| Données abîmées | restaurer la sauvegarde de l'étape 1 depuis Étal, sans désinstaller |

Une fois l'APK tourné installé, on ne revient plus à l'ancienne clé. C'est voulu : garder ce retour laisserait la clé publique remplacer Étal. D'où l'essai à blanc et la version sans nouveauté.
