package fr.vintedassistant.mobile.domain

import org.junit.Assert.assertTrue
import org.junit.Test

/** Tout texte destiné à un client vouvoie. */
class BuyerVouvoiementTest {
    private val tu = Regex("(?i)(?<![\\p{L}])(tu|te|toi|ton|ta|tes|t['’]|dis-moi|écris-moi|n'hésite pas)(?![\\p{L}])")
    private val bijou = Article(id = 1, createdAt = 1, title = "Jonc martelé", priceCents = 1_000, costCents = 100, size = "M", condition = "Neuf", status = ArticleStatus.ONLINE)

    @Test fun `messages et annonces vouvoient`() {
        val texts = listOf(
            ReplyTemplates.favoriteMessage(bijou, 900), ReplyTemplates.favoriteMessage(bijou, null),
            ReplyTemplates.reply("dispo ? quelle taille, état, photos, envoi, prix ?", bijou),
            ReplyTemplates.reply("quelle taille ?", bijou.copy(size = "")),
            Negotiator.advise(1_000, 800, 900).messageToBuyer, Negotiator.advise(1_000, 800, 500).messageToBuyer,
            ListingTemplates.draft(bijou).description,
        )
        texts.forEach { assertTrue(it, !tu.containsMatchIn(it)) }
    }
}
