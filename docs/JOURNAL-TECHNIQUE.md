# Journal technique Vinted Boost

Dépôt de référence : `rmambulancier-pixel/VintedAssistantMobile`.
La branche `vinted-assistant-mobile-v0.1` est conservée intacte comme point de retour.
Le travail se fait sur `dev/reprise` ; fusion dans `main` uniquement par pull request validée.

## Principes validés (6 novembre 2026)

- Aucune action automatisée sur Vinted : pas de bot, pas de service d'accessibilité, pas de serveur connecté au compte.
- Republication **assistée** : l'application prépare et planifie, l'utilisateur fait le dernier geste.
- Budget de fonctionnement : 0 € par mois. Pas de serveur.
- IA sur l'appareil (Gemini Nano via ML Kit) avec repli sans IA.

## Étape A : réparation du build

Constat de l'audit : les deux builds GitHub d'octobre ont échoué à l'installation du SDK Android,
avant la compilation. Aucune APK n'a jamais été produite.

Corrections :

1. Ajout du wrapper Gradle 8.14.3 (`gradlew`) : build reproductible, même version partout.
2. Workflow : appel de `sdkmanager` par son chemin complet, build via `./gradlew`,
   exécution des tests unitaires, déclenchement sur les branches `dev/**`.
3. `kotlinOptions` (refusé depuis Kotlin 2.2) remplacé par `kotlin { compilerOptions { … } }`.

Versions inchangées à ce stade (AGP 8.13.0, Kotlin 2.2.20, Compose BOM 2025.10.00) :
on obtient d'abord un build vert, la mise à jour des versions fera l'objet d'un commit séparé.

Résultat : build vert sur GitHub Actions le 6 novembre 2026, première APK produite.

## Étape B : base Room et reprise des données (version 0.2.0)

- Room 2.8.4 + KSP 2.2.20-2.0.4. Base `vinted_boost.db`, table `articles`, schéma v1
  versionné dans `app/schemas` (sert de référence pour écrire et tester les migrations).
- Montants stockés en **centimes** (`Long`) : plus d'erreurs d'arrondi des `Double`.
- Reprise des articles de la v0.1 (`LegacyInventoryImporter`) :
  - une seule fois, marquée par `legacy_imported_to_room_v1` ;
  - idempotente (mêmes identifiants, insertion qui ignore les doublons) ;
  - l'ancienne copie dans les SharedPreferences n'est **pas** effacée ;
  - JSON illisible : rien n'est marqué comme fait, message affiché, données conservées.
- Règle : jamais de migration destructive (`fallbackToDestructiveMigration` interdit).
- Écran branché sur un ViewModel : saisie conservée à la rotation, confirmation avant suppression.
- Tests unitaires : montants (saisie, affichage, débordement), validation, lecture du format v0.1.

