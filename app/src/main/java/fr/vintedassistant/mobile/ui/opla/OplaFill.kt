package fr.vintedassistant.mobile.ui.opla

import org.json.JSONObject

/** Compte rendu d'un « Remplir » (bêta d'Opla intégré), affiché sous la barre. */
internal object OplaFill {
    private val NAMES = linkedMapOf("title" to "titre", "description" to "description", "price" to "prix")

    /** Photos : [staged] préparées, [dropped] réponse du dépôt (« 3 », « absent »…), [shown] aperçus visibles ensuite. */
    fun photos(staged: Int, dropped: String?, shown: Int): String = when {
        staged == 0 -> "photos illisibles"
        shown >= staged -> if (staged == 1) "1 photo" else "$staged photos"
        dropped?.toIntOrNull() != null -> "photos envoyées ($dropped), vérifie qu'elles s'affichent"
        else -> "photos non déposées (touche l'ajout de photos dans Opla)"
    }

    /** [r] : réponse du script de remplissage (null si la page n'a pas répondu). */
    fun summary(photoParts: List<String>, r: JSONObject?, price: String): String {
        if (r == null) return "Remplissage impossible sur cette page."
        fun state(key: String) = r.optString(key)
        val filled = NAMES.filterKeys { state(it) == "filled" }.map { (key, name) ->
            when {
                key == "price" -> "prix $price"
                r.has(key + "Cut") -> "$name (coupé à ${r.optInt(key + "Cut")} caractères)"
                else -> name
            }
        }
        val kept = NAMES.filterKeys { state(it) == "kept" }.values
        val missing = NAMES.filterKeys { state(it) == "missing" }.values
        if (photoParts.isEmpty() && filled.isEmpty() && kept.isEmpty()) {
            return "Aucun champ de vente reconnu sur cette page. Touche « Vendre », puis « Remplir ». " +
                "Si le formulaire est bien affiché, touche « Relevé » et envoie-le-moi."
        }
        val out = mutableListOf<String>()
        (photoParts + filled).takeIf { it.isNotEmpty() }?.let { out += "Rempli : " + it.joinToString(", ") + "." }
        kept.takeIf { it.isNotEmpty() }?.let { out += "Déjà rempli, pas touché : " + it.joinToString(", ") + "." }
        missing.takeIf { it.isNotEmpty() }?.let {
            out += "Pas trouvé ici : " + it.joinToString(", ") + " (à l'étape suivante, « Remplir » encore ; sinon les boutons de copie)."
        }
        out += "Vérifie, complète catégorie et état, puis publie dans Opla."
        return out.joinToString(" ")
    }
}
