package fr.vintedassistant.mobile.data

import android.content.SharedPreferences
import fr.vintedassistant.mobile.domain.DashboardSettings
import fr.vintedassistant.mobile.domain.RepublishPlanner
import fr.vintedassistant.mobile.domain.RepublishSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val republishMinAgeDays: Int = 7,
    val republishMaxPerDay: Int = 10,
    val reminderEnabled: Boolean = false,
    val reminderHour: Int = 19,
    val stagnantDays: Int = 21,
    val priceDropPercent: Int = 10,
    val aiEnabled: Boolean = true,
    /** Bêta « Vinted intégré » : avertissement lu et accepté. */
    val betaVintedAccepted: Boolean = false,
    /** Présentation d'« Opla intégré » déjà lue (revue une fois en 1.46.0 pour la bêta « Remplir »). */
    val oplaIntroSeen: Boolean = false,
    /** Bêta « Remplir » d'Opla intégré acceptée, risque expliqué (conditions d'Opla, article 17). */
    val betaOplaAccepted: Boolean = false,
    /** Bêta « Remplir » de Depop intégré, activée par l'utilisateur après l'avertissement sur les conditions de Depop. */
    val betaDepopAccepted: Boolean = false,
    /** Type de compte Vinted déclaré par l'utilisateur ([fr.vintedassistant.mobile.domain.ListingHygiene.Account]). */
    val vintedAccount: Int = 0,
    /** Offres sur favoris : frais de plateforme estimés (points de base du prix) et envoi à la charge du vendeur, en centimes. */
    val offerFeeBp: Int = 0,
    val offerShippingCents: Long = 0,
    /** Emballage d'une vente à venir quand aucune fourniture n'est en stock. */
    val packagingDefaultCents: Long = 9,
    /** Poids moyen d'un colis fermé, en grammes ; 0 : non pesé. */
    val packedWeightGrams: Int = 0,
    /** eBay : port facturé à l'acheteur, et coût moyen d'une étiquette (0 : à renseigner). */
    val ebayChargedCents: Long = 350,
    val ebayLabelCents: Long = 0,
    /** Objectif de chiffre d'affaires mensuel en euros, 0 : pas d'objectif. */
    val monthlyGoalEuros: Int = 0,
    /** Point du matin (vers 9 h) et bilan du dimanche. */
    val briefEnabled: Boolean = true,
    /** Apparence : 0 suit le téléphone, 1 clair, 2 sombre. */
    val themeMode: Int = 0,
    /** Couleurs tirées du fond d'écran (Android 12 et plus) à la place de la palette Étal. */
    val dynamicColor: Boolean = false,
    /** Majoration du prix de référence par plateforme (issue #5) : « Vinted=0;eBay=12 », 0 % par défaut. */
    val platformMarkups: String = "",
    /** Bénéfice net (Coffre#25) : ACRE la première année, cotisations 9,3 % au lieu de 12,4 %. */
    val netAcre: Boolean = false,
    /** Bénéfice net : impôt en points de base du chiffre d'affaires, 0 par défaut (aucun versement libératoire). */
    val netTaxRateBp: Int = 0,
    /** Seuils du bénéfice net et estimation d'impôt : saisis sur le téléphone ; valeurs de départ hors dépôt (local.properties). */
    val netFloorBp: Int = fr.vintedassistant.mobile.BuildConfig.NET_FLOOR_BP,
    val netTargetBp: Int = fr.vintedassistant.mobile.BuildConfig.NET_TARGET_BP,
    val netTaxFreeCents: Long = fr.vintedassistant.mobile.BuildConfig.NET_TAX_FREE_CENTS,
) {
    val netMargin get() = fr.vintedassistant.mobile.domain.NetMargin.Params(
        acre = netAcre, taxRateBp = netTaxRateBp, floorBp = netFloorBp, targetBp = netTargetBp, taxFreeRevenueEstimateCents = netTaxFreeCents,
    )

    /** Prélèvements retirés de chaque vente, partout les mêmes (accueil, Ventes, widgets, exports) : cotisations et impôt du bénéfice net. */
    val contributionRateBp: Int get() = netMargin.effectiveContributionBp + netMargin.effectiveTaxBp

    val markups get() = fr.vintedassistant.mobile.domain.ParentModels.parseMarkups(platformMarkups)

    val republish get() = RepublishSettings(republishMinAgeDays, republishMaxPerDay)
    val dashboard get() = DashboardSettings(contributionRateBp, stagnantDays, priceDropPercent)

    /** Bornes de sécurité, appliquées à chaque enregistrement. */
    fun sanitized() = copy(
        republishMinAgeDays = republishMinAgeDays.coerceIn(RepublishPlanner.MIN_AGE_DAYS, 90),
        republishMaxPerDay = republishMaxPerDay.coerceIn(1, 100),
        reminderHour = reminderHour.coerceIn(0, 23),
        stagnantDays = stagnantDays.coerceIn(1, 365),
        priceDropPercent = priceDropPercent.coerceIn(0, 50),
        monthlyGoalEuros = monthlyGoalEuros.coerceIn(0, 100_000),
        themeMode = themeMode.coerceIn(0, 2),
        vintedAccount = vintedAccount.coerceIn(0, 2),
        offerFeeBp = offerFeeBp.coerceIn(0, 5_000),
        offerShippingCents = offerShippingCents.coerceIn(0, 10_000L),
        packagingDefaultCents = packagingDefaultCents.coerceIn(0, 10_000L),
        packedWeightGrams = packedWeightGrams.coerceIn(0, 30_000),
        ebayChargedCents = ebayChargedCents.coerceIn(0, 10_000L),
        ebayLabelCents = ebayLabelCents.coerceIn(0, 10_000L),
        platformMarkups = fr.vintedassistant.mobile.domain.ParentModels.formatMarkups(markups),
        netTaxRateBp = netTaxRateBp.coerceIn(0, 10_000),
        netFloorBp = netFloorBp.coerceIn(0, 10_000),
        netTargetBp = netTargetBp.coerceIn(0, 10_000).coerceAtLeast(netFloorBp.coerceIn(0, 10_000)),
        netTaxFreeCents = netTaxFreeCents.coerceIn(0, 100_000_000L),
    )
}