Non couvert par les tests automatiques à ce stade (pas d'émulateur dans la CI) :
requêtes Room réelles et import de bout en bout. À vérifier sur le Pixel avec la recette ci-dessous.

### Recette sur le téléphone (v0.1 vers v0.2)

1. Avec la v0.1 installée, saisir deux articles (dont un avec centimes, ex. 19,99).
2. Installer la v0.2 **par-dessus**, sans désinstaller.
3. Attendu : message « 2 article(s) repris », mêmes montants, marge totale identique.
4. Fermer et rouvrir l'application : pas de nouveau message, pas de doublon.
5. Ajouter, supprimer (avec confirmation), tourner l'écran pendant la saisie.
6. Redémarrer le téléphone : les données sont toujours là.

## Lots 2 à 6 (version 0.3.0)

Choix confirmé : **republication assistée**, aucune action automatique sur Vinted.
Un éventuel mode automatique (service d'accessibilité) reste une décision de l'utilisateur,
non développée : contraire aux CGU (section 6), et inopérant téléphone verrouillé.
Refus définitif : modifier les photos pour échapper à la détection de Vinted.

### Organisation du code

| Dossier | Rôle |
|---|---|
| `domain/` | Règles métier pures, sans Android : montants, statuts, finances, tableau de bord, plan de republication, négociation, modèles de texte. Testées sur JVM. |
| `data/local/` | Room v2 : `articles`, `article_photos`, `sales`, `listing_events`. Migration automatique 1 → 2. |
| `data/files/` | Photos (redressées, 1600 px max, JPEG) et bordereaux dans l'espace privé, partage par FileProvider. |
| `data/` | `ArticleRepository` (transactions), `SettingsStore` (réglages bornés). |
| `ai/` | Gemini Nano via ML Kit Prompt API (bêta) + repli sur les modèles de texte. |
| `reminders/` | Rappel quotidien WorkManager, ouvre l'onglet Republier. |
| `ui/` | 5 onglets (Accueil, Stock, Republier, Ventes, Assistant), fiche article, réglages. Navigation par état. |

### Fonctions

- **Lot 2, Stock et Finances** : fiche complète (photos, marque, taille, catégorie, état, couleur,
  prix plancher), statuts, recherche et filtres ; bénéfice net = vente − coût − frais − cotisations
  (taux réglable, 0 par défaut).
- **Lot 3, Annonces** : rédaction par modèle ou par IA, copie du titre et de la description,
  envoi des photos vers Vinted par le menu de partage, « C'est publié » / « C'est republié ».
- **Lot 4, Republication assistée** : plan du jour (âge minimal, quota quotidien, plus anciens
  d'abord), préparation en un geste, journal, rappel quotidien, baisses de prix suggérées.
- **Lot 5, Assistant** : réponses aux acheteurs (modèle ou IA), conseil de négociation sous
  prix plancher avec message prêt, message aux favoris. Copie, jamais d'envoi automatique.
- **Lot 6, Ventes et pilotage** : vente avec instantané du coût, expédition (à expédier,
  expédiée, livrée, annulée), bordereaux, partage groupé des bordereaux, tableau de bord
  (mois, total, stock, délai de vente, articles qui stagnent, catégories).

### Tests

- 39 tests JVM (domaine, lecture des réponses IA, heure du rappel).
- Tests sur émulateur Android 14 en CI : migration d'une base v1 réelle, opérations du dépôt
  (prix, publication, vente, annulation, suppression, reprise v0.1).
- Non automatisable ici : IA Gemini Nano (absente de l'émulateur), partage vers Vinted,
  notifications. À vérifier sur le Pixel.

### Limites connues

- L'IA n'est validée par Google qu'en anglais : consignes en anglais, réponse demandée en
  français, qualité à juger. Elle ne fonctionne qu'application ouverte (contrainte Android).
- Vinted n'expose pas la liste des favoris : le message est préparé, l'envoi se fait dans Vinted.
- L'heure du rappel n'est pas garantie à la minute (WorkManager).
- Pas encore de sauvegarde exportable : prochaine priorité.

## Connexion à Vinted et logo (version 0.4.0)

Décision de l'utilisateur (6 novembre 2026) : faire les trois voies sûres et tester en bêta
un fonctionnement « comme Bleam ». Pas de connexion par identifiants stockés ni d'API privée.

- **Notifications Vinted** (`notifications/VintedNotificationListener`) : lecture locale des
  notifications du paquet `fr.vinted` uniquement, classement (vente, offre, message, favori),
  article reconnu par son nom, montant extrait, purge à 60 jours. Écran « Activité Vinted »
  (icône cloche) avec actions vers la fiche ou l'assistant. Contenu exact des notifications
  Vinted non documenté : classement par mots-clés, à ajuster sur des exemples réels.
  APK hors Play Store : Android peut demander d'« Autoriser les paramètres restreints ».
- **Liens** : champ « Lien de l'annonce Vinted » par fiche, ouverture de l'annonce dans
  l'application Vinted, réception d'un lien partagé depuis Vinted (« Partager » → Vinted Assistant).
- **Export RGPD** (`data/importer/VintedExportParser`) : lecture tolérante du ZIP (JSON, CSV),
  articles importés en brouillon sans doublon, rapport de structure copiable sans données
  personnelles pour adapter l'import au format réel.
- **Bêta « Vinted intégré »** (`ui/vinted/`) : vinted.fr dans un WebView, connexion faite par
  l'utilisateur. Sur appui : remplissage titre, description, prix ; photos de la fiche fournies
  directement au sélecteur de fichiers de la page ; « Lier cette page » ; diagnostic de la page
  (champs et boutons, sans valeurs ni mot de passe) pour écrire ensuite des automatisations
  ciblées. Avertissement CGU à accepter. Aucun clic automatique, aucune publication seule,
  aucune protection contournée, pas de messages en masse. Téléphone déverrouillé seulement.
- **Logo** : icône adaptative originale (étiquette ambre, flèche montante, fond indigo)
  avec version monochrome.
- Base v3 (migration automatique 2 → 3). 12 tests sur émulateur, tests JVM de l'import.

## Import Vinted, achats fournisseur, stock pièce par pièce (versions 0.5.0 à 0.8.0)

- **0.5 / 0.6** : import du dressing depuis la bêta (annonces en ligne et vendues, photos,
  favoris, vues), ventes passées créées sans date connue (comptées « depuis le début », pas dans
  le mois), mots-clés séparés de la description. Base v4 puis v5.
- **0.7** : module Achats (`data/PurchaseRepository`, `domain/Purchases.kt`). Lecture des pages
  de commande Nihaojewelry, coût de revient = prix payé + part du port et des frais au prorata
  de la valeur, rattachement des fiches, réimport qui met à jour sans perdre les rattachements.
  Base v6. 0.7.1 : version affichée, arrondis de quelques centimes ignorés.
- **0.8** : stock pièce par pièce (`domain/StockLedger.kt`, calcul pur testé en JVM).
  - Un même bijou (nom et variante, sans accents ni casse, plus le fichier de sa photo
    fournisseur) est regroupé d'une commande à l'autre ; chaque commande forme un lot avec son
    propre coût de revient. La prochaine fiche prend le lot le plus ancien qui a des pièces libres.
  - Chaque pièce achetée est classée : pas encore en vente (aucune fiche), brouillon, en ligne
    ou réservée, vendue, retirée. Les fiches sans achat rattaché sont listées à part.
  - Remise en vente (`PurchaseRepository.duplicateForSale`) : nouvelle fiche brouillon copiée
    (texte, prix, photos), rattachée au lot libre, coût de ce lot. L'ancienne fiche et sa vente
    ne changent pas. Refus si le lot n'a plus de pièce libre.
  - Import du dressing : une fiche sans lien Vinted, en stock, de titre identique est reconnue
    comme l'annonce publiée (évite un doublon après une remise en vente).
  - Écran Stock refait : boutons « Vinted intégré » (déplacé depuis les réglages) et « Achats
    fournisseur », bilan « Mon stock », vues avec compteurs, rattachement dans les deux sens avec
    les choix les plus ressemblants en premier. Pas de changement de schéma.

- **0.9** : base v7 (migration automatique 6 → 7, valeurs par défaut : les commandes déjà
  enregistrées sont « reçues »).
  - Code produit fournisseur (`sku`, lu sur la ligne « Sku: » de Nihaojewelry). Clé d'un bijou :
    code + variante, sans les codes internes (lettres et chiffres mêlés, 6 caractères ou plus).
    Sans code (commandes lues avant la 0.9) : ancienne clé nom + photo. Au réimport, les
    rattachements suivent le code produit, puis la position.
  - Commande reçue ou en cours de livraison (`received`, `delivery_eta`). Nouvelle commande en
    livraison si le site annonce une livraison ou si elle a moins de 30 jours ; achat saisi à la
    main reçu d'office ; état conservé au réimport. Pièces en livraison comptées à part, sans
    fiche ni remise en vente possibles avant « J'ai reçu cette commande ».

- **0.10** : export Vinted RGPD réel (ZIP de pages HTML, novembre 2026).
  - `VintedHtmlExport` lit `listings/`, `orders/` et `deleted_items/index.html` (blocs
    `<div class="cell" itemscope>`, valeurs en `itemprop`). Numéro d'annonce tiré du dossier des photos.
  - `ExportSales` : chaque article nommé dans une commande est rattaché à l'annonce de même titre mise
    en ligne avant la commande (la plus ancienne en cas d'annonces identiques). Commande sans titre :
    rattachée seulement sans ambiguïté. Commandes annulées et antérieures à la première annonce ignorées.
    Sur l'export réel : 25 ventes, 165,10 €, 0 commande non rattachée, 8 annonces en vente.
  - Import : fusion par numéro d'annonce, ou titre identique sur une fiche sans lien ou liée à une annonce
    supprimée (republication). Champs vides complétés, ventes datées avec le montant réel, ventes
    manquantes ajoutées, photos de l'archive pour les fiches qui n'en ont pas. Réimport sans effet.
  - Export des données de l'application (`DataExport`, `DataAudit`) : ZIP `rapport.txt` + `donnees.json`,
    sans photos, pseudos d'acheteurs ni messages, partagé par le menu Android (cache privé, FileProvider).

- **0.10.1 / 0.10.2** : lecture des commandes Nihaojewelry fiabilisée. Dates et libellés avec espaces
  insécables. Produits offerts reconnus par le drapeau « Essai gratuit » ou par un total égal au port.
  Produits repérés par leur ligne « Sku: » et non plus par leur photo : une photo pas encore chargée
  faisait sauter le produit (2 pendentifs perdus sur 24 dans la commande d'août, reproduit sous Chromium).
  Contrôle du nombre de pièces annoncé par le site. Au réimport, un produit nouvellement lu ne reprend
  jamais par position le rattachement d'un autre.

- **0.10.3** : la page Nihaojewelry s'affiche en anglais dans l'application (« Order Qty », « Aug 20, 2026 »).
  Dates au format anglais (mois en premier, AM/PM), libellés de livraison anglais. Variante coupée avant
  « Order Qty », « Weight », prix. Photo : plus grande image à peu près carrée de la ligne (le bandeau
  « SHIP » est écarté). Produit sans titre : titre du lien ou de l'image, sinon « Produit <Sku> ».
  Réimport : le code produit prime sur le nom pour garder les rattachements.

- **0.10.4** : rattachements rétablis depuis un export de l'application (Achats → « Rétablir les
  rattachements d'un export », par référence de commande et code produit). Commande « en livraison »
  seulement si le site annonce une livraison. Photo : images de moins de 50 px, non carrées, icônes,
  panier, bandeaux et `data:` écartés. « Envoyer la page » : copie de la page fournisseur pour
  diagnostic, sans scripts ni styles, adresse, e-mails et téléphones retirés.

- **0.10.5** : retour à la lecture d'origine des commandes (photo produit visible → ligne), éprouvée sur la
  vraie page ; la lecture par ligne « Sku: » ne sert plus qu'à rattraper les produits manqués. Icônes et
  bandeaux écartés. Rétablissement des rattachements : choix de fichier libre et erreur détaillée.

- **0.10.6** : date de commande modifiable à la main (calendrier) et conservée au réimport si la page reste
  illisible. Fiche rattachée : commande et coût affichés, « Changer d'achat ». Choix de l'achat par
  commande (lot) et non plus par bijou, pour distinguer deux commandes du même bijou.

- **0.11** : fichier de corrections (`data/Corrections.kt`) préparé à partir d'un export : dates de commande,
  fiches à supprimer, rattachements à poser ou déplacer. Chaque étape vérifie le titre (et le statut) de la
  fiche visée et la place libre, en simulant l'effet des étapes précédentes ; aperçu ✓/✗ et confirmation.

- **0.11.1** : lecture des commandes réécrite d'après la vraie page (copies du 7 novembre) : une
  `.product-item` par produit, photo `img.img`, nom sans le badge « FREE TRIAL », code et variante de la
  ligne « SKU: », quantité commandée moins annulée, prix payé, date du bloc « Order Date », totaux du
  bloc `.pay-data`. L'image cachée `freeShip-img` (le « SHIP ») était prise pour la photo. Le coupon est déjà
  déduit des prix unitaires payés : pas de frais négatifs. Lecture générique gardée en secours.
  Validé sous Chromium sur les deux pages réelles (13 et 24 produits, dates, photos, noms).

- **0.12** : publication assistée, étape 1. « Remplir » enchaîne titre, description, prix puis la catégorie :
  ouverture du menu Vinted, recherche (« bracelet », « collier »…) dans « Trouver une catégorie », choix du
  résultat le plus sûr (type, genre, « bijou » ; enfants et autre genre écartés), validation « Fait ». En
  cas de doute, rien n'est choisi et le détail (options vues, relevé d'affichage) s'affiche. Correctif
  d'affichage de la boîte des catégories (opacité et visibilité forcées). Le bouton « Ajouter » reste à
  toucher par l'utilisateur.

- **0.13** : publication assistée, étape 2. « Remplir » ajoute les photos (ouverture du sélecteur Vinted,
  servi directement par l'application ; sauté si des photos sont déjà là), puis, après la catégorie, les
  détails relevés le 8 novembre : « Pour qui ? », Marque, État, Couleur (2 au plus), Matériau. Valeurs
  candidates par champ (`DetailsGuess`), la première qui existe dans le menu est cochée ; un champ déjà rempli
  n'est jamais modifié ; les manques sont affichés avec les options vues.

- **0.13.2** : « Partir d'une fiche existante » : copie d'une fiche du même modèle (toutes couleurs, même vendue).
- **0.14** : « Améliorer » une photo (`data/files/PhotoEnhancer`, `domain/PhotoLayout`) : détourage ML Kit Subject
  Segmentation (gratuit, sur le téléphone, modèle via Google Play services téléchargé une fois), bijou centré
  à 80 % sur un fond carré blanc cassé 1080 px, ombre douce, réglage de lumière plafonné (gain ≤ 1,3).
  Le bijou n'est pas redessiné : vraie photo, arrière-plan seul remplacé. Version ajoutée en première
  position, originale conservée. Pas de photo générée par IA (règles Vinted : photos du vrai objet).

- **0.15** : ventes enregistrées d'office. Notification Vinted de vente : fiche reconnue même au titre coupé
  (début de 20 caractères au moins), plus ancienne des fiches identiques, aucune devinette si deux titres
  différents se valent ; prix lu s'il est plausible (entre la moitié et le prix affiché), sinon prix affiché
  signalé « à corriger » ; statut « À expédier » ; notification de confirmation ouvrant l'onglet Ventes.
  Import du dressing : une fiche en vente dans l'application et vue vendue devient une vente datée du jour,
  « À expédier », au prix affiché signalé à corriger (et non plus une vente sans date « Livrée »).

- **0.15.1** : catégorie déduite du titre (`domain/JewelryCategory`) pour les fiches et ventes importées sans catégorie.

- **0.16** : fiabilité et suivi au quotidien.
  - Sauvegarde complète (`data/Backup`) : base copiée par `VACUUM INTO` (instantané cohérent, Android 11+),
    photos, bordereaux, réglages, dans un ZIP avec `manifest.json`. Automatique chaque semaine (WorkManager,
    batterie et stockage suffisants, rien si l'application est vide) dans Téléchargements/VintedAssistant
    via MediaStore, sans permission ; les 4 plus récentes gardées. Envoi à la demande (Drive, e-mail).
  - Restauration : lecture dans le cache, contrôle du format, d'`integrity_check` et de la version du schéma
    (refus d'une sauvegarde plus récente que l'application ; plus ancienne : migrations Room habituelles),
    protection contre les chemins hors dossier, copie de sécurité de l'état actuel, fichiers puis base
    (renommage), redémarrage.
  - Délai d'expédition (`domain/Shipping`) : 5 jours ouvrés après la vente (aide Vinted), week-ends et jours
    fériés français exclus (Pâques par l'algorithme de Meeus). Date limite sur chaque vente « À expédier »,
    bouton « Colis déposé », encart sur l'accueil, notification vers 9 h si un colis doit partir aujourd'hui
    ou au prochain jour ouvré. Les ventes sans date connue n'ont pas de délai.
  - Prix conseillé des articles qui stagnent : prix médian des ventes de modèles proches (même type de bijou,
    60 % de mots communs, deux ventes au moins) s'il est plus bas, sinon la baisse en pourcentage ; plancher respecté.
  - Accueil : « À vérifier » (contrôles de `DataAudit`, dont les ventes sans achat rattaché), fiches ouvrables.

- **0.16.1** : « Remplir » ouvre d'abord le formulaire « Vendre » s'il n'est pas affiché et attend qu'il soit
  chargé ; la catégorie attend son champ jusqu'à 8 s et le cherche aussi par son libellé. En cas d'échec,
  le diagnostic donne la page et la liste des champs (identifiants techniques et libellés, aucune donnée saisie).

- **0.16.2** : catégorie : la boîte de Vinted s'ouvrait vide (hauteur 0) le temps de charger sa liste.
  Le script attend maintenant les lignes (5 s) puis les résultats de la recherche (6 s), et chaque niveau
  (3 s). En cas d'échec, le diagnostic donne le nombre de lignes, le texte visible de la boîte et ses classes.

- **0.16.3** : ventes enregistrées avant le rattachement de leur fiche à un achat : coût repris de la fiche
  (au démarrage et à chaque rattachement, pour toute vente à coût nul). « À vérifier » signale aussi les
  ventes sans coût et les ventes sans fiche.

- **0.16.4** : détails Vinted : la marque n'est cochée que si le nom est exactement celui de la fiche (sinon
  « Sans marque ») : « Vintage » avait donné « Vintage Love », une vraie marque. Les menus attendent leurs options
  (5 s à l'ouverture, 4 s après une recherche) : Couleur et Matériau étaient lus avant d'être chargés.

- **0.16.5** : après « Neuf sans étiquette », Vinted ouvre une fenêtre d'information (« L'article ne doit jamais
  avoir été utilisé… ») qui masquait Couleur et Matériau. Toute fenêtre sans options est refermée (bouton
  « J'ai compris », « OK »… ou fermeture) avant et après chaque champ ; le bouton touché est noté dans le détail.

- **0.16.6** : « Rattacher à un achat » sur une vente sans fiche (lot Vinted, pièce envoyée à la place d'une
  autre) : choix de la pièce sortie du stock parmi les produits reçus qui ont encore des pièces ; création
  d'une fiche « Vendu » rattachée, coût d'achat repris sur la vente, pièce envoyée notée dans la vente.

- **0.17** : republication en série (onglet Republier, « Tout republier en série »). Pour chaque annonce du plan :
  formulaire « Vendre » rempli (photo principale décalée chaque semaine pour ne jamais republier à l'identique),
  l'utilisateur touche « Ajouter » ; la nouvelle annonce est reconnue à son adresse (suivi aussi de la navigation
  interne de Vinted via `doUpdateVisitedHistory`), la fiche est notée republiée et reliée au nouveau lien ;
  l'ancienne annonce s'ouvre, l'utilisateur touche « Supprimer » ; passage à la suivante quand il la quitte.
  Boutons de secours « Elle est en ligne », « Suivante », « Arrêter ». Aucun délai simulé, aucune action à la
  place de l'utilisateur sur « Ajouter » et « Supprimer » : rien qui cherche à tromper la détection de Vinted.

- **0.18** : réponses préparées (`domain/QuickReply`, `notifications/ReplyNotifier`). Notification Vinted de message,
  d'offre ou de favori sur un article reconnu : notification « Réponse prête » avec le texte (modèle de réponse,
  conseil d'offre selon le plancher, offre au favori selon la baisse réglée), boutons « Copier » et « Ouvrir Vinted ».
  Envoi toujours fait par l'utilisateur. Un message sans titre d'article reconnaissable ne donne pas de réponse.
  Série de republication : les fiches sans lien vers l'annonce actuelle sont écartées (l'ancienne ne pourrait pas
  être supprimée, doublon garanti).

- **0.18.1** : prix : « 6,00 € » s'affichait mais Vinted répondait « Le champ prix doit être supérieur ou égal à 1.0 »
  (valeur affichée, pas enregistrée par React). Saisie désormais « comme au clavier » (`execCommand('insertText')`),
  repli sur l'ancienne méthode ; le prix n'est plus posé au début du remplissage, seulement à la fin ; la vérification
  lit aussi le message d'erreur sous le champ et retente avec la virgule.

- **0.19** : pièces commandées jamais reçues (base v8, colonne `purchase_items.missing`, migration automatique 7 → 8).
  Achats : « Pas reçu ? » sur chaque produit d'une commande reçue ; les pièces signalées sortent du stock, les frais
  de port sont répartis à nouveau sur les seules pièces reçues (coût des fiches en stock mis à jour, ventes passées
  inchangées) ; le signalement survit à une nouvelle lecture de la commande. CI : schémas Room publiés en artefact.

- **0.20** : mise en vente express (`domain/ExpressListing`, `ui/screens/ExpressScreen`). Stock, « Pas encore en
  vente », « Tout mettre en vente » : une fiche brouillon par bijou qui a des pièces reçues sans fiche. Copie d'une
  fiche du même bijou (photos comprises) ou d'une autre couleur du même modèle (photos retirées, couleur vidée) ;
  sans modèle, fiche partie du nom fournisseur, sans photo fournisseur, catégorie déduite, prix médian des ventes
  proches. Écran pièce par pièce : appareil photo ou galerie, « Améliorer la 1re », titre, prix, rédaction par l'IA.
  Les fiches prêtes (photos et prix) partent ensuite dans Vinted intégré en série : l'utilisateur touche
  « Ajouter », l'annonce est reliée à la fiche, puis la suivante. Photo principale décalée seulement en republication.

- **0.21** : conseiller de réassort (`domain/Restock`). Accueil, « À racheter » : bijoux vendus au moins deux fois
  dont il reste une pièce au plus (livraison en cours comprise), classés par bénéfice total, avec délai moyen de
  vente, coût, prix et marge par pièce. Projection du chiffre d'affaires du mois au rythme actuel, comparée au
  mois précédent.

## Version 1.0

- **Chasseur de pépites** (`domain/Pepites`, `ui/purchases/PepitesScripts`) : sur le site du fournisseur, lecture
  générique des bijoux affichés (grande image + prix autour) toutes les 3 s, pastille « ×N » = prix de vente probable /
  coût de revient (prix + port moyen par pièce des commandes reçues). Repère : ventes des bijoux déjà achetés au nom
  fournisseur proche (similarité ≥ 0,5, même type), sinon médiane du type (≥ 3 ventes, marquée « ~ »), sinon « ? ».
  Liste « Pépites » au-dessus du seuil (×5, ×10, ×15). « Chasse automatique » : recherches successives des mots
  des meilleures ventes, 5 défilements chacune. Lecture seule, rythme lent, rien n'est commandé.
- **Point du matin** (`MorningBrief`, worker de 9 h) : une notification, une ligne par sujet. Bilan le dimanche.
- **Pilote des prix** : « Appliquer les N baisses » dans Republier.
- **Alertes** (`SaleInsight`) : dernière pièce d'un modèle vendu au moins deux fois, vente en moins de 2 jours.
- **Objectif mensuel** (barre sur l'accueil) et **export CSV du mois** (`Reports`).

- **1.1** : bilan du stock en blocs exclusifs (`domain/StockBoard`) : « Chez moi » (à mettre en vente, en
  préparation, en vente, réservées, vendues colis à préparer), « En réassort » (commandé chez le fournisseur, pas
  encore arrivé, une ligne par commande avec la date d'arrivée en français et le décompte), « Vendues » (colis à
  préparer, en route vers l'acheteur, terminées), puis jamais reçues et retirées. Le vocabulaire « en cours de
  livraison » est réservé aux colis des acheteurs ; côté fournisseur on parle de réassort partout.

- **1.2** : choix de fiche avec photo (`ui/ArticlePicker`) dans Vinted intégré : photo de la fiche, sinon photo du
  fournisseur marquée comme telle, variante achetée, état, prix, nombre de photos, numéro de fiche ; groupes « prêtes
  à publier », « à compléter », « en ligne » ; recherche. Inventaire (`domain/Inventory`, `InventoryScreen`) : un
  bijou par ligne, attendu en main (sans fiche + brouillons + en vente + à expédier), compteur ; un manque déclare
  d'abord des pièces sans fiche manquantes, puis passe des brouillons à « Retiré » ; le reste (annonces en ligne)
  est signalé, jamais modifié d'office.

- **1.2.1** : une fiche qui porte une vente ne peut plus être supprimée depuis la fiche (la vente perdait son achat
  et son coût, et la pièce revenait à tort dans « à mettre en vente »). Ventes : filtre « À corriger », photo du
  produit dans « Rattacher à un achat » ; accueil : bouton vers Ventes sur « Ventes sans fiche ». CI : artefacts
  gardés 2 jours (quota de stockage GitHub atteint), anciens artefacts supprimés.

- **1.3** : registre du stock pièce par pièce (`domain/StockRegister`). Chaque pièce achetée a un seul état
  (sans annonce, brouillon, en vente, réservée, vendue colis à préparer, en réassort, en route, livrée, manquante,
  retirée) ; bilan par bijou et global : achetées = chez moi + réassort + parties + manquantes + retirées, avec
  l'écart affiché s'il y a des fiches de trop. Contrôles : fiches de trop sur un achat, fiche vendue sans vente,
  vente sur une fiche non vendue, vente sans fiche ressemblant au bijou, ligne d'achat douteuse. Fiche stock d'un
  bijou : historique de chaque pièce et corrections sur place (rattacher une vente à un brouillon ou à une pièce
  sans annonce, pièce absente, retrouvée, remise en stock). Scan de l'étiquette du sachet (ML Kit texte, code
  « NH… ») pour ouvrir la fiche stock. Lignes d'achat fantômes « Items Total:N » (liste des commandes lue comme une
  commande) écartées à l'import et retirées au démarrage. Dates d'arrivée du réassort en français. CI : envoi des
  artefacts non bloquant.

- **1.4** : tableau de bord refait (`domain/Charts`, `ui/screens/DashboardCharts`, `ui/Theme`). Carte principale
  (chiffre d'affaires du mois, bénéfice, ventes, marge, objectif, projection), graphique en barres 7 jours, 30 jours
  ou 6 mois (Canvas, sans bibliothèque), « Ce qui rapporte vraiment » (bijoux par bénéfice net, regroupés par
  achat), types de bijoux en barres. Thème Material You : couleurs du fond d'écran (Android 12+) et mode sombre
  automatique. Catégories saisies ramenées au type reconnu (« Tendance Colliers » compte dans « Colliers »).

- **1.5** : accueil sans doublons, chaque graphique porte ses chiffres. Carte du mois : chiffre d'affaires,
  variation par rapport au mois précédent à la même date (`Charts.monthToDate`), bénéfice, ventes, marge, délai de
  vente, anneau d'objectif en pourcentage, projection, cumul depuis le début (remplace « Depuis le début » et le texte
  d'explication). Évolution des ventes : montants sur les barres (toutes en 7 jours et 6 mois, les 3 plus hautes en
  30 jours), moyenne en pointillés, comparaison avec la période précédente, détail au toucher, bénéfice en plein
  dans les barres mensuelles. Bijoux les plus rentables : rang, part du bénéfice total, badge « Épuisé : à racheter »
  (remplace la liste « À racheter »). Types de bijoux en anneau avec pourcentages. Stock en une barre empilée avec
  effectifs et pourcentages, valeur en main, marge à venir, réassort ; ouvre l'onglet Stock. « Annonces qui
  stagnent » n'apparaît que s'il y en a. Compilation locale possible (SDK Android installé dans l'environnement).

## Étapes suivantes

- Ajuster le remplissage bêta et le classement des notifications avec le diagnostic et des
  exemples réels transmis par l'utilisateur.
- Chiffrement optionnel des sauvegardes (mot de passe), si elles sont envoyées hors du téléphone.
- Mise à jour des versions (AGP, Kotlin, Compose) dans un commit séparé, une fois l'usage validé.

- **1.5.2** (13 novembre) : Vinted intégré, détails. Relevé du jour : la liste des couleurs lue à la place de
  celle des états, État resté sur « Très bon état » au lieu de « Neuf sans étiquette », Couleur vide, « Vert »
  déduit de « Ouvert ». Corrections : le script ne travaille que dans le menu ouvert par le champ en cours
  (nouvelle boîte apparue après le clic, sinon boîte dont les choix correspondent au champ) ; un menu qui
  n'a pas les choix attendus n'est jamais cliqué (« mauvais menu ouvert ») ; État et Couleur sont relus après
  coup, un second essai est fait, et une valeur différente de la fiche est signalée (« différent ») ; couleurs
  en mots entiers, la couleur de la fiche décide. Testé sur une page de simulation (Chromium), pas sur Vinted.
- **1.5.3** (13 novembre) : la 1.5.2 ne trouvait plus aucun menu (« menu non ouvert » partout). Cause : la boîte
  `.ReactModal__Content` de Vinted mesure 0 de haut, et le nouveau filtre « affichée » l'écartait. Une boîte
  compte désormais comme affichée dès qu'un de ses éléments l'est ; une boîte réutilisée dont le contenu change
  est acceptée ; à défaut, la dernière boîte est prise et ses choix contrôlés. Simulation refaite avec une
  boîte de hauteur nulle.
- **1.5.4** (13 novembre) : cause de l'État faux trouvée dans le relevé (`dismissed`) : après « Neuf sans
  étiquette », Vinted ouvre une fenêtre avec un bouton « Passer à « Très bon état » », et le script le cliquait
  faute de mieux. Ce type de bouton (passer à, changer, modifier, autre état) n'est plus jamais touché : bouton
  qui confirme le choix, sinon la croix, sinon Échap. Le relevé liste les boutons vus (`infoButtons`).
- **1.5.5** (14 novembre) : republication en série bloquée sur une page d'annonce, cause non établie (le
  diagnostic ne donnait que la page). Ajouts : le diagnostic commence par l'étape de la série et le dernier
  message ; après « Ajouter », si Vinted revient au dressing, la nouvelle annonce y est cherchée (même titre,
  identifiant inconnu, le plus récent) au lieu d'attendre que l'utilisateur l'ouvre.
  Précision de l'utilisateur : c'est « Supprimer » sur l'ancienne annonce qui ne répond pas dans la fenêtre
  intégrée. Cause non vérifiée. Trois parades : confirmations JavaScript affichées en fenêtre Android
  (`onJsConfirm`), correctif d'affichage étendu aux boîtes `role=dialog`, et bouton de secours qui ouvre
  l'ancienne annonce dans l'appli Vinted.

## 1.6.0 (19 novembre) : journal des incidents de Vinted intégré

But : sortir Vinted intégré de la bêta sur des chiffres, pas sur une impression.

- **Journal** (`domain/IncidentLog`, `data/IncidentStore`) : fichier privé `incidents.jsonl`, une ligne JSON par
  événement, 600 au plus, hors de Room (un incident doit pouvoir être noté même si la base pose problème).
- **Noté automatiquement** :
  - chaque « Remplir » : photos reçues, titre, description, catégorie (avec la requête), chaque détail
    (Marque, État, Couleur, Matériau), prix, taille du colis, durée, résultat brut des scripts ;
  - série : nouvelle annonce reliée (ou non repérée), « Elle est en ligne » et « Suivante » touchés à la main,
    secours « Ouvrir dans l'appli Vinted » ;
  - erreurs de chargement de la page principale et réponses HTTP ≥ 400.
- **Signaler** : motif + note libre ; l'état de la page (noms des champs et boutons) et l'étape de la série sont
  joints. Jamais sur la messagerie (pseudos, échanges).
- **Envoi** : `journal-vinted-integre-AAAAMMJJ-HHMM.zip` = `resume.txt` + `incidents.json`. Aussi joint à
  l'export de données habituel.
- **Sortie de bêta** : 20 remplissages d'affilée sans faute (un champ à reprendre ou un signalement remet à
  zéro) et 7 jours sans aucun incident. Affiché dans le Journal et dans Réglages.

## 1.6.1 (19 novembre) : premières corrections tirées du journal

Journal reçu : 4 remplissages, 0 sans faute.
- **Catégorie fausse sans alerte** : « Bracelets » choisi dans « Femmes > Vêtements > Vêtements de sport >
  Accessoires de sport » (score 6, grâce au mot « femmes ») au lieu de « Accessoires de mode > Bijoux » (5).
  Nouveau barème : type +4, « bijou » +3, genre +1, rayons sans rapport (sport, animaux, électronique, maison,
  outils…) −10, « cheville » évité sauf pour un bijou de cheville.
- **« Liste des catégories vide »** : le menu Couleur d'un « Remplir » précédent était resté ouvert, et le
  script lisait cette boîte. Les menus restés ouverts sont refermés, et seule la dernière boîte est lue.
- **Photos 0/4** : mesure fausse (le sélecteur prenait plus de 4 s). On attend 8 s, puis on compte les
  vignettes affichées (`photoCount`).
- **Prix** : chaque essai est noté (`priceTries` : valeur tapée, réponse, affichage), avec un troisième essai.
- **« Supprimer » grisé** : la confirmation de Vinted s'ouvre avec une hauteur nulle (fond grisé, rien de
  visible). `hiddenModal` repère une boîte dont aucun bouton n'est au premier plan (`elementFromPoint`) et
  l'application affiche son texte et ses boutons en fenêtre Android ; seul le bouton choisi est cliqué.
- **Annonces absentes de l'application** : sur le dressing, les annonces inconnues sont listées avec
  « Importer ».
- 404 sur une page d'annonce : noté pour information (annonce supprimée), sans compter comme incident.

## 1.6.2 (19 novembre) : import du dressing sans doublons

Constat : un import complet a créé 6 fiches « Aucun achat rattaché » qui doublaient des fiches existantes.
- **Annonce republiée** : la fiche pointait vers l'ancienne annonce (supprimée) ; le rapprochement par titre
  n'acceptait qu'une fiche sans lien → nouvelle fiche.
- **Annonce vendue lue en ligne** : la soustraction « Vendus moins Actifs » retirait des ventes quand l'onglet
  « Actifs » n'avait pas filtré (collier tennis 40 cm, gourmette croix).

Corrections (`domain/ImportReconcile`, testé) :
- une annonce va à la fiche qui porte son lien, sinon à une fiche du même titre dont le lien est vide ou absent
  du dressing ; jamais à une fiche liée à une annonce encore visible (deux pièces identiques en ligne = deux
  fiches) ; une annonce vendue ne va qu'à une fiche vendue ;
- avant l'import, `reconcileImport` fusionne les doublons (le lien et les chiffres passent sur la fiche avec
  achat), passe en « vendue » sans inventer de vente une fiche importée dont l'annonce est vendue, et retire
  un doublon sans achat ni vente dont l'annonce n'existe plus (seulement si les deux onglets ont été lus) ;
- badge « Vendu » lu sur chaque carte ; onglet « Vendus » ignoré s'il est identique à « Actifs » ;
- une annonce vendue inconnue ne crée plus de vente sans date, sauf au tout premier import.

## 1.6.3 (19 novembre) : menus restés ouverts

- Second « Remplir » : le menu État (sans croix) restait ouvert ; la catégorie lisait ses lignes (« aucune
  catégorie sûre ») et le prix tapé n'arrivait pas dans son champ (« NaN € »). `CLOSE_ALL` referme tout menu
  ouvert (croix, « Fait », « Fermer », « Annuler », « OK », puis Échap et clic sur le fond), avant la
  catégorie, avant chaque détail et avant le prix. Un menu de détail n'est jamais pris pour celui des
  catégories.
- La fenêtre « Vinted demande » s'ouvrait sur un menu Couleur (bouton « Fait » hors écran). Elle ne reprend
  plus que les boîtes de confirmation : ni lignes à choisir, ni cases, ni champ, 4 boutons au plus.

## 1.6.4 (19 novembre) : relevé de l'après-midi (13 remplissages, 0 sans faute)

- **Remplissages en parallèle** : 5 lancés dans la même minute (15:16), 2 qui se chevauchent (17:08). Chacun
  refermait les menus de l'autre (« liste des catégories vide », « menu non ouvert »). « Remplir » est
  désactivé pendant un remplissage, et un second appel est refusé.
- **Photos 0/13** : le clic sur « Ajouter des photos » ne déclenche pas le sélecteur (le navigateur exige un vrai
  toucher). Les photos sont maintenant déposées directement dans le champ fichier (`DataTransfer`), en
  JPEG 1600 px sans métadonnées. Si rien n'apparaît, elles restent prêtes pour « Ajouter des photos ».
- **Prix « NaN € »** : le champ est vidé avant la saisie.
- **Vente en double** : bracelet ange argenté vendu le 13 via l'annonce de la fiche 58, vente rattachée à la
  fiche 3 ; l'import du 19 a vu l'annonce vendue et créé une seconde vente « À expédier ». Désormais, avant de
  créer une vente, l'import cherche une vente du même titre (45 jours) sur une autre fiche dont l'annonce n'est
  pas vendue, et la déplace (`misattributedSale`). Correction des données : fichier de corrections
  (`moveSales`, `deleteSales`, nouveaux types, vérifiés par titre et prix, appliqués après confirmation).

## 1.7.0 (19 novembre) : widget d'écran d'accueil

- `widget/SalesWidget` (AppWidgetProvider + RemoteViews, aucune dépendance ajoutée) : ventes du mois,
  pourcentage et barre d'objectif, nombre de ventes et bénéfice net, colis à déposer avec la date limite
  (en rose si aujourd'hui ou en retard), stock (en ligne, à mettre en vente, réassort et date d'arrivée).
- 5 × 2 par défaut, redimensionnable jusqu'à 2 × 2 ; sur Android 12+, mise en page étroite ou large selon la
  taille réelle. Fond sombre arrondi (28 dp), assorti aux widgets voisins.
- Mise à jour : 2 s après tout changement (fiches, ventes, achats, réglages) et toutes les 30 minutes.
- Toucher : ouvre l'application, sur l'onglet Ventes s'il y a un colis à déposer.
- Contenu calculé par `domain/WidgetSummary` (testé).

## 1.7.1 (25 novembre) : « Rattacher un achat » montre aussi les pièces déjà prises

Cas : bracelet trèfle rose rubis argenté (fiche importée de Vinted, sans achat). Sa ligne d'achat existe
(NHFR608202311892, NH53003568 « Argent + Rose »), mais sa seule pièce était prise par le brouillon
« Bracelet trèfle strass rose poudré et or » créé le 19 novembre (titre copié du modèle doré). Le sélecteur
n'affichait que les lignes avec une pièce libre : la ligne était invisible.
- Le sélecteur liste ensuite les lignes reçues sans pièce libre, avec la fiche qui occupe la pièce (brouillons
  d'abord) et le code produit.
- Toucher une ligne prise : « Récupérer et supprimer le brouillon » (brouillon sans annonce ni vente) ou
  « Récupérer » (l'autre fiche passe dans « Sans achat »).

## 1.8.0 (26 novembre) : fiabilité et repères fiscaux

- **Contrôle de cohérence** (`domain/Coherence`, testé sur les cas réels) refait à chaque changement ; badge
  sur l'onglet Stock et bloc « À vérifier » avec correction en un toucher :
  - pièce en double (fiche sans achat ↔ brouillon sans annonce qui tient sa pièce, coloris compatible) →
    récupérer la pièce ;
  - vente en double (vente créée à l'import + vente du même bijou à 10 jours au plus) → supprimer (confirmé) ;
  - coloris contradictoire entre le titre et la ligne d'achat (métal ou couleur) → ouvrir la fiche.
- **Vente notifiée** : entre fiches identiques, priorité à une fiche réservée, puis en ligne avec son lien,
  puis la plus ancienne (avant : la plus ancienne seulement).
- **Fiscalité** (Réglages, `domain/Fiscal`) : compteur DAC7 de l'année civile (30 ventes ou plus de 2 000 €),
  livre des recettes et registre des achats en CSV (Excel, accents corrects).
- **Tests sur appareil** ajoutés : vente déplacée au lieu d'être doublée, fusion d'une annonce republiée,
  suppression d'une vente. Le dépôt est public : la CI GitHub (compilation + émulateur) tourne de nouveau.

## 1.9.0 (26 novembre) : passage à Android 17 (branche dev/android17)

- Cible Android 17 : `targetSdk = 37`, compilation contre la révision 37.2 (QPR2), exigée par Compose 1.13.
- Outils : AGP 8.13 → 9.5.3 (Kotlin intégré : le module `org.jetbrains.kotlin.android` disparaît de l'app),
  Gradle 8.14.3 → 9.9.2, Kotlin 2.2.20 → 2.4.21, KSP 2.3.14 (KSP2), Java 21 en CI.
- Bibliothèques : Compose BOM 2025.10.00 → 2026.11.01, Lifecycle 2.11.1, Room 2.8.5, WorkManager 2.12.0.
- Changements d'Android 17 vérifiés pour cette appli : limite mémoire stricte des RemoteViews (widget : texte
  seul, très léger), transparence des certificats par défaut (sans effet sur Vinted et Nihao), champs
  `static final` non modifiables (non utilisé). Aucun changement de code nécessaire.

## 1.10.0 (26 novembre) : « Gagner plus »

Constat chiffré (sauvegarde du 19 novembre) : 85 % de marge, vente en 2 jours (médiane) une fois en ligne,
mais 9 annonces en ligne pour 43 pièces hors vitrine. Le frein est le volume publié, pas le prix.
- **Écran « Gagner plus »** (accès depuis l'accueil, `domain/Growth`, testé) :
  1. vitrine : pièces hors ligne et leur valeur, « Préparer les pièces reçues », « Publier les brouillons
     prêts en série » (photos + prix) ;
  2. prix : modèle vendu au moins 3 fois en 3 jours ou moins (médiane), sans pièce qui stagne → +1 € (10 %
     au-delà de 10 €), appliqué aux brouillons en un toucher (historique des prix noté) ;
  3. rachat : rythme des 60 derniers jours × (21 jours de délai + 30 jours de vente) − pièces disponibles,
     10 au plus par ligne, budget et bénéfice attendu ;
  4. relances : message d'offre à copier pour les favoris (−15 %, rappel des lots), photo principale changée
     (`rotateMainPhoto`).
- **Titres au bon coloris** : une fiche copiée d'un modèle d'une autre couleur reçoit les mots de coloris de
  la ligne achetée (`ExpressListing.retitle`, regex Unicode pour « poudré ») et la couleur Vinted assortie.
- **Saison des cadeaux** (15 novembre – 24 décembre) : « Idée cadeau pour Noël » en tête de description et
  mots-clés de Noël, ajoutés au remplissage dans Vinted intégré.
- Correctif avant livraison : `Pattern.UNICODE_CHARACTER_CLASS` n'existe pas sur Android (plantage au chargement
  d'`ExpressListing`, relevé par les tests sur émulateur). Bornes de mot écrites avec `(?<![\p{L}\p{N}])` et
  `(?![\p{L}\p{N}])`, et test sur émulateur ajouté pour le titre au bon coloris.

## 1.10.1 (26 novembre) : « Coloris à vérifier » compréhensible et corrigeable

Retour : « Je ne comprends pas ce que je dois faire » (deux bracelets trèfle à pierres sombres).
- Message en clair (« le titre et la commande ne disent pas le même coloris »), bouton « Corriger » :
  « le titre est juste : choisir la bonne ligne » (tous les coloris du modèle, libres ou pris, avec la fiche
  qui tient chaque pièce), « la commande est juste : corriger le titre », « c'est bon comme ça, ne plus
  signaler » (clé gardée dans les préférences).
- Ligne prise par une autre fiche : « Échanger les deux lignes » (`swapLinks`, coût de chaque ligne repris),
  test sur émulateur ajouté.

## 1.10.2 (26 novembre) : choix du coloris lisible

Retour : « Il n'y a aucun bracelet cœur, il n'y a que des trèfles. » Nihao nomme ces trèfles « Bracelet femme
luxueux motif Cœur porte-bonheur » (traduction automatique), et ses lignes n'ont pas de photo.
- En mode « choisir la bonne ligne » : titre « Quel coloris est ce bijou ? », chaque ligne affichée par son
  coloris et son code NH, avec la photo du vrai bijou qui tient la pièce (ou d'une autre fiche du modèle).
- En-tête : le nom fournisseur est signalé comme traduction automatique.

## 1.11.0 (27 novembre) : liste « À acheter plus tard » et prix

- **Pépites gardées** : table `wish_items` (base v9, migration automatique 8 → 9), `WishRepository`. Dans
  « Pépites », chaque bijou a « ★ Garder pour plus tard » ; la photo est téléchargée tout de suite (le lien
  d'image du fournisseur peut expirer) dans le dossier photos, donc incluse dans les sauvegardes. Écran
  « À acheter plus tard » (depuis Achats fournisseur et depuis Nihaojewelry) : photo, multiple, coût,
  revente estimée, « Ouvrir » (page du bijou dans Nihaojewelry intégré), « Acheté », « Retirer », budget total.
- Liste des pépites : lignes entières cliquables ; le début du texte n'est plus rogné.
- **Prix (seul bug restant du journal : 9 sur 21)** : « NaN € » une fois sur deux. La remise à vide du champ
  par affectation directe (1.6.4) est supprimée. Trois méthodes essayées dans l'ordre (frappe execCommand,
  caractère par caractère avec événements clavier, valeur posée), chaque essai relu, et le prix affiché doit
  correspondre à celui de la fiche ; la méthode gagnante est notée (`priceMethod`).

## 1.11.1 (27 novembre) : chasse automatique qui cherche vraiment

Retour : « Il ne cherchait pas » (page « /wholesale/316l-steel-jewelry », aucun champ dans le diagnostic). La
chasse exigeait un champ de recherche visible et s'arrêtait au premier échec.
- Champ caché ou absent : toucher la loupe de l'en-tête (`openSearch`), puis repasser par l'accueil du site.
- Un mot qui échoue est sauté, la chasse continue ; bilan : recherches faites et mots sautés.
- Mots traduits en anglais quand la page s'affiche en anglais (`Pepites.searchWord` : trèfle → clover,
  collier → necklace, chapelet → rosary…).

## 1.11.2 (27 novembre)

Journal : la republication en série marche de bout en bout (6 fois : fenêtre « Supprimer l'article ? »
affichée, suppression détectée, nouvelle annonce reliée). Le prix reste le seul point faible : « NaN € » avec
les trois méthodes, sauf une fois (méthode 2, 8,50 €).
- Prix : deux méthodes de plus (3 : appel direct du gestionnaire `onChange` du composant ; 4 : frappe complète
  keydown/keypress/beforeinput/input/keyup), ordre 0, 3, 4, 1, 2 puis virgule. Portrait du champ noté au
  journal avant et après le premier essai (`priceProbe` : valeur, attributs, gestionnaires du composant).
  Les cinq méthodes réussissent sur un champ React contrôlé simulé : le composant de Vinted a une
  particularité que seul ce portrait montrera.
- « Fiches avec plusieurs ventes » : les ventes annulées ne comptent plus (collier tennis : achat annulé puis
  revendu, normal).
- Hors série, après « Remplir » puis « Ajouter », la nouvelle annonce est reliée à sa fiche, seulement si la
  page est une annonce de l'utilisateur (boutons Modifier/Supprimer) au titre de la fiche.

## 1.12.0 (28 novembre)

- Fournitures (base v10, table `supplies`, migration automatique 9→10) : pochettes, étiquettes, matériel photo.
  Montant payé port compris, quantité, type, fournisseur, date, option « une dans chaque colis ».
  - Déduites du bénéfice net du mois où elles sont payées et du bénéfice depuis le début (tableau de bord,
    widget, résumé du matin). La part de bénéfice des meilleurs produits reste calculée sur les ventes seules.
  - Registre des achats : colonnes « Nature » (Marchandises / Fournitures) et « Détail » ajoutées.
  - Stock estimé des fournitures « une par colis » : achetées moins une par vente comptée et datée depuis le
    premier achat (annulations exclues). Estimation, une remise en main propre en consomme une à tort.
    Alerte à 5 restantes.
- « Achat à la main » devient « Saisir un achat » (marchandises à revendre, bijoux ou autres).
- Prix (journal du 28/11, 1.11.2) : le portrait du champ montre un champ texte ordinaire (placeholder
  « 0,00 € », gestionnaires onChange/onFocus/onBlur/onKeyDown). Toutes les tentatives après un « NaN € »
  échouent ; les deux réussites (1.11.1 et 1.11.2) suivent un essai qui avait laissé le champ vide. Chaque
  essai part désormais d'un champ vidé (méthode 2 avec "", puis focus/frappe/sortie si besoin) et relu vide
  (`before` au journal). Nouvelle méthode 5 : focus, pause, frappe, pause, sortie. Une maquette React du champ
  ne reproduit pas le bug (l'ancienne méthode y marche) : la cause exacte reste à confirmer par le journal.

## 1.13.0 (28 novembre)

Contexte : restriction Vinted de 5 jours (activité commerciale, stock de grossiste). Les règles de Vinted
interdisent le neuf acheté pour la revente, comptes Pro compris. Le stock restant part sur Leboncoin.

- « Leboncoin intégré » (onglet Stock) : leboncoin.fr dans l'appli, connexion faite par l'utilisateur.
  « Remplir » complète l'étape affichée : titre (coupé au mot selon la longueur du champ), description sans
  hashtags avec état et envoi, prix en euros entiers (arrondi au plus proche), option « Neuf », photos
  (dépôt dans le champ fichier, ou proposées directement quand l'utilisateur touche « Ajouter des photos »).
  Jamais de clic sur Continuer ni Publier, pas de navigation automatique, pas de série, pas de lecture des
  messages : les CGU de Leboncoin interdisent les robots et l'extraction automatisée.
- Champs cherchés par libellé (le formulaire réel n'a pas été relevé) ; bouton « Diagnostic » qui décrit
  l'étape sans aucune valeur saisie, pour ajuster. Testé sur une maquette React seulement.
- Kit sans automatisation : copier titre, description, prix ; envoyer les photos à l'appli Leboncoin.
- Avertissement à l'ouverture : revente de stock acheté pour la revente = activité professionnelle pour
  Leboncoin (compte Pro et SIRET).

## 1.14.0 (28 novembre)

- L'application devient « Étal », assistant de vente multiplateforme (Vinted, Leboncoin, d'autres à venir).
  Nom affiché, widget, canal de notifications, textes de sauvegarde et de rapport renommés.
- Identifiant Android (`fr.vintedassistant.mobile`), nom du dépôt et fichiers de données inchangés : la mise
  à jour remplace l'appli existante et garde toutes les données.
- Nouveau logo : étal de marché à auvent rayé (crème et corail) sur fond vert sapin, version monochrome pour
  les icônes à thème.

## 1.15.0 (28 novembre)

- Chaque vente porte sa plateforme (Vinted, Leboncoin, Facebook Marketplace, vente directe, autre) et son mode
  d'encaissement (base v11, migration automatique 10→11 ; les ventes existantes restent « Vinted »).
- Saisie de la vente : choix de la plateforme, mode d'encaissement proposé selon la plateforme et modifiable.
  Onglet Ventes : plateforme affichée sur chaque vente, corrigeable. Le délai d'envoi Vinted n'est plus affiché
  pour une vente hors Vinted.
- Livre des recettes : colonne « Plateforme », mode d'encaissement réel (au lieu de « Vinted (porte-monnaie) »
  pour tout).
- DAC7 compté par plateforme (chacune applique ses seuils et déclare de son côté), une jauge par plateforme
  en ligne utilisée dans l'année.
- Registre des achats inchangé : il recense les achats (marchandises et fournitures), quelle que soit la
  plateforme où les pièces sont vendues.

## 1.16.0 (28 novembre)

- Notifications lues aussi pour Leboncoin (`fr.leboncoin`) et Facebook (`com.facebook.katana`, Messenger
  `com.facebook.orca`). Base v12 : plateforme de chaque notification (migration automatique 11→12).
- Facebook et Messenger servent à la vie privée : une notification n'est gardée que si elle parle de
  Marketplace ou cite une fiche en stock ; sinon elle n'est pas enregistrée.
- Vente enregistrée automatiquement depuis la notification : Vinted et Leboncoin (paiement par la plateforme),
  avec la bonne plateforme ; pas Facebook (paiement en main propre, rien à confirmer).
- Réponses préparées : le bouton ouvre l'appli de la plateforme d'origine. Écran « Activité des plateformes ».
- Le texte des notifications Leboncoin et Facebook n'a pas été relevé : le classement (vente, offre, message,
  favori) reprend les mots-clés de Vinted et sera ajusté sur des cas réels.

## 1.16.1 (28 novembre)

- Leboncoin intégré : page blanche après « Se connecter » (28/11). La raison du refus de chargement est
  désormais affichée (erreur réseau ou code HTTP ; 403 = accès refusé à la fenêtre intégrée). Le domaine de la
  vérification anti-robots de Leboncoin (captcha-delivery.com) reste dans la fenêtre pour que l'utilisateur la
  fasse lui-même. Diagnostic : hôte, titre, longueur du texte affiché, cadres présents.
- Pas de changement d'identité du navigateur (user-agent) : si Leboncoin refuse la fenêtre intégrée, le kit
  copier/partager reste la voie prévue.

## 1.16.2 (29 novembre)

- Connexion Leboncoin : page d'auth.leboncoin.fr chargée (champ e-mail, 131 caractères de texte, cadre
  fsta.leboncoin.info) mais écran blanc. Diagnostic enrichi : opacité minimale du premier champ et de ses
  parents, élément qui le recouvre, couleur du texte, fond, taille de la fenêtre, classes de la page.

## 1.17.0 (29 novembre)

- Mise en vente multiplateforme. Base v13 : table `platform_listings` (fiche, plateforme, lien, prix affiché,
  date de publication, date de retrait), migration automatique 12→13. Les fiches publiées sur Vinted avant ce
  suivi sont reconnues d'après leurs champs (statut en ligne ou réservé, lien ou date de publication Vinted).
- Fiche article : panneau « Mise en vente » par plateforme (Vinted, Leboncoin, Facebook Marketplace) : textes
  adaptés (sans hashtags ni mots-clés, prix en euros entiers hors Vinted), photos envoyées à l'appli de la
  plateforme, ouverture de l'appli ou de l'annonce, « C'est publié » (prix et lien), « C'est retiré »,
  « C'est republié » pour Vinted. Publier hors Vinted fait passer une fiche en brouillon « En ligne » ; plus
  aucune annonce en ligne : retour en brouillon.
- Vente : l'annonce de la plateforme de la vente est close ; les autres restent « à retirer » (carte rouge dans
  la fiche, rappel dans l'onglet Ventes, phrase dans la notification de vente). Vente annulée : l'annonce de
  la plateforme revient en ligne. Fiche « Retirée » : toutes ses annonces closes.
- Stock : chaque fiche indique ses plateformes (« En ligne sur Vinted, Leboncoin »). Leboncoin intégré :
  bouton « C'est publié » pour la fiche choisie.
- Connexion Leboncoin : le diagnostic du 29/11 montrait le champ e-mail à −67 px (contenu centré sur 100vh,
  sans défilement, fenêtre intégrée plus basse que l'écran). Remise en page automatique après chargement
  (conteneurs alignés en haut et défilables, rien d'autre modifié), bouton « Recadrer », mode « Agrandir ».
  Testé sur une reproduction (−34 → 40 px).
- Textes généralisés (réglages, assistant, inventaire, stock, notifications).

## 1.18.0 (29 novembre)

Parité des plateformes : ce que Vinted avait, Leboncoin et Facebook l'ont aussi, dans les limites de leurs règles.
- Fenêtre intégrée commune (Leboncoin, Facebook Marketplace) : remplissage de l'étape affichée, photos, « C'est
  publié ». Facebook : dépôt `marketplace/create/item`, « Mes annonces » `marketplace/you/selling`.
- « Lire mes annonces » : lit les liens d'annonce visibles sur la page ouverte par l'utilisateur (titre, prix),
  les relie aux fiches par le titre, puis « Relier » enregistre lien et prix (`syncListing`, date de publication
  gardée). Une page, sans défilement ni page suivante.
- Liens partagés : un lien d'annonce Leboncoin ou Facebook partagé vers l'appli s'associe à une fiche comme
  ceux de Vinted (`PlatformLinks`).
- Facebook : rappel « Renouveler » après une semaine en ligne (si Facebook le propose).
- Pas de republication automatique hors Vinted : Leboncoin vend la remontée d'annonce, Facebook a son bouton.
- Connexion Leboncoin : diagnostic du 29/11 01:37, champ à −67 px quelle que soit la hauteur (717 puis 673),
  remise en page sans effet. Décalage fixe : animation d'ouverture bloquée ou défilement interne. Remise en page
  étendue (animations terminées, transformations, marges et positions négatives, défilements internes remis à
  zéro) ; testée sur deux reproductions (−56 → 40, −67 → 83). Diagnostic : élément au centre de l'écran, chaîne
  des parents (transformations, animations, positions, défilements), animations en cours.

## 1.19.0 (29 novembre)

- Leboncoin et Facebook : les mots-clés de la fiche deviennent une phrase courte (« Également recherché :
  collier strass, rivière de diamant, bling bling, collier femme. »), au plus quatre expressions, seulement
  celles absentes du titre et de la description ; les mots collés sont découpés d'après les mots du texte
  (« collierstrass » → « collier strass »). La recherche Leboncoin porte sur le titre et la description, et ses
  règles de diffusion refusent les listes de mots-clés : pas de bloc de mots-clés. Mention « Idée cadeau pour
  Noël » pendant la saison des cadeaux, comme sur Vinted.
- Notification de vente Leboncoin reconnue (« Recevez 10,00 € en confirmant la disponibilité et en envoyant
  votre commande. »). Première vente Leboncoin du 29/11 classée « Expédition » et non enregistrée.
- Prix d'une vente lue dans une notification : comparé au prix affiché sur la plateforme de la vente (annonce
  Leboncoin à 10 €, fiche à 9 €), plus seulement au prix de la fiche.

## 1.20.0 (29 novembre)

- Emballage par vente (base v14, `sales.packaging_cents`, migration automatique 13→14). À l'enregistrement d'une
  vente (à la main ou depuis une notification), une pièce de chaque fourniture « une par colis » encore en stock
  est comptée à son prix de revient (30 pochettes à 2,84 € : 0,09 €), rien en vente directe. Champ « Emballage »
  proposé et modifiable dans la saisie de la vente ; corrigeable ensuite (bouton « Plateforme » de la vente).
- Bénéfice net = prix − coût d'achat − frais − emballage − cotisations. Les fournitures « une par colis » ne sont
  plus déduites au mois d'achat (sinon comptées deux fois) ; les autres fournitures, si.

## 1.20.1 (29 novembre)

- « À vérifier » : une fiche en ligne n'est plus signalée « sans lien Vinted » si elle est enregistrée en vente
  sur une autre plateforme. Nouveau libellé : « Fiches « En ligne » sans annonce reliée : où sont-elles en
  vente ? ». Boutons « Leboncoin » / « Facebook » pour relier d'un coup toutes les fiches listées (annonces
  publiées depuis l'appli de la plateforme).

## 1.20.2 (29 novembre)

- Description Leboncoin : « Envoi uniquement via la livraison Leboncoin, pas de remise en main propre. »
  (choix de l'utilisateur), dans la fiche, le kit et Leboncoin intégré. Facebook garde « Envoi soigné sous
  pochette à bulles, ou remise en main propre. »

## 1.21.0 (29 novembre)

- Facebook Marketplace retiré partout (choix de l'utilisateur : pas de paiement en ligne en France) : plateforme
  de vente, mise en vente de la fiche, fenêtre intégrée, lecture des notifications Facebook et Messenger
  (et déclaration de visibilité des paquets dans le manifeste), liens partagés, jauge DAC7, textes.
  Plateformes : Vinted et Leboncoin. Une donnée « Facebook Marketplace » éventuelle se lit « Autre ».
- La connexion « avec Facebook » reste autorisée dans les fenêtres Vinted, Nihao et Leboncoin (simple moyen
  de connexion à ces sites).

## 1.22.0 (29 novembre)

eBay par son API officielle (Sell APIs), compte personnel de l'utilisateur pour commencer.
- Connexion OAuth (code d'autorisation) : page de consentement eBay dans une fenêtre, l'utilisateur s'y connecte ;
  le code est intercepté au retour vers l'« Auth accepted URL » du RuName. Clés (App ID, Cert ID, RuName) saisies
  dans Réglages › eBay ; Cert ID et jetons chiffrés par une clé du Keystore Android (`EbayVault`).
  Prérequis côté eBay : compte développeur, jeu de clés Production, exemption « Marketplace Account Deletion »
  (usage de son propre compte), RuName avec OAuth activé.
- Préparation : activation des règles de vente (opt-in SELLING_POLICY_MANAGEMENT), choix des règles livraison /
  paiement / retours existantes, lieu d'expédition (`etal-domicile`, code postal et ville).
- Publication depuis la fiche (« Publier sur eBay… ») : catégorie suggérée par la Taxonomy API, caractéristiques
  obligatoires et principales pré-remplies (`Ebay.guess`), titre 80 caractères, prix, photos envoyées par la
  Media API (create_image_from_file), fiche produit, offre (prix fixe, EBAY_FR), mise en ligne. Fiches identiques
  (même titre, même prix) regroupables en une annonce à quantité (même SKU `ETAL-<id>`). État : neuf avec
  étiquette NEW, autre neuf NEW_OTHER.
- Base v15 : `platform_listings.external_id` (offerId) et `sku`.
- Synchronisation (`EbaySyncWorker`, toutes les 30 min avec réseau, et tout de suite après une vente enregistrée
  ailleurs ou une notification de l'appli eBay) : commandes des 30 derniers jours → ventes eBay (une fiche du groupe
  par pièce, repère « eBay commande id/ligne#n » contre les doublons) ; fiches vendues ailleurs → quantité eBay
  réduite, ou annonce retirée s'il n'en reste plus. « Retirer d'eBay » dans la fiche.
- eBay ajouté partout : plateforme de vente (encaissement « eBay (paiements gérés) »), mise en vente, liens
  partagés (ebay.fr/itm/…), notifications de l'appli eBay (sans vente automatique : l'API s'en charge), DAC7.
- Non testé contre eBay réel (pas de clés) ; logique pure testée (EbayTest), enregistrement des ventes testé sur
  émulateur. Premier essai à faire avec une seule pièce.
- Interface : thème Étal (vert sapin, corail, crème) en clair et en sombre, à la place des couleurs du fond
  d'écran ; tableau de bord aux mêmes couleurs ; pastille de couleur par plateforme (stock, ventes, activité).

## 1.23.0 (3 décembre)

- Accueil : carte « Annonces qui stagnent » pour Leboncoin (14 jours) et eBay (21 jours). Baisse proposée
  d'environ 10 % à l'euro inférieur, jamais sous le prix plancher ni sous le coût + 1 €. eBay : prix appliqué par
  l'API (bulk_update_price_quantity, tout le groupe). Leboncoin : prix noté, à changer dans l'appli ; rappel de
  l'option payante « Remonter ». « Plus tard » repousse d'une semaine (préférences locales).
- Refusé (1er décembre) : remettre en vente sur Vinted des annonces maquillées (photos retouchées, titres et
  textes changés) pour échapper aux contrôles après la restriction pour activité commerciale. Aucune fonction de
  ce type n'est ajoutée ; la rotation de photo de la republication en série reste telle quelle, déconseillée
  pour le stock fournisseur sur Vinted.

## 1.30.0 (3 décembre 2026) : apparence et options

- Écran de démarrage (Android 12 et plus) : logo Étal sur fond vert sapin ; fond crème au chargement (plus de flash blanc). Thème `Theme.Etal` dans `res/values*/themes.xml`.
- Réglages, Apparence : Automatique / Clair / Sombre, et option « Couleurs du fond d'écran » (Material You, Android 12+). Champs `themeMode` et `dynamicColor` dans `AppSettings`. Arrondis Étal (`EtalShapes`).
- Catalogue PDF (Réglages, Catalogue) : pièces en vente ou réservées avec photo, 6 par page A4, bandeau festonné, titre, bas de page libre, tri, prix affichés ou non. `domain/Catalog.kt` (testé) et `ui/catalog/CatalogPdf.kt` (PdfDocument, entièrement local). Partage par la feuille Android.
- Raccourcis de l'icône (appui long) : Nouvelle fiche, Ventes, Leboncoin, Catalogue (`res/xml/shortcuts.xml`, extra `etal_shortcut`).
- Accueil : en-tête avec logo, salutation selon l'heure, date et colis à expédier (`domain/Greeting.kt`, testé).
- Écrans vides illustrés (Stock, Ventes, Activité) : quatre illustrations vectorielles originales (`illu_*.xml`).
- Tests : `CatalogAndGreetingTest`. Le rendu du PDF n'est pas couvert par un test automatique : à vérifier à l'œil sur le téléphone.

## 1.30.1 (4 décembre 2026) : republication en série plus fluide

- Après le remplissage, le bouton « Ajouter » de Vinted est amené à l'écran et entouré d'un contour corail pulsé (`VintedPageScripts.spotlight("publish")`). Il n'est jamais touché par l'application.
- Sur l'ancienne annonce (vérifiée comme la sienne par `ownListing`), le bouton « Supprimer » est amené à l'écran et entouré de la même façon (`spotlight("delete")`). Jamais touché non plus : la suppression reste un geste de l'utilisateur, confirmation comprise.
- Passage à l'annonce suivante dès la sortie de l'ancienne page, sans pause ajoutée. Vibration légère à chaque étape.
- Barre de progression de la série, bouton « Passer » (annonce sautée sans publier), bilan de fin avec la durée et les annonces passées.
- Refusé et documenté : la proposition de clic automatique sur « Ajouter », de suppression automatique et de pauses aléatoires « humaines » (fichiers reçus le 3 décembre). Ce serait une boucle de republication robotisée destinée à ne pas être repérée par Vinted, sur un compte déjà restreint ; la suppression automatique pouvait en plus effacer l'ancienne annonce avant que la nouvelle soit acceptée.

## 1.30.2 (4 décembre 2026) : connexion eBay

- Relevé du 4 décembre : connexion eBay arrivée sur la page de réussite d'eBay (« Authorization successfully completed ») sans être reprise par Étal, l'adresse « Auth accepted URL » étant restée celle d'eBay par défaut. Le code d'autorisation est désormais aussi repris sur cette page (paramètre `isAuthSuccessful=true`).

## 1.31.0 (4 décembre 2026) : tout le stock sur eBay, retraits centralisés

- Stock › « Tout sur eBay » (et fin de mise en vente express › « Publier sur eBay ») : écran `ui/ebay/EbayBulkScreen.kt`. Fiches publiables (`EbayBulk.eligible`) : brouillon ou en ligne ailleurs, avec photo et prix, pas déjà sur eBay. Pièces identiques (même titre, même prix) regroupées en une annonce à quantité (`EbayBulk.plan`). Pour chaque annonce : première catégorie suggérée par eBay, caractéristiques devinées d'après la fiche (`Ebay.guess`, cache par catégorie). « Prête » si aucune caractéristique obligatoire ne manque, sinon « À compléter » (fenêtre de publication habituelle). Un appui publie toutes les annonces cochées, l'une après l'autre.
- Limite de vente eBay (nouveaux comptes plafonnés) : message reconnu par `EbayBulk.isLimit`, la série s'arrête et les annonces restantes passent « En attente ».
- Accueil › « À retirer ailleurs » (`ui/screens/RemovalsCard.kt`, `EbayBulk.removals`) : pièces vendues encore en ligne sur une autre plateforme, avec « Ouvrir » (appli de la plateforme) et « C'est retiré ». Les annonces eBay publiées par l'API n'y figurent pas : la synchronisation baisse la quantité ou retire l'annonce elle-même.
- Vente lue sur eBay : notification « Vendu sur eBay » indiquant les plateformes où la pièce est encore en ligne (`SaleNotifier.notifyEbay`, appelée par `EbaySyncWorker`).
- Vocabulaire eBay.fr : « conditions de vente » (et non « règles »), bouton vers le Gestionnaire des conditions de vente.
- Tests : `EbayBulkTest`. La publication groupée réelle n'est pas couverte (appels réseau) : premier essai à faire sur peu de fiches.

## 1.31.1 (4 décembre 2026) : un modèle = une annonce eBay

- Relevé du 4 décembre : le même modèle apparaissait en plusieurs annonces eBay prévues (ex. collier tennis à 10 € × 5 et à 9 € × 2), parce que le regroupement exigeait le même prix. Les fiches d'un modèle ont souvent des prix différents (baisses sur Vinted, euros ronds sur Leboncoin), et eBay n'accepte pas le même objet dans plusieurs annonces à prix fixe.
- Regroupement par titre seul (`EbayBulk.plan`, `Ebay.twins`) ; prix commun proposé = celui que portent le plus de pièces, le plus haut à égalité (`EbayBulk.defaultPrice`) ; écart des prix actuels affiché ; « Changer le prix » sur chaque annonce prévue. Les jumelles excluent désormais les fiches réservées et celles déjà sur eBay.

## 1.31.2 (4 décembre 2026) : premières publications groupées sur eBay

- Relevé du 4 décembre (vrai compte) : 10 annonces publiées, 3 en erreur.
  - Deux fois « Fiche produit eBay : 500, erreur interne du service d'inventaire (25001) ». Erreur système générique d'eBay, souvent passagère, cause exacte non donnée par eBay. Désormais : deux nouveaux essais automatiques (2 s puis 6 s) sur toute erreur 5xx ou 25001 (photos, fiche produit, offre, mise en ligne), et textes nettoyés avant envoi (émojis, liants invisibles, caractères de contrôle retirés ; caractéristiques limitées à 65 caractères), au cas où un caractère soit en cause.
  - Une fois « La résolution des photos fournies ne respecte pas les exigences » : photo du fournisseur trop petite (eBay demande 500 pixels au moins sur le grand côté). Les photos sous 800 pixels sont maintenant agrandies avant envoi (`Ebay.upscaleTo`).
- Écran de mise en vente groupée : bouton « Réessayer » sur une annonce en erreur, messages d'erreur courants expliqués en clair (`Ebay.explain`).

## 1.31.3 (4 décembre 2026) : export complet, prix Vinted

- Export (`DataExport`, format version 2) : ventes avec plateforme, mode d'encaissement et emballage ; nouvelle liste `listings` (annonces par plateforme, Vinted compris, sans adresse). Le rapport reçoit les annonces : une fiche en vente sur eBay ou Leboncoin ne figure plus dans « En ligne sans annonce reliée » (fausse alerte du rapport du 4/12 : 18 fiches, dont celles publiées sur eBay le matin même). Nouvelles sections : ventes par plateforme, emballages comptés, annonces en ligne par plateforme, pièces en ligne sur plusieurs plateformes.
- Prix dans Vinted intégré : 38 remplissages, prix bon 11 fois sur 31. Les deux seules réussites après un « NaN € » (27/11 et 28/11) ont suivi un essai qui laissait le champ vide, la réussite venant de l'essai suivant (méthode 3 ou 2). Depuis la 1.12, la méthode 3 laisse le champ vide mais l'essai suivant était la méthode 0, qui échoue toujours. Nouvel ordre : 5, 2, 3, 3, 2, 3, 0, 4, 1, sans vider le champ quand l'essai précédent l'a laissé vide. Hypothèse tirée du journal, à confirmer par les prochains remplissages.

## 1.32.0 (4 décembre 2026) : remise d'aplomb du stock multiplateforme

Relevé du 4 décembre à 15 h 38 (export 1.31.3 et captures Vinted, Leboncoin) :
- Leboncoin : 9 annonces dans Étal, 9 sur le site. Concorde (prix de la fiche #69 noté 20 € au lieu de 10 €).
- eBay : 31 pièces en 15 annonces, mais deux modèles en double (cordon rouge ETAL-73 + ETAL-103, chapelet doré ETAL-84 + ETAL-104) : les pièces préparées à 12 h 47 ont créé une nouvelle annonce au lieu de rejoindre celle du modèle.
- Vinted : 14 pièces en vente d'après Étal, 7 sur le site. Deux causes. (1) Pendant une série, une annonce existante ouverte a été reliée à la fiche en cours (#97 et #101 reliées aux annonces de #95 et #96) ; les ventes Vinted de 11 h 29 et 11 h 31 ont été enregistrées sur #97 et #101, et #95, #96 sont restées « sur Vinted ». (2) Cinq fiches (#3, #50, #64, #84, #87) reliées à des annonces Vinted qui n'existent plus ; Étal n'a aucun moyen de le savoir sans contrôle.

Corrections :
- Série Vinted : une annonce déjà reliée à une autre fiche n'est plus prise pour la nouvelle.
- « Vrais doublons » (Accueil, À vérifier) : bouton « Corriger » (`ListingCheck.sharedVintedToClear`, `ArticleRepository.fixSharedVintedLinks`) ; la fiche vendue garde l'annonce, l'autre perd le lien Vinted.
- Vinted intégré, sur le dressing : « Contrôler mes annonces » lit l'onglet « Actifs » (défilé jusqu'au bout, cartes « Vendu » écartées) et liste les fiches qu'Étal croit sur Vinted sans y être (`ListingCheck.vintedGap`). « Retirer de Vinted » (`forgetVinted`) : annonce Vinted marquée retirée, lien effacé, fiche gardée (brouillon s'il ne reste aucune annonce). Rien n'est conclu d'une page vide.
- eBay : un modèle déjà en vente reçoit les nouvelles pièces dans son annonce (`EbayBulk.plan` → `existingSku`, `EbayService.addPieces` : quantité relevée) ; idem depuis la fiche. Doublons existants : carte « Fusionner » (`EbayBulk.duplicates`, `EbayService.mergeDuplicates` : annonces en trop retirées d'abord, puis quantité de la principale relevée).
- Tests : `ListingCheckTest`, `EbayBulkTest` ; instrumenté `sharedVintedLinkIsRepairedWithoutLosingOtherListings`.

## 1.32.1 (4 décembre 2026) : lecture du dressing

- Relevé du 4 décembre à 18 h 26 : « Contrôler mes annonces » sur le profil (onglet Actifs affiché, 7 articles, connexion 4G) a répondu « Liste Actifs non lue ». Cause exacte non établie (pas d'accès à la page). Causes plausibles, toutes traitées : un appui sur le filtre « Actifs » déjà choisi, qui peut le décocher et recharger la grille ; une attente fixe de 2,5 s trop courte en 4G ; des cartes sans lien `/items/`.
- `VintedPageScripts.filterState` : le filtre déjà choisi n'est plus touché. `waitForItems` : attente des annonces jusqu'à 20 s. Grille : cartes lues aussi par leur marqueur `product-item-id-…`. Mêmes changements pour l'import du dressing.
- Échec de lecture : relevé de structure de la page (`dressingProbe` : chemin, nombre de liens et de marqueurs d'annonce, libellés courts des boutons, préfixes des marqueurs, sans titre, prix ni nom) noté dans le journal de Vinted intégré (exporté avec les données).
- Scripts vérifiés : syntaxe (node --check) et comportement sur deux pages simulées (jsdom : liens classiques ; marqueurs seuls avec carte « Vendu »).

## 1.33.0 (4 décembre 2026) : sauvegarde quotidienne et copie Google

- Sauvegarde ZIP automatique chaque jour (et non plus chaque semaine), sautée si rien n'a changé depuis la dernière (`Backup.fingerprint` : base et journal, photos, bordereaux, réglages ; `AutoBackup.due`), refaite au moins une fois par semaine ; les 7 plus récentes gardées dans Téléchargements/VintedAssistant. Planification remplacée (`ExistingPeriodicWorkPolicy.UPDATE`).
- Sauvegarde Android vers le compte Google (`data_extraction_rules.xml`, `backup_rules.xml`) : base (fiches, ventes, achats, registres) et réglages, sous la limite de 25 Mo. Exclus : clés eBay (`ebay.xml`, chiffrées par une clé du téléphone, illisibles ailleurs), état des tâches WorkManager, date de la dernière sauvegarde ZIP. Les photos restent dans la sauvegarde ZIP. Transfert d'appareil à appareil : tout sauf les clés eBay.
- Caractères BOM littéraux remplacés par `﻿` (même résultat, lint propre sur ce point).
- Test : `AutoBackupTest`.

## 1.34.0 (4 décembre 2026) : automatismes eBay

Trois options dans Réglages › eBay › Automatismes eBay, désactivées par défaut ; activées, elles agissent seules une fois par jour (`EbayAutopilotWorker`, réseau requis) ou sur « Lancer maintenant », et une notification résume le passage. Uniquement des fonctions officielles d'eBay.
- Offres aux acheteurs intéressés (API Negotiation, marché EBAY_FR pris en charge) : `find_eligible_items` (favoris, panier abandonné), puis `send_offer_to_interested_buyers` par annonce, prix à virgule décimale, offre de 2 jours (durée imposée en France), message court sans HTML. Prix : la baisse habituelle (`StaleListings.suggest`, environ −10 %), jamais sous le plancher ni sous le coût le plus élevé du groupe + 1 €, au moins 5 % sous le prix (minimum eBay). Une fois par semaine au plus par annonce ; refus attendus d'eBay (150011 à 150023 : plus d'acheteur intéressé, négociation en cours…) notés sans alerte.
- Baisse des prix qui stagnent : mêmes règles que la carte de l'Accueil (21 jours, −10 %, plancher, coût + 1 €), date de baisse partagée par toutes les pièces d'une annonce groupée (`StaleListings.markKey` : « eBay:SKU »).
- Publication des fiches complètes : `EbayBulk.plan`, ajout à l'annonce du modèle s'il en a une, sinon catégorie et caractéristiques préparées (`EbayService.prepare`, partagé avec l'écran « Tout sur eBay ») ; fiches à préciser comptées « à compléter » ; arrêt sur limite de vente.
- Tests : `EbayAutopilotTest`. Les appels à l'API Negotiation n'ont pas encore tourné sur le vrai compte : premier passage à surveiller.

## 1.35.0 (4 décembre 2026) : notifications à actions rapides, contrôle des photos

- Point du matin (`ShippingReminderWorker`, si activé) : deux notifications à boutons (`notifications/QuickActions.kt`).
  - Annonces qui stagnent (`QuickPicks.stale`, mêmes règles que la carte de l'Accueil ; eBay laissé à la baisse automatique quand elle est active) : « Baisser sur eBay (N) » (prix appliqués par l'API, date de baisse notée), « Ouvrir Leboncoin », « Plus tard » (une semaine). Signalées si la liste change ou tous les 3 jours au plus.
  - Réassort (`Restock.advise`, qui existait ; lien produit du fournisseur désormais porté par le lot : `PurchaseItem.productUrl`, `StockLot.productUrl`) : « À racheter » (ajout à « À acheter plus tard »), « Fournisseur » (page du produit), « Plus tard » (deux semaines). Un modèle à la fois, une fois par semaine au plus. La ligne « réassort » du point du matin disparaît quand la notification est postée.
  - Boutons : `QuickActionReceiver` (non exporté) → `QuickActionWorker` (réseau requis pour eBay), résultat affiché dans une notification.
- Contrôle des photos dans la fiche (`PhotoQuality`, `PhotoChecks`) : « trop petite pour eBay » (< 500 px), « petite » (< 800 px), « floue » (variance du laplacien, 90e centile sur 8 × 8 zones, seuil 30, pour ne pas confondre un fond uni avec du flou), « sombre » (luminance moyenne < 60). Rien d'affiché si tout va bien. Seuils réglés sur des images de synthèse : à ajuster sur de vraies photos si des alertes tombent à tort.
- Tests : `PhotoQualityAndPicksTest`.

## 1.36.0 (4 décembre 2026) : refactoring, première étape ; accessibilité

- `ArticleRepository` : 1 093 → 630 lignes. Import des annonces Vinted (page d'annonce, dressing complet avec fusion des doublons, export de données, nettoyage, photos d'annonce) sorti dans `data/VintedImports.kt`, exposé par `articleRepository.vintedImports`. Les deux règles qui restent à `ArticleRepository` (déplacer une vente, supprimer une fiche sans vente) lui sont passées en fonctions : une seule implémentation de chaque. Ventes et liens de vente regroupés dans la section Ventes.
- `VintedWebScreen.kt` : 1 170 → 984 lignes. Lecture et contrôle du dressing (`runImport`, `readActive`, `readGrid`, `VintedCheckDialog`…) dans `ui/vinted/VintedDressing.kt`.
- Aucune règle changée : mêmes tests unitaires et instrumentés, appels mis à jour.
- Accessibilité : titres de section annoncés comme titres (navigation par titres de TalkBack) ; lignes à interrupteur (`SwitchRow`) touchables en entier et lues d'un seul tenant (libellé, explication, état) ; boutons à hauteur minimale plutôt que fixe (texte agrandi) ; pastille de l'onglet Stock décrite (« N point(s) à vérifier ») ; défauts de photo lus par TalkBack.
- Étapes suivantes du refactoring, au fil des versions : annonces multiplateformes et eBay hors d'`ArticleRepository`, série de republication hors de `VintedWebScreen`.

## 1.36.1 (4 décembre 2026) : lecture du dressing, cartes sans lien

- Journal du 4 décembre, 19 h 22 : « Contrôler mes annonces » sur le vrai dressing, filtre « Actifs » déjà choisi, 7 cartes affichées (`grid-item` ×7, `product-item-id-#--overlay-link` ×7), 0 lue. Le comptage voyait les cartes par leur marqueur ; la lecture les écartait toutes. Cause la plus probable : une carte trouvée par son seul marqueur recevait une adresse sans titre (`/items/<n>`) et, sans titre lisible sur la carte, `parseGrid` l'ignorait.
- Script `grid` réécrit : tous les éléments d'une même annonce (liens, marqueurs) regroupés par numéro avant lecture ; titre pris sur le lien, puis sur n'importe quel élément de la carte, puis sur la photo ; le numéro est renvoyé à part (`id`) ; erreur éventuelle renvoyée (`error`) au lieu d'un résultat vide.
- `parseGrid` : numéro pris dans le lien, sinon dans `id` ; adresse reconstruite si le lien est illisible ; carte sans titre gardée avec « Annonce Vinted n° … » (le contrôle n'a besoin que du numéro ; le titre provisoire n'est posé que sur une fiche créée par l'import).
- Si rien n'est lu malgré tout, le journal note la forme de la lecture (nombre de cartes, erreur, adresse masquée, longueur du titre et du texte de photo des deux premières cartes), sans titre ni prix.
- Vérifié sur des pages de synthèse (jsdom) : avec lien et titre, sans lien, sans lien ni texte, lien sans titre. Pas encore sur la vraie page.
- Test : `gridKeepsCardsWithoutLinkOrTitle`.

## 1.37.0 (4 décembre 2026) : stock lisible, « combien et où »

- 1.36.1 confirmée sur la vraie page : « Contrôle des annonces : 7 annonce(s) active(s) lue(s) » (journal du 4 décembre, 19 h 48).
- Demande : la vue « Pas encore en vente » donnait des nombres sans dire où ni lesquels (« en ligne 6 », mais où ? « 5 à mettre en vente », lesquels ?).
- `domain/StockWhere.kt` : pour un bijou, pièces en vente par plateforme (une pièce sur deux plateformes compte sur les deux), pièces sur plusieurs plateformes, fiches « en ligne » sans annonce connue, annonce eBay du modèle (SKU, nombre de pièces, prix) ; commandes qui ont encore des pièces sans fiche ; liste de ce qui attend une fiche.
- Carte d'un bijou (vue « Pas encore en vente ») refaite : bilan en quatre cases (sans fiche, en vente, vendues, achetées ; brouillons, réassort et retirées en dessous), « En vente sur eBay 6 · Leboncoin 1 » avec l'annonce eBay groupée expliquée, pièces sans fiche par commande (coût, code étiquette), puis les actions. Action principale quand le bijou a déjà une annonce eBay : « Ajouter les N pièces à l'annonce eBay » (une fiche par pièce, copie de la dernière fiche rattachée à sa commande, puis quantité relevée par `EbayService.addPieces` ; si eBay refuse, les fiches restent en brouillon et le message le dit). Les choix rares (fiche vierge, rattacher, copier une autre fiche, voir la dernière) sont repliés sous « Autres choix ».
- En-tête de la vue : « N pièce(s) reçue(s) n'ont pas encore de fiche », avec la liste « 2 × …, 3 × … ». Le bouton dit ce qu'il fait : « Créer les N fiches d'un coup ».
- Mise en vente express : une fiche par pièce (avant : une par bijou, ce qui laissait des pièces sans fiche après « Tout mettre en vente »).
- Bilan « Chez moi » : lignes « À mettre en vente », « En préparation », « En vente », « Réservées » touchables (ouvrent la liste) ; sous « En vente », pastilles par plateforme et pièces en double plateforme.
- Fiche stock : « En vente sur » par plateforme dans le bilan, plateformes de chaque pièce en ligne.
- Tests : `StockWhereTest`. Affichage non vérifié sur téléphone.

## 1.37.1 (4 décembre 2026) : lignes du bilan qui « n'ouvrent rien »

- Retour : toucher « En vente » ou « En préparation » dans « Chez moi » ne semblait rien faire. La liste changeait bien, mais plus bas, hors de l'écran (sous les boutons, le registre et la recherche).
- Correction : après le choix, l'écran défile jusqu'aux onglets de liste (`animateScrollToItem`), et la rangée d'onglets se décale pour montrer l'onglet choisi.

## 1.37.2 (4 décembre 2026) : Vinted ne concerne que les pièces sur Vinted

- Retour : dans Republier, « Bracelet Ange Gardien … Argenté » proposé à la baisse avec « 0 favori(s) • 7 vue(s) », comme s'il était sur Vinted ; sur Vinted, c'est le doré qui est en ligne. Dans l'export de 19 h 50, la fiche n° 3 (argenté) a son annonce Vinted retirée, mais gardait les vues et favoris lus sur Vinted ; le n° 65 (doré) est bien en ligne sur Vinted.
- Vues et favoris affichés seulement quand la fiche est en ligne sur Vinted (libellé « favori(s) Vinted ») ; effacés quand Étal oublie l'annonce Vinted d'une fiche (`forgetVinted`).
- Plan de republication Vinted (écran, rappel quotidien, point du matin) : seulement les fiches en ligne sur Vinted (`RepublishPlanner.plan(listings = …)`). Avant, toute fiche « En ligne » y entrait, y compris celles seulement sur eBay ou Leboncoin.
- Baisses de prix suggérées : seulement les fiches en ligne sur au moins une plateforme ; les fiches « En ligne » sans aucune annonce sont listées à part (numéros). Appliquer une baisse change aussi le prix de l'annonce eBay (`EbayService.changePrice`, une fois par annonce groupée, donc pour toutes ses pièces) ; le message dit sur quelles autres plateformes changer le prix à la main.
- Test : `planOnlyRepublishesFichesOnVinted`.

## Échange avec MoneyPilot (branche dev/echange-moneypilot, 5 décembre 2026)

- Contrat : `docs/echange-moneypilot.md`, identique dans le dépôt MoneyPilot. Deux fournisseurs de contenu en lecture
  seule, sur le téléphone : Étal publie `activite` (ventes non annulées, commandes, fournitures, stock ; ni titres ni
  acheteurs), MoneyPilot publie `banque` (virements des plateformes, achats pour la revente) une fois l'échange
  accepté dans MoneyPilot. Chaque côté vérifie le paquet et le certificat SHA-256 de l'appelant.
- `exchange/MoneyPilotExchange.kt` : document, lecture, bilan (virements du mois, ventes pas encore virées, achats de
  stock payés mais absents d'Étal, écarts de change sur les commandes). Carte « Banque (MoneyPilot) » sur le tableau
  de bord, masquée si MoneyPilot n'est pas installé.
- Tests JVM : `MoneyPilotExchangeTest` (3).
- Point d'attention : la clé de signature est dans ce dépôt public ; MoneyPilot fait confiance à son empreinte.
  À remplacer par une clé privée (rotation `apksigner --lineage`) quand ce sera possible.

## 1.38.0 (5 décembre 2026) : Republier › eBay, relance par l'API officielle

- Demande : « La republication ne propose que Vinted intégré et pas la gestion sur eBay. » Republier a maintenant deux onglets : Vinted (inchangé, sauf les baisses de prix, qui ne montrent plus les pièces seulement sur eBay) et eBay.
- Vérifié dans la documentation d'eBay avant d'écrire :
  - `withdrawOffer` termine l'annonce et garde l'offre ; `publishOffer` la republie et renvoie un nouveau numéro d'annonce.
  - Offre directe : `listingPolicies.bestOfferTerms` (`bestOfferEnabled`, `autoAcceptPrice`, `autoDeclinePrice`) dans l'offre de l'API Inventory ; pas pour les annonces à variantes (Étal n'en fait pas).
  - Statistiques : `GET /sell/analytics/v1/traffic_report`, `dimension=LISTING`, EBAY_FR accepté, 200 annonces et 90 jours au plus, autorisation `sell.analytics.readonly`.
  - Limite de vente : `GET /sell/account/v1/privilege` (`sellingLimit.quantity`, `sellingLimit.amount`), autorisation `sell.account` déjà donnée.
  - Particuliers sur ebay.fr : 150 annonces gratuites par mois, puis 0,35 € l'annonce ; plus de commission depuis le 1er septembre 2026.
  - Réductions (Discounts Manager) et annonces sponsorisées : réservées aux vendeurs avec Boutique eBay (abonnement payant). Non retenues.
  - D'après l'aide et les forums d'eBay, une annonce terminée compte encore dans la limite de vente du mois, et une annonce remise en ligne compte de nouveau. D'où le budget ci-dessous.
- `domain/EbayBoost.kt` (règles sans réseau) :
  - annonces regroupées par SKU, date de la dernière action (publication, remise en ligne, baisse) ;
  - conseil du jour : rien avant 21 jours ; annonce suivie par des acheteurs : baisse, jamais de remise en ligne ;
  - avec statistiques : peu vue (moins de 30 affichages ou de la moitié de la médiane), remise en ligne ; vue mais pas achetée, baisse ;
  - sans statistiques : remise en ligne et baisse en alternance ;
  - budget : limite de vente (objets et montant, marge de 2 objets et 5 %), 150 annonces gratuites (10 gardées), 40 remises en ligne par mois, 5 par passage automatique ; limite inconnue : aucune remise en ligne automatique ;
  - seuils de l'offre directe : acceptation à 85, 90 ou 95 % du prix, refus sous le plancher (prix plancher de la fiche, sinon coût + 1 €), rien si l'écart est sous 50 centimes.
- `EbayClient` : `offer`, `reviseOffer` (relue puis renvoyée entière, sans offerId, sku, marketplaceId, format, status, listing), `sellingLimit`, `traffic` ; autorisation des statistiques demandée à part (`authorizeUrl(stats)`, `exchangeCode(code, stats)`), le renouvellement du jeton ne demande que ce qui a été accordé (`EbayVault.statsGranted`).
- `EbayService` :
  - `relist` : fin, pause de 1,5 s, republication, nouveau lien enregistré (`ArticleRepository.ebayRelisted`) ;
  - si eBay refuse de republier : annonce marquée retirée dans Étal, remise en ligne « en attente », retentée à chaque passage (`retryPending`) sans jamais créer de doublon ;
  - `applyBestOffer` sur toutes les annonces, et à la publication ;
  - `changePrice` change prix et seuils ensemble quand l'offre directe est active ;
  - `sendOffers`, `insight` (acheteurs intéressés, limite, statistiques), `runBoost` ;
  - `autopilot` prend un `Marks` (dates de suivi) et gère la remise en ligne.
- `EbayAutopilotPrefs` : interrupteur `RELIST` (désactivé par défaut), remises en ligne des deux derniers mois, remises en ligne en attente, `tracker(context)`. Le passage quotidien tourne aussi s'il reste une remise en ligne en attente.
- Onglet eBay :
  - chiffres du jour ;
  - limites du mois (limite eBay, estimation d'Étal, remises en ligne encore possibles) ;
  - autorisation des statistiques ;
  - remises en ligne en attente ;
  - « À relancer aujourd'hui » avec « Tout relancer » et une carte par annonce (remettre en ligne avec confirmation, baisser, voir sur eBay) ;
  - acheteurs intéressés (offres) ;
  - offre directe ;
  - les autres annonces ;
  - automatismes, avec la remise en ligne en plus.
- Tests : `EbayBoostTest` (8). Rien n'a encore été essayé sur le vrai compte eBay : remise en ligne, offre directe, statistiques, limite de vente.

## 1.38.1 (5 décembre 2026) : Vinted intégré, prix, nouvelle annonce, suppression

Journal du 5 décembre, 18 h 32 :
- 55 remplissages, dont 18 sans faute ;
- prix bon 20 fois sur 47 ;
- 11 incidents « Nouvelle annonce » ;
- 3 incidents « Suppression de l'ancienne ».

- **Prix, « NaN € »** :
  - Cause trouvée dans les essais notés (méthode 5, priceTries).
  - Chaque échec : valeur relue juste après la sortie du champ déjà mise en forme (« 5,00 € »), puis « NaN € ».
  - Chaque réussite : valeur relue encore brute (« 5 »), puis « 5,00 € ».
  - Le script sortait deux fois du champ : `e.blur()` (champ actif) puis un `focusout` envoyé en plus. La seconde sortie relisait « 5,00 € » et le composant de Vinted affichait « NaN € ». Quand le champ n'avait pas pris le focus, seul le `focusout` comptait et tout allait bien.
  - Reproduit avec un champ simulé (jsdom) : deux sorties donnent « NaN € », une seule donne « 5,00 € ».
  - Correction : une seule sortie du champ dans toutes les méthodes (`SINGLE_BLUR`) ; la méthode 3 n'appelle plus `onBlur` à la main ; plus de champ vidé entre deux essais (ce qui faisait encore sortir du champ) ; chaque essai remplace tout le contenu.
  - Vérifié sur le champ simulé : méthodes 1, 2, 4 et 5, champ actif ou non, une seule sortie et « 5,00 € » ; reprise après « NaN € » réussie.
- **Nouvelle annonce au retour au dressing** :
  - Avant : titre identique exigé, 9 s d'attente.
  - `ListingCheck.newListing` : annonce inconnue au titre proche (similarité d'au moins 0,75), la plus récente (une ancienne annonce restée en double a le même titre) ; sinon la seule inconnue plus récente que toutes les connues, si son titre ressemble un peu ou n'a pas pu être lu.
  - Grille relue pendant 18 s (`findNewOnDressing`) ; en cas d'échec, le journal note ce qui a été lu, sans titre.
  - « Elle est en ligne » hors d'une page d'annonce cherche dans le dressing, ou l'ouvre.
- **Suppression de l'ancienne annonce** :
  - La boîte de confirmation invisible est cherchée de nouveau à chaque page, et même pendant un chargement.
  - Fermer la fenêtre Android sans choisir ferme aussi la boîte de la page (« Annuler ») : sinon elle restait invisible par-dessus la page et « Supprimer » semblait ne plus répondre.
  - Boîtes rendues visibles (`dialogFix`) dès l'ouverture de l'ancienne annonce.
- **« Suivante »** : ignoré pendant 2,5 s après le passage à la suppression (à 16 h 13, un appui de trop sur « Elle est en ligne », au même endroit, avait passé la suppression). Si l'ancienne annonce n'a jamais été ouverte, Étal demande « Ouvrir l'ancienne » ou « Passer quand même ».
- **Anciennes annonces en double** (`VintedLeftovers`) :
  - notées quand la suppression est passée ;
  - affichées en haut de Vinted intégré (Ouvrir, Déjà supprimée) ;
  - écartées de l'import et des annonces « inconnues » ;
  - montrées à part dans « Contrôler mes annonces », qui retire de la liste celles qui ne sont plus en ligne.
- **Formulaire « Vendre »** : après une page « /session-refresh », rouvert une fois au lieu d'abandonner après 12 s.
- **Test** : `newListingIsFoundOnTheDressing`. Rien de tout cela n'a encore tourné sur la vraie page de Vinted.

## 1.39.0 (5 décembre 2026) : eBay, livraison offerte et prix en « ,90 »

Demande : passer la boutique eBay en livraison gratuite, prix ronds en « ,90 » port compris (7,90 / 9,90 / 12,90 / 14,90 €).

- **Frais de protection acheteur** (`EbayPricing`) :
  - 0,10 € + 7 % jusqu'à 20 €, 4 % de 20 à 300 €, 2 % de 300 à 4 000 €, centimes tronqués ;
  - vérifié sur les prix affichés de la boutique (3,50 € donne 3,84 € ; 8,50 € donne 9,19 €) ;
  - un port payant échappe aux frais ; inclus dans le prix, il les subit. D'où un prix à saisir calculé (`itemFor`) pour tomber pile sur le palier : 9,90 € affiché, 9,16 € saisi.
- **Calcul par annonce** (`plan`) : total payé aujourd'hui (prix affiché + port), palier « ,90 » juste au-dessus, prix à saisir, ce qu'il reste par vente une fois l'envoi payé, avant et après. Paliers voisins au choix (`retarget`).
- **Exemples, envoi à 3,50 €** :
  - trèfle à 5,00 € (5,45 + 3,50 = 8,95 €) : 9,90 € donne 5,66 € par vente (+0,66 €) ; 8,90 € donne 4,73 € (−0,27 €) ;
  - pièce à 4,00 € (7,88 €) : 7,90 € donne 3,79 € (−0,21 €) ; 8,90 € garde la marge ;
  - pièce à 8,50 € (12,69 €) : 12,90 € donne 8,47 € (−0,03 €).
- **Remise dès 2 articles** : non faite. Les promotions eBay (Promotions Manager, API Marketing) demandent un abonnement Boutique, payant.
- **Ordre des opérations** (`applyFreeShipping`) : anciens prix gardés, nouveaux prix envoyés, puis livraison gratuite cochée dans la condition d'expédition d'Étal (premier service national, seul accepté par eBay). Jamais de livraison gratuite sur un ancien prix.
- **Retour en arrière** (`revertFreeShipping`) : port d'avant rétabli d'abord, puis prix d'avant ; une annonce publiée entre-temps reprend le prix de sa fiche.
- **Planchers** : en livraison offerte, l'envoi s'ajoute au coût pour toutes les règles eBay (`forEbay`) : baisses, remises en ligne, offres aux intéressés, offre directe, annonces qui stagnent (`StaleListings.find(extraCost)`). `changePrice` refuse tout prix sous coût + envoi + 1 €.
- **Prix des nouvelles annonces** (`ebayPrice`) : palier « ,90 » port compris (publication, envoi groupé, automatisme). Un prix changé sur une fiche devient le palier port compris sur eBay.
- **Écran** : Republier › eBay › « Livraison offerte » (calcul, paliers, Appliquer ; Activer chez eBay si la condition n'a pas pu être changée ; Revenir au port payant).
- **Tests** : `EbayPricingTest` (7). Rien n'a encore tourné sur le vrai compte : lecture et modification de la condition d'expédition, changement des prix.

## 1.39.1 (6 décembre 2026) : annonces eBay qui stagnent sans être relancées

Constat : l'Accueil signalait 3 annonces eBay qui stagnent (22 et 26 jours), alors que Republier › eBay disait « rien à relancer ».

- Cause : deux horloges. L'Accueil compte depuis la plus ancienne pièce de l'annonce ; la relance comptait depuis la plus récente (`EbayBoost.groups`, `maxOf(publishedAt)`). Une pièce ajoutée à une annonce existante (« Ajouter les N pièces à l'annonce eBay ») rajeunissait toute l'annonce, alors que chez eBay c'est la même annonce, avec la même date.
- Correction : l'âge d'une annonce eBay part de sa ligne la plus ancienne (`minOf`), ou de la dernière remise en ligne ou baisse. Une remise en ligne remet toutes les lignes à la date du jour, rien ne change de ce côté.
- Test : `addedPieceDoesNotMakeTheListingYounger`.
- Vinted intégré, journal du 6 décembre (1.39.0) : série de 4 sans faute sur le prix (premier essai à chaque fois), 4 nouvelles annonces repérées seules, 3 anciennes supprimées par la fenêtre de confirmation. Sur la 4ᵉ, le secours « Supprimer ne répond pas » a été touché sans boîte détectée : le secours note désormais un relevé de la page (boîtes ouvertes, boutons) pour en lire la cause.

## 1.39.2 (6 décembre 2026) : la vraie cause des « annonces qui stagnent » de l'Accueil

Constat après 1.39.1 : l'Accueil montrait toujours les 3 annonces (22 et 26 jours), et l'onglet eBay toutes les annonces « Relance dans 19 jours ».

- Cause réelle : la liste de l'Accueil (`computeDashboard`, `stagnant`) compte depuis la dernière date de visibilité **sur Vinted** de la fiche, au prix de la fiche. Ces 3 pièces ont quitté Vinted et sont en ligne sur eBay, publiées par Étal le 4 décembre : pour eBay, elles ont 2 jours. Le diagnostic de 1.39.1 (pièce ajoutée qui rajeunit l'annonce) était faux pour ce cas ; la correction reste juste et est gardée.
- Correction : une fiche sans lien Vinted et en ligne ailleurs ne compte plus dans la stagnation Vinted. Sa stagnation se suit sur sa plateforme (relance eBay, annonces qui stagnent par plateforme). `computeDashboard(listings)` ; appelants : Accueil, rappel quotidien, widget.
- Test : `dashboardFindsStagnantOnlineArticles` complété.

## 1.39.3 (6 décembre 2026) : choix de l'article vendu depuis une notification

Constat : vente Vinted du bracelet Ange gardien doré ; dans « Quel article est vendu ? », la pièce n'apparaissait pas (liste de tout le stock dans l'ordre de création, longue, sans recherche).

- Champ de recherche (accents ignorés, tous les mots).
- Ordre : pièces en stock d'abord, puis, pour une notification Vinted, celles en ligne sur Vinted, puis ordre alphabétique. Mention « sur Vinted ».
- Une recherche montre aussi les pièces hors stock (déjà vendue, retirée), avec leur état : une vente déjà notée se voit.

## 1.40.0 (6 décembre 2026) : ventes annulées, doublons, mauvaises pièces, colis perdus, lots mélangés

Demande : corriger les ventes annulées ou les erreurs de lot, et un stock juste sur toutes les pages (ventes en cours, annulations, expédiées, pertes).

Constats (écran Ventes du 6 décembre, données du 4 décembre) :
- deux ventes « Ange gardien doré » à mushu42 le même jour pour une seule vente reçue (coûts 0,61 € et 0,77 € : une fiche de chaque lot) ;
- lots ange XLJ459 et XLY459 mélangés : une fiche « argenté » dans le lot dont les autres pièces disent doré, une fiche « doré » dans l'autre ;
- 27 ventes « Expédiée », dont certaines déposées le 5 novembre : « 28 colis en route » sur l'Accueil ;
- règles du dépôt :
  - `deleteSale` laissait la fiche « Vendu » : la pièce disparaissait du stock ;
  - rétablir une vente annulée ne repassait pas la fiche « Vendu » ;
  - `moveSale` remettait l'ancienne fiche en brouillon même encore en ligne, sans rouvrir son annonce ;
  - aucun écran pour supprimer une vente, changer sa pièce ou corriger son prix (la note « à corriger si une offre a été acceptée » ne menait nulle part).

Règles (`ArticleRepository`) :
- `releasePiece` : une vente qui ne tient plus sa pièce (annulée, supprimée, déplacée) la rend au stock. L'annonce de la plateforme de la vente est rouverte, la fiche passe « En ligne » s'il lui reste une annonce, sinon « Brouillon ». Rien ne change si une autre vente comptée tient encore la pièce.
- `takePiece` : une vente qui reprend une pièce (rétablie, déplacée) exige qu'elle soit libre. Une pièce revendue entre-temps : refus expliqué.
- `setShippingStatus` gère l'annulation et le rétablissement.
- `deleteSale` rend la pièce et efface le bordereau.
- `moveSale` : la nouvelle pièce passe « Vendu » avec son coût, l'ancienne revient (à l'import, l'annonce n'est pas rouverte : l'import sait ce qui est en ligne).
- `moveSaleToLot` : la bonne pièce n'a pas de fiche ; une fiche est créée dans son lot, au titre de l'annonce vendue.
- `markLost` (nouvel état « Colis perdu ») : la pièce reste sortie et la vente compte pour ce qui a été touché ; le prix d'origine est gardé dans la note.
- `updateSale` : prix, frais, acheteur.
- `settleDeliveries` : une vente « Expédiée » sans nouvelle 10 jours après le dépôt passe « Livrée », avec une note. Fait au démarrage et au rappel quotidien. `shippedAt` remonte maintenant dans `Sale`.
- Erreur de lot : `swapLinks`, et `link` quand une pièce vendue change de lot, donnent à ses ventes le coût du vrai lot (`syncCost`).

Contrôle de cohérence (`Coherence`, `SaleRules`) :
- même vente enregistrée deux fois : même plateforme, même acheteur, moins de 2 jours d'écart, même prix ou bijou proche. L'utilisateur compare les deux et supprime l'une, ou garde les deux (vrai lot) ;
- lot mélangé : un même lot d'achat a des fiches « doré » et « argenté ». Étal propose d'échanger les lots avec la fiche inverse du lot voisin du même bijou, ou de passer la fiche dans le lot voisin s'il a des pièces libres. Sans majorité, il demande de regarder le code NH… du sachet.

Pages :
- Ventes :
  - filtres À expédier, En route, Livrées, Annulées, Colis perdus, À corriger ;
  - bouton « Corriger » : état du colis, prix/frais/acheteur, « Ce n'est pas la bonne pièce » (fiches en stock et pièces sans fiche, avec le code du lot), vente annulée ou article retourné, colis perdu, rétablir, supprimer ;
  - chaque correction dit avant de partir ce que devient la pièce, et après ce qui a été fait.
- Stock :
  - lignes « Colis à préparer », « En route », « Terminées », « Colis perdus » ouvrent la liste des ventes ;
  - contrôle de cohérence avec doublons et lots mélangés.
- Registre : état « Vendue, colis perdu » (groupe « Manquantes ou perdues »).
- Tableau du stock : colis perdus à part.
- Fiche vendue : sa vente et où la corriger.
- Rapport : ventes par état ; « Vendu sans vente » ne compte que les ventes comptées.

Tests :
- `SaleRulesTest` (3) ;
- `CoherenceTest` (+4) ;
- `RepositoryTest` (+4, 2 complétés).

Rien n'a encore tourné sur les vraies données.

## 1.41.0 (6 décembre 2026) : accueil sobre, fiches du stock lisibles, annonces comptées comme chaque plateforme, contrôle eBay

Relevé du 6 décembre (sauvegarde, export, journal Vinted intégré, captures des trois plateformes) :
- fiches du stock : pastille « eBay » écrite en lettres verticales, grands blancs, pied de fiche sur trois lignes ;
- bilan du stock : « Vinted 7, Leboncoin 9, eBay 30 » quand les plateformes affichaient 6 articles actifs, 8 annonces et 10 annonces « En cours ». Le 30 d'eBay comptait les pièces (11 annonces dans Étal) ;
- accueil : quinze blocs les uns sous les autres ;
- une vente eBay « Paiement en attente » n'arrive pas dans Étal : l'API eBay (Fulfillment, getOrders) ne donne les commandes qu'une fois payées. Notée à la main entre-temps, la synchronisation l'aurait enregistrée une seconde fois sur une autre pièce du lot.

Fiches du stock (`ArticleRow`, `StockFooter`) :
- photo en haut, plus grande ; prix en gras, marge à côté ;
- pastilles des plateformes et relevés Vinted (« Vinted : 13 favoris · 117 vues ») en `FlowRow` : elles passent à la ligne au lieu de s'écraser ;
- statut affiché seulement quand les pastilles ne le disent pas (brouillon, réservé, vendu, en ligne sans annonce connue) ;
- pied sur une ligne, sous un filet : « Achat du 13 oct. 2026 · 1,06 € », « Fiche stock », « Changer ».
- pastilles éclaircies en thème sombre (`platformTint`).

Annonces par plateforme (`PlatformTally`) :
- comptées comme la plateforme les compte : une annonce eBay à plusieurs pièces compte une fois, deux fiches reliées à la même annonce Vinted aussi ;
- cases Vinted, Leboncoin, eBay dans le bilan du stock et sur l'accueil (« 11 annonces, 30 pièces ») ;
- toucher une case ouvre la comparaison : chaque annonce avec sa photo, son prix et sa date, « Ouvrir », « Fiche », « N'y est plus ». « N'y est plus » demande confirmation, sort l'annonce d'Étal et laisse la fiche en stock (en vente ailleurs, sinon brouillon) ;
- Vinted : rappel de « Contrôler mes annonces » dans le dressing de Vinted intégré ;
- Leboncoin : comparaison à la main (pas d'accès officiel).

Contrôle eBay (`EbayCheck`, `EbayService.checkListings`) :
- chaque offre qu'Étal croit en ligne est relue (GET offer) : statut, `listing.listingStatus`, `availableQuantity` ;
- terminée, dépubliée ou introuvable : l'annonce sort d'Étal ;
- plus de pièces sur eBay que dans Étal : quantité baissée ;
- moins : signalé, avec « Aligner » (une commande pas encore payée réserve peut-être une pièce) ;
- suspendue ou inactive : signalée, rien changé ;
- fait pendant la synchronisation au plus toutes les deux heures, et à la demande depuis la comparaison eBay ;
- un verrou empêche le contrôle de croiser une relance (retrait puis republication).

Ventes eBay :
- une commande qui arrive reprend la vente eBay notée à la main sur une fiche du même lot (même plateforme, sans repère, de la veille de la commande à dix jours après, la plus proche en prix) au lieu d'en créer une seconde (`EbayCheck.manualSaleFor`, `ArticleRepository.adoptEbaySale`) ;
- synchronisation lancée au retour dans l'appli si la dernière date de plus de 10 minutes.

Accueil (`DashboardScreen`) :
- en-tête, carte du mois ;
- une carte « À faire » : une ligne par sujet, seulement s'il compte quelque chose :
  - colis à préparer, avec le premier délai ;
  - à retirer ailleurs ;
  - à mettre en vente ;
  - annonces qui stagnent (toutes plateformes) ;
  - points à vérifier ;
  - écarts de banque ;
  - sinon « Tout est à jour » ;
- le détail s'ouvre dans une boîte (cartes existantes, `framed = false`) ;
- puis l'évolution des ventes, le stock (barre, cases par plateforme, valeur d'achat, marge à venir, colis en route), les trois bijoux les plus rentables, « Gagner plus » en lien discret ;
- la répartition par type de bijou passe dans « Gagner plus », partie rachats.

Captures sur la JVM (Robolectric 4.18.1, Roborazzi 1.81.0) :
- `ScreensTest` dessine l'accueil, le stock (clair et sombre), des fiches et la comparaison eBay avec les vraies données d'une sauvegarde : `./gradlew testDebugUnitTest -Petal.screens=true -Petal.backup=<sauvegarde décompressée>` ;
- jamais en CI (exclu des tests habituels) ; les données ne sont pas versionnées ;
- la bibliothèque graphique native de Robolectric doit être chargée depuis le fil du test (classes `java.nio` préchargées), sinon le processus s'arrête (`JniConstants: Class not found`).

Tests :
- `PlatformTallyTest` (3) ;
- `EbayCheckTest` (3) ;
- `RepositoryTest` (+1 : la vente notée à la main reprise par la commande).

Pas vérifié sur le téléphone : l'appel eBay réel du contrôle (pas d'accès au compte ici).

## 1.42.0 (6 décembre 2026) : l'annonce suit le bijou, doublon eBay repéré, envoi eBay compté

Relevé du 6 décembre, 14 h :
- collier tennis vendu sur eBay : Étal demandait de retirer son annonce Vinted alors que quatre colliers identiques restaient en stock ;
- la même vente eBay enregistrée deux fois : une fois à la main (« joseph laranjeira », 10,00 €), une fois par la synchronisation (« josephangelo.laranje », 9,25 €), avant l'installation de la 1.41.0 ; le contrôle ne la voyait pas (acheteurs différents) ;
- livraison offerte sur eBay : bordereau Mondial Relay acheté sur eBay, 2,78 € par vente, absent des frais des ventes eBay.

Choix validé avec l'utilisateur : une fiche par pièce reste le modèle (coût par lot, ventes, colis, corrections). Ce qui change, c'est que l'annonce suit le bijou.

- `ListingHandover` : une pièce vendue dont l'annonce Vinted ou Leboncoin reste en ligne la passe à une pièce identique (même titre) en ligne ou en brouillon, pas déjà sur cette plateforme. Pour Vinted, le lien, les relevés et les dates suivent ; la pièce vendue perd le lien (sinon deux fiches pour une annonce). Sans pièce identique : toujours « à retirer ». Annonces eBay groupées : inchangé (la quantité baisse). Fait à chaque vente (`recordSale`) et au démarrage pour les pièces déjà vendues.
- Contrôle de cohérence : une vente eBay sans repère de commande et une vente eBay avec repère, à moins de deux jours, bijou proche : doublon signalé, quel que soit l'acheteur.
- Ventes eBay lues dans les commandes : frais = coût de la livraison offerte réglé dans Étal (`freeShippingCents`).
- Envoi du suivi à eBay : inutile avec les bordereaux achetés sur eBay (eBay a déjà le numéro et le transmet à l'acheteur). Pas fait.

Tests : `ListingHandoverTest` (2, dont le doublon eBay), `RepositoryTest` (+1).

## 1.42.1 (6 décembre 2026) : prix changés sur eBay repris par Étal

Relevé du 6 décembre : l'utilisateur applique les « prix conseillés » d'eBay directement sur eBay. Étal gardait l'ancien prix eBay : la comparaison l'affichait, et une baisse automatique serait partie de l'ancien prix (jusqu'à remonter le prix au-dessus de celui choisi sur eBay). Le contrôle des annonces lit maintenant `pricingSummary.price` et reprend le prix d'eBay pour toutes les pièces de l'annonce. Test : `EbayCheckTest` complété.

## 1.42.2 (6 décembre 2026) : « Banque » ne reste plus dans « À faire » pour un écart de change

Relevé du 6 décembre : « Banque, 1 écart » permanent sur l'accueil pour la commande Nihaojewelry du 10 novembre (34,03 € dans Étal, 33,49 € débités : change et frais). Rien à faire de ce côté. `MoneyPilotExchange.Bilan.notables` : seuls les écarts d'au moins 1 € et 3 % de la commande comptent dans « À faire » ; les autres restent visibles dans le détail.

## 1.43.0 (6 décembre 2026) : plus d'onglet Assistant, la réponse arrive avec la notification

Retour de l'utilisateur : l'onglet Assistant ne servait à rien (choisir l'article à la main, copier, ouvrir Vinted, coller). Choix validé : le retirer, et préparer la réponse là où le message arrive.

- Barre du bas : Accueil, Stock, Republier, Ventes. `AssistantScreen` supprimé ; un onglet mémorisé hors liste revient à l'Accueil.
- Activité des plateformes (la cloche) : pour un message, une offre ou un favori dont l'article est reconnu, la carte montre la réponse préparée (`QuickReply` : réponse au message, contre-offre calculée sur le prix plancher, message aux favoris) et « Copier et ouvrir Vinted ». Article non reconnu : « Choisir l'article », puis la réponse s'affiche.
- Rien n'est envoyé à la place de l'utilisateur.

## 1.44.0 (8 décembre 2026) : Opla intégré à la place de Leboncoin intégré

Demande de l'utilisateur : retirer « Leboncoin intégré », mettre « Opla intégré » au même niveau que « Vinted intégré ».

- Onglet Stock : « Tout sur eBay » et « Achats fournisseur » sur la première ligne, « Vinted intégré » et « Opla intégré » côte à côte sur la seconde. Raccourci de l'icône « Leboncoin » remplacé par « Opla ».
- Leboncoin intégré supprimé (`ui/leboncoin`, scripts de remplissage et de lecture de leboncoin.fr). Leboncoin reste une plateforme : fiches, annonces, ventes, comparaison.
- Opla devient une plateforme d'Étal (`SalePlatform.OPLA`, appli `co.opla.app`) : publication notée dans la fiche, ventes, marges, cases par plateforme, comparaison, DAC7, notifications lues dans la cloche (vente non enregistrée seule tant que le texte des notifications Opla n'a pas été vu).
- « Opla intégré » (`OplaScreen`, `OplaPlan`, `OplaAd`) : pas de page web ni de script. Les conditions d'utilisation d'Opla (article 17) interdisent tout logiciel qui crée, modifie ou republie des annonces à la place de l'utilisateur sans accord écrit ; Opla se vend depuis son appli. L'écran liste les bijoux en stock pas encore sur Opla, un par modèle (pièces identiques regroupées) ; déplié : photos envoyées à l'appli Opla, titre, description sans hashtags et prix à copier, ouverture d'Opla, « C'est publié sur Opla ». Puis les annonces Opla en ligne (« N'y est plus ») et celles dont la pièce est vendue (« C'est retiré »). Une annonce Opla passe sur une pièce identique quand la sienne se vend ailleurs (`ListingHandover`).
- Cases par plateforme : à quatre, le mot « annonces » passe sous le nombre.

Tests : `OplaPlanTest` (2). Capture de l'écran Opla avec les vraies données du 6 décembre (12 bijoux à publier).
Pas vérifié sur le téléphone : l'envoi des photos à l'appli Opla (dépend de ce qu'Opla accepte en partage ; sinon Android propose le choix de l'appli).

## 1.45.0 (8 décembre 2026) : Opla intégré devient le site Opla dans Étal, sans script

Retour de l'utilisateur : le partage des photos vers l'appli Opla ne marche pas (Opla n'apparaît pas dans le menu de partage d'Android), et il veut « exactement comme Vinted », en validant lui-même.

- « Opla intégré » (`OplaWebScreen`) ouvre www.opla.co dans Étal, comme « Vinted intégré » : connexion faite par l'utilisateur, la session reste. En haut, le bijou choisi (premier bijou à publier choisi d'office, ou la fiche d'où l'on vient) et « Changer » (liste : vendus encore sur Opla, à publier, en ligne). Dessous, « Titre », « Description », « Prix » (copie), puis « Vendre », « C'est publié », « Mes annonces », « Messages », « Coller un lien », « Photos dans la galerie », « Aide ».
- Photos : quand l'utilisateur touche l'ajout de photos d'Opla, Étal demande « Photos de la fiche » ou « Galerie ». Toutes d'un coup si la page en accepte plusieurs, sinon une par appui, dans l'ordre de la fiche (`PhotoHandout`).
- Différence voulue avec Vinted intégré : aucun script. Ni remplissage ni lecture des pages : Opla, article 17 de ses conditions d'utilisation, interdit sans accord écrit tout logiciel ou script qui agit sur Opla à la place de l'utilisateur, création d'annonce comprise. La validation par l'utilisateur n'y change rien dans ce texte. Étal fait ce que font une galerie et un presse-papiers ; une présentation l'explique à la première ouverture.
- « C'est publié » note la fiche en ligne sur Opla, avec le lien de l'annonce si la page ouverte est une page produit (`OplaSite.productUrl`), puis passe au bijou suivant.
- Navigation : pages https dans Étal (Opla et ses pages de connexion), boutiques d'applis et réseaux sociaux à l'extérieur (`OplaSite.staysInApp`). Prix copié avec un point (« 9.90 ») : les champs numériques des pages web refusent la virgule.
- Appli Opla : « Photos dans la galerie » (écran Opla et fiche, onglet Opla) copie les photos dans l'album Images/Étal (`Gallery`, MediaStore, sans autorisation), à choisir depuis l'appli Opla. Dans la fiche, « Ouvrir Opla » devient « Opla intégré » sur cette fiche.
- Copie : sur Android 13 et plus, plus de message « … copié » en double de la confirmation d'Android.

Tests : `OplaSiteTest` (4). Captures de la barre et de la liste avec les données du 6 décembre.
Pas vérifié sur le téléphone : la connexion à Opla dans Étal (méthodes de connexion d'Opla inconnues d'ici ; Google bloque sa connexion dans les navigateurs intégrés), et la forme exacte du sélecteur de photos du site.

## 1.46.0 (8 décembre 2026) : bêta « Remplir » dans Opla intégré

Demande de l'utilisateur, en connaissance du risque : une bêta Opla comme celle de Vinted intégré (« on n'a pas eu l'accord de Vinted non plus »).

- Aide d'Opla intégré (montrée une fois à l'ouverture, puis « Aide et bêta ») : risque écrit en clair (article 17 des conditions d'Opla, avertissement puis sanctions s'il reste sans effet), garde-fous, « J'ai compris, activer la bêta » et « Arrêter la bêta ». Réglage `betaOplaAccepted`, désactivé par défaut.
- Bêta active : bouton « Remplir » (`OplaPageScripts`). Photos de la fiche réduites à 1600 px et déposées dans le champ fichier du formulaire comme un glisser-déposer, si aucune n'est encore affichée (le sélecteur ne s'ouvre pas sans un vrai toucher, constat Vinted du 19 novembre). Puis titre, description et prix (« 9.90 ») dans les champs encore vides, reconnus par leur libellé ; un champ déjà rempli n'est pas touché, d'où « Remplir » à chaque étape si le formulaire en a plusieurs. Compte rendu sous la barre (`OplaFill`). Rien n'est publié, aucun message ni offre.
- « Relevé » (bêta) : structure de la page (titres, champs avec type, nom, libellé, rempli ou non, jamais la valeur ; boutons visibles ; aperçus de photos) et dernier remplissage, à copier pour ajuster les règles.
- Hors bêta, rien ne change : aucun script dans la page.

Tests : `OplaFillTest` (2). Capture de la barre avec la bêta active.
Pas vérifié : la page de vente d'Opla elle-même (elle demande d'être connecté, pas visible d'ici). Les champs sont reconnus par leur libellé (titre, description, prix), pas par une structure relevée : premier essai à faire sur le téléphone, puis « Relevé » si un champ n'est pas trouvé.

## 1.46.1 (8 décembre 2026) : photos jamais envoyées à la recherche par photo d'Opla

Relevé de l'utilisateur : « Remplir » touché hors du formulaire de vente (Opla l'avait renvoyé vers « Vérifier mon profil », /account/verify). Le seul champ photo de la page était celui de la recherche par photo d'Opla (barre « Rechercher sur Opla ») : la photo de la fiche y est partie et Opla a lancé une recherche (« 48 articles qui ressemblent à ta photo » ; Opla garde la photo 30 jours).

- « Remplir » n'agit que dans le formulaire de vente (adresse /sell/…, `OplaSite.isSellForm`) ; ailleurs, il le dit.
- Dépôt des photos : jamais dans un champ de l'en-tête, de la navigation ou d'une zone de recherche, et seulement sur une page /sell.
- Hors formulaire de vente, l'ajout de photo d'Opla (recherche par photo comprise) ouvre la galerie, sans proposer les photos de la fiche.
- Relevé : la vente sur le site passe par « Vérifier mon profil » (« Payer et vérifier · 1,00 € »). Décision de l'utilisateur, rien n'est fait par Étal.

## 1.46.2 (9 décembre 2026) : prix d'Opla au format « 7,00 »

Premier vrai essai de « Remplir » sur /sell/create (relevé de l'utilisateur) : 2 photos déposées, titre (champ texte, 80 caractères au plus), description (2 000 caractères au plus) remplis et gardés. Le prix (champ texte en saisie décimale, modèle « 0,00 ») était rempli avec « 7 » puis effacé par la page.

- Prix mis au format du modèle d'Opla : « 7,00 », « 9,90 » (`OplaAd.fieldPrice`).
- Après le remplissage, Étal relit le champ prix ; s'il est vide, le compte rendu le dit.
- Structure relevée du formulaire web : une seule page (photos, Titre, Description, Catégorie, Marque, État, Mode de remise, Prix (€), Poids du colis, « Publier l'article »), champ photo `sell-photo-new` (multiple, 20 photos au plus).

## 1.46.3 (9 décembre 2026) : relevé des fenêtres d'Opla

Essai de l'utilisateur : « Remplir » complet (2 photos, titre, description, prix « 7,00 » relu et gardé). Mais en touchant « Catégorie » sur le site, la page se grise et le choix ne s'affiche pas. Cause inconnue d'ici.

- « Relevé » décrit aussi les couches par-dessus la page (éléments fixes, dialogues : position, taille, opacité, transformation, début du texte), la taille de l'écran et du clavier, le défilement.
- Arborescence des catégories relevée dans l'appli Opla : Femmes ou Hommes > Accessoires > Bijoux > Bracelets, Colliers, Boucles d'oreilles, Bagues, Breloques et pendentifs, Bracelets de cheville, Ensembles de bijoux, Bijoux de corps, Broches, Autres bijoux.

## 1.46.4 (9 décembre 2026) : relevé détaillé du choix de catégorie

Relevés 1.46.3 : avec ou sans « Remplir », le choix de catégorie d'Opla est bien dans la page (couche fixe plein écran, z-index 50, opacité 1, listes « Femmes », « Hommes », suggestions « Bracelets ») mais l'écran reste gris. Le problème ne vient donc pas de « Remplir ».

- « Relevé » ajoute l'état de chaque élément entre un choix de la liste et la page (opacité, transformation, animation, transition, fond, filtres), les animations en cours de la page et l'élément réellement sous le doigt à l'endroit du choix.

## 1.47.0 (9 décembre 2026) : suivi des erreurs de toute l'appli et relevés complets des pages intégrées

Demande de l'utilisateur : des relevés qui donnent tout le nécessaire, pour tous les modules intégrés, et un suivi des erreurs de l'appli en général.

Suivi des erreurs (Réglages > « Suivi des erreurs ») :
- `ErrorStore` : fichier privé `errors.jsonl` (500 entrées au plus), hors de la base Room et du conteneur, pour noter même quand le démarrage échoue.
- Plantages : gestionnaire installé au démarrage, note le type, le message, les causes et 80 lignes de pile, puis laisse Android fermer l'appli comme d'habitude.
- Arrêts connus d'Android (Android 11 et plus, `ApplicationExitInfo`) : gel (ANR, avec 120 lignes de trace), plantage natif, échec au démarrage, ressources excessives, arrêt faute de mémoire pendant l'utilisation. Lus au démarrage suivant.
- Actions de l'écran principal qui échouent (`launchReporting`), tâches de fond (point du matin, sauvegarde automatique, rappel de republication), synchronisation et pilote automatique eBay : notés avec la pile.
- Fenêtre : comptes par source, 40 dernières entrées avec détail copiable, champ « Décris le problème », « Envoyer le rapport » (ZIP : `resume.txt`, `erreurs.json`, `appareil.txt`, journal de Vinted intégré), « Effacer ».
- `DeviceReport` : appareil, Android, version de WebView, langue et fuseau, mémoire, stockage, autorisations (notifications, lecture des notifications, économie de batterie), bêtas actives, eBay connecté, nombre de fiches et de ventes. Ni compte, ni clé, ni message.

Pages intégrées (Vinted et Opla) :
- `WebTrace` : pages ouvertes, erreurs et avertissements de la console, chargements en erreur ou refusés (page et ressources), 80 lignes, adresses sans paramètres.
- `WebDiagScripts.display`, commun : écran, clavier, défilement, couches par-dessus la page (fenêtres, menus, voiles) avec ce qui est réellement sous le doigt au centre de chacune, leurs éléments invisibles (opacité nulle, hors écran), animations en cours, élément actif.
- « Relevé » (Opla) et « Diagnostic » (Vinted) joignent la page, l'affichage, la trace et l'appareil, et sont gardés dans le suivi des erreurs pour partir avec le rapport.

Tests : `ErrorLogTest` (2).

## 1.47.1 (9 décembre 2026) : fenêtres de choix d'Opla visibles

Premier relevé complet (1.47.0) en touchant « Catégorie » : la couche `div.fixed.inset-0.z-50` (voile `bg-black/50`) est là, mais la fenêtre blanche `flex max-h-[80vh] … flex-col overflow-hidden` mesure 0 px de haut, et sa liste `flex-1 overflow-y-auto` aussi : les choix (« Enfants », « Maison »…) sont calculés hors écran. Aucune animation en cours. Une liste en `flex-1` dans une colonne sans hauteur définie ne prend aucune place dans cette WebView (158.0.8127.92).

- Correction d'affichage injectée à chaque chargement de page (`OplaPageScripts.displayFix`) : feuille de style donnant 80 % de la hauteur de l'écran aux fenêtres de choix. Mise en page seulement, appliquée avec ou sans la bêta.
- Vu dans la trace : la page d'Opla cherche à charger des fichiers d'extensions Chrome d'outils de vente automatique (dont « stoflow-api-bridge »). Opla repère donc ces extensions sur ordinateur. Échecs vers doubleclick et Google Analytics : connexions refusées par le téléphone (bloqueur ou DNS privé), sans effet sur la vente.

## 1.48.0 (9 décembre 2026) : « Remplir » d'Opla choisit aussi catégorie, état, marque, remise et poids

Relevé 1.47.1 : la correction en « vh » n'a rien changé ; la fenêtre de choix reste à hauteur nulle. Hypothèse : les hauteurs en « vh » valent 0 dans cette WebView.

- Correction d'affichage refaite en pixels (80 % de la hauteur visible), appliquée par un observateur à toute fenêtre `div.fixed.inset-0` dont le contenu est resté à hauteur nulle.
- Bêta « Remplir » : après photos, titre, description et prix, Étal ouvre chaque menu et touche l'option par script, que la fenêtre se voie ou non (`OplaChoices`, `OplaPageScripts.openPicker`, `pickOption`, `settlePicker`, `closePicker`) :
  - Catégorie : Femmes (Hommes si la catégorie de la fiche le dit) › Accessoires › Bijoux › Bracelets, Colliers, Boucles d'oreilles, Bagues, Bracelets de cheville, Breloques et pendentifs, Ensembles de bijoux, Broches, Bijoux de corps ou Autres bijoux, selon la catégorie et le titre ;
  - État : celui de la fiche, sinon « Neuf sans étiquette », sinon « Neuf… » ;
  - Marque : celle de la fiche, sinon « Sans marque » ou « Autre » ;
  - Mode de remise : envoi ;
  - Poids du colis : le plus petit (sinon la première option).
  Options d'État, Marque, Remise et Poids pas encore vues : motifs probables, et les 30 premières options vues sont gardées dans le relevé pour ajuster. Un menu non résolu est refermé et annoncé « à choisir toi-même ».
- « Publier l'article » reste un geste de l'utilisateur (sa règle : il garde le contrôle des publications).
- Motifs passés à JavaScript : échappement propre (`jsEscape`), `Regex.escape` de Kotlin produisant `\Q…\E` que JavaScript ne comprend pas.

Tests : `OplaChoicesTest` (2).

## 1.48.1 (9 décembre 2026) : couleur, matière, et publication notée toute seule

Premier « Remplir » complet réussi (relevé de l'utilisateur) : catégorie Femmes › Accessoires › Bijoux › Bracelets, État « Neuf sans étiquette », Marque « Sans marque », Mode de remise « Livraison » (validé), Poids « Moins de 250 g » ; annonce publiée par l'utilisateur, page `/sell/published` « C'est en ligne ! ». Options réelles relevées : États (Neuf avec étiquette, Neuf sans étiquette, Très bon état, Bon état, Correct), Remise (Livraison, En main propre, Les deux, puis Valider), Poids (Moins de 250 g … 25 à 30 kg).

- Menus facultatifs apparus après la catégorie : Couleur (celle de la fiche, sinon les couleurs du titre) et Matière (acier, argent, plaqué, cordon, cuir, perles, zircon… d'après le titre et la description). Non trouvés : laissés sans le signaler.
- Après un « Remplir », si Opla affiche `/sell/published`, la fiche est notée en ligne sur Opla et Étal passe au bijou suivant, sans attendre « C'est publié ».

Tests : `OplaChoicesTest` (3).

## 1.48.2 (9 décembre 2026) : bêta « Remplir » d'Opla arrêtée

Deuxième annonce remplie par Étal (collier tennis, fiche 87) : Opla a refusé la publication. Trace : `POST /api/public/me/articles` → 403, deux fois ; message affiché dans le formulaire : « Cette annonce a été envoyée par un outil automatique, ce que nos conditions d'utilisation n'autorisent pas (article 17). Publie-la directement depuis le site ou l'app Opla. » Opla détecte donc le remplissage par script côté serveur. La première annonce (bracelet, fiche 73) était passée.

- Bêta « Remplir » désactivée pour tous (réglage ignoré, bouton retiré), sans tentative de contourner la détection : c'est une protection d'Opla, et l'utilisateur a demandé dès le départ de ne jamais en contourner.
- Restent : site Opla dans Étal, photos de la fiche proposées par le sélecteur du site (choix de l'utilisateur), copie du titre, de la description et du prix, « C'est publié », correction d'affichage des fenêtres de choix, relevés.
- L'aide d'Opla intégré se rouvre une fois pour l'expliquer.

## 1.49.0 (9 décembre 2026) : HumanScheduler (cadencement) et matrice de faisabilité

Dossier 1.3 du projet : matrice de faisabilité puis module de cadencement, branche `feat/human-scheduler` fusionnée sur `dev/reprise`.

- `docs/MATRICE-FAISABILITE.md` : Vinted, Opla, eBay, Android 17, statut (API, local, assisté, incertain, exclu) et preuve (vérifié, test, hypothèse).
- `domain/HumanScheduler` (logique pure) : plages horaires (passage de minuit compris), délai de base par action ± gigue (35 % par défaut), pause longue occasionnelle (7 %, 45 s à 6 min), plafond par jour civil avec remise à zéro, backoff exponentiel 15 s → 15 min ± 25 %, Retry-After respecté s'il est plus long, dispersion simulée des délais.
- Base Room v16 : table `scheduler_state` (`SchedulerStateEntity`), migration automatique 15 → 16.
- `scheduler/Pacer` : réglages (fichier privé), décisions, succès, échecs, journal des 300 dernières décisions, rapport (taux d'exécution, attentes par motif, délai moyen, dispersion).
- Branché sur : rappel de republication (REPUBLISH), pilote automatique eBay (PRICE_WATCH), synchronisation eBay (REFRESH, pause après erreur seulement : une vente doit se voir vite). Tâche reportée hors plage ou en pause : relancée une fois au moment permis. eBay : `EbayException.retryAfterSec`.
- Réglages > « Cadencement des tâches automatiques » : plages, gigue, pauses longues, délai et plafond par action, état du jour, copie du diagnostic. Rapport de suivi des erreurs : `cadencement.json`.
- Le cadencement règle le rythme d'Étal ; il ne sert pas à faire passer un envoi refusé par une plateforme.
- Bogue trouvé par les tests : gigue à 0 % → tirage dans un intervalle vide, plantage. Corrigé.

Tests : `HumanSchedulerTest` (6) ; 271 tests unitaires.

## 1.50.0 (9 décembre 2026) : préparation en lot, CSV et paquets de publication

- Stock > « Préparation en lot · CSV · paquets » : tableau des fiches (filtres En stock, Brouillons, En vente, Toutes), colonnes Titre, Prix, Plancher, Catégorie, État, Marque, Taille, Couleur, Mots-clés, Description, qui défilent ensemble. Une case touchée se modifie ; cases changées surlignées ; enregistrement en une fois (prix : historique des prix tenu comme dans la fiche).
- Modification groupée de la sélection : prix ± % (arrondi aux 10 centimes, plancher retiré s'il dépasse), prix fixe, ou une colonne de texte.
- CSV (`BatchCsv`) : séparateur « ; », UTF-8 avec BOM pour les tableurs, guillemets et retours à la ligne gérés, prix « 9,90 ». Import : `id` relie à la fiche, ligne sans `id` = brouillon créé, colonnes absentes inchangées, aperçu (modifiées, créées, sans changement, lignes ignorées avec motif) avant « Appliquer ».
- Paquets de publication (`PublishPackage`) : ZIP, un dossier par fiche (photos renommées et réencodées en 1600 px, donc sans EXIF ; `annonce.txt` avec version Opla ; `metadonnees.json`), `check-list.txt` par plateforme, `fiches.csv`.
- `STATE.md` à la racine (règles d'ingénierie du projet).

Tests : `BatchCsvTest` (3) ; 274 tests unitaires.

## 1.51.0 (9 décembre 2026) : optimiseur

- Stock > « Optimiseur » (`Optimizer`, `ui/optimizer`) :
  - mots-clés de recherche de l'utilisateur, gardés dans `mots-cles.txt` (privé), importables depuis un fichier texte de notes ;
  - trois titres différents par bijou : titre enrichi d'un mot-clé absent, mots-clés en tête, et toujours un titre de 50 caractères au plus ; « Utiliser » enregistre ;
  - fourchette de prix (quartiles, arrondis à 50 centimes) des ventes de modèles proches, sinon du même type de bijou ; « Prendre la médiane » (historique des prix tenu) ;
  - description par plateforme, même fond, mise en forme différente : Vinted (deux emojis, puces, hashtags gardés), Opla (sans hashtags), eBay (caractéristiques d'abord), Leboncoin (courte) ; « Copier » ;
  - photos : luminosité et chaleur de chaque photo comparées à la médiane de la boutique (60 fiches), conseil s'il y a un écart (25 de luminosité, 20 de chaleur).
- Bogue trouvé par les tests : deux titres seulement quand le mot-clé était déjà dans le titre. Corrigé (candidats de secours).

Tests : `OptimizerTest` (4) ; 278 tests unitaires.

## 1.52.0 (9 décembre 2026) : planification, macros photo, formats par plateforme, sauvegarde chiffrée, volume

- Stock > « Planification » (`SalesTiming`, `ui/planning`) : ventes par jour de la semaine, par heure et par catégorie (ventes datées, non annulées) ; meilleur créneau de 3 heures par catégorie à partir de 5 ventes (passage de minuit compris) ; « Me rappeler » programme une notification au prochain début du créneau (`SlotReminder`) ; rotation de couverture des 40 fiches les plus anciennes en ligne, en proposant une photo qui n'a pas encore servi de couverture (`couvertures.json`).
- Stock > « Macros photo » (`PhotoMacro`, `ui/macro`) : enregistreur (chaque réglage appliqué à l'aperçu devient une étape : lumière, chaleur, contraste, recadrage 1:1), rangement final (remplacer dans la fiche, ou copier dans un album de la galerie), bibliothèque par nom et catégorie (`macros.json`), exécution pas à pas sur toutes les photos d'une fiche avec « Valider l'étape » ou « Passer ». `ArticleRepository.replacePhoto` (même position, ancien fichier gardé). `Gallery.save` : album au choix.
- Optimiseur > « Formats par plateforme » (`PlatformFormats`) : titre trop long pour la plateforme (Vinted et Leboncoin 50, Opla et eBay 80) avec version coupée au mot ; catégorie équivalente ; « déjà en ligne » et DOUBLON (même fiche notée deux fois en ligne sur une plateforme).
- Réglages > Sauvegarde > « Envoyer une sauvegarde chiffrée » (`CryptoBox`) : AES-256-GCM, clé PBKDF2-HMAC-SHA256 200 000 tours, mot de passe saisi deux fois ; « Restaurer » reconnaît un fichier chiffré et demande le mot de passe. Base de données sur le téléphone non rechiffrée : déjà protégée par le chiffrement du stockage d'Android et le dossier privé ; SQLCipher ajouterait une dépendance et une migration risquée pour peu de gain.
- Préparation en lot : modifications non enregistrées gardées si Android recrée l'écran.
- Suivi des erreurs : batterie, veille et économie d'énergie notées avec chaque entrée.
- Messages préparés copiés : comptés dans le cadencement (action MESSAGE).
- Volume : test 600 fiches et 400 ventes. Premier passage 11,1 s ; motifs de `StockLedger.normalize` et `JewelryCategory.guess` compilés une fois : 3,4 s (le gros reste les 240 000 comparaisons du test, que les écrans ne font pas : l'optimiseur calcule une fiche à la fois).

Tests : `PlanningAndMacroTest` (4), `CryptoBoxTest` (1) ; 283 tests unitaires.

## 1.53.0 (9 décembre 2026) : accès de Muse (Drive, import de modifications, Tailscale)

Détail et exemples : `docs/MUSE-ACCES.md`. Branche `feat/muse-acces`, proposée en pull request (non fusionnée).

- Export `donnees.json` format 3 (`DataExport.payload`) : format 2 complet plus fournitures, descriptions complètes, adresse et identifiant des annonces. Toujours sans pseudos d'acheteurs, notes de vente ni photos.
- « Envoyer vers Drive » : sélecteur de fichiers Android (`CreateDocument`), accès gardé (`takePersistableUriPermission`), même fichier remplacé à chaque envoi (`MuseLink.overwrite`, mode « wt » puis « w »). Pas d'API Drive ni de dépendance ajoutée.
- Synchronisation automatique (`MuseSyncWorker`, `SyncEvents`) : comparaison avec l'état précédent (`etat.json`), événements gardés sur le téléphone puis envoyés (`evenements.json`) avec l'export ZIP. Déclenchée 30 s après une rafale de changements et une fois par jour ; réseau requis, relance à attente croissante.
- Import `modifications-muse.csv` (`MuseCsv`, `MuseImporter`) : règles de `BatchCsv` en plus strict (tout ou rien, pas de création, statut ignoré, pas de prix changé sur un vendu, même fiche une seule fois, colonnes en trop refusées). Sauvegarde complète avant, journal `imports.json`, annulation par fiche qui refuse d'écraser une retouche plus récente.
- Serveur Tailscale (`MuseServer`, `MuseHttp`) : `ServerSocket` lié à la seule adresse 100.64.0.0/10, port 8765, jeton Bearer comparé en temps constant, chiffré par le Keystore, limite de jetons faux, journal `acces.jsonl` (1 000 lignes), corps limité à 2 Mio. Écriture par proposition seulement (`POST /modifications` → notification → confirmation). Permission `ACCESS_LOCAL_NETWORK` déclarée et demandée sur Android 17 (la page Android confirme qu'accepter une connexion TCP entrante est concerné ; elle ne dit pas si la plage Tailscale l'est : demandée par prudence).
- `BatchCsv.Change` porte le numéro de ligne.

Tests : `MuseTest` (15 : tout ou rien, vendu, création, doublon, colonnes en trop, annulation, journal, événements, HTTP, jeton, plage Tailscale, limite) ; test instrumenté `museImportBacksUpFirstAppliesAllOrNothingAndUndoes` (sauvegarde faite avant avec l'ancien prix, sauvegarde ratée = rien d'appliqué, ligne fautive = rien d'appliqué, vendu entre l'aperçu et la confirmation refusé, annulation). 298 tests unitaires.

Non vérifié sur le téléphone : écriture en arrière-plan dans un fichier Drive choisi (dépend du fournisseur de documents de Drive), serveur joignable par Tailscale sous Android 17.

## 1.53.1 (10 décembre 2026) : serveur Muse, jeton et redémarrage

Constaté sur le téléphone : la machine de Muse joignait bien le serveur par Tailscale (port 8765), mais recevait 401 ; le serveur affichait aussi « EADDRINUSE ».

- Redémarrage du serveur (permission réseau local, interrupteur) : l'ancienne boucle pouvait survivre à côté de la nouvelle et retenter le port toutes les 15 s. Chaque boucle porte désormais un numéro de génération et s'arrête dès qu'une autre a démarré ; `reuseAddress` activé.
- Jeton : gardé en mémoire une fois lu (plus de nouveau jeton créé à chaque requête si le coffre Android refusait de le relire), écrit avec `commit()`.
- Jeton accepté sous les formes courantes : `Authorization: Bearer|Token <jeton>` ou valeur seule, `X-Jeton`, `X-Token`, `X-Api-Key`, `?jeton=` / `?token=` ; guillemets et espaces ignorés.
- Le refus dit pourquoi, sans rien révéler : « aucun jeton reçu » ou « N caractères reçus, M attendus ».

Tests : 299 unitaires (forme du jeton et motif du refus).

## 1.55.0 (11 décembre 2026) : écran Stock plus sobre

Demande : l'écran Stock n'était « ni beau, ni propre, ni ergonomique ».

- Huit grands boutons sur quatre rangées, plus « Registre et contrôle » et « Inventaire » plus bas : remplacés par une carte de dix raccourcis (deux rangées de cinq, icône et libellé court). Vinted, Opla et eBay gardent leur couleur ; « Registre » porte le nombre de bijoux à corriger, et l'avertissement rouge ne s'affiche que s'il y en a.
- Recherche : champ arrondi avec loupe et bouton d'effacement.
- Liste : les fiches identiques (même bijou, même statut, même prix) forment une seule carte avec la quantité sur la photo, la marge par pièce, le coût et toutes les plateformes ; on déplie pour voir chaque pièce (achat, plateformes, menu). 30 fiches en ligne tiennent en 17 cartes sur les données réelles.
- Pied de carte « Achat du … · Fiche stock · Changer » retiré : l'achat devient une ligne discrète, les actions passent dans le menu « ⋮ » (ouvrir, fiche stock, changer l'achat, remettre en vente). Un bijou vendu garde sa ligne « Remettre en vente » quand une pièce reste.

Vérifié sur captures (données réelles, thèmes clair et sombre, carte dépliée). Non essayé sur le téléphone.

## 1.55.1 (11 décembre 2026) : doublons dans le choix de fiche de Vinted intégré

Signalé sur le téléphone (1.55.0, 23 h 06) : « doublons de produits » au moment de choisir quoi mettre en vente avec Vinted intégré. Cause : la liste « Quelle fiche ? » montrait une ligne par fiche, donc sept fois le même collier quand on en a sept pièces.

- Pièces identiques (même titre, même coloris d'achat, même prix) réunies en une ligne « ×N ».
- Le choix prend une pièce qui n'est pas déjà sur Vinted ; la ligne dit combien le sont déjà (« 1 déjà sur Vinted, 6 libre(s) », ou « Toutes déjà sur Vinted » en rouge).
- En-tête de groupe : nombre de pièces et de bijoux.

## 1.55.2 (12 décembre 2026) : annonce Vinted importée en fiche « Annonce Vinted n° … »

Constaté sur le téléphone : le collier chapelet rempli deux fois dans Vinted intégré le 11 décembre (fiche 107, 22 h 54 et 22 h 55) a donné une annonce que l'import du dressing n'a pas reconnue (titre de la carte illisible) : il a créé la fiche #111 « Annonce Vinted n° 11179926174 », sans achat ni coût, qui apparaît comme doublon et dans « Fiches sans coût d'achat ».

- Import du dressing : une annonce au titre illisible revient à la fiche remplie dans Vinted intégré dans les 48 heures, si elle n'a pas d'annonce Vinted et a le même prix ; sinon à une autre pièce du même bijou sans annonce Vinted. Rien de sûr : nouvelle fiche, comme avant. Jamais pour une annonce vendue.
- Une fiche reliée par défaut garde son titre ; un titre provisoire est remplacé par le vrai dès qu'il est lu.
- Points à vérifier : nouvelle rubrique pour ces fiches provisoires, avec « Rendre l'annonce à #… » quand la pièce est sûre (remplissage dans les 48 heures avant la création, même prix). L'annonce passe à la vraie fiche (qui garde son achat), la fiche provisoire (ni achat, ni vente, ni coût) est supprimée. Elles ne sont plus comptées dans « Fiches sans coût d'achat ».
- Contrôle des annonces : boutons « Ouvrir · Fiche · N'y est plus » sur une ligne.

Tests : 305 unitaires (dont 2 sur ces cas).

## 1.56.0 (12 décembre 2026) : rattachements d'achat corrigés sans intervention

Constaté : la fiche n° 2 (bracelet jonc grain de café) était rattachée à la variante 6 (NH57549748, maillons ovales) de la commande du 13 octobre au lieu de la variante 2 (NH55451057). Les quatre lignes portent le même nom chez le fournisseur ; seule la variante change. Mickaël ne veut pas corriger à la main.

- `LinkAudit` : lignes « sœurs » (même commande, même nom sans la variante finale). Une fiche est examinée quand une sœur a une pièce libre (en premier) ou porte une autre fiche.
- Score de chaque sœur pour la photo de la fiche : 100 si la photo est la photo du fournisseur (fiche créée depuis l'achat), sinon Gemini Nano sur le téléphone (`LinkMatcher` : les deux photos côte à côte, réponse 0 à 100).
- Correction seulement si c'est net : meilleure sœur à 75 ou plus et 35 points au-dessus de la ligne actuelle, avec une pièce libre ; ou deux fiches qui veulent chacune la ligne de l'autre (inversion). Sinon rien.
- Lancé une fois par jour, appli ouverte (Gemini Nano l'exige), 12 fiches au plus par passage ; une fiche vérifiée n'est pas reposée à l'IA tant que sa photo et son rattachement ne changent pas. Bouton dans Points à vérifier pour lancer tout de suite.
- Chaque correction est notée (`rattachements.json`) et affichée en tête de Stock, avec « Annuler » (refusé si la fiche a changé depuis). Le coût de la fiche et de sa vente suit la nouvelle ligne (`PurchaseRepository.link`).

Tests : 310 unitaires (`LinkAuditTest` reprend le cas du 13 octobre). Non vérifié : la qualité du jugement de Gemini Nano sur ces photos, à constater sur le téléphone.

## 1.63.0 (17 décembre 2026) : Depop au même niveau que les autres plateformes

Constaté sur le téléphone (1.62.0) : ni raccourci ni encadré Depop sur l'Accueil et dans Stock.

- Encadrés du bilan (Accueil et Stock) : les cinq plateformes toujours affichées, même à zéro (`PlatformTally.of(…, always = MultiListing.PLATFORMS)`), en rangées de trois au-delà de quatre. Nombre d'annonces, pièces, annonces à retirer. Un encadré à zéro est plus pâle.
- Encadré touché : comparaison des annonces de la plateforme (Stock comme avant ; Accueil ouvre maintenant Stock sur cette comparaison). Texte d'aide propre à Depop.
- Raccourcis de Stock : les cinq plateformes sur la première rangée (Vinted, Leboncoin, eBay, Opla, Depop) ; Leboncoin et Depop ouvrent leur appli, ou leur site si elle n'est pas installée (Depop ouvrait vinted.fr par défaut). `<queries>` du manifeste : Opla et Depop ajoutés, sinon Android 11+ ne trouve pas leur appli.
- Pièce vendue encore en ligne (demande de Mickaël) : Leboncoin, « à mettre en pause » (on la réactive au réassort, réassort prévu signalé) ; Opla, « à repasser en brouillon » ; ailleurs, « à retirer ». Même logique dans la comparaison, la fiche de vente, la carte « À retirer ailleurs » et les notifications de vente. Dans Étal, les trois sortent l'annonce des annonces en ligne ; la fiche reste.
- Les encadrés comptent les annonces enregistrées dans Étal (table des annonces par plateforme). Une annonce Depop jamais enregistrée (publiée seulement dans l'appli Depop) n'est pas comptée : partager son lien vers Étal la relie à sa fiche.
- Captures d'écran de test : la carte des rattachements ne plante plus hors de l'appli.

Aucune migration, aucune donnée modifiée. Tests : 358 unitaires (`DepopTallyTest`). Signature inchangée (certificat SHA-256 2d2ccbde…517d2).

## 1.64.0 (17 décembre 2026) : Depop intégré, registre « pas ce bijou »

- Depop intégré (`ui/depop/DepopWebScreen.kt`, `DepopSite`) : le site depop.com dans Étal, sur le modèle d'Opla intégré. Choix du bijou (sans ceux déjà sur Depop), photos de la fiche proposées quand la page en demande (quatre au plus), « Description » (titre court en première ligne, Depop n'a pas de champ titre ; cinq hashtags au plus), « Prix », « C'est publié » (lien de l'annonce noté s'il est affiché). Aucun script de remplissage ni de lecture : les conditions de Depop interdisent robots et accès automatisé non autorisés. « Version ordinateur » activée d'office, l'aide de Depop présentant la publication sur son site comme faite sur ordinateur ; adresses de vente et du Selling Hub à confirmer sur le téléphone. Ouvert par le raccourci Depop de Stock et depuis la comparaison Depop (qui garde aussi l'appli).
- Registre du stock : une vente sans fiche proposée sur un bijou que Mickaël a bien chez lui (bracelet trèfle doré onyx, 17 décembre) avait seulement « La pièce vendue est : … » ; ajout de « Pas ce bijou : il est chez moi », gardé dans les préférences (`RegisterChoices`), pris en compte par le registre, l'inventaire guidé et le compteur de Stock. La vente reste proposée sur les autres bijoux. Le cas « peut-être déjà vendue » gardait déjà « Je l'ai : créer la fiche ».

Aucune migration, aucune donnée modifiée. Tests : 363 unitaires (`DepopSiteTest`, registre). Capture de l'écran Depop intégré (cadre sans site).

## 1.65.0 (17 déc 2026) · Depop intégré : bêta « Remplir », reprise des annonces, diagnostic

- Bêta « Remplir » (désactivée par défaut, à activer dans Aide après l'avertissement sur les conditions de Depop) : dépose jusqu'à 4 photos de la fiche (réduites à 1600 px, réencodées sans métadonnées), remplit description et prix s'ils sont vides. Ne publie jamais. Champs reconnus par libellé, non vérifiés sur le vrai formulaire (connexion requise) : « Relevé » sert à ajuster.
- « Reprendre des annonces » : liens Depop collés (ceux de Muse), fiche proposée par ressemblance des mots de l'adresse et du prix, pièces vendues et liens déjà notés exclus, aperçu modifiable, rien n'est noté avant « Relier ». Domaine pur `DepopLinks`, testé.
- Diagnostic : journal des pages (adresse sans paramètres), codes HTTP, erreurs réseau et de script ; bandeau « Ça coince ? » après 20 s de chargement, page blanche ou écran de connexion Google ; verdict en clair (connexion Google refusée en vue intégrée → « Continue with email », refus 403/429 sans contournement, page blanche → recharger ou changer de mode) et rapport copiable. Domaine pur `DepopDiagnosis`, testé.
- Tests : 369, 0 échec. Constaté : capture de l'écran Depop. Hypothèse non vérifiée : comportement réel du formulaire Depop et de la connexion Google.

## 1.65.1 (17 déc 2026) · Depop intégré : connexion par lien e-mail

- Constaté (rapport de diagnostic de Mickaël) : la connexion « Continue with email » mène à `/magic-link/`, Depop envoie un lien par e-mail ; touché depuis l'e-mail, ce lien s'ouvre hors d'Étal.
- Sur cette page, Étal explique quoi faire : copier l'adresse du lien dans l'e-mail, puis « Coller un lien ». « Coller un lien » accepte aussi les liens de suivi des e-mails (premier lien https si aucun lien depop.com).
- Le bruit de la console de Depop (`%c… font-size:0;color:transparent`) n'est plus compté comme erreur de script.
- Tests : 370, 0 échec.

## 1.65.2 (17 déc 2026) · Depop intégré : échec de la vérification de sécurité

- Constaté (capture de Mickaël) : à la connexion par e-mail, la vérification Cloudflare de Depop échoue dans la vue intégrée (« Security verification failed »), en « Version ordinateur ».
- Hypothèse : l'agent « ordinateur » annoncé ne correspond pas au reste du navigateur (Android), incohérence qui peut faire échouer la vérification. Étal ne contourne pas la vérification ; il cesse seulement de se présenter autrement qu'il n'est : la version mobile devient le mode par défaut, « Version ordinateur » reste au choix une fois connecté.
- Le diagnostic repère l'échec (lecture du seul texte d'échec affiché), affiche « Ça coince ? » et explique : désactiver « Version ordinateur », recharger, recommencer ; si l'échec revient, publier depuis l'appli Depop et relier par « Reprendre des annonces ».
- Tests : 371, 0 échec. Non vérifié : que la version mobile passe la vérification.

## 1.69.0 (18 déc 2026) · Centre de commandement redessiné

- Constaté (capture de Mickaël) : lignes étirées sur toute la hauteur, grands vides, textes coupés, chiffres sans étiquette.
- Nouvelle présentation d'après la maquette de Mickaël : en-tête (titre, date, nombre d'applis), une ligne par application avec icône réelle de l'application sur un carré à sa couleur, nom en couleur, titre, détail, chevron ; filets ; pastille pour une alerte courte orange ou rouge (Coffre « J-4 ») ; barres semaine et quatorzaine à droite (« Semaine 23h / 48h »). Lignes de hauteur naturelle, groupées au centre ; fond verre sombre translucide.
- Ligne Étal : « Ventes du mois : X net », détail « Aucun colis à déposer » en vert (ou les colis en rouge) puis « CA … » en gris. Bénéfice nommé « Bénéfice net du mois ».
- Taille d'origine : 5 × 4. Contenu inchangé : aucun chiffre inventé, « réponses en attente » toujours absentes (Étal ne lit pas les messages).
- Tests : unitaires verts, capture du widget rempli avec des valeurs d'exemple.

## 1.69.1 (18 déc 2026) · Centre de commandement : « Impossible de charger le widget »

- Constaté (capture de Mickaël) : la 1.69.0 affichait « Impossible de charger le widget ».
- Cause : les filets entre les lignes étaient de simples `<View>`, vue refusée par les widgets Android (liste fermée de vues autorisées). Remplacés par des `ImageView`.
- Par prudence, les fonds teintés à la volée (icônes, pastille) sont remplacés par des fonds fixes par application et par couleur d'alerte.
- Corrigé aussi : la 1.69.0 avait écrasé `widget_pill.xml`, utilisé par le widget Étal large ; fichier d'origine rétabli.
- Nouveau test `WidgetLayoutsTest` : toute vue hors de la liste autorisée dans un `widget_*.xml` fait échouer la compilation des tests.
- Tests : 401, 0 échec. Non vérifiable d'ici : l'affichage réel sur l'écran d'accueil.

## 1.70.0 (18 déc 2026) · Réglages rangés par thème ; centre de commandement resserré

- Réglages : report sur `dev/reprise` du rangement fait en 1.67.0 sur une branche restée à côté. Sommaire de 8 thèmes avec ligne d'état, une page par thème, enregistrement automatique des champs. La section « Bénéfice net » de la 1.66.0 (Coffre#25) est rangée dans « Argent et fiscalité », sans changement. Le raccourci « Catalogue » ouvre le catalogue PDF, désormais dans les outils du Stock.
- Centre de commandement : constaté (capture) qu'à 5 × 3 la ligne Coffre disparaissait et qu'à 5 × 4 un vide restait. Lignes resserrées (marges, tailles de texte, en-tête sur une ligne) : les quatre lignes tiennent à 5 × 3 (vérifié en capture à 314 dp de haut).
- Tests unitaires verts.

## 1.71.0 (18 déc 2026) · Seuils du bénéfice net hors du dépôt

- Demande de Mickaël : les valeurs personnelles du bénéfice net ne doivent pas être sur GitHub. Plancher, cible et estimation du chiffre d'affaires sans impôt quittent le code (`NetMargin`) et deviennent des réglages du téléphone (Réglages › Argent et fiscalité › Bénéfice net, bouton « Enregistrer les seuils »).
- Valeurs de départ : lues au moment de la compilation dans `local.properties` (`etal.net.floorBp`, `etal.net.targetBp`, `etal.net.taxFreeCents`), fichier non versionné ; enregistrées sur le téléphone au premier lancement. Une APK compilée sans ce fichier part de 0 : seuils non réglés, ni couleur ni alerte, jusqu'à saisie.
- Les taux publics (cotisations 12,4 %, ACRE 9,3 %, abattement 71 %) restent dans le code : ce sont des taux légaux, pas des données personnelles.
- Tests réécrits avec des seuils d'exemple (55 % et 57 %) et des pièces inventées. Limite : les anciennes valeurs restent dans l'historique Git des versions précédentes ; les retirer demanderait de réécrire l'historique (push forcé), non fait.

## 1.72.0 (18 déc 2026) · Widget « Étal · À suivre »

- Constaté (capture de Mickaël) : le widget Étal compact 4 × 1 coupait ses deux textes (« Ventes du mois : 112,09 … », « Aucun colis à dépose… »).
- Nouveau widget d'après la maquette de Mickaël, 4 × 2 par défaut : en-tête « Étal · À suivre » avec l'icône, deux cases (colis à déposer ; pièces à mettre en vente) avec un grand nombre et une pastille (✓ vert, ! orange, ! rouge si un colis est urgent), dernière vente en bas (prix et ancienneté).
- « En attente de réponse » de la maquette remplacé par les pièces à mettre en vente : Étal ne lit pas les messages des plateformes.
- Sur une seule rangée (4 × 1), le widget prend la ligne Étal du centre de commandement : « Net du mois : X », puis colis et chiffre d'affaires. Android choisit selon la taille réelle (12 et plus).
- Tests : unitaires verts, captures des deux tailles.

## 1.72.1 (18 déc 2026) · Centre de commandement : titre MesHeures sur deux lignes

- Constaté (capture de Mickaël) : « En service depuis 9… » coupé, les barres occupant la droite de la ligne. Le titre d'une ligne peut maintenant passer sur deux lignes ; la hauteur de la ligne MesHeures ne change pas (les deux barres sont déjà sur deux lignes).

## 1.73.0 (18 déc 2026) · Centre de commandement : lignes relues à temps

- Constaté (captures et diagnostic MesHeures de 18 h 25) : MesHeures publiait la journée terminée à 18 h 30, le widget montrait encore « En service depuis 9h30 » et des totaux estimés vers 18 h 00. Cause : Étal ne relisait les lignes des autres applications qu'à ses propres changements ou toutes les 30 minutes.
- Étal relit maintenant à chaque déverrouillage et allumage de l'écran (récepteur enregistré dans l'application, actif tant qu'Étal tourne) et dès qu'une application source envoie `fr.vintedassistant.mobile.action.CENTRE_REFRESH` (récepteur ouvert : la seule action est une relecture). Relectures espacées d'au moins 5 s.
- Reste à faire côté MesHeures, MoneyPilot et Coffre : envoyer cette diffusion à chaque changement de leur ligne (contrat dans docs/centre-commandement.md).

## 1.73.1 (18 déc 2026) · Centre de commandement : Coffre ne disparaît plus sur une lecture ratée, présentation resserrée à 5 × 3

- Constaté (captures de 19 h 03 et 19 h 04) : la ligne Coffre « Délai dans 4 jours · J-4 » a disparu une minute plus tard (« 3 applis »). La règle masquait Coffre aussi quand la lecture échouait. Désormais, une lecture ratée reprend la dernière ligne lue avec succès le même jour ; une ligne vide publiée par Coffre (« rien à signaler ») la remplace toujours. La raison de l'échec (fournisseur introuvable, signature, accès refusé, réponse vide, document illisible…) et son heure sont visibles dans Réglages › Diagnostic › Centre de commandement. Cause exacte non établie d'ici : à lire dans le diagnostic au prochain échec.
- Constaté aussi : à 5 × 3, la ligne Coffre était coupée en bas quand le titre MesHeures passe sur deux lignes. À cette taille, le widget prend une présentation resserrée sans les noms des applications (l'icône suffit) ; à partir d'environ 330 dp de haut (5 × 4), les noms reviennent. Vérifié en capture à 314 dp.

## 1.74.0 (18 déc 2026) · Centre de commandement sorti d'Étal

- Décision de Mickaël : le centre de commandement devient une application dédiée, Centre (`fr.centre.app`), suivie dans une autre discussion. Raisons : chaque retouche du widget imposait de réinstaller Étal ; Étal portait du code sans rapport avec la revente ; plusieurs sessions modifiaient le même widget.
- Retiré : widget « Centre de commandement » et sa mise en page, lecture des lignes de MesHeures, MoneyPilot et Coffre, cache des lectures, diffusion entrante `CENTRE_REFRESH`, relecture au déverrouillage, carrés et pastilles propres au centre, section de diagnostic correspondante, tests et captures du centre.
- Gardé ou ajouté pour parler avec Centre : `CentreProvider` publie la ligne d'Étal (contrat version 1, avec le bénéfice net du mois), lisible par le seul paquet `fr.centre.app` (certificat à renseigner dès que Centre a sa clé) ; diffusion `fr.centre.app.action.REFRESH` à chaque changement des données d'Étal ; dernière lecture par Centre visible dans Réglages › Diagnostic.
- `domain/CommandCenter.kt` devient `domain/EtalLine.kt` (ligne Étal, « À suivre », compact, bénéfice, document publié). Widgets « Étal » et « Étal · À suivre » inchangés.
- Effet sur le téléphone : à l'installation, le widget « Centre de commandement » posé sur l'écran d'accueil disparaît. Installer cette version quand Centre est prêt.
- Tests : 395, 0 échec.

## 1.74.1 (18 déc 2026) · Ligne d'Étal réservée à Centre signé par sa clé

- Empreinte du certificat de Centre communiquée par Mickaël : `C67076FD165E1AE765CA0247A96CB2677C80CC564584C7105E153B48F1CADF49`, renseignée dans `CentreExchange.CENTRE_CERT_SHA256`. La ligne d'Étal n'est plus lisible que par `fr.centre.app` signé par cette clé (vérification `hasSigningCertificate`, SHA-256) ; tout autre appelant est refusé et noté au diagnostic.
- À installer seulement après validation du widget de Centre : cette version retire l'ancien widget d'Étal (comme 1.74.0).
## 1.75.0 (20 déc 2026) · Fonds et virements branchés, écran Ventes compact (Coffre#33, parties 2 et 3)

Base : branche `claude/coffre-33-fonds-virements` (moteur, partie 1) plus la 1.73.1. Compilé, testé et signé en local, sans GitHub Actions.

- Migration 20 → 21 additive (AutoMigration) : ventes `transfer_requested_at` (nullable) et `funds_sources` (défaut vide), table `funds_decisions` (journal des appariements, ajout seul). Copie de la base avant migration par `PreMigrationBackup` (3 copies gardées). Test : aucune table ni colonne retirée ou changée entre 20.json et 21.json.
- Rapprochement à chaque lecture MoneyPilot (`FundsSync`) : écran Ventes, accueil, carte MoneyPilot. Appariements sûrs inscrits au journal (AUTO) et ventes passées « Reçue » à la date du virement ; une saisie manuelle n'est jamais écrasée.
- Historique : un virement déjà marqué reçu à la main sur une seule vente du même net, à 3 jours près, est relié sans exception (sinon chaque ancien virement serait revenu « Aucune vente correspondante »).
- Notifications Vinted et eBay : « fonds disponibles / porte-monnaie » → fonds libérés, « virement en cours » → transfert demandé, seulement si la vente est identifiable (pièce reconnue, ou montant unique, ou somme exacte des ventes libérées). Jamais « reçu » par notification. Mots-clés larges : textes réels des plateformes non vérifiés.
- Notification « N virements à valider », une seule, mise à jour, une fois par exception ; le tap ouvre Ventes, « À valider ».
- Écran Ventes : lignes compactes (statut, titre sur une ligne, date, plateforme, net), un tap déplie la fiche complète. Filtres Toutes, À expédier, En route, Fonds en attente, Reçues, À valider, Retours, Annulées, Colis perdus, À corriger (« Livrées » seulement depuis Stock). Bandeau des fonds du mois. Exceptions avec Confirmer, propositions alternatives, Laisser en attente ; journal avec Annuler. Proposition FIFO retirée.
- Dates de virement : champ « Transfert demandé » ajouté ; les dates modifiées à la main sont marquées manuelles.
- Tests : 428 unitaires, 0 échec (dont FundsSuiteTest, 7 tests). Pas de capture de l'écran Ventes : il exige l'application réelle (conteneur), à vérifier sur le Pixel.

## 1.75.1 (20 déc 2026) · Copies avant migration visibles dans le Diagnostic

- Constaté (capture de Mickaël, 18 h 01) : Réglages › Diagnostic ne montrait aucune copie avant migration. Le livrable 1.75.0 annonçait le contraire à tort : la copie existait dans le dossier privé, aucun écran ne l'affichait.
- Ajout d'une section « Copies avant migration » : version d'Étal, version de la base sur le téléphone et version attendue, puis chaque copie (version copiée, date, taille).
- Tests : 429 unitaires, 0 échec (liste des copies testée).

## 1.75.2 (20 déc 2026) · Diagnostic : rapprochement visible, statistiques justes

Constats tirés des exports de Mickaël (20 déc, 18 h 09, 1.75.1).
- Rapprochement des virements : une erreur était avalée sans trace. Désormais chaque lecture garde son état (heure, virements lus, appariés, ventes mises à jour, à valider, ou l'erreur), affiché dans Réglages › Diagnostic et dans le rapport du suivi des erreurs ; un échec est inscrit au suivi des erreurs.
- Cadencement : la synchronisation eBay (API officielle) ignore les plages par choix, mais notait « attente hors plage » avant de s'exécuter, d'où un taux d'exécution affiché de 57 %. Elle ne consulte plus que la pause après erreur (`Pacer.backoffOnly`) ; les anciennes attentes hors plage ne comptent plus dans le rapport, qui précise « plages ignorées ».
- Vinted intégré : réussite par champ sur les 30 derniers jours (le prix cumulé à 57 % venait des échecs d'avant la 1.39 ; 20 sur 20 depuis).
- Tests : 431 unitaires, 0 échec.

## 1.75.3 (20 déc 2026) · Historique des virements : rapprochement chronologique et validation en lot

- Constaté (capture de Mickaël, 18 h 20) : une longue liste « Aucune vente correspondante » pour des virements Vinted de septembre à novembre, une touche par virement. Cause probable : ces ventes étaient déjà marquées « viré reçu » à la main (souvent à la date du marquage), donc exclues des candidates, et la règle de la 1.75.0 exigeait 3 jours d'écart au plus.
- Moteur : une vente marquée reçue à la main reste appariable si plateforme et net concordent, le virement entre la vente et 60 jours après ; la plus ancienne d'abord. La date saisie n'est pas modifiée.
- Historique (virements antérieurs de 30 jours au premier rapprochement, soit avant le 20 nov. 2026 pour ce téléphone) : même montant sur plusieurs ventes, la plus ancienne d'abord (ventes interchangeables) ; regroupement unique apparié ; le reste passe en « Ancien virement, avant le suivi ».
- Écran : ces anciens virements forment une seule carte avec total, détail repliable et « Valider les N en lot » (aucune vente touchée, journal « Lot de N anciens virements », « Annuler le lot »). Jamais notifiés. Les virements récents ambigus restent des exceptions une par une.
- Tests : 434 unitaires, 0 échec.

## 1.75.4 (20 déc 2026) · Rapprochement : ordre chronologique pour tous, hors vente, regroupements bornés

Constats tirés de la liste « À valider » de Mickaël (18 h 28) : 9 cas récents, dont 5 réglables par règle.
- Même montant (virements récents aussi) : le plus ancien des virements en concurrence prend la vente la plus ancienne, par date de livraison puis de vente ; journal « Apparié par ordre chronologique », annulable. Cas réglés : trois virements Vinted à 10,00 € pour cinq ventes ; deux virements à 7,00 € pour une vente (le premier la prend, le second reste à trancher).
- Virement de moins de 1 € : « Hors vente » d'office (dépôt de vérification bancaire, eBay 0,01 € du 4 déc.).
- Regroupement de plus de 3 ventes : jamais apparié d'office (exception, ou lot d'historique). Un appariement déjà fait reste au journal, annulable.
- Écran : propositions avec la date de vente (deux exemplaires d'un même modèle se distinguent) ; dans « Fonds en attente », « À valider » et « Reçues », la ligne affiche le virement attendu, le même montant que les cartes.
- Tests : 437 unitaires, 0 échec.

## 1.76.0 (20 déc 2026) · Série 1.75 et sortie du centre de commandement réunies

- Constaté : la 1.75.4 (partie de la 1.73.1) installée par-dessus la 1.74.1 a retiré la publication pour Centre ; Centre ne lisait plus la ligne d'Étal.
- Fusion de `feat/centre-certificat` (1.74.0 et 1.74.1) dans la série 1.75 : `content://fr.vintedassistant.mobile.resume/ligne` (bénéfice net du mois compris), lecture réservée à `fr.centre.app` signé C67076FD…ADF49, diffusion `fr.centre.app.action.REFRESH` à chaque changement des données, ancien widget « Centre de commandement » et ses lectures retirés. Tout le suivi des fonds de la 1.75.4 est gardé (base v21, aucune migration nouvelle).
- Garde : `CentrePublicationGuardTest` échoue si le fournisseur, l'adresse, la réservation, le certificat, la diffusion ou le bénéfice net disparaissent, ou si l'ancien widget revient. Vérifié en retirant le fournisseur du manifeste : le test échoue.
- Installable par-dessus la 1.75.4 (versionCode 167, même signature). L'ancien widget posé sur l'écran d'accueil, s'il y est encore, devient « Impossible de charger » : à retirer à la main.

## 1.76.1 (20 déc 2026) · Date de réception : celle du virement quand la saisie est un marquage tardif

- Constaté (capture de Mickaël, 18 h 49) : « Reçu ce mois : 433,03 € (61) » pour des ventes étalées depuis le 16 septembre. Les ventes marquées « viré reçu » à la main portaient la date du marquage (décembre), et une saisie manuelle n'était jamais remplacée, même reliée à son virement.
- Règle : vente reliée à un virement et date manuelle postérieure à ce virement → la date du virement la remplace (source MoneyPilot) ; la saisie est gardée dans `funds_sources` (`RECEIVED_MANUAL=…`) et revient telle quelle si l'appariement est annulé. Saisie antérieure ou égale au virement, ou vente sans virement : inchangée. Sans migration (colonne existante).
- Tests : 435 unitaires, 0 échec (remplacement, retour à l'annulation, saisie antérieure intacte, conservation dans la vente).

## 1.76.2 (21 déc 2026) · Réassort par référence

- Constaté (capture de Mickaël, 21 déc.) : commande Nihaojewelry du 4 déc. « Rattachés : 1 / 12 » pour le collier tennis 46 cm, déjà acheté sous le même code NH53575025 dans trois commandes. Cause probable : fiches copiées quand aucun lot n'avait de pièce libre (« Copier quand même », ou commande pas encore marquée reçue), restées sans rattachement ou en trop sur un lot épuisé.
- `RestockPlan` : pour un même bijou (code fournisseur + variante, toutes commandes), les fiches sans rattachement reconnues par leur titre (identique à celui d'une fiche rattachée à ce seul bijou) et les fiches en trop sur un lot épuisé prennent les pièces libres, lot le plus ancien d'abord, fiche la plus ancienne d'abord. Les autres longueurs (NH53575024, 41 cm) restent à part ; un titre partagé par deux bijoux n'est jamais rattaché.
- Achats : bouton « Répartir par référence (N fiches) » sur chaque commande reçue concernée, et aperçu proposé juste après « J'ai reçu cette commande ». Aperçu par bijou et par lot (coût avant → après), puis « Rattacher » ; chaque rattachement passe au journal des achats et s'annule (le coût de la vente déjà enregistrée n'est pas rétabli par l'annulation).
- Une fiche vendue rattachée ainsi prend le coût du lot, sa vente aussi (bénéfice corrigé).
- Remise en vente d'une fiche sans lot : la copie prend d'office la plus ancienne pièce libre du bijou reconnu, au lieu de rester sans rattachement.
- Tests : 441 unitaires, 0 échec (6 pour le plan).

## 1.76.3 (21 déc 2026) · Réassort par référence d'après l'état réel

- Constaté sur la sauvegarde du 21 déc. (13 h 31, 1.76.2), non déposée : aucune fiche sans rattachement, aucun lot en trop. « Rattachés : 1 / 12 » est juste : 11 colliers tennis 46 cm et 11 pendentifs croix de la commande du 4 déc. n'ont pas encore de fiche (réserve). Deux anomalies : fiche n° 30 (créée le 7 nov.) et n° 61 (11 nov.) rattachées à la commande du 4 déc., alors que les lots de novembre (347) et d'octobre (311) ont chacun une pièce libre. La fiche n° 82 porte deux ventes, dont une annulée : une seule pièce, rien à corriger.
- Le bouton de la 1.76.2 restait caché faute de cas : il s'affiche désormais dès qu'un produit de la commande a déjà été acheté ; sans rien à faire, il ouvre un bilan (pièces, commandes, fiches, réserve dont celle de la commande).
- Plan : une fiche créée avant la commande de son lot va au plus ancien lot antérieur qui a une pièce libre (motif « créée avant cette commande ») ; la pièce libérée redevient disponible. Sur l'état réel : n° 30 → lot de novembre (coût 0,96 € → 0,81 €), n° 61 → lot d'octobre (1,63 € → environ 1,22 €).
- Tests : 443 unitaires, 0 échec (dont l'état réel du collier tennis reproduit sans données personnelles).

## 1.76.4 (21 déc 2026) · Fiche copiée de l'annonce connue, exemplaire suivant après une vente

- Constaté (capture de Mickaël, 13 h 48) : « Créer la fiche » sur une pièce du collier tennis a fait un brouillon tiré de la fiche fournisseur (fiche n° 113, titre Nihaojewelry, 0,00 €) au lieu de reprendre l'annonce existante.
- « Créer la fiche » (Stock, Achats, pièce retrouvée) : copie de la dernière fiche du même bijou qui a un texte et un prix (titre, description, prix, détails, photos), rattachée à la pièce. Fiche fournisseur seulement pour un bijou jamais mis en vente.
- Exemplaire suivant : à chaque vente nouvelle (comptée) d'un bijou qui a une pièce en réserve, et sans brouillon déjà prêt, Étal copie la fiche vendue sur la plus ancienne pièce libre. Vinted, Opla, Leboncoin, Depop : annonce à publier sur chaque plateforme où la pièce vendue était, sauf si un autre exemplaire y est déjà (une annonce = un exemplaire). eBay : pièce ajoutée d'office à l'annonce à quantité du bijou (API officielle), sauf si la pièce vendue y est encore comptée (synchronisation pas encore passée). Notification qui ouvre la fiche ; dernière relance dans Réglages › Diagnostic. Ventes antérieures à l'installation ignorées.
- Choix faits par Claude à la demande de Mickaël (« Tu choisis le mieux ») : eBay sans confirmation ; préparation pour toutes les plateformes où la pièce vendue était en ligne.
- Tests : 449 unitaires, 0 échec.

## 1.76.5 (21 déc 2026) · Mise en vente d'une commande en une fois

- Demande de Mickaël : ne plus créer les fiches une par une ; automatiser tout ce qui peut l'être.
- « Mettre en vente la commande » (commande reçue) et lancement automatique à « J'ai reçu cette commande » : réassort par référence appliqué d'office (annulable au journal), puis pour chaque bijou qui a des pièces libres :
  une seule fiche prête (copie de l'annonce connue, sinon fiche express d'après le fournisseur) s'il n'y a ni brouillon complet ni exemplaire en ligne sur Vinted, Opla, Leboncoin ou Depop, à publier sur les plateformes de la dernière annonce du bijou ; toutes les autres pièces libres ajoutées à l'annonce eBay du bijou si elle est en ligne ; sinon réserve, relancée une à une après chaque vente. Compte rendu par bijou à la fin (annonce eBay épuisée signalée, brouillon fournisseur incomplet signalé).
- Exemplaire suivant : une pièce déjà sur eBay seulement sert d'exemplaire suivant pour Vinted, Opla, Leboncoin et Depop quand la réserve est vide ; un brouillon sans texte ni prix ne bloque plus la relance.
- Vérifié sur la sauvegarde du 21 déc. (non déposée) : collier tennis 46 cm, toutes les fiches vendues, annonce eBay ETAL-94 sans pièce en ligne ; plan attendu : une fiche prête (Vinted, Leboncoin), eBay à relancer, 10 en réserve.
- Tests : 453 unitaires, 0 échec.

## 1.76.6 (21 déc 2026) · Une fiche par pièce, toute la commande en une fois

- Demande de Mickaël (capture de 14 h 25) : les fiches d'un bijou connu doivent s'ajouter seules ; un bijou nouveau, une fois sa fiche faite, doit pouvoir passer toute la commande en une fois ; jamais de rattachement bijou par bijou.
- « Mettre en vente la commande (N pièces sans fiche) », lancé aussi à la réception : bijou connu (une fiche du même bijou a un texte et un prix) → une fiche par pièce libre, copie de l'annonce, rattachée ; brouillons fournisseur incomplets du même bijou remplis depuis l'annonce (texte, prix, détails, photos) ; bijou nouveau → une fiche express, puis toutes ses autres pièces dès qu'elle a texte et prix (nouvel appui sur le bouton).
- Annonces : la première fiche est à publier sur Vinted, Opla, Leboncoin, Depop (plateformes de la dernière annonce du bijou, sauf si un exemplaire y est déjà en ligne) ; les autres attendent en brouillon. Si l'annonce eBay du bijou est en ligne, toutes les autres fiches y sont ajoutées.
- Exemplaire suivant : après une vente, le plus ancien brouillon complet du bijou est proposé (pas de nouvelle fiche).
- Tests : 454 unitaires, 0 échec.

## 1.77.0 (21 déc 2026) · Une fiche par bijou, réserve sans fiche

Choix de Mickaël (21 déc., 14 h 40) entre trois modèles : « fiche par bijou, réserve sans fiche ». Défait la fiche par pièce de la 1.76.6.
- Constat préalable : les lots d'achat existent déjà (ligne de commande : commande, date, coût rendu port et frais compris, quantité, historique par lot) et le bijou est déjà identifié par code fournisseur + variante normalisée ; rien n'est déplacé en base, aucune migration.
- Règle 1 : jamais de second brouillon pour un bijou. « Créer la fiche » ouvre le brouillon existant ; « Mettre en vente la commande » ne prépare qu'une fiche par bijou (sauf pièces ajoutées à une annonce eBay en ligne, qui exigent une fiche par pièce publiée).
- Fusion idempotente des brouillons en double, au démarrage : par bijou, brouillons jamais publiés, sans annonce ni vente, réduits au plus complet puis au plus ancien ; copie brute de la base avant (filesDir/avant-fusion, 3 gardées) ; lots inchangés, pièces revenues en réserve ; compte rendu dans Réglages › Diagnostic.
- Coût moyen pondéré du stock restant par bijou, utilisé pour le plancher et la cible de bénéfice des fiches (alertes) ; les ventes gardent le coût de leur lot (FIFO, export compta inchangé).
- Écran fiche : carte « Ce bijou, toutes commandes » (Achetées, Chez moi, Vendues ou parties, valeur d'achat chez moi, coût moyen pondéré) et historique des lots repliable.
- Achats : « Rattachés x / y » remplacé par « y pièce(s) : x avec fiche, z en réserve ».
- Tests : 457 unitaires, 0 échec.

## 1.77.1 (21 déc 2026) · Depop intégré : remplissage complet

- Source : relevé du formulaire de vente Depop fait par Nuage le 21 déc. 2026, affichage mobile (libellés et options mot pour mot) ; sélecteurs techniques non relevés. Constat de Mickaël : « Remplir » ne posait que photos, description et prix ; le diagnostic ne gardait aucune trace des tentatives.
- `DepopForm` : WOMEN ou MEN (fiche « homme ») puis Jewelry ; Brand « Other » ; Condition d'après l'état Vinted (neuf → Brand new, très bon → Like new, bon → Used - Good, satisfaisant → Used - Fair) ; Type d'après le titre (bracelet, collier ou pendentif, bague, boucles d'oreilles, broche, piercing) ; deux couleurs au plus d'après la couleur et le titre ; trois styles au plus d'après les mots de la fiche ; Occasion « Everyday » ; Age « Modern » ; SKU = code fournisseur du bijou ; prix de la fiche ; prix d'envoi fixé une fois dans l'aide de Depop intégré (vide : non rempli).
- Script : listes ouvertes, libellé saisi, option exacte cliquée (catégorie choisie dans le groupe WOMEN ou MEN), champ déjà rempli gardé, résultat par champ ; jamais « Post » ni « Save as a draft ». Chaque champ est noté au journal du diagnostic.
- Non vérifié : fonctionnement réel des listes de Depop (pas de compte ici) ; le compte rendu dit champ par champ ce qui a échoué.
- Tests : 461 unitaires, 0 échec ; script vérifié par `node --check`.

## 1.77.2 (21 déc 2026) · Stock : une fiche par bijou à l'écran (option A)

- Constaté (capture de Mickaël, 18 h 37) : collier tennis affiché en 12 « Pièce », toutes « Pas de photo », 11 en ligne sur eBay seulement. Ce sont les fiches techniques des pièces ajoutées à l'annonce eBay (le code eBay compte la quantité en fiches) ; la fusion de la 1.77.0 ne touche que les brouillons jamais publiés.
- Choix de Mickaël : A (affichage seulement), la refonte de la quantité eBay (B) reste à décider.
- Carte du bijou : photo prise sur la fiche qui en a ; « Fiche du bijou » pour les fiches réelles ; les fiches en ligne sur eBay seulement regroupées en une ligne « N pièces sur l'annonce eBay » (coût, détail repliable avec numéro et menu). Rien ne change dans les données ni dans eBay.
- Depop intégré : bouton « Remplir » toujours visible ; bêta coupée, il ouvre l'aide.
- Tests : 461 unitaires, 0 échec ; affichage non capturé (données réelles nécessaires).

## 1.80.0 (22 décembre 2026)

- CI : `workflow_dispatch` seul, émulateur sur demande (`emulateur`).
- PR 30 fermée sans fusion (partie de la 1.73.0) ; son idée de sauvegarde avant validation est reprise (`filesDir/avant-validation`, 3 gardées, échec = rien n'est appliqué).
- `AccountingBook` : recettes à la date de libération ou de réception des fonds (la première), achats par commande et fourniture. Règle de date à confirmer. Mode de paiement des achats non saisi.
- Accueil : « À faire » avant le bilan du mois, ligne « Virements à valider ».
- Non vérifié : affichage sur le Pixel, restauration.
- `BackupRestoreTest` (Robolectric) : sauvegarde, perte, restauration à l'identique ; fichier étranger refusé sans rien toucher.

## 1.80.1 (22 décembre 2026)

- Registre des achats : mode de paiement rempli (constante `PURCHASE_PAYMENT`).

## 1.80.2 (22 décembre 2026)

- Pseudo acheteur Vinted rempli depuis la notification « colis en cours d'acheminement » (pseudo en titre + nom de l'article), seulement sans ambiguïté, sans écraser une saisie.
- L'export Vinted ne donne pas l'acheteur : les ventes antérieures aux notifications restent vides.

## 1.81.0 (22 décembre 2026)

- `MarginAudit` : audit par exemplaire, référence et global ; cotisations 12,4 %, impôt 0, seuils du téléphone. Aucun acheteur exporté.
- Données non enregistrées écrites « non connu ». Aucune migration.

## 1.81.1 (22 décembre 2026)

Demande de Mickaël : compléter l'audit sans toucher aux recettes, aux cotisations simulées ni aux seuils eBay. Aucun montant réel ici.
- Emballage : une vente à 0,00 € conclue avant le premier emballage payé est notée « pochette offerte » (coût réel nul, validé). Une vente plus récente sans emballage reste à vérifier.
- Correction de la 1.81.0 : sur une vente eBay, `feesCents` est l'envoi payé par le vendeur (`freeShippingCents`), pas une commission. L'audit le compte en envoi ; le bénéfice ne change pas.
- Écart registre et références ventilé : fournitures, pièces payées jamais reçues, pièces offertes jamais reçues, pièces sans achat, arrondi au centime.
- Coût d'une vente comparé à celui de son lot : écarts signalés, marge au coût des lots donnée à côté, rien n'est corrigé. Une vente ancienne peut garder un coût antérieur à l'import de sa commande et déclencher une fausse alerte sous le plancher.
- Pièces sans fiche : rattachées à leur référence et à leur lot, projetées au prix de la fiche du même bijou. Aucune fiche créée (règle de la 1.77.0).
- Projection : une pièce en ligne sur eBay seulement est calculée au prix eBay, envoi compris. Marge par canal, ventes et annonces.
- Prix pour la cible par référence, au coût déduit et au coût du lot.
- Pourcentage affiché arrondi une seule fois (`Breakdown.percentText`) : 25,647 % donnait « 25,7 % ».
- Seuils eBay lus dans les réglages, jamais écrits.

## 1.82.0 (23 décembre 2026)

Demandes de Mickaël : un seul calcul du bénéfice, compteurs réconciliés, automatismes sous validation ; et message de Centre (ligne d'Étal). Aucun montant réel ici.
- Bénéfice : l'accueil et les widgets ne déduisaient pas les cotisations (ancien réglage à 0), Ventes et l'audit si. `AppSettings.contributionRateBp` est maintenant déduit de `netMargin` ; ancien champ retiré. Fournitures hors colis montrées à part.
- `Figures` : accueil, Ventes, Stock et audit comparés avant affichage et avant export. Écart sur les ventes ou l'argent : bénéfice masqué, exports refusés.
- Colis en route : `Sale.onTheWay` partout ; un colis Vinted déjà payé est arrivé. « Toutes » ne compte plus les ventes annulées.
- Virements : lot ou même montant récent en file manuelle (remplace l'appariement chronologique de la 1.75.4) ; ventes déjà marquées reçues proposées ; « Laisser en attente » sort de « à valider » et n'est plus noté deux fois.
- `WordingCheck` : mentions de matière, de pierre ou de tenue à vérifier ; republication Vinted et remise en ligne eBay retenues jusqu'à validation. Règle des 3 microns : fiche DGCCRF « Étiquetage des bijoux ».
- eBay : le passage quotidien prépare et prévient, rien ne part sans « Valider et lancer » ; seuils d'offre jamais réécrits par une baisse de prix. Ancienneté minimale de 7 jours, non réglable en dessous.
- Emballage prérempli selon l'origine (offerte 0,00 €, achetée à son prix) ; ventes passées intactes.
- Centre : `principal` porte le chiffre d'affaires, `benefice` le seul bénéfice, en euros et en pourcentage ; `donneesDu` (`Freshness`) et `details` ajoutés, contrat toujours en version 1 (docs/publication-centre.md). Empreinte de Centre déjà renseignée depuis la 1.74.1, vérifiée par test ; une empreinte vide refuse désormais tout le monde.
- Aucune migration. Tests : 501 unitaires, 0 échec. Non vérifié : affichage et lecture par Centre sur le Pixel, passage eBay réel.

## 1.83.0 (23 décembre 2026)

- Achats : « justificatif dans Coffre » sur une commande quand Coffre en a un (`CoffreExchange`, docs/echange-coffre.md). Références MANUEL jamais demandées, certificat vérifié, rien d'enregistré. Écrit d'après le message de Coffre transmis par Mickaël ; dépôt Coffre non ouvert.
- Affichage, d'après les captures de la 1.82.0 : vert et orange lisibles sur fond sombre, jours du graphique non coupés, part du bénéfice arrondie au plus proche au lieu d'être tronquée.
- Relecture des PR 32 et 34 (remise en vente après vente), non fusionnées. Décision de Mickaël du 23 décembre : pas de nouvelle annonce ni de nouvelles photos pour chaque exemplaire identique. `ListingHandover` et la reprise des photos restent tels quels ; `NextPiece` prépare déjà la fiche suivante. Points relevés dans ces PR : file aveugle à un exemplaire identique déjà en annonce, second contrôle de texte différent de `WordingCheck`, envoi eBay offert oublié dans le prix.
- `WordingCheck` : « peaux sensibles » ajouté, mention niée (« non résistant à l'eau ») ignorée.
- PR 32, 33 et 34 fermées sans fusion à la demande de Mickaël, branches gardées. Vitrine Facebook et Instagram réécrite sans la file de la 32 : `Showcase` (légende, lien et prix de l'annonce, mentions à vérifier), `ShowcaseStore` (publications dans les réglages, donc dans la sauvegarde), `ShowcasePanel`. Elle ne touche ni aux annonces ni au stock. Une publication reste bonne tant que son annonce vit, même passée à un exemplaire identique ; sinon l'accueil le signale. Aucune publication automatique, aucun identifiant Meta.
- eBay : ajout automatique de l'exemplaire suivant à l'annonce groupée gardé.
- Aucune migration.
- Non vérifié : échange réel avec Coffre sur le Pixel, partage vers Facebook et Instagram, rendu de ces retouches.

## 1.84.0 (23 décembre 2026)

- eBay : le passage quotidien agit de nouveau seul, choix de Mickaël (remplace la validation obligatoire de la 1.82.0). Interrupteur « Lancer sans me demander », activé par défaut ; chaque automatisme garde le sien, désactivé tant qu'il n'est pas choisi.
- Garde-fous sans validation : une baisse ou une offre doit garder la marge plancher du téléphone (`EbayAutopilot.keepsMargin` : achat, envoi offert, emballage, cotisations) ; une mention à vérifier retient la publication et la remise en ligne. Ce qui est retenu est notifié et reste à valider dans Republier › eBay.
- Aucune migration. Non vérifié : passage quotidien réel sur le Pixel.

## 1.85.0 (26 décembre 2026)

- APK livrée en type `release`, non débogable, signée avec la même clé (s'installe par-dessus). `isMinifyEnabled = false` : R8 à essayer plus tard, seul. `scripts/livrer.sh` : tests, compilation des tests instrumentés, APK, contrôle certificat et non-débogable, SHA-256, sans GitHub Actions.
- Interface : Stock ouvre sur la liste (outils en une rangée, bilan replié en quatre nombres), détails de « À faire » en feuille basse, typographie commune à chiffres fixes, `NavigationRail` et contenu borné à 720 dp dès 600 dp (navigateurs intégrés en pleine largeur).
- `collectAsState` remplacé par `collectAsStateWithLifecycle` (48 appels) : plus de collecte écran éteint.
- Android 17 (vérifié sur developer.android.com) : permission réseau local déjà demandée, orientation libre à partir de 600 dp (rail), icônes de widget petites. Android 18 (bêta, API 38 non ciblée) : partages avec `FLAG_GRANT_READ_URI_PERMISSION` explicite à revérifier écran par écran avant de cibler 38, WebView avec `allowContentAccess = true` déjà posé.
- Aucune migration. Non vérifié : installation et rendu sur le Pixel, feuille basse, rail en grand écran.

## 1.95.1 : bordereau eBay et fiches sans achat

- La 1.95.0 ne remplaçait un frais que s'il était nul : les ventes notées au tarif du port gardaient ce montant. Corrigé (`EbayNet`, appliqué aussi avant chaque rapprochement, sans réseau).
- `LinkAudit.costLinks` : fiche avec coût, sans achat, rattachée quand un seul produit a ce coût, une pièce libre et tous les mots du titre. Annulable, le coût est conservé.

## 1.95.0 : net eBay et solde eBay

- Constat : un virement eBay est un retrait du solde, pas le paiement d'une vente ; l'appariement par montant se trompait.
- `EbayNet` : prix = pièce + port payé par l'acheteur (`lineItems.deliveryCost.shippingCost`), frais = bordereau (réglage « coût moyen d'une étiquette », à défaut le port offert). Une seule fois par vente (repères dans la note) ; un prix retouché à la main est conservé.
- `FundsTracking.allocateBalance` : les retraits soldent les ventes eBay de la plus ancienne à la plus récente ; jamais une vente future ni de plus de 60 jours ; le reste non expliqué est signalé. Décision `BALANCE` au journal, annulable ; copie de la base avant application.
- Limite : c'est une convention comptable, eBay ne dit pas quelle vente un retrait contient. Sans coût d'étiquette, les dernières ventes restent en attente.

## 1.94.2
- Au 1er janvier, la carte affichait « sans objet (prix nul) » pour des périodes sans vente et masquait l'année écoulée.

## 1.94.1
- `StockProduct.cover` : photo d'une fiche (vendue ou en ligne d'abord), sinon fournisseur. `createFromKnown` copie aussi une fiche qui n'a que des photos.

## 1.94.0
- `LinkAudit.newLink` : note d'au moins 85 et 20 points d'avance, tous les candidats notés (sinon rien). 6 fiches et 30 produits au plus par passage.
- Annulation : coût remis à zéro, fiche exclue des rattachements automatiques suivants.

## 1.93.0
- Diagnostic du 29 décembre : sur `/customer/order/list`, les commandes s'ouvrent par des boutons « View Order », pas par des liens ; la recherche de liens n'en trouvait qu'un, non reconnu.
- `domain/JewelryPurchase` : liste positive de bijoux (français et anglais), mots écartants en priorité.

## 1.92.2
- La file suivait l'ordre d'arrivée : les favoris du jour passaient après ceux de la semaine. Les créneaux sont maintenant redistribués du plus récent au plus ancien.

## 1.92.1
- Règle : un texte destiné à un client vouvoie ; l'interface d'Étal continue de tutoyer son utilisateur.

## 1.92.0
- Retour du Pixel : des favoris visibles dans Vinted n'arrivent pas dans Activité (cause non établie) et une annonce en ligne porte un titre différent de sa fiche.
- `domain/VintedActivity` lit « X a ajouté ton article Y à ses favoris. Il y a N heures » dans le texte de la page, sans sélecteur DOM. Forme relevée dans l'application Vinted, pas sur vinted.fr.
- `data/VintedTitles` : titre Vinted vers fiche, dans des préférences locales.
- Les conditions de Vinted interdisent les outils automatisés et la collecte : lecture à la demande seulement, aucun envoi.

## 1.91.3

Ligne pour Centre, à sa demande (Centre 0.7.0). Même branche et même PR que la 1.91.0.

- `benefice.estime`, booléen facultatif : `true` si une charge du mois manque ou reste à confirmer, `false` si toutes sont notées, omis si inconnu. Contrat en version 1, texte inchangé (docs/publication-centre.md).
- Vérifié en local : 625 tests, 0 échec. Non vérifié : lecture par Centre sur le Pixel.

## 1.91.2

Audit des écrans après essai sur le Pixel. Même branche et même PR que la 1.91.0.

- Pilote eBay : `EbayAutopilot.paused` dit quel réglage met en pause les baisses et les offres automatiques. Carte avec le champ à remplir dans Republier › eBay et Réglages › eBay, rappel dans Réglages › Argent. La règle ne change pas : sans coût d'étiquette ni livraison offerte, la marge n'est pas vérifiable. Remises en ligne et publications n'en dépendent pas.
- Republier : les cases ne comptaient que les annonces Vinted déjà en ligne, pas la section « À publier ». Case ajoutée, « Trop récents » devient « En attente » (elle comptait aussi les annonces mises à jour sur place). Les annonces repoussées par le plafond du jour n'étaient comptées nulle part : `beyondCap`. `emptyReason` explique une liste vide et donne la date de la prochaine.
- Charges à confirmer : `MarginFacts` signalait toute vente sans emballage noté. Avant le premier emballage payé, les pochettes étaient offertes et 0 € est leur coût réel, règle déjà suivie par `Supplies` et `MarginAudit`. Le nombre est maintenant détaillé par motif.
- Ventes : le chiffre d'affaires compte les ventes conclues dans le mois, au prix de vente ; « Reçu ce mois » compte l'argent arrivé, frais retirés, ventes antérieures comprises. Les deux écrans le disent.
- Accueil : marge « est. » quand une charge manque ; pièces présentes sur plusieurs plateformes et pièces jamais reçues expliquées. Aucun calcul de stock changé, l'accueil et Stock lisent le même `StockBoard`.
- Vérifié en local : 624 tests, 0 échec. Non vérifié : ces écrans avec les données du Pixel.

## 1.91.1

Corrections des offres sur favoris et des charges comptées. Même branche et même PR que la 1.91.0.

- Conversation : `notifications/NoticeLinks.kt` garde en mémoire le `contentIntent` des favoris Vinted (100 au plus) et le rouvre au moment de l'offre, avec le montant à saisir dans « Faire une offre ». Les favoris encore affichés sont relus au démarrage du service. Lien perdu ou périmé : annonce. Deux favoris au même instant : aucun lien gardé.
- Rattachement : `Favorites.onlineArticle` cherche une fiche en ligne reconnue au moins aussi bien que celle notée à la réception. Avant, une fiche plus récente au même titre (brouillon, réservée, vendue) faisait perdre le favori sans trace.
- Journal : tout favori sans offre est noté une fois (`DISCARDED`), sans pseudo. Journal visible en bas de l'écran Offres.
- Emballage prévu : fourniture en stock, sinon 0,09 € par défaut (5,22 € pour 60 pochettes, arrondi au centime). Les ventes enregistrées ne changent pas.
- Port : Vinted toujours 0 € pour le vendeur ; montant réglable pour les autres ; eBay sépare le port facturé (encaissé, soumis aux cotisations) et l'étiquette payée (`EbayShipping`). Étiquette inconnue et port facturé : le pilote eBay ne baisse et n'offre rien seul, et le dit.
- `MarginFacts` : pourcentage « estimé » avant la vente ou s'il manque une charge, absent sans coût d'achat. Appliqué aux offres, aux fiches, aux ventes, au bilan du mois et aux alertes.
- Plancher général vide et aucun minimum sur la fiche : offre bloquée.
- Vérifié en local : 614 tests, 0 échec. Non vérifié : Pixel, destination réelle de la notification Vinted.

## 1.91.0

Offres sur favoris avec garde-fou de marge nette. Branche `feat/1.91-offres-favoris`.

- Base v25, migration automatique 24 vers 25 : tables `favorite_offers` et `diagnostic_logs`, colonne facultative `articles.min_net_bp`.
- Plancher (`OfferGuard.floor`) : plus petit prix, au centime, dont le bénéfice net atteint le minimum voulu. Coût d'achat, emballage, envoi à la charge du vendeur, frais estimés, cotisations et impôt comptés avec `NetMargin`. Minimum de la fiche, sinon plancher général, sinon zéro perte. Le prix plancher saisi sur la fiche reste respecté.
- Sous le plancher : montant ramené au plancher (arrondi à 0,50 € supérieur). Bloqué si le coût est inconnu, si aucun prix ne tient la marge ou si aucune remise n'est possible. Montant recalculé au moment de copier.
- Favoris : lus dans les notifications, un couple acheteur et article ne donne qu'une offre en 14 jours. Pseudo illisible : une seule offre par article sur la même durée. eBay exclu, ses offres passent par l'API.
- File : `HumanScheduler.nextSlot` place chaque offre (plages, gigue, pauses, plafond du jour). Un envoi confirmé compte dans le plafond et repousse les offres en retard. Une notification prévient quand un tour est venu.
- États : PENDING, BLOCKED_MARGIN, SENT_MANUAL, SKIPPED. Aucun envoi par Étal : copie, ouverture de l'annonce ou de l'application, puis confirmation.
- Les anciens messages de favori sans contrôle de marge (notification, Activité, Croissance) passent par le même calcul.
- Journal `diagnostic_logs` : 500 lignes, sans pseudo ni texte de message.
- Vérifié en local : 597 tests, 0 échec, migrations depuis les schémas 21 à 24 réels comprises. Non vérifié : Pixel, texte réel des notifications de favori de Vinted.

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

## 1.85.1 (26 décembre 2026)

- Ventes : les listes des filtres sont calculées dans un `remember` (ventes, virements, doublons, jour).
- Planification, Macros, Optimiseur : plus de lecture de fichier pendant l'affichage. `SmallFiles` écrit un fichier à la fois, dans l'ordre, par remplacement ; l'Optimiseur lançait auparavant des écritures concurrentes à chaque frappe.
- Aucune migration. Non vérifié sur le Pixel.
