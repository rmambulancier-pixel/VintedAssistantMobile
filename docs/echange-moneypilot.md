# Échange Étal (Vinted Assistant) ↔ MoneyPilot

Contrat version 1. Le même texte se trouve dans les deux dépôts : `docs/echange-etal.md` (MoneyPilot) et
`docs/echange-moneypilot.md` (Étal). Toute évolution passe par une nouvelle version, lue en parallèle de l'ancienne.

## Principe

Les deux applications sont sur le même téléphone. Chacune publie un document JSON par un fournisseur de contenu
Android, en lecture seule, et lit celui de l'autre. Rien ne passe par internet.

| Sens | URI | Contenu |
|---|---|---|
| Étal → MoneyPilot | `content://fr.vintedassistant.mobile.echange/activite` | ventes, commandes fournisseurs, fournitures, stock |
| MoneyPilot → Étal | `content://app.moneypilot.echange/banque?depuis=AAAA-MM-JJ` | virements des plateformes, achats pour la revente |

Le curseur a une ligne. Colonne `json` : le document. Côté MoneyPilot, colonne `etat` en plus : `ok`, `desactive`
(échange coupé par l'utilisateur, `json` vide) ou `indisponible` (base fermée).

## Sécurité

- Chaque fournisseur vérifie l'appelant : nom de paquet (`fr.vintedassistant.mobile`, `app.moneypilot`) et empreinte
  SHA-256 du certificat de signature (`PackageManager.hasSigningCertificate`). Tout autre appelant reçoit une
  `SecurityException`.
- MoneyPilot ne répond qu'après l'accord de l'utilisateur (« Relier Étal » sur l'accueil, ou Plus, Sécurité), et ne
  donne que les virements des plateformes de vente et les paiements classés « Achats pour la revente » : aucun solde,
  aucune autre opération.
- Étal ne donne ni titres, ni acheteurs, ni photos.
- Empreintes : MoneyPilot `C83F229DDEF599144FF4DB1AE285BA8E0115216FDC8463EDDB970EB021AD0CC0` (clé privée, hors dépôt) ;
  Étal `2D2CCBDE97AEA0B61FBAB26C09CAFAA6878E9581A0FD1F90FA58382C625517D2`. La clé d'Étal est versionnée dans un dépôt
  public : n'importe qui peut signer une application à son nom. Tant qu'elle n'est pas remplacée par une clé privée
  (rotation possible avec `apksigner --lineage`, sans réinstallation), n'installer Étal que depuis ses propres
  compilations.

## Document « activite » (Étal)

```json
{
  "version": 1, "app": "Étal", "genere": "2026-12-05T00:30:00+01:00",
  "ventes": [ {"id": 12, "date": "2026-11-12", "prix": 850, "frais": 0, "cout": 210, "emballage": 15, "plateforme": "Vinted"} ],
  "commandes": [ {"id": 3, "date": "2026-11-18", "fournisseur": "Nihaojewelry", "montant": 8699} ],
  "fournitures": [ {"id": 2, "date": "2026-11-21", "fournisseur": "Action", "montant": 500} ],
  "stock": {"pieces": 120, "valeurCout": 15400, "enLigne": 45}
}
```

- Montants en centimes, entiers. Dates `AAAA-MM-JJ`, heure de Paris.
- `ventes` : ventes non annulées. `date` absente si Étal ne la connaît pas. `plateforme` : `Vinted`, `eBay`,
  `Leboncoin`, `Vente directe`, `Autre`.
- `commandes.montant` : total payé (articles, port, frais), tel qu'Étal le connaît.
- `stock` : fiches en stock (brouillon, en ligne, réservée), leur coût d'achat, celles en ligne.

## Document « banque » (MoneyPilot)

```json
{
  "version": 1, "app": "MoneyPilot", "genere": "2026-12-05T00:30:00+01:00", "depuis": "2025-11-01",
  "versements": [ {"id": 1234, "date": "2026-12-03", "montant": 850, "plateforme": "Vinted", "libelle": "Mangopay Vinted"} ],
  "achats": [ {"id": 5678, "date": "2026-11-20", "montant": 8742, "libelle": "Nihaojewelry"} ]
}
```

- `versements` : rentrées dont le libellé cite Vinted ou Mangopay, eBay, Leboncoin ou Etsy, ou classées « Ventes ».
- `achats` : dépenses classées « Achats pour la revente » (montant positif).

## Ce que chacun en fait

MoneyPilot :
- un paiement bancaire qui règle une commande ou une fourniture d'Étal (fournisseur cité dans le libellé, du jour de la
  commande à 7 jours après, montant à 25 % près ; sinon montant exact) passe en « Achats pour la revente » : il sort
  des budgets du foyer ;
- « Gagner plus » montre les ventes de l'année par plateforme, la marge après pièces, frais et emballages, le stock,
  et le seuil de déclaration des plateformes (30 ventes ou 2 000 € par an et par plateforme).

Étal (carte « Banque (MoneyPilot) » du tableau de bord) :
- virements arrivés en banque ce mois-ci, par plateforme ;
- ventes pas encore virées sur un compte (porte-monnaie de la plateforme, ou dépensées sur la plateforme) ;
- achats de stock payés mais absents d'Étal, à enregistrer ;
- commandes dont le montant débité diffère (change, frais).