/** Réglages stockés localement. Une seule instance dans l'application. */
class SettingsStore(private val prefs: SharedPreferences) {
    private val state = MutableStateFlow(read())
    val settings: StateFlow<AppSettings> = state.asStateFlow()

    fun current(): AppSettings = state.value

    fun update(transform: (AppSettings) -> AppSettings) {
        val next = transform(state.value).sanitized()
        prefs.edit()
            .putInt(K_MIN_AGE, next.republishMinAgeDays)
            .putInt(K_MAX_DAY, next.republishMaxPerDay)
            .putBoolean(K_REMINDER, next.reminderEnabled)
            .putInt(K_HOUR, next.reminderHour)
            .putInt(K_STAGNANT, next.stagnantDays)
            .putInt(K_DROP, next.priceDropPercent)
            .putBoolean(K_AI, next.aiEnabled)
            .putBoolean(K_BETA, next.betaVintedAccepted)
            .putBoolean(K_OPLA_INTRO, next.oplaIntroSeen)
            .putBoolean(K_BETA_OPLA, next.betaOplaAccepted)
            .putBoolean(K_BETA_DEPOP, next.betaDepopAccepted)
            .putInt(K_GOAL, next.monthlyGoalEuros)
            .putBoolean(K_BRIEF, next.briefEnabled)
            .putInt(K_THEME, next.themeMode)
            .putInt(K_ACCOUNT, next.vintedAccount)
            .putInt(K_OFFER_FEE, next.offerFeeBp)
            .putLong(K_OFFER_SHIPPING, next.offerShippingCents)
            .putLong(K_PACKAGING, next.packagingDefaultCents)
            .putInt(K_PACKED_WEIGHT, next.packedWeightGrams)
            .putLong(K_EBAY_CHARGED, next.ebayChargedCents)
            .putLong(K_EBAY_LABEL, next.ebayLabelCents)
            .putBoolean(K_DYNAMIC, next.dynamicColor)
            .putString(K_MARKUPS, next.platformMarkups)
            .putBoolean(K_NET_ACRE, next.netAcre)
            .putInt(K_NET_TAX, next.netTaxRateBp)
            .putInt(K_NET_FLOOR, next.netFloorBp)
            .putInt(K_NET_TARGET, next.netTargetBp)
            .putLong(K_NET_TAXFREE, next.netTaxFreeCents)
            .apply()
        state.value = next
    }

