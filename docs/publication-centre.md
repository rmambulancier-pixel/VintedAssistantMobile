# Publication pour l'application Centre

Le centre de commandement (widget qui réunit MesHeures, Étal, MoneyPilot et Coffre) a quitté Étal en 1.74.0 pour une
application dédiée, **Centre** (paquet `fr.centre.app`, dépôt et discussion à part). Étal n'en garde que ce qu'il faut
pour parler avec Centre : publier sa propre ligne et prévenir Centre quand elle change. Code : `exchange/CentreExchange.kt`,
`domain/EtalLine.kt`.

## Ligne publiée

`content://fr.vintedassistant.mobile.resume/ligne`, lecture seule, une ligne et une colonne `json` :

```json
{ "version": 1, "genere": "2026-12-18T19:00:00+01:00", "donneesDu": "2026-12-18T18:42:10+01:00",
  "principal": "Ventes du mois : 105,00 €", "statut": "Aucun colis à déposer · 3 ventes", "ton": "vert",
  "barres": [],
  "benefice": { "texte": "Bénéfice après charges 42,00 € · 40,0 %", "ton": "orange", "estime": true },
  "details": [ { "libelle": "Ventes du mois", "valeur": "3", "ton": "normal" } ] }
```

(valeurs inventées)

- `ton` : `normal`, `vert`, `orange`, `rouge` ou `gris`. Colis à déposer : `rouge`, sinon `vert`.
- `principal` : chiffre d'affaires du mois. Avant la 1.82.0, il portait un « net » calculé sans les cotisations, à côté
  d'un bénéfice qui les déduisait : deux chiffres différents sous presque le même nom.
- `benefice` : bénéfice du mois, 40 caractères au plus. Déduit : coût d'achat, frais de plateforme et d'envoi, emballage,
  cotisations, impôt. Même calcul que l'accueil, Ventes et l'audit. `ton` suit les seuils du téléphone, `normal` s'ils ne
  sont pas réglés. Absent sans vente datée ce mois-ci, ou si le contrôle des chiffres trouve une incohérence.
- `benefice.estime` (facultatif, booléen, 1.91.3) : `true` dès qu'une charge d'une vente du mois manque ou reste à confirmer
  (coût d'achat, emballage, étiquette eBay, commission Depop), `false` quand toutes sont notées, absent si Étal n'a pas pu le
  vérifier. Même règle que Ventes et l'accueil (`MarginFacts`). `texte` ne change pas : Centre ajoute « est. » lui-même.
- `genere` : heure de la réponse. `donneesDu` (facultatif, 1.82.0) : dernier traitement réussi des ventes et des
  commandes, c'est-à-dire la dernière écriture validée en base ou la dernière lecture complète des commandes eBay.
  Absent s'il est inconnu (première ouverture, sauvegarde restaurée).
- `details` (facultatif, 1.82.0), dix au plus : CA du mois, Ventes du mois, Coût d'achat, Frais plateforme et port,
  Emballage, Cotisations et impôt, Modèles en stock, Exemplaires en stock, Annonces en ligne, Colis à déposer. Le CA moins
  les quatre charges donne le bénéfice. Une information inconnue est omise (coût d'achat dès qu'une vente du mois n'a pas
  le sien). La date limite de dépôt n'est donnée que pour Vinted, seule plateforme dont Étal connaît la règle.
- Aucun chiffre inventé : pas de « réponses en attente », Étal ne lit pas les messages des plateformes.

## Qui peut lire

Réservé au paquet `fr.centre.app` signé par le certificat de Centre, empreinte SHA-256
`C67076FD165E1AE765CA0247A96CB2677C80CC564584C7105E153B48F1CADF49` (`CentreExchange.CENTRE_CERT_SHA256`, 1.74.1).
Tout autre appelant, ou Centre signé par une autre clé, est refusé, détails compris (empreinte vide : personne ne lit) ; le refus est noté (Réglages › Diagnostic › Centre).

## Prévenir Centre

À chaque changement des données d'Étal (ventes, fiches, annonces, commandes, réglages, fournitures) et après chaque lecture eBay réussie, Étal envoie
`sendBroadcast(Intent("fr.centre.app.action.REFRESH").setPackage("fr.centre.app"))`. Sans Centre installé, la
diffusion se perd sans erreur.

## Ce qui a été retiré d'Étal (1.74.0)

Widget « Centre de commandement », lecture des lignes de MesHeures, MoneyPilot et Coffre, cache des lectures,
diffusion entrante `fr.vintedassistant.mobile.action.CENTRE_REFRESH`, relecture au déverrouillage. Les widgets propres
à Étal (« Étal », « Étal · À suivre ») restent.
