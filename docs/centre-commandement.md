# Centre de commandement (Coffre#26)

Widget d'Étal posé en page 1 : une ligne par application, quatre au plus, dans cet ordre : MesHeures, Étal, MoneyPilot, Coffre. Toucher une ligne ouvre son application. Code : `domain/CommandCenter.kt`, `widget/CommandCenterWidget.kt`.

## Règles

- Échange local uniquement : Étal lit les autres applications par un `ContentProvider` du téléphone, rien ne sort.
- Aucun chiffre inventé. Application absente : pas de ligne. Application présente sans lecture reliée ou illisible : « lecture pas encore reliée », en gris.
- Coffre : une seule alerte (échéance ou action due) ; sans alerte, ou si la lecture échoue, la ligne disparaît (page calme).
- Couleurs : vert, orange, rouge, gris. Colis d'Étal en rouge seulement s'il y en a au moins un, sinon « Aucun colis à déposer » en vert.
- Batterie : pas de réveil propre au widget ; mise à jour avec les données d'Étal et toutes les 30 minutes au plus par Android.

## Contrat de lecture proposé pour les étapes suivantes

Chaque application source expose, en lecture seule, `content://<paquet>.resume/ligne`, réservé à Étal (paquet `fr.vintedassistant.mobile` et certificat vérifiés, comme l'échange avec MoneyPilot). Le curseur a une colonne `json` :

```json
{ "version": 1, "genere": "2026-12-17T07:00:00+01:00", "principal": "Service 7 h 00 à 19 h 00", "statut": "Sem. 36 h / 48", "ton": "normal" }
```

`ton` vaut `normal`, `vert`, `orange` ou `rouge`. Pour Coffre, `principal` vide signifie « rien à signaler ». Le calcul reste dans l'application source : Étal n'affiche que ce qu'elle publie.

## Étapes

1. Étal : widget, ligne Étal, lignes voisines honnêtes (cette étape).
2. MesHeures : publication de la ligne (service du jour, prochain service, semaine sur 48 h, quatorzaine sur 70 h) et lecture dans Étal.
3. Coffre : publication de l'alerte prioritaire, sans rien exposer du contenu chiffré au-delà de ce libellé.
4. MoneyPilot : publication (budget sûr par jour, disponible jusqu'à fin de mois, bénéfice net) ; dépôt hors de portée de Claude.
5. Formats compacts 4 × 1 (MesHeures, Étal, MoneyPilot).
