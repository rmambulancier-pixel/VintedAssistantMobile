# Centre de commandement (Coffre#26)

Widget d'Étal posé en page 1 : une ligne par application, quatre au plus, dans cet ordre : MesHeures, Étal, MoneyPilot, Coffre. Toucher une ligne ouvre son application. Code : `domain/CommandCenter.kt`, `exchange/CommandCenterSources.kt`, `widget/CommandCenterWidget.kt`.

## Lignes

| Ligne | Source | Contenu |
|---|---|---|
| MesHeures | MesHeures V39.7.0 (`ResumeProvider`) | service du jour ; prochain service ; barres fines semaine sur 48 h et quatorzaine sur 70 h |
| Étal | Étal | ventes et net du mois ; colis à déposer en rouge s'il y en a, sinon « Aucun colis à déposer » en vert |
| MoneyPilot | MoneyPilot (à publier) et Étal | budget sûr par jour et disponible jusqu'à fin de mois, publiés par MoneyPilot ; bénéfice net du mois calculé par Étal |
| Coffre | Coffre 1.10.0 (`ResumeProvider`) | une seule alerte (échéance en retard, échéance sous 7 jours, courriers à traiter), sinon ligne masquée |

## Règles

- Échange local uniquement : Étal lit les autres applications par un `ContentProvider` du téléphone, rien ne sort.
- Aucun chiffre inventé. Application absente : pas de ligne. Application présente mais illisible (ancienne version, refus, erreur) : « lecture indisponible », en gris.
- Coffre : sans alerte, la ligne disparaît (page calme). Si une lecture échoue, la dernière ligne lue avec succès le même jour reste affichée (1.73.1) ; la raison de l'échec est notée dans Réglages › Diagnostic. Jamais de nom de dossier ni d'expéditeur : type et date seulement.
- MoneyPilot : tant que MoneyPilot ne publie pas sa ligne, « budget pas encore publié » en gris ; le bénéfice net du mois reste affiché avec sa couleur : vert au-dessus de la cible, orange du plancher à la cible inclus, rouge sous le plancher, seuils réglés sur le téléphone (mêmes calcul et paramètres que l'écran Ventes, Coffre#25). Sans vente ce mois-ci : rien.
- « Réponses en attente » : Étal ne connaît pas les messages ni les offres des plateformes ; rien n'est affiché plutôt qu'un chiffre inventé.
- Présentation (1.69.0) : en-tête « Centre de commandement » avec la date et le nombre d'applis ; une ligne par application avec son icône sur un carré à sa couleur, son nom en couleur, un titre et un détail ; filets entre les lignes ; alerte courte orange ou rouge en pastille ; barres à droite. Fond verre sombre translucide. Couleurs d'état : vert, orange, rouge, gris.
- Batterie : pas de réveil propre au widget ; mise à jour avec les données d'Étal et toutes les 30 minutes au plus par Android. Les lignes voisines ont donc jusqu'à 30 minutes de retard.

## Contrat de lecture (version 1)

Chaque application source expose, en lecture seule, `content://<paquet>.resume/ligne`, réservé à Étal (paquet `fr.vintedassistant.mobile` et certificat `2D2CCBDE…17D2` vérifiés, comme l'échange avec MoneyPilot). Le curseur a une ligne et une colonne `json` ; curseur vide : source illisible.

```json
{ "version": 1, "genere": "2026-12-17T07:00:00+01:00", "principal": "Service · 7h00 → 19h00",
  "statut": "Demain · 7h00 → 19h00", "ton": "normal",
  "barres": [ {"libelle": "Sem.", "valeur": "36h00 / 48h00", "pourcent": 75, "ton": "vert"} ] }
```

- `ton` : `normal`, `vert`, `orange`, `rouge` ou `gris`. `barres` : facultatif, deux au plus.
- Coffre : `principal` vide signifie « rien à signaler ».
- MoneyPilot (`content://app.moneypilot.resume/ligne`) : `principal` du type « 18 €/j sûr · 420 € dispo » (exemple inventé). Le calcul reste dans MoneyPilot.
- Le calcul reste dans l'application source : Étal n'affiche que ce qu'elle publie.

Côté Étal, avant de lire : le fournisseur doit appartenir au paquet attendu, et, pour Coffre (`2C43DE4B…2A9F`) et MoneyPilot (`C83F229D…0CC0`), l'application doit être signée par le certificat connu. La clé de MesHeures est privée : seul le paquet propriétaire est vérifié.

## Formats compacts 4 × 1 (pages 2 à 4)

- Étal compact (Étal 1.68.0) : ventes, net, colis.
- MesHeures · Compact (MesHeures V39.7.0) : service du jour, semaine sur 48 h et sa barre.
- MoneyPilot : à faire dans le dépôt de MoneyPilot, hors de portée de la tâche programmée.

## Reste à faire hors de ces dépôts

MoneyPilot : publier `content://app.moneypilot.resume/ligne` (budget sûr par jour, disponible jusqu'à fin de mois), réservé à Étal, et son widget 4 × 1 aligné (fond Terre nuit).


## Fraîcheur (1.73.0)

Étal relit les lignes publiées :
1. quand une application source le prévient, par une diffusion explicite adressée au paquet d'Étal :
   `sendBroadcast(Intent("fr.vintedassistant.mobile.action.CENTRE_REFRESH").setPackage("fr.vintedassistant.mobile"))`,
   à envoyer à chaque changement de la ligne publiée (début et fin de service, nouvelle saisie, délai qui change) ;
2. à chaque déverrouillage et allumage de l'écran, tant qu'Étal tourne ;
3. sinon toutes les 30 minutes au plus (rythme imposé par Android aux widgets).

Constaté le 18 déc. 2026 (diagnostic MesHeures de 18 h 25) : MesHeures publiait la journée terminée (fin 18:30, quatorzaine 66h30), le widget affichait encore « En service depuis 9h30 » et ≈65h59, lus vers 18 h 00.
