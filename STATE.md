# STATE

## État actuel
- Version 1.95.1 (versionCode 208) sur la branche `feat/1.91-offres-favoris` (PR 46, non fusionnée), au-dessus de `dev/reprise`, qui est en 1.90.0 (PR 42 à 45 fusionnées).
- Vérifié en local : 644 tests unitaires, 0 échec ; tests instrumentés compilés, non lancés. CI en lancement manuel.
- Retour du Pixel sur la 1.91.1 : réglages, compteurs, stock et ventes lus à l'écran. Restent à confirmer : texte réel des favoris Vinted et ouverture de la conversation.
- En service : catalogue, stock, marges, ventes multi-plateformes (Vinted, Leboncoin, eBay, Opla, Depop), eBay par API officielle, Vinted intégré (bêta assistée), Opla intégré (sans remplissage), suivi des erreurs, cadencement (`HumanScheduler`), préparation en lot (CSV, paquets), optimiseur (titres, prix, descriptions, formats par plateforme, photos), planification (créneaux, rappels, couvertures), macros photo, sauvegarde chiffrée, accès de Muse (Drive, import de modifications, serveur Tailscale ; `docs/MUSE-ACCES.md`).

## Dernières modifications
- 1.95.1 : un bordereau eBay noté au tarif du port est remplacé par le coût réel, sans réseau ; les fiches avec coût mais sans achat sont rattachées au produit de même coût et de même nom, au lancement. Base inchangée (v25).
- 1.95.0 : net eBay réel (port payé par l'acheteur ajouté, bordereau retiré, ventes des 90 derniers jours corrigées à la synchro) ; les virements eBay sont traités comme des retraits du solde et répartis automatiquement sur les ventes, de la plus ancienne à la plus récente, aussi en tâche de fond. À vérifier sur le Pixel. Base inchangée (v25).
- 1.94.2 : carte « Bénéfice net » des Ventes : période vide annoncée comme telle, mois dernier et année précédente affichés.
- 1.94.1 : les photos des fiches de l'utilisateur priment sur celles du fournisseur (stock, réassort, choix d'achat, « Créer la fiche » d'un bijou déjà vendu).
- 1.94.0 : les fiches sans coût sont rattachées à leur achat par la photo (identique, ou IA du téléphone quand un produit se détache nettement), au lancement une fois par jour et après un import ; annulable. Fiabilité de l'IA à vérifier sur le Pixel. Base inchangée (v25).
- 1.93.0 : import fournisseur limité aux bijoux (le reste est nommé et écarté, avec sa part de port) ; « Importer toutes mes commandes » ouvre les boutons « View Order ». À vérifier sur le Pixel. Base inchangée (v25).
- 1.92.2 : les favoris les plus récents prennent les premiers créneaux de la file ; la lecture dit combien sont déjà préparés. Retour du Pixel : 18 favoris lus, 0 nouveau, les récents étant en fin de file.
- 1.92.1 : tous les textes destinés aux clients vouvoient (offre sur favori, réponses, contre-offres, annonces générées), avec un test. Les descriptions déjà enregistrées ne sont pas réécrites. Retour du Pixel sur la 1.92.0 : la lecture des favoris fonctionne (19 offres préparées).
- 1.92.0 : « Lire mes favoris » sur la page de notifications du Vinted intégré (texte affiché, à la demande, aucun envoi), titres Vinted différents rattachés à la main puis mémorisés (sur le téléphone, hors sauvegarde), offre fermée d'office réouvrable. À vérifier sur le Pixel : forme de la page de notifications de vinted.fr. Base inchangée (v25).
- 1.91.3 : ligne pour Centre, champ facultatif `benefice.estime` (contrat toujours en version 1).
- 1.91.2 : retours du Pixel. Raison de la pause des baisses et offres eBay affichée avec le champ à remplir ; compteurs de Republier complétés (« À publier », « En attente ») et liste vide expliquée ; pochettes offertes avant le premier emballage payé plus comptées comme charge manquante, détail des charges à confirmer ; chiffre d'affaires et argent reçu distingués ; marge de l'accueil « estimée ». Base inchangée (v25).
- 1.91.1 : offre ouverte dans la conversation Vinted par la notification d'origine (repli sur l'annonce), favori rattaché à la fiche en ligne, favoris écartés au journal ; emballage, poids, port et étiquette eBay séparés, pourcentages annoncés « estimé » tant qu'une charge manque, plancher vide bloquant. Base inchangée (v25).
- 1.91.0 : offres sur favoris (`domain/FavoriteOffer.kt`, `data/FavoriteOffers.kt`, `ui/offers`) : plancher de marge nette par fiche ou général, doublons écartés sur 14 jours, file cadencée, copie et ouverture en un geste, envoi confirmé à la main. Base v25. Journal des décisions dans `diagnostic_logs`.
- 1.85.1 : listes de Ventes mises en cache ; Planification, Macros et Optimiseur lisent et écrivent hors du fil d'affichage (`SmallFiles`).
- 1.85.0 : APK non débogable (`scripts/livrer.sh`), Stock avec la liste en tête, détails de l'accueil en feuille basse, typographie à chiffres fixes, rail latéral dès 600 dp, collecte liée au cycle de vie.
- 1.84.0 : passage eBay quotidien automatique, retenu sous la marge plancher ou si une mention est à vérifier.
- 1.83.0 : vitrine Facebook et Instagram (légende, partage, rappel de correction) ; « justificatif dans Coffre » sur les commandes fournisseur ; couleurs lisibles en sombre.
- 1.82.0 : un seul bénéfice partout (toutes charges), contrôle des chiffres, colis et virements réconciliés, mentions à vérifier, eBay préparé puis validé à la main, emballage selon l'origine ; ligne pour Centre : bénéfice après charges, `donneesDu`, `details`.
- 1.81.1 : audit de marge complété (écart registre et références, marge par canal, coût des lots, réserve sans fiche, prix pour la cible, seuils eBay en lecture seule).
- 1.81.0 : export « Audit de marge » (par exemplaire, par référence, global).
- 1.80.2 : pseudo acheteur Vinted rempli seul depuis les notifications.
- 1.80.1 : mode de paiement des achats rempli dans le registre (carte bancaire en ligne).
- 1.80.0 : CI manuelle ; export livre des recettes et registre des achats (Réglages › Données) ; copie de la base avant validation de virements ; accueil avec « À faire » en tête et les virements à valider.
- 1.77.2 : Stock regroupe les pièces de l'annonce eBay sous la fiche du bijou ; « Remplir » Depop toujours visible.
- 1.77.1 : Depop intégré remplit tout le formulaire (catégorie, marque, état, type, couleurs, styles, SKU, prix, envoi), résultat par champ au diagnostic.
- 1.77.0 : une fiche par bijou, réserve sans fiche, fusion des brouillons en double, coût moyen pondéré pour le plancher, carte bijou et lots sur la fiche.
- 1.76.6 : une fiche par pièce pour un bijou connu, toute la commande en une fois ; brouillons fournisseur remplis depuis l'annonce.
- 1.76.5 : « Mettre en vente la commande » en une touche, lancé aussi à la réception.
- 1.76.4 : « Créer la fiche » copie l'annonce connue ; exemplaire suivant préparé après chaque vente (eBay complété d'office).
- 1.76.3 : réassort par référence toujours visible avec bilan ; fiche créée avant la commande de son lot ramenée au lot antérieur.
- 1.76.2 : réassort par référence (fiches sans pièce ou en trop rattachées aux pièces libres du même bijou, lot le plus ancien d'abord, avec aperçu).
- 1.76.1 : date de réception prise au virement quand la saisie manuelle lui est postérieure (marquage tardif), saisie rétablie si l'appariement est annulé.
- 1.76.0 : report des 1.74.0 et 1.74.1 sur la série 1.75 (ligne pour Centre réservée à sa clé, ancien widget retiré).
- 1.75.4 : ordre chronologique pour les virements récents de même montant, moins de 1 € hors vente, regroupements automatiques limités à 3 ventes.
- 1.75.3 : anciens virements rapprochés par montant et ordre chronologique, reste validé en lot.
- 1.75.2 : état du rapprochement des virements dans le Diagnostic, cadencement eBay compté juste, réussite par champ sur 30 jours.
- 1.75.1 : copies avant migration affichées dans Réglages › Diagnostic.
- 1.75.0 : fonds et virements branchés (rapprochement à chaque lecture MoneyPilot, notifications de fonds, migration 21 additive avec copie avant), écran Ventes compact, « À valider » avec journal annulable.
- 1.68.0 (Coffre#26, ensemble) : centre de commandement relié en local. MesHeures (service du jour, prochain service, barres fines semaine sur 48 h et quatorzaine sur 70 h) et Coffre (une seule alerte, sinon page calme) lus par `content://<paquet>.resume/ligne` (MesHeures V39.7.0, Coffre 1.10.0) ; MoneyPilot : budget et disponible quand MoneyPilot les publiera (même contrat), bénéfice net du mois calculé par Étal (couleurs selon plancher et cible réglés sur le téléphone). Source illisible : « lecture indisponible » en gris, jamais de chiffre. Nouveau widget « Étal compact » 4 × 1. Sans migration.
- 1.69.0 : centre de commandement redessiné (en-tête, icônes, pastille d'alerte, barres à droite, lignes groupées), widget 5 × 4.
- 1.69.1 : correctif « Impossible de charger le widget » (vue interdite dans le widget) ; test de garde sur les vues des widgets.
- 1.70.0 : réglages en 8 thèmes (sommaire, pages, enregistrement automatique), catalogue PDF dans le Stock ; centre de commandement complet à 5 × 3.
- 1.71.0 : plancher, cible et estimation d'impôt du bénéfice net déplacés du code vers les réglages du téléphone (valeurs de départ dans local.properties, non versionné) ; non réglés, ni couleur ni alerte.
- 1.72.0 : widget « Étal · À suivre » (colis, pièces à mettre en vente, dernière vente) en 4 × 2 ; en 4 × 1, la ligne Étal du centre de commandement.
- 1.73.0 : centre de commandement relu au déverrouillage et sur demande des applications sources (diffusion CENTRE_REFRESH).
- 1.74.0 : centre de commandement retiré d'Étal (passe dans l'application dédiée Centre, `fr.centre.app`). Étal publie sa ligne pour Centre (`content://fr.vintedassistant.mobile.resume/ligne`, réservée à Centre) et le prévient à chaque changement. Widgets « Étal » et « Étal · À suivre » conservés. Contrat : `docs/publication-centre.md`.
- 1.74.1 : ligne d'Étal réservée à Centre signé par sa clé (empreinte C67076FD…ADF49).
- 1.67.0 (Coffre#26, étape 1) : widget « Centre de commandement » (5 × 2, fond Terre nuit) : une ligne par application, MesHeures, Étal, MoneyPilot, Coffre ; toucher une ligne ouvre son application. Ligne Étal : ventes et net du mois, colis à déposer en rouge s'il y en a, sinon « Aucun colis à déposer » en vert. MesHeures et MoneyPilot installés : « lecture pas encore reliée » ; Coffre masqué faute d'alerte lisible. (Retiré en 1.74.0, voir `docs/publication-centre.md`.) Sans migration.
- 1.66.0 (Coffre#25) : bénéfice net toutes charges en pourcentage du prix (coût, frais, emballage, envoi non refacturé à 0 tant que la vente n'a pas ce champ, cotisations 12,4 % ou ACRE 9,3 %, impôt 0 % par défaut) ; vert au-dessus de la cible, orange du plancher à la cible, rouge sous le plancher (seuils réglés sur le téléphone depuis 1.71.0). Affiché sur chaque vente (détail du calcul au toucher), sur la fiche au prix affiché et au prix plancher, et en synthèse du mois et de l'année (Ventes). Notification Android immédiate, canal « Alertes de bénéfice net », quand une vente ou une fiche passe orange ou rouge ; le tap ouvre la fiche ou l'onglet Ventes ; anti-doublon par niveau, plus de trois alertes à la fois réunies en une. Réglages › Bénéfice net : ACRE, impôt, autorisation des notifications. DAC7 suivi sur cinq plateformes. Sans migration.
- 1.64.0 : Depop intégré (site dans Étal, photos et copie, aucun remplissage automatique) ; registre, « Pas ce bijou : il est chez moi ».
- 1.65.0 : Depop intégré, bêta « Remplir » (opt-in), reprise des annonces Depop par liens collés, diagnostic « Ça coince ? ».
- 1.63.0 : Depop au même niveau (raccourci, encadrés Accueil et Stock, comparaison) ; pièce vendue : pause sur Leboncoin, brouillon sur Opla.
- Coffre#24, première partie (sans numéro de version : les sources des 1.60.0 et 1.61.0 ne sont pas encore dans le dépôt) : Depop ajouté comme plateforme de vente (vente, mode d'encaissement « Depop (PayPal) », annonces suivies par plateforme, lien `depop.com/products/…`, notifications de l'appli `com.depop` lues sans vente automatique, texte d'annonce limité à 5 hashtags, DAC7 compté à part). Frais proposés à l'enregistrement d'une vente Depop : 10 % plus PayPal 2,9 % + 0,35 €. Sans migration. Suivi des virements Depop vente par vente : à faire sur la base de la 1.61.0.
- 1.59.0 (Coffre#21, étape 3) : Inventaire › « Inventaire guidé » : modèle par modèle (modèle validé, sinon nom fournisseur sans la variante), une ligne par finition (métaux et couleurs), modèles tout vendus ou tout manquants compris ; avancement gardé pour reprendre. Écarts en lecture seule : finition (pièces dans une finition, fiches dans l'autre), fiches sans pièce (deux fiches pour une pièce signalées), pièces sans fiche (pistes : manquante finalement reçue, retour, fiche retirée, jamais fichée), jumelles à vérifier ; chaque écart ouvre la fiche stock ou la fiche. Rien n'est modifié. Sans migration.
- 1.58.0 (Coffre#21, étape 2) : Registre › « Pièce sans fiche » : recherche du bijou, puis, avant toute création, fiche déjà en stock (deux fiches pour une pièce), vente au colis à préparer, retour d'une vente partie (annulation de la vente) ; ensuite ligne d'achat avec pièce libre ou à vérifier, pièce manquante finalement reçue, ou fiche sans achat (coût 0 à saisir). Fiche reprise du modèle validé, sinon de la fiche du bijou. Création journalisée, annulable tant que la fiche reste en brouillon (elle passe « Retiré », rien n'est supprimé). Sans migration.
- 1.57.0 (Coffre#21, étape 1) : base v18 (table `stock_actions`, ajout seulement) : journal des corrections de stock (absente, retrouvée, manquantes, inventaire, rattachement, détachement, remise en stock), chacune annulable si rien n'a bougé depuis (Registre › Journal). Pièce manquante « Finalement reçue » en une action : sans fiche, ou en reprenant une fiche en trop ou sans achat, doublon refusé.
- 1.56.0 : rattachements d'achat entre variantes d'un même produit vérifiés chaque jour (photo identique ou Gemini Nano) et corrigés seuls quand c'est net, avec annulation.
- 1.55.2 : annonce Vinted au titre illisible reliée à la fiche remplie juste avant (ou à une pièce sœur) au lieu de créer « Annonce Vinted n° … » ; correction en un geste dans Points à vérifier.
- 1.55.1 : Vinted intégré, choix de fiche sans doublons (pièces identiques en une ligne « ×N », pièce pas encore sur Vinted choisie d'office).
- 1.55.0 : écran Stock repensé : dix raccourcis en deux rangées d'icônes (Registre avec le nombre de bijoux à corriger), recherche avec icône, fiches identiques réunies en une carte (quantité, coût, plateformes, pièces dépliables), actions secondaires dans le menu « ⋮ ».
- 1.55.0 (issue #5, étape 3, première partie) : base v17 (table `models`, `articles.model_id`, ajouts seulement), copie de la base avant toute migration (`avant-migration`, 3 gardées), validation assistée des modèles depuis Stock « Par modèle » (scinder en décochant, fusionner avec un modèle validé), prix de référence et majoration par plateforme (Réglages, 0 % par défaut, arrondi à l'euro supérieur), écarts de prix signalés.
- 1.54.0 (issue #5, étapes 1, 2 et 4) : Stock « Par modèle » (réserve, annonces par plateforme, ventes sur 30 jours, couverture, prix à vérifier), état par exemplaire déduit sans migration, « Réservé » affiché « Réservé acheteur », alerte de remise en ligne après une vente.
- 1.53.0 : export format 3, envoi vers Drive, synchronisation par événements, import `modifications-muse.csv` avec sauvegarde et annulation, serveur Tailscale à jeton.
- 1.52.0 : planification, macros photo, formats par plateforme et doublons, sauvegarde chiffrée, modifications en lot gardées, batterie dans le suivi des erreurs, regex compilées une fois (volume ×3,3 plus rapide).
- 1.51.0 : optimiseur.
- 1.50.0 : préparation en lot, CSV, paquets de publication.
- 1.49.0 : `HumanScheduler`, matrice de faisabilité.

## Points bloquants ou bugs connus
- 1.53.0 non essayée sur le téléphone : écriture en arrière-plan dans le fichier Drive choisi, serveur Tailscale sous Android 17.
- Clé de signature de l'APK versionnée dans le dépôt (privé aujourd'hui, à vérifier s'il a été public) (`app/keystore/debug.keystore`) : à remplacer par une clé privée (rotation v3, sans réinstaller).
- Rien de ce bloc n'a été essayé sur le téléphone : planification avec les vraies ventes, macros sur les vraies photos, sauvegarde chiffrée (déchiffrement en mémoire : une sauvegarde très lourde pourrait manquer de mémoire).
- Opla intégré : choix de catégorie à la main non confirmé ; stock de grossiste (article 4) en attente de réponse d'Opla.
- Mesures batterie, mémoire et stabilité sur le Pixel (écran allumé et verrouillé) : à faire par l'utilisateur, avec le rapport du suivi des erreurs.

## Prochaine étape immédiate
- Essai de la 1.91.3 sur le Pixel : premier favori réel (pseudo, article, conversation ouverte), réglages Emballage et port, coût moyen d'une étiquette eBay à saisir.
- PR 46 : à fusionner seulement avec l'accord de Mickaël.
- Depop : corriger Catégorie, Marque, État, Occasion à partir du diagnostic pris après « Remplir ».
- Restauration prouvée par test local (base, photos, réglages) ; 2.0 après une semaine sans anomalie.
## 1.90.0

Hygiène des annonces, au-dessus de la 1.89.0. Branche `feat/1.90-hygiene-catalogue`.

- Base v24, migration automatique 23 vers 24 : `origin_print` sur `article_photos` et `photo_lot_items`. Les mises à jour confirmées sont un nouveau type (`UPDATED`) de `listing_events`, sans changement de schéma.
- Textes : cinq structures (`TextStructure`), forme comparée à la rotation (`TextShape`), contrôle matière, dimensions, état (`TextProposals.check`). Un état contredit bloque l'enregistrement, le reste avertit. L'IA du téléphone reçoit la structure voulue.
- Photos : empreinte visuelle locale (`domain/PhotoPrint.kt`), comparée aux fiches du même bijou mises en ligne depuis moins de 30 jours. Information seulement. Une photo retouchée garde l'empreinte de son original : la retouche n'efface pas l'alerte. Seuils (0,9 et 0,6) réglés sur images dessinées, à vérifier sur de vraies photos.
- Republier : « À mettre à jour sur place » séparé de « À republier aujourd'hui » (`domain/ListingHygiene.kt`, `data/RepublishPlans.kt`, partagé avec le rappel et le point du matin). Une mise à jour confirmée repousse la republication de l'âge minimal. Même bijou mis en ligne depuis moins de 30 jours : avertissement, et hors série.
- Cadence sur 7 et 30 jours et type de compte Vinted, dans la carte « Rythme » et dans Réglages › Diagnostic. Aucun seuil Vinted affiché : aucun n'est publié.
- Règles du catalogue Vinted (vinted.fr/catalog-rules, consultées le 27 décembre 2026) : revente commerciale interdite en compte particulier ; articles achetés en gros exclus aussi en compte Pro. Étal le rappelle, rien ne le contourne.
- Protection contre les doublons eBay et Opla testée pour chaque structure de texte.
- Vérifié en local : 581 tests, 0 échec, migrations depuis les schémas 21, 22 et 23 réels comprises. Non vérifié : Pixel, empreintes sur vraies photos de bijoux.

## 1.89.0

Assistant de textes et retouche des lots, au-dessus de la 1.88.0. Branche `feat/1.89-variantes-photos`.

- Base v23, migration automatique 22 vers 23 : colonne `articles.material` (matière), vide par défaut. Un import qui ne connaît pas ce champ (CSV, Muse) garde la valeur de la fiche.
- Propositions de textes : `domain/TextProposals.kt`, à partir des seuls attributs de la fiche. IA du téléphone en option (Gemini Nano, `ListingAssistant.proposeTexts`, un appel par ton) : aucun service distant. Une proposition se modifie, puis se garde ou s'écarte ; rien n'entre dans la rotation sans ce geste. Tout chiffre ou toute matière absents de la fiche est signalé.
- Photos : ordre, retrait, rotation par quart de tour, recadrage libre, carré ou 4:5, luminosité, contraste (`domain/PhotoEdit.kt`, `data/files/PhotoEditing.kt`), réencodage sans EXIF. Un lot donné à une fiche est figé : ses photos se retouchent dans l'aperçu de la fiche. Un lot vide est ignoré.
- Bilan de la bibliothèque (`LibraryCounts`) : exemplaires encore à publier, lots libres, lots vides.
- Rythme (`ui/screens/RepublishRhythm.kt`), dans Republier et dans Réglages : âge minimal, maximum par jour, ancienneté de stagnation, baisse, plages horaires. Le plafond affiché est celui du plan du jour ; celui de l'action « Republication » du cadencement ne compte que les rappels envoyés. Les plages valent aussi pour le pilote eBay.
- Protection contre les doublons eBay et Opla (1.88.0) inchangée : un texte gardé change le titre, pas l'identité du bijou.
- Vérifié en local : 566 tests, 0 échec, migrations depuis les schémas 21 et 22 réels comprises. Non vérifié : Pixel (gestes du recadrage, sélecteur de photos, réponses de Gemini Nano, partage).

## 1.88.0

Renouvellement des fiches après une vente. `data/PrepareNextListing.kt` (cas d'usage, appelé par `NextPieceRunner`) prépare un brouillon pour l'exemplaire suivant et y met le texte et le lot de photos suivants du bijou ; règles pures dans `domain/ListingRenewal.kt`.

- Base v22, migration automatique 21 vers 22 : `listing_templates`, `photo_lots`, `photo_lot_items`, `listing_renewals`. Quatre tables ajoutées, aucune table existante modifiée, copie de la base avant migration.
- Référence du bijou : code fournisseur et variante, sinon modèle parent validé.
- Textes : le premier jamais utilisé dans l'ordre, puis le plus anciennement utilisé. Sans texte enregistré, celui de la pièce vendue. Un brouillon retouché à la main n'est pas réécrit.
- Lots de photos facultatifs, un par exemplaire. Réencodés à l'import, donc sans EXIF. Sans lot libre, photos de la pièce vendue.
- Écrans : Republier › « À publier » (remplace « Après une vente » de la 1.87.0), aperçu de la fiche, bibliothèque de textes et de lots (aussi depuis la carte « Ce bijou » de la fiche).
- Identité du bijou : `ListingRenewal.identity` relie les exemplaires dont le titre a changé. Utilisée par eBay (`EbayBulk`), Opla (`OplaPlan`), le passage d'annonce (`ListingHandover`) et `AfterSale`, qui comparaient les titres et auraient sinon proposé, ou publié sur eBay, une seconde annonce du même bijou.
- Aucune publication ni envoi ajoutés. L'ajout de la pièce à l'annonce eBay existante (1.76.4) est inchangé.
- Vérifié en local : 549 tests, 0 échec, dont migration depuis le schéma 21 réel. Non vérifié : Pixel (sélecteur de photos, partage, mise à jour depuis la 1.86.0 ou la 1.87.0).

## 1.87.0 (bêta)

Republier › « Après une vente » : après une vente Vinted (30 jours), propose l'exemplaire identique suivant, seulement s'il n'y en a pas déjà un en ligne sur Vinted. Nouvelles photos choisies par l'utilisateur, titre et description réécrits à la main, contrôle des mentions, partage vers Vinted, confirmation manuelle. Aucune variante automatique de texte ou d'image. Étal ne vérifie pas que les photos sont nouvelles.

## 1.86.0

Réglages › Données › « Audit des coûts » : coût déduit de chaque vente comparé au lot. Corrections, arrondis (moins de 0,20 €) et lignes bloquées à part ; cases décochées à l'ouverture ; sauvegarde « avant-correction-couts » puis confirmation ; seul le coût de la vente change ; journal dans les réglages (donc sauvegardé) ; annulation par lot de corrections, refusée en entier si une vente a changé. Code : `domain/CostAudit.kt`, `data/CostCorrections.kt`, `ui/screens/CostAuditScreen.kt`. Sans migration. Maquettes (données inventées) : docs/captures/.

## 1.85.2

Accueil et Stock affichent le même « à mettre » (brouillons compris) ; « en route » du Stock devient « en réassort » (l'accueil réserve « en route » aux colis vers l'acheteur). Banque : « Pas un achat de stock » sur chaque paiement, réversible, gardé dans la sauvegarde.

