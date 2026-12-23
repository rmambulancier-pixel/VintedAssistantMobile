package fr.vintedassistant.mobile.domain

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * Livre des recettes et registre des achats, tirés des ventes, commandes et fournitures saisies. C'est un export
 * de travail, pas un logiciel de comptabilité certifié : rien n'y est inventé, ce qui manque reste vide.
 */
object AccountingBook {
    /** Tous les achats sont payés ainsi (indiqué le 22 décembre 2026). */
    const val PURCHASE_PAYMENT = "Carte bancaire en ligne"

    data class Receipt(
        val date: LocalDate, val reference: String, val client: String, val nature: String,
        val amountCents: Long, val payment: String, val released: LocalDate?, val received: LocalDate?,
    )
    data class Purchase(val date: LocalDate, val supplier: String, val reference: String, val nature: String, val amountCents: Long)
    data class Book(
        val year: Int,
        val receipts: List<Receipt>,
        val purchases: List<Purchase>,
        /** Ventes de l'année dont l'argent n'est pas encore constaté : hors du livre. */
        val pending: List<Sale>,
        /** Ventes sans date connue : impossibles à classer. */
        val undated: Int,
    ) {
        val receiptsCents: Long get() = receipts.sumOf { it.amountCents }
        val purchasesCents: Long get() = purchases.sumOf { it.amountCents }
    }

    fun build(
        year: Int, sales: List<Sale>, orders: List<PurchaseOrder>, supplies: List<Supply>,
        zone: ZoneId = ZoneId.systemDefault(),
    ): Book {
        fun day(ms: Long) = Instant.ofEpochMilli(ms).atZone(zone).toLocalDate()
        /** Encaissement : fonds libérés ou virement reçu (le premier) ; en main propre, le jour de la vente. */
        fun cashed(s: Sale): LocalDate? =
            listOfNotNull(s.fundsReleasedAt, s.payoutReceivedAt).minOrNull()?.let(::day)
                ?: if (SalePlatform.of(s.platform).let { it == SalePlatform.DIRECT || it == SalePlatform.OTHER } && s.dateKnown && s.counted) day(s.soldAt) else null

        val receipts = mutableListOf<Receipt>()
        val pending = mutableListOf<Sale>()
        var undated = 0
        for (s in sales) {
            val date = cashed(s)
            if (date == null) {
                if (!s.counted) continue
                if (!s.dateKnown) undated++ else if (day(s.soldAt).year == year) pending += s
                continue
            }
            // Vente annulée avant tout remboursement daté : l'argent n'est pas resté, elle n'entre pas.
            if (!s.counted && s.refundedAt == null) continue
            fun line(d: LocalDate, cents: Long, nature: String) = Receipt(
                d, "V${s.id}", s.buyer, nature, cents, s.paymentLabel,
                s.fundsReleasedAt?.let(::day), s.payoutReceivedAt?.let(::day),
            )
            if (date.year == year) receipts += line(date, s.salePriceCents, s.title)
            s.refundedAt?.let(::day)?.takeIf { it.year == year }?.let { receipts += line(it, -s.salePriceCents, "Remboursement : ${s.title}") }
        }
        val goods = orders.map {
            Purchase(day(it.orderedAt), it.supplier, it.orderRef, "Marchandises (${it.items.sumOf { i -> i.quantity }} pièces)", it.totalCents)
        }
        val others = supplies.filter { !it.offered }.map { Purchase(day(it.boughtAt), it.supplier, "F${it.id}", "${it.kind.label} : ${it.label}", it.amountCents) }
        return Book(
            year,
            receipts.sortedWith(compareBy({ it.date }, { it.reference })),
            (goods + others).filter { it.date.year == year }.sortedWith(compareBy({ it.date }, { it.reference })),
            pending.sortedBy { it.soldAt },
            undated,
        )
    }

    private val FR = DateTimeFormatter.ofPattern("dd/MM/yyyy")
    private fun d(date: LocalDate?) = date?.format(FR).orEmpty()

    private fun euros(cents: Long): String {
        val a = kotlin.math.abs(cents)
        return (if (cents < 0) "-" else "") + "${a / 100},${(a % 100).toString().padStart(2, '0')}"
    }

    /** Texte d'une cellule : jamais pris pour une formule par le tableur, guillemets doublés. */
    private fun cell(text: String): String {
        val t = text.replace('\n', ' ').replace('\r', ' ')
        val safe = if (t.firstOrNull() in listOf('=', '+', '-', '@', '\t')) "'$t" else t
        return "\"${safe.replace("\"", "\"\"")}\""
    }

    private fun csv(header: String, rows: List<String>) = "\uFEFF" + (listOf(header) + rows).joinToString("\r\n") + "\r\n"

    fun receiptsCsv(b: Book): String = csv(
        "Date d'encaissement;Référence;Client;Nature;Montant;Mode de paiement;Fonds libérés le;Virement reçu le",
        b.receipts.map {
            listOf(d(it.date), it.reference, cell(it.client), cell(it.nature), euros(it.amountCents), cell(it.payment), d(it.released), d(it.received))
                .joinToString(";")
        } + "Total;;;;${euros(b.receiptsCents)};;;",
    )

    fun purchasesCsv(b: Book): String = csv(
        "Date;Fournisseur;Référence de la pièce;Nature;Montant;Mode de paiement",
        b.purchases.map { listOf(d(it.date), cell(it.supplier), cell(it.reference), cell(it.nature), euros(it.amountCents), cell(PURCHASE_PAYMENT)).joinToString(";") }
            + "Total;;;;${euros(b.purchasesCents)};",
    )

    fun notes(b: Book): String = buildString {
        appendLine("Livres ${b.year}, export d'Étal à vérifier avant usage.")
        appendLine("Recettes : ${b.receipts.size} ligne(s), ${euros(b.receiptsCents)} €.")
        appendLine("Achats : ${b.purchases.size} ligne(s), ${euros(b.purchasesCents)} €.")
        appendLine("Montant d'une recette : prix de vente, frais de plateforme non déduits.")
        appendLine("Date d'encaissement retenue : fonds libérés ou virement reçu, le premier des deux. Règle à confirmer avec l'URSSAF ou ton comptable.")
        appendLine("Mode de paiement des achats : $PURCHASE_PAYMENT, mode habituel déclaré par Mickael.")
        if (b.pending.isNotEmpty()) appendLine("Hors livre, argent non constaté : ${b.pending.size} vente(s), ${euros(b.pending.sumOf { it.salePriceCents })} € (${b.pending.joinToString { "V${it.id}" }}).")
        if (b.undated > 0) appendLine("Hors livre, date de vente inconnue : ${b.undated} vente(s).")
    }
}
