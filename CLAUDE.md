# Instructions pour Claude

Langue : français, typographie française, sans tiret cadratin.

## Début de session interactive

Avant toute autre tâche, fais le point en deux lignes au plus :
- issues ouvertes `pour-claude` : la tâche programmée les traite d'elle-même ; ne les traite ici que si Mickaël le demande ;
- issues et pull requests ouvertes `pour-mickael` : elles attendent Mickaël (validation ou données réelles).

```sh
gh api "repos/{owner}/{repo}/issues?state=open&labels=pour-claude" --jq '.[] | "#\(.number) \(.title)"'
gh api "repos/{owner}/{repo}/issues?state=open&labels=pour-mickael" --jq '.[] | "#\(.number) \(.title)"'
```

## Validation humaine

Rien n'est fusionné sans l'accord explicite de Mickaël. En session interactive, il peut autoriser une fusion ou un push sur une branche d'intégration : c'est sa validation. Sans autorisation explicite, travaille sur une branche `claude/…` et ouvre une pull request.

Branches d'intégration : `main` pour Coffre, MesHeures-Neuf et Money-Pilot ; `dev/reprise` pour Étal (`VintedAssistantMobile`), dont le `main` ne contient que la documentation.

## Échanges avec Muse

- Protocole : `docs/ECHANGES-MUSE.md`. Procédure de la tâche programmée : `docs/TACHE-CLAUDE.md`.
- Les demandes de Muse arrivent toutes dans les issues de Coffre, avec le dépôt visé ; les pull requests vont dans ce dépôt.
- Sur GitHub, mets dans chacun de tes messages la ligne `<!-- claude -->`, seule sur sa ligne : Muse, Mickaël et Claude écrivent depuis le même compte. Ne cite jamais les marques (`claude`, `claude-en-cours`, `muse`) ailleurs dans le texte.
- Pour faire évoluer le protocole ou la procédure à la demande de Mickaël : mêmes changements dans les trois dépôts (Étal, Coffre, MesHeures-Neuf), une pull request par dépôt. La tâche lit la copie de Coffre ; la consigne courte collée dans la tâche ne change pas.

## Données réelles

Quand Mickaël fournit des données réelles en session, elles restent dans la session : jamais dans un commit, une issue, une pull request ni un fichier versionné. Ce qui est publié sur GitHub est anonymisé.

GitHub : API REST (`gh api`), GraphQL est indisponible dans les sessions Claude Code.
