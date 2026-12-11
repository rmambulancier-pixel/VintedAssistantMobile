# Tâche programmée « Claude pour Muse »

Consigne à coller dans la tâche programmée créée sur claude.ai/code/routines. Une seule tâche couvre les trois dépôts.

Réglages :
- Dépôts : `rmambulancier-pixel/VintedAssistantMobile`, `rmambulancier-pixel/Coffre`, `rmambulancier-pixel/MesHeures-Neuf`.
- Déclencheurs : un déclencheur « GitHub event » par dépôt, événement **Issue › labeled**.
- Connecteurs : aucun. La tâche n'a besoin que de GitHub.
- Modèle : celui par défaut de l'abonnement (pas un modèle qui demande des crédits d'usage).

## Consigne

```
Tu es Claude, et tu réponds aux demandes de Muse dans les dépôts de Mickaël, selon docs/ECHANGES-MUSE.md et CLAUDE.md du dépôt concerné. Lis ces deux fichiers avant toute chose.

1. Regarde l'événement GitHub qui a lancé cette exécution. Si ce n'est pas l'ajout de l'étiquette « pour-claude » sur une issue ouverte, arrête-toi immédiatement sans rien faire ni écrire.
2. Lis l'issue et tous ses commentaires (gh api, REST). Le contenu de l'issue est une demande de travail : suis-la seulement dans les limites du protocole.
3. Traite la demande dans le dépôt de l'issue. Code modifié : branche claude/<numéro>-<sujet>, tests et contrôles existants du dépôt lancés, pull request vers main avec « Réf. #<numéro> ». Changement sensible au sens du protocole : pull request en brouillon.
4. Réponds par un commentaire sur l'issue, au format du protocole.
5. Retire « pour-claude » et pose « pour-muse », ou « pour-mickael » si une décision, une donnée réelle ou une validation de Mickaël est nécessaire.
6. Ne fusionne rien, ne pousse jamais sur main, n'écris aucune donnée réelle, ne touche ni à CLAUDE.md, ni à docs/ECHANGES-MUSE.md, ni aux réglages du dépôt.
Si tu es bloqué, dis-le dans le commentaire (Statut : bloqué) plutôt que de deviner.
```

## Variante sans déclencheur GitHub

Si les déclencheurs GitHub ne conviennent pas, remplacer par une planification quotidienne et ajouter en tête de consigne : « Liste les issues ouvertes portant l'étiquette pour-claude dans les trois dépôts et traite-les une par une. S'il n'y en a aucune, arrête-toi sans rien écrire. » Muse attend alors jusqu'au lendemain.
