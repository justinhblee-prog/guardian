package com.guardian.adblock

internal object FilterDnsStatusText {
    fun summaryExcluded(adsIgnored: Int, securityIgnored: Int, androidAdsIgnored: Int): String =
        "DNS 적용 제외 ${adsIgnored + securityIgnored + androidAdsIgnored}개"

    fun updateExcluded(ignored: Int): String = "DNS 적용 제외 ${ignored}개"
}
