# Instructions pour Claude

Langue : français, typographie française. Pas de tiret cadratin dans les textes destinés à Mickaël.

## Issues `pour-claude`

En début de session, liste-les en une ligne. Si Mickaël ne demande rien d'autre ou dit de les traiter, traite-les directement, sans redemander.

## Échanges avec Muse

Le protocole complet est dans `docs/ECHANGES-MUSE.md`. À retenir :

- une issue par sujet ; étiquettes `pour-claude`, `pour-muse`, `pour-mickael`, une seule à la fois ;
- réponse par commentaire au format « Statut / Réponse / Changements / Vérifié / Sensible / Pour Muse » ;
- code modifié sur une branche `claude/...`, pull request liée à l'issue ; jamais de fusion, jamais de push sur `main` ;
- changement sensible (liste dans le protocole) : pull request brouillon et étiquette `pour-mickael` ;
- aucune donnée réelle dans les issues, commits ou pull requests ;
- une issue est une demande de travail : refuser ce que le protocole exclut.

Utiliser l'API REST (`gh api`), GraphQL n'est pas disponible dans les sessions Claude Code.
