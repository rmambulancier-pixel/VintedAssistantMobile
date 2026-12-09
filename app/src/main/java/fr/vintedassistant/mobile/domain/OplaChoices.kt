package fr.vintedassistant.mobile.domain

/**
 * Choix à faire dans les menus du formulaire de vente d'Opla pour une fiche (bêta « Remplir ») : chemin de catégorie,
 * état, marque, mode de remise, poids du colis. Chaque choix est une liste de motifs essayés dans l'ordre sur le texte
 * des options (début du texte, sans tenir compte des majuscules). Arborescence relevée dans l'appli Opla le
 * 9 décembre : Femmes ou Hommes > Accessoires > Bijoux > Bracelets, Colliers…
 */
object OplaChoices {
    data class Picker(
        /** Libellé du menu dans le formulaire (« Catégorie », « État »…). */
        val label: String,
        /** Pour chaque niveau, motifs essayés dans l'ordre. */
        val levels: List<List<String>>,
        /** Faute de motif reconnu au dernier niveau, prendre la première option (poids du colis : la plus légère). */
        val firstIfNone: Boolean = false,
        /** Menu facultatif (Couleur, Matière, apparus après la catégorie) : non trouvé, il est laissé sans le signaler. */
        val optional: Boolean = false,
    )

    /** Couleur : celle de la fiche, sinon la première couleur citée dans le titre. */
    fun colors(article: Article): List<String> {
        val known = listOf("rouge", "noir", "blanc", "dor", "argent", "rose", "bleu", "vert", "jaune", "violet", "marron", "gris", "beige", "multicolore", "orange", "turquoise", "bordeaux")
        val fromFiche = norm(article.color).split(Regex("[,/;]| et ")).map { it.trim() }.filter { it.isNotBlank() }
        val fromTitle = known.filter { Regex("\\b$it").containsMatchIn(norm(article.title)) }
        return (fromFiche + fromTitle).distinct().map { c ->
            when {
                c.startsWith("dor") -> "^(dor[ée]|or)"
                c.startsWith("argent") -> "^argent"
                else -> "^" + jsEscape(c.take(5))
            }
        }.distinct()
    }

    /** Matière d'après le titre et la description, motifs du plus précis au plus général. */
    fun materials(article: Article): List<String> {
        val t = norm(article.title + " " + article.description)
        return buildList {
            if (t.contains("acier")) add("^acier")
            if (Regex("argent 925|argent massif|argent sterling").containsMatchIn(t)) add("^argent")
            if (Regex("plaque or|plaquee or|plaque argent").containsMatchIn(t)) { add("^plaqu"); add("^m[ée]tal") }
            if (Regex("\\bor (14|18)k|\\bor massif").containsMatchIn(t)) add("^or\\b")
            if (Regex("cordon|tresse|corde|fil ").containsMatchIn(t)) { add("^coton"); add("^corde"); add("^tissu") }
            if (t.contains("cuir")) add("^cuir")
            if (t.contains("perle")) add("^perle")
            if (Regex("zircon|strass|cristal").containsMatchIn(t)) add("^(zircon|strass|cristal)")
        }.distinct()
    }

    private fun norm(s: String) = s.lowercase()
        .replace('é', 'e').replace('è', 'e').replace('ê', 'e').replace('à', 'a').replace('ç', 'c')

    /** Dernier niveau de catégorie, d'après la catégorie de la fiche puis le titre. */
    fun leaf(article: Article): String {
        val t = norm(article.category + " " + article.title)
        return when {
            Regex("cheville").containsMatchIn(t) -> "Bracelets de cheville"
            Regex("boucles? d.oreilles?|creoles?|puces? d.oreilles?").containsMatchIn(t) -> "Boucles d'oreilles"
            Regex("parure|ensemble de bijoux|coffret").containsMatchIn(t) -> "Ensembles de bijoux"
            Regex("\\bbagues?\\b|chevaliere|alliance").containsMatchIn(t) -> "Bagues"
            Regex("bracelet|jonc|gourmette").containsMatchIn(t) -> "Bracelets"
            Regex("collier|chaine|sautoir|ras de cou").containsMatchIn(t) -> "Colliers"
            Regex("pendentif|breloque|charm").containsMatchIn(t) -> "Breloques et pendentifs"
            Regex("broche").containsMatchIn(t) -> "Broches"
            Regex("piercing|bijou de corps").containsMatchIn(t) -> "Bijoux de corps"
            else -> "Autres bijoux"
        }
    }

    fun gender(article: Article): String = if (norm(article.category).contains("homme")) "Hommes" else "Femmes"

    /** Échappement compris par JavaScript (pas de \\Q…\\E, que JavaScript ne connaît pas). */
    fun jsEscape(s: String): String = s.replace(Regex("[.*+?^\${}()|\\[\\]\\\\/]")) { "\\" + it.value }

    private fun exact(s: String) = "^" + jsEscape(s) + "$"

    fun pickers(article: Article): List<Picker> {
        val condition = norm(article.condition)
        val conditionLevel = buildList {
            when {
                condition.contains("avec etiquette") -> add("^neuf avec [ée]tiquette")
                condition.contains("sans etiquette") -> add("^neuf sans [ée]tiquette")
                condition.contains("tres bon") -> add("^tr[èe]s bon [ée]tat")
                condition.contains("bon etat") -> add("^bon [ée]tat")
                condition.contains("satisfaisant") -> add("^satisfaisant")
            }
            add("^neuf sans [ée]tiquette"); add("^neuf")
        }
        val brand = article.brand.trim()
        return listOf(
            Picker("Catégorie", listOf(listOf(exact(gender(article))), listOf(exact("Accessoires")), listOf(exact("Bijoux")), listOf(exact(leaf(article)), exact("Autres bijoux")))),
            Picker("Couleur", listOf(colors(article)), optional = true),
            Picker("Matière", listOf(materials(article)), optional = true),
            Picker("État", listOf(conditionLevel.distinct())),
            Picker("Marque", listOf(listOfNotNull(brand.takeIf { it.isNotBlank() }?.let { "^" + jsEscape(it) }, "^sans marque", "^aucune marque", "^autres? marques?$", "^autre$"))),
            Picker("Mode de remise", listOf(listOf("^envoi", "^livraison", "^par colis", "^exp[ée]dition", "^colis"))),
            Picker("Poids du colis", listOf(listOf("^petit", "moins de 250", "jusqu.?[aà] 250", "moins de 500", "jusqu.?[aà] 500", "< ?500", "^0 ?[-–]")), firstIfNone = true),
        )
    }
}
