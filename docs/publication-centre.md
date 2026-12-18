# Publication pour l'application Centre

Le centre de commandement (widget qui réunit MesHeures, Étal, MoneyPilot et Coffre) a quitté Étal en 1.74.0 pour une
application dédiée, **Centre** (paquet `fr.centre.app`, dépôt et discussion à part). Étal n'en garde que ce qu'il faut
pour parler avec Centre : publier sa propre ligne et prévenir Centre quand elle change. Code : `exchange/CentreExchange.kt`,
`domain/EtalLine.kt`.

## Ligne publiée

`content://fr.vintedassistant.mobile.resume/ligne`, lecture seule, une ligne et une colonne `json` :

```json
{ "version": 1, "genere": "2026-12-18T19:00:00+01:00",
  "principal": "Ventes du mois : 95,00 € net", "statut": "Aucun colis à déposer · CA 120,00 €", "ton": "vert",
  "barres": [],
  "benefice": { "texte": "Bénéfice net du mois 57,5 %", "ton": "orange" } }
```

(valeurs inventées)

- `ton` : `normal`, `vert`, `orange`, `rouge` ou `gris`. Colis à déposer : `rouge`, sinon `vert`.
- `benefice` : bénéfice net du mois calculé par Étal (mêmes paramètres que l'écran Ventes, seuils réglés sur le
  téléphone) ; absent sans vente datée ce mois-ci ou sans seuils réglés. Centre l'affiche sous la ligne MoneyPilot.
- Aucun chiffre inventé : pas de « réponses en attente », Étal ne lit pas les messages des plateformes.

## Qui peut lire

Réservé au paquet `fr.centre.app` signé par le certificat de Centre, empreinte SHA-256
`C67076FD165E1AE765CA0247A96CB2677C80CC564584C7105E153B48F1CADF49` (`CentreExchange.CENTRE_CERT_SHA256`, 1.74.1).
Tout autre appelant, ou Centre signé par une autre clé, est refusé ; le refus est noté (Réglages › Diagnostic › Centre).

## Prévenir Centre

À chaque changement des données d'Étal (ventes, fiches, commandes, réglages, fournitures), Étal envoie
`sendBroadcast(Intent("fr.centre.app.action.REFRESH").setPackage("fr.centre.app"))`. Sans Centre installé, la
diffusion se perd sans erreur.

## Ce qui a été retiré d'Étal (1.74.0)

Widget « Centre de commandement », lecture des lignes de MesHeures, MoneyPilot et Coffre, cache des lectures,
diffusion entrante `fr.vintedassistant.mobile.action.CENTRE_REFRESH`, relecture au déverrouillage. Les widgets propres
à Étal (« Étal », « Étal · À suivre ») restent.
