# Matrice de faisabilité (Étal 1.49.0, 9 décembre 2026)

Légende du statut : **API** (interface officielle), **Local** (sur le téléphone, avec validation humaine), **Assisté** (Étal prépare, l'utilisateur agit en un geste), **Incertain**, **Exclu** (refusé par la plateforme ou contournement d'une protection).
Légende de la preuve : **V** constat vérifié (relevé, réponse de la plateforme, usage réel), **T** preuve par test (unitaire ou émulateur), **H** hypothèse technique.

## Vinted

| Fonction | Statut | Preuve | Notes |
|---|---|---|---|
| Catalogue, stock, marges, ventes, expéditions | Local | T, V | Base Room, 271 tests unitaires, 47 sur émulateur. |
| Import de l'historique (export RGPD Vinted) | Local | V | ZIP demandé par l'utilisateur sur vinted.fr. |
| Ventes, favoris, messages repérés par les notifications | Local | V | Lecture des notifications autorisée par l'utilisateur. |
| Remplissage d'annonce dans Vinted intégré | Assisté (bêta) | V | Risque accepté par l'utilisateur ; publication toujours par l'utilisateur. Section 6 des conditions de Vinted : outils non autorisés interdits. |
| Republication en série (Vinted intégré) | Assisté (bêta) | V | Chaque publication et suppression validée par l'utilisateur. |
| Republication automatique écran verrouillé | Exclu | H | Pas d'API publique ; automatiser l'appli ou le site sans l'utilisateur = robot interdit, et Android 17 limite l'arrière-plan. Remplacé par rappels planifiés + série assistée. |
| Offres automatiques aux favoris | Exclu | H | Pas d'API ; envoi par robot = spam au sens de Vinted. Étal prépare l'offre, vérifie la marge et cadence la file (1.91.0) ; l'utilisateur l'envoie. |
| Réponses automatiques aux messages | Assisté | V | Réponses préparées, copie et ouverture de Vinted ; rien n'est envoyé par Étal. |
| Veille de prix concurrents | Incertain | H | Pas d'API ; lecture répétée des pages = collecte automatisée. Aide au prix à partir des ventes de l'utilisateur à la place. |

## Opla

| Fonction | Statut | Preuve | Notes |
|---|---|---|---|
| Site Opla dans Étal, photos de la fiche, copie des textes | Assisté | V | Opla intégré 1.45.0. |
| Remplissage par script (« Remplir ») | Exclu | V | 9 décembre : `POST /api/public/me/articles` → 403, « envoyée par un outil automatique (article 17) ». Bêta arrêtée en 1.48.2. |
| Détection d'extensions d'outils de vente | — | V | La page de vente cherche des extensions Chrome (dont « stoflow-api-bridge »). |
| Choix de catégorie dans la WebView | Incertain | V | Fenêtre de choix à hauteur nulle ; correction d'affichage en pixels livrée, efficacité à confirmer à la main. |
| Stock de grossiste | Incertain | V | Article 4 des conditions : bijoux achetés en gros interdits ; réponse d'Opla attendue. |

## eBay

| Fonction | Statut | Preuve | Notes |
|---|---|---|---|
| Commandes, annonces, quantités, prix | API | V | API officielles (Fulfillment, Inventory), clés dans le coffre chiffré. |
| Pilote automatique (offres, baisses, remises en ligne) | API | V, T | Activé par l'utilisateur ; cadencé depuis 1.49.0 (plages, plafond, pause après erreur, Retry-After). |

## Android 17

| Fonction | Statut | Preuve | Notes |
|---|---|---|---|
| Tâches de fond (WorkManager) | Local | V | Exécution différée possible ; pas de garantie d'heure exacte. |
| Cadencement (HumanScheduler) | Local | T | Plages avec passage de minuit, plafonds et remise à zéro, backoff 15 s → 15 min ± 25 %, Retry-After, gigue et pauses longues : `HumanSchedulerTest`. |
| Suivi des erreurs, arrêts anormaux (ApplicationExitInfo) | Local | T | 1.47.0. |
| Service d'accessibilité | Exclu pour cliquer sur Vinted ou Opla ; possible pour l'aide (lecture) | H | Les clics à la place de l'utilisateur relèvent des robots interdits par les deux plateformes. |

## Ce que le cadencement fait et ne fait pas

- Fait : limiter Étal à des plages horaires, des plafonds par jour, des délais variables et des pauses après erreur ; respecter les limites annoncées par les plateformes (429, Retry-After).
- Ne fait pas : déguiser un envoi automatique en geste humain pour passer une détection. Un refus (403, défi anti-robot) arrête l'action et bascule en mode assisté.
