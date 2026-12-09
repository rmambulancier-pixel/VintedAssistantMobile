# STATE

## État actuel
- Version 1.52.0 (versionCode 130), branche de référence `dev/reprise`. Appli « Étal » (ex-Vinted Boost), Kotlin + Compose + Room v16.
- Vérifié par tests : 283 tests unitaires ; 47 tests instrumentés sur émulateur (CI GitHub Actions).
- En service : catalogue, stock, marges, ventes multi-plateformes (Vinted, Leboncoin, eBay, Opla), eBay par API officielle, Vinted intégré (bêta assistée), Opla intégré (sans remplissage), suivi des erreurs, cadencement (`HumanScheduler`), préparation en lot (CSV, paquets), optimiseur (titres, prix, descriptions, formats par plateforme, photos), planification (créneaux, rappels, couvertures), macros photo, sauvegarde chiffrée.

## Dernières modifications
- 1.52.0 : planification, macros photo, formats par plateforme et doublons, sauvegarde chiffrée, modifications en lot gardées, batterie dans le suivi des erreurs, regex compilées une fois (volume ×3,3 plus rapide).
- 1.51.0 : optimiseur.
- 1.50.0 : préparation en lot, CSV, paquets de publication.
- 1.49.0 : `HumanScheduler`, matrice de faisabilité.

## Points bloquants ou bugs connus
- Rien de ce bloc n'a été essayé sur le téléphone : planification avec les vraies ventes, macros sur les vraies photos, sauvegarde chiffrée (déchiffrement en mémoire : une sauvegarde très lourde pourrait manquer de mémoire).
- Opla intégré : choix de catégorie à la main non confirmé ; stock de grossiste (article 4) en attente de réponse d'Opla.
- Mesures batterie, mémoire et stabilité sur le Pixel (écran allumé et verrouillé) : à faire par l'utilisateur, avec le rapport du suivi des erreurs.

## Prochaine étape immédiate
- Retours d'essai sur le téléphone des blocs 1.49 à 1.52, et corrections.
- Modules intégrés : aide à la lecture et au guidage seulement (pas de clics automatiques), si l'utilisateur en définit le besoin précis.
