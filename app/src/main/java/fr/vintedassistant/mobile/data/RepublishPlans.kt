package fr.vintedassistant.mobile.data

import fr.vintedassistant.mobile.domain.ListingHygiene
import fr.vintedassistant.mobile.domain.RepublishPlan
import fr.vintedassistant.mobile.domain.RepublishPlanner
import fr.vintedassistant.mobile.domain.StockLedger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf

/** Plan de republication, calculé de la même façon pour l'écran, le rappel et le point du matin. */
class RepublishPlans(private val articles: ArticleRepository, private val purchases: PurchaseRepository, private val settings: SettingsStore) {
    fun observe(clock: Flow<Long>): Flow<RepublishPlan> = combine(
        combine(articles.articles, purchases.orders, articles.renewals) { a, o, r -> a to ListingHygiene.keys(a, StockLedger.build(o, a), r) },
        combine(articles.republishedTimestamps, articles.listingActions, ::Pair),
        settings.settings, clock, articles.platformListings,
    ) { (all, keys), (republished, events), s, now, listings ->
        RepublishPlanner.plan(all, republished, s.republish, now, listings = listings, advise = { a ->
            ListingHygiene.advise(a, keys, events, s.republishMinAgeDays, s.stagnantDays, s.priceDropPercent, now)
        })
    }

    suspend fun current(now: Long = System.currentTimeMillis()): RepublishPlan = observe(flowOf(now)).first()
}
