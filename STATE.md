# STATE

## État actuel
- Version 1.51.0 (versionCode 129), branche de référence `dev/reprise`. Appli « Étal » (ex-Vinted Boost), Kotlin + Compose + Room v16.
- Vérifié par tests : 278 tests unitaires ; 47 tests instrumentés sur émulateur (CI GitHub Actions) jusqu'à 1.49.0.
- En service : catalogue, stock, marges, ventes multi-plateformes (Vinted, Leboncoin, eBay, Opla), eBay par API officielle, Vinted intégré (bêta assistée), Opla intégré (sans remplissage), suivi des erreurs, cadencement (`HumanScheduler`), préparation en lot (CSV, paquets de publication), optimiseur (titres, prix, descriptions par plateforme, photos).

## Dernières modifications
- 1.51.0 : optimiseur (trois titres depuis les mots-clés, fourchette de prix tirée des ventes, description par plateforme, cohérence des photos).
- 1.50.0 : préparation en lot (tableau des fiches, modification par case ou groupée, import et export CSV au format tableur français, paquets de publication ZIP : photos sans EXIF, annonce.txt, metadonnees.json, check-list).
- 1.49.0 : `HumanScheduler` + table `scheduler_state` + réglages « Cadencement » ; matrice de faisabilité (`docs/MATRICE-FAISABILITE.md`).
- 1.48.2 : bêta « Remplir » d'Opla arrêtée (Opla refuse les annonces remplies par script, 403, article 17).

## Points bloquants ou bugs connus
- Opla intégré : fenêtre de choix de catégorie invisible dans la WebView ; correction en pixels livrée, non confirmée sur le téléphone.
- Opla : stock de grossiste visé par l'article 4 ; réponse d'Opla attendue.
- Préparation en lot : pas encore essayée sur le téléphone avec les vraies données (500+ fiches).
- Optimiseur : pas encore essayé avec les vraies ventes et photos.

## Prochaine étape immédiate
- Planification : créneaux de vente par catégorie tirés des ventes, rappels push, rotation de la photo de couverture, ventes par jour, heure et catégorie.
- Puis : formats par plateforme (dont correspondance des catégories), macros, chiffrement local.