    private fun read(): AppSettings {
        val d = AppSettings()
        return AppSettings(
            republishMinAgeDays = prefs.getInt(K_MIN_AGE, d.republishMinAgeDays).coerceAtLeast(RepublishPlanner.MIN_AGE_DAYS),
            republishMaxPerDay = prefs.getInt(K_MAX_DAY, d.republishMaxPerDay),
            reminderEnabled = prefs.getBoolean(K_REMINDER, d.reminderEnabled),
            reminderHour = prefs.getInt(K_HOUR, d.reminderHour),
            stagnantDays = prefs.getInt(K_STAGNANT, d.stagnantDays),
            priceDropPercent = prefs.getInt(K_DROP, d.priceDropPercent),
            aiEnabled = prefs.getBoolean(K_AI, d.aiEnabled),
            betaVintedAccepted = prefs.getBoolean(K_BETA, d.betaVintedAccepted),
            oplaIntroSeen = prefs.getBoolean(K_OPLA_INTRO, d.oplaIntroSeen),
            betaOplaAccepted = prefs.getBoolean(K_BETA_OPLA, d.betaOplaAccepted),
            betaDepopAccepted = prefs.getBoolean(K_BETA_DEPOP, d.betaDepopAccepted),
            monthlyGoalEuros = prefs.getInt(K_GOAL, d.monthlyGoalEuros),
            briefEnabled = prefs.getBoolean(K_BRIEF, d.briefEnabled),
            themeMode = prefs.getInt(K_THEME, d.themeMode),
            vintedAccount = prefs.getInt(K_ACCOUNT, d.vintedAccount),
            offerFeeBp = prefs.getInt(K_OFFER_FEE, d.offerFeeBp),
            offerShippingCents = prefs.getLong(K_OFFER_SHIPPING, d.offerShippingCents),
            packagingDefaultCents = prefs.getLong(K_PACKAGING, d.packagingDefaultCents),
            packedWeightGrams = prefs.getInt(K_PACKED_WEIGHT, d.packedWeightGrams),
            ebayChargedCents = prefs.getLong(K_EBAY_CHARGED, d.ebayChargedCents),
            ebayLabelCents = prefs.getLong(K_EBAY_LABEL, d.ebayLabelCents),
            dynamicColor = prefs.getBoolean(K_DYNAMIC, d.dynamicColor),
            platformMarkups = prefs.getString(K_MARKUPS, d.platformMarkups) ?: d.platformMarkups,
            netAcre = prefs.getBoolean(K_NET_ACRE, d.netAcre),
            netTaxRateBp = prefs.getInt(K_NET_TAX, d.netTaxRateBp),
            netFloorBp = prefs.getInt(K_NET_FLOOR, d.netFloorBp),
            netTargetBp = prefs.getInt(K_NET_TARGET, d.netTargetBp),
            netTaxFreeCents = prefs.getLong(K_NET_TAXFREE, d.netTaxFreeCents),
        ).sanitized().also { r ->
            // Seuils de départ (APK construit avec local.properties) gardés sur le téléphone : ils survivent à une APK
            // construite sans eux.
            if (!prefs.contains(K_NET_FLOOR) && (r.netFloorBp > 0 || r.netTargetBp > 0 || r.netTaxFreeCents > 0)) {
                prefs.edit().putInt(K_NET_FLOOR, r.netFloorBp).putInt(K_NET_TARGET, r.netTargetBp).putLong(K_NET_TAXFREE, r.netTaxFreeCents).apply()
            }
        }
    }

    companion object {
        const val PREFS_NAME = "settings"
        private const val K_MIN_AGE = "republish_min_age_days"
        private const val K_MAX_DAY = "republish_max_per_day"
        private const val K_REMINDER = "reminder_enabled"
        private const val K_HOUR = "reminder_hour"
        private const val K_STAGNANT = "stagnant_days"
        private const val K_DROP = "price_drop_percent"
        private const val K_AI = "ai_enabled"
        private const val K_BETA = "beta_vinted_accepted"
        private const val K_OPLA_INTRO = "opla_intro_seen_3"
        private const val K_BETA_OPLA = "beta_opla_accepted"
        private const val K_BETA_DEPOP = "beta_depop_accepted"
        private const val K_GOAL = "monthly_goal_euros"
        private const val K_BRIEF = "brief_enabled"
        private const val K_THEME = "theme_mode"
        private const val K_ACCOUNT = "vinted_account"
        private const val K_OFFER_FEE = "offer_fee_bp"
        private const val K_OFFER_SHIPPING = "offer_shipping_cents"
        private const val K_PACKAGING = "packaging_default_cents"
        private const val K_PACKED_WEIGHT = "packed_weight_grams"
        private const val K_EBAY_CHARGED = "ebay_charged_cents"
        private const val K_EBAY_LABEL = "ebay_label_cents"
        private const val K_DYNAMIC = "dynamic_color"
        private const val K_MARKUPS = "platform_markups"
        private const val K_NET_ACRE = "net_margin_acre"
        private const val K_NET_TAX = "net_margin_tax_bp"
        private const val K_NET_FLOOR = "net_margin_floor_bp"
        private const val K_NET_TARGET = "net_margin_target_bp"
        private const val K_NET_TAXFREE = "net_margin_tax_free_cents"
    }
}
