# Accès de Muse à Étal (1.53.0)

Trois chemins, tous dans Réglages › Mes données › Muse. Aucun ne touche à Vinted, Opla, eBay ou Leboncoin : Muse lit et propose sur les données d'Étal, rien d'autre.

## 1. Envoi vers Drive (manuel)

« Envoyer vers Drive » : la première fois, le sélecteur de fichiers Android s'ouvre ; choisir Drive, un dossier dédié (par exemple « Étal pour Muse ») et garder le nom `etal-export.zip`. Les envois suivants remplacent ce même fichier, sans redemander. « Changer de fichier » pour en choisir un autre.

Contenu : le ZIP de l'export (rapport lisible et `donnees.json`).

`donnees.json`, format 3 :
- tous les champs du format 2, sous les mêmes noms (un lecteur du format 2 lit le format 3) ;
- en plus : `articles[].description` (texte complet), `articles[].vintedUrl`, `listings[].url`, `listings[].externalId`, `supplies[]` (fournitures : date, libellé, type, fournisseur, quantité, montant, prix unitaire, par colis).

Jamais : pseudo d'acheteur, note de vente, photo.

## 2. Synchronisation automatique vers Drive

Interrupteur « Synchronisation automatique vers Drive ». À l'activation, choisir le fichier `evenements.json` (même dossier Drive) ; le ZIP est celui de l'envoi manuel.

Déclenchement : un changement de fiche, de vente, d'achat fournisseur ou d'annonce, 30 secondes après le dernier d'une rafale (une seule synchronisation pour plusieurs changements rapprochés), et au moins une fois par 24 heures. **Ce n'est pas un flux continu.** Sans réseau, WorkManager relance avec une attente croissante (1 min, 2, 4…, 8 essais). Les événements sont d'abord gardés sur le téléphone : un envoi raté ne les perd pas.

`evenements.json` :

```json
{ "format": "etal-evenements", "version": 1, "app": "1.53.0", "generatedAt": 1765300000000,
  "events": [ { "at": 1765300000000, "type": "vente", "articleId": 12, "label": "Collier", "quantity": 1, "amountCents": 990 } ] }
```

Types : `vente`, `achat` (commande fournisseur, quantité = pièces, montant = total payé), `ajout` (fiche créée), `prix`, `statut` (libellé « titre : avant → après »), `quantite` (pièces d'une ligne de commande), `annonce` (mise en ligne ou retrait sur une plateforme). 2 000 derniers événements gardés. Le premier passage sert de référence et ne produit aucun événement.

Indicateur : date, état (✓ ou ⚠) et message de la dernière synchronisation.

## 3. Import des modifications de Muse

« Importer les modifications de Muse » ouvre `modifications-muse.csv` (dans Drive, par le sélecteur Android).

Format : celui de Stock › Préparation en lot. Séparateur `;` (ou `,` si c'est celui de l'en-tête), UTF-8, prix « 9,90 ». Colonnes : `id` (obligatoire), `titre`, `description`, `prix`, `prix_plancher`, `cout`, `categorie`, `etat`, `marque`, `taille`, `couleur`, `mots_cles`. Une colonne absente ne change rien ; `statut` et `photos` sont ignorées.

Règles :
- aperçu de chaque modification (valeur avant → après), application seulement après « Sauvegarder puis appliquer » ;
- tout ou rien : une seule ligne fautive (prix illisible, fiche inconnue, ligne sans `id`, même fiche deux fois, colonnes en trop) et rien n'est appliqué ;
- aucune fiche, vente ou annonce supprimée, aucune création ;
- prix et prix plancher d'un article vendu inchangeables (vérifié à l'aperçu et de nouveau au moment d'appliquer) ;
- sauvegarde complète dans Téléchargements/VintedAssistant (`avant-muse-….zip`) avant d'appliquer ; si elle échoue, rien n'est appliqué ;
- journal de chaque import (100 derniers) ; « Annuler » fiche par fiche remet les colonnes changées, et refuse si l'une d'elles a été retouchée depuis.

## 4. Accès direct par Tailscale

Interrupteur « Accès direct de Muse (Tailscale) ».

- Écoute **uniquement** sur l'adresse Tailscale du téléphone (plage 100.64.0.0/10), port **8765**. Jamais sur le Wi-Fi ni le réseau mobile.
- Jeton obligatoire : en-tête `Authorization: Bearer <jeton>`. Jeton de 256 bits, chiffré par le coffre Android, affiché, copié ou remplacé depuis l'écran ; jamais écrit dans le code, les rapports ou les commits. 5 jetons faux par minute et par adresse, puis refus (429).
- Journal d'accès (date, adresse, méthode, chemin, code), sans le jeton.
- Actif seulement pendant que l'appli tourne (Android peut l'arrêter en arrière-plan). Si Tailscale se coupe, le serveur attend l'adresse et repart seul.
- Android 17 : Étal demande l'accès au réseau local (groupe « Appareils à proximité ») à l'activation ; sans lui, les connexions entrantes peuvent être bloquées.

Lecture (GET, JSON) : `/etat`, `/fiches`, `/stock`, `/ventes`, `/achats`, `/annonces`, `/fournitures`, `/evenements`, `/modifications`.

Écriture : `POST /modifications`, corps = contenu CSV de `modifications-muse.csv`. Mêmes règles que l'import. Réponses : `422` avec la liste des lignes fautives (rien n'est gardé), ou `202` : la proposition attend dans Réglages, avec une notification, et n'est appliquée qu'après confirmation sur le téléphone. Muse ne modifie donc jamais rien seule, et ne modifie pas les quantités des commandes fournisseur.

### Installer Tailscale

1. Sur le Pixel : installer Tailscale depuis le Play Store, se connecter, activer. L'appli Tailscale affiche l'adresse du téléphone (100.x.y.z).
2. Sur la machine de Muse : installer Tailscale (`tailscale.com/download`), se connecter **avec le même compte**.
3. Dans Étal : activer l'accès direct, accepter l'accès au réseau local, copier le jeton.

### Vérifier depuis la machine

```sh
tailscale ping 100.x.y.z
curl -s -H "Authorization: Bearer $JETON" http://100.x.y.z:8765/etat
curl -s -H "Authorization: Bearer $JETON" http://100.x.y.z:8765/stock
# sans jeton : 401 attendu
curl -s -o /dev/null -w "%{http_code}\n" http://100.x.y.z:8765/etat
```

Le nom MagicDNS du téléphone (affiché par `tailscale status`) peut remplacer l'adresse.

Si Tailscale est coupé, le chemin Drive (1 à 3) reste disponible.
