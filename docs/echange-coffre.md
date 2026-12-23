# Justificatifs dans Coffre

Étal demande à Coffre (2.1.0 et plus) si un justificatif existe pour une commande fournisseur. Échange local, sans
internet, actif seulement si le lien Étal est activé dans Coffre. Contrat d'origine : `docs/echange-applications.md` du
dépôt Coffre. Code : `exchange/CoffreExchange.kt`.

- Adresse : `content://fr.coffre.app.echange/justificatif?ref=…`, une ligne, une colonne `json` :
  `{"version":1,"genere":"…","ref":"PO-2411-778899","trouve":true,"nombre":1}` (référence inventée).
- Étal n'envoie que la référence : six caractères au moins, dont un chiffre. Ses références « MANUEL-… » ne partent jamais.
- Étal ne reçoit ni document ni titre et n'enregistre pas la réponse.
- Avant toute question : paquet `fr.coffre.app`, certificat SHA-256
  `2C43DE4BA441EBEF96C6F1A0510B83CB6B49C9B6E06A696D179991DB99402A9F`, adresse bien tenue par ce paquet.
- Lecture hors du fil principal, à l'ouverture des achats et à chaque retour sur l'écran.
- Trouvé : « justificatif dans Coffre » sur la commande. Non trouvé, Coffre absent ou muet : rien n'est affiché.
- `SecurityException` : « Lien avec Coffre coupé. Il s'active dans Coffre. », une fois, et les autres commandes ne sont pas demandées.
