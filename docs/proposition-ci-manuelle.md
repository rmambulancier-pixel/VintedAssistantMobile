# Proposition : CI lancée à la main (à valider avec Mickael)

Statut : proposition. Le workflow `.github/workflows/android.yml` n'est pas modifié.

## Constat

Aujourd'hui le workflow part à chaque push sur `main` et `dev/**`, à chaque pull request et à la main (`workflow_dispatch`). Chaque pull request relance donc un build complet et l'émulateur, même pour une correction de texte. La pull request #29 n'a pas tourné : GitHub a refusé le lancement (plafond de dépenses atteint).

## Méthode locale (en place depuis le 20 décembre)

Compilation, tests unitaires, compilation des tests instrumentés et signature se font dans la session Claude, avec la clé du dépôt. L'APK est livrée en fichier direct avec version, taille et SHA-256. GitHub ne sert qu'au code et aux pull requests.

## Changement proposé

1. Retirer `push` et `pull_request` des déclencheurs ; garder `workflow_dispatch` seul.
2. Ajouter une entrée `emulateur` (oui/non, non par défaut) pour ne lancer les tests instrumentés que sur demande.
3. Lancement uniquement sur décision de Mickael, avant une fusion importante (migration, changement de signature), jamais pour une version de confort.
4. À chaque lancement : durée réelle relevée dans le journal de la version, total du mois tenu à jour, alerte si le total projeté dépasse 3 dollars.

## Ce que cela ne couvre plus d'office

Les tests instrumentés sur émulateur (47) ne tournent plus à chaque pull request. Ils ne tournent jamais sur le téléphone de Mickael (ils effaceraient le stock).

## À décider

Oui ou non sur les points 1 et 2. Rien ne change sans accord explicite.
