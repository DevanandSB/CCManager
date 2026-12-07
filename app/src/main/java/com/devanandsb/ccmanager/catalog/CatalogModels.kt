package com.devanandsb.ccmanager.catalog

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

val CatalogJson = Json {
    ignoreUnknownKeys = true
    encodeDefaults = true
}

@Serializable
data class CatalogLatePaymentSlab(
    @SerialName("min_due_inr") val minDueInr: Double = 0.0,
    @SerialName("max_due_inr") val maxDueInr: Double? = null,
    @SerialName("fee_inr") val feeInr: Double = 0.0,
)

@Serializable
data class CatalogFees(
    @SerialName("joining_fee_inr") val joiningFeeInr: Double = 0.0,
    @SerialName("annual_fee_inr") val annualFeeInr: Double = 0.0,
    @SerialName("annual_fee_waiver_spend_inr") val annualFeeWaiverSpendInr: Double? = null,
    @SerialName("waiver_window_type") val waiverWindowType: String = "ANNIVERSARY_YEAR",
    @SerialName("forex_markup_percent") val forexMarkupPercent: Double = 3.5,
    @SerialName("fuel_surcharge_waiver_percent") val fuelSurchargeWaiverPercent: Double = 0.0,
    @SerialName("fuel_monthly_waiver_cap_inr") val fuelMonthlyWaiverCapInr: Double? = null,
    @SerialName("welcome_benefit_text") val welcomeBenefitText: String? = null,
    @SerialName("late_payment_slabs") val latePaymentSlabs: List<CatalogLatePaymentSlab> = emptyList(),
)

@Serializable
data class CatalogRewardRule(
    @SerialName("rule_id") val ruleId: String = "",
    val category: String = "BASE_ALL_OTHER",
    @SerialName("partner_merchants") val partnerMerchants: List<String> = emptyList(),
    @SerialName("raw_points_earned") val rawPointsEarned: Double? = null,
    @SerialName("per_spend_inr") val perSpendInr: Double? = null,
    @SerialName("effective_cashback_percent") val effectiveCashbackPercent: Double = 0.0,
    @SerialName("min_single_txn_inr") val minSingleTxnInr: Double = 0.0,
    @SerialName("min_cycle_spend_gate_inr") val minCycleSpendGateInr: Double = 0.0,
    @SerialName("max_cap_inr") val maxCapInr: Double? = null,
    @SerialName("max_cap_points") val maxCapPoints: Int? = null,
    @SerialName("dynamic_cap_base_multiplier") val dynamicCapBaseMultiplier: Double? = null,
    @SerialName("cap_note") val capNote: String? = null,
    @SerialName("cap_scope") val capScope: String = "UNCAPPED",
    @SerialName("cap_reset_cycle") val capResetCycle: String = "STATEMENT_CYCLE",
    @SerialName("post_cap_cashback_percent") val postCapCashbackPercent: Double = 0.0,
)

@Serializable
data class CatalogExclusions(
    @SerialName("zero_reward_categories") val zeroRewardCategories: List<String> = emptyList(),
    @SerialName("zero_reward_mcc_codes") val zeroRewardMccCodes: List<String> = emptyList(),
    @SerialName("raw_exclusion_clauses") val rawExclusionClauses: List<String> = emptyList(),
)

@Serializable
data class CatalogMilestone(
    @SerialName("milestone_id") val milestoneId: String = "ms",
    @SerialName("tier_order") val tierOrder: Int = 1,
    @SerialName("period_type") val periodType: String = "ANNUALLY",
    @SerialName("spend_target_inr") val spendTargetInr: Double = 0.0,
    @SerialName("reward_description") val rewardDescription: String = "",
    @SerialName("estimated_value_inr") val estimatedValueInr: Double = 0.0,
)

@Serializable
data class CatalogLoungeAccess(
    @SerialName("domestic_visits_per_quarter") val domesticVisitsPerQuarter: Int = 0,
    @SerialName("domestic_visits_per_year") val domesticVisitsPerYear: Int = 0,
    @SerialName("international_visits_per_year") val internationalVisitsPerYear: Int = 0,
    @SerialName("railway_lounge_visits_per_quarter") val railwayLoungeVisitsPerQuarter: Int = 0,
    @SerialName("is_unlimited_domestic") val isUnlimitedDomestic: Boolean = false,
    @SerialName("is_unlimited_international") val isUnlimitedInternational: Boolean = false,
    @SerialName("spend_gate_required") val spendGateRequired: Boolean = false,
    @SerialName("min_spend_gate_inr") val minSpendGateInr: Double = 0.0,
    @SerialName("spend_gate_window") val spendGateWindow: String = "NONE",
)

@Serializable
data class CatalogMetadata(
    @SerialName("last_verified_date") val lastVerifiedDate: String = "",
    @SerialName("source_urls") val sourceUrls: List<String> = emptyList(),
    @SerialName("extraction_status") val extractionStatus: String = "PARTIAL_NEEDS_REVIEW",
    @SerialName("is_active") val isActive: Boolean = true,
    @SerialName("is_discontinued") val isDiscontinued: Boolean = false,
)

@Serializable
data class CatalogCard(
    @SerialName("card_id") val cardId: String,
    @SerialName("bank_id") val bankId: String,
    @SerialName("bank_name") val bankName: String = "",
    @SerialName("card_name") val cardName: String,
    val network: String = "VISA",
    @SerialName("card_variant_type") val cardVariantType: String = "REWARD_POINTS",
    @SerialName("reward_unit_name") val rewardUnitName: String = "Reward Points",
    @SerialName("point_to_inr_ratio") val pointToInrRatio: Double = 0.25,
    @SerialName("min_points_for_redemption") val minPointsForRedemption: Int = 500,
    val fees: CatalogFees = CatalogFees(),
    @SerialName("reward_and_cashback_rules") val rewardAndCashbackRules: List<CatalogRewardRule> = emptyList(),
    val exclusions: CatalogExclusions = CatalogExclusions(),
    val milestones: List<CatalogMilestone> = emptyList(),
    @SerialName("lounge_access") val loungeAccess: CatalogLoungeAccess = CatalogLoungeAccess(),
    val metadata: CatalogMetadata = CatalogMetadata(),
)

@Serializable
data class OtaPatchEntry(
    val version: Int,
    val file: String,
    @SerialName("size_bytes") val sizeBytes: Int = 0,
    @SerialName("patch_sha256") val patchSha256: String,
    @SerialName("signature_b64") val signatureB64: String,
    @SerialName("effective_date") val effectiveDate: String = "",
    @SerialName("card_ids") val cardIds: List<String> = emptyList(),
    val summary: String = "",
)

@Serializable
data class OtaManifest(
    @SerialName("latest_version") val latestVersion: Int = 0,
    @SerialName("signing_alg") val signingAlg: String = "SHA256withECDSA-P256",
    @SerialName("public_key_spki_b64") val publicKeySpkiB64: String = "",
    @SerialName("latest_patch") val latestPatch: OtaPatchEntry? = null,
    val patches: List<OtaPatchEntry> = emptyList(),
)

@Serializable
data class OtaDeltaPatch(
    @SerialName("schema_version") val schemaVersion: Int = 1,
    @SerialName("patch_version") val patchVersion: Int,
    @SerialName("published_at") val publishedAt: String = "",
    @SerialName("effective_date") val effectiveDate: String = "",
    val summary: String = "",
    @SerialName("catalog_sha256") val catalogSha256: String = "",
    val cards: List<CatalogCard> = emptyList(),
)
