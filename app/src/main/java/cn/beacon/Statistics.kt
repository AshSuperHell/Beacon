package cn.beacon

internal val Admission.examAdmitted: Int? get() = admitted
internal val Admission.low get() = scores?.min
internal val Admission.high get() = scores?.max
internal val Admission.average get() = scores?.mean
internal val Admission.provisional get() = scope.contains("公示")
internal val Admission.hasStats get() = admitted != null || applicants != null || scores != null ||
    interviewed != null || bands.isNotEmpty() || groups.isNotEmpty()
internal val Admission.ratioValue: Double?
    get() = admitted?.takeIf { it > 0 }?.let { seats -> applicants?.let { it.toDouble() / seats } }
internal val Admission.ratio: String? get() = ratioValue?.let { "%.1f : 1".format(it) }
internal val Admission.retestGapValue: Double?
    get() = admitted?.takeIf { it > 0 }?.let { seats -> interviewed?.takeIf { it >= seats }?.toDouble()?.div(seats) }
internal val Admission.retestGapRatio: String? get() = retestGapValue?.let { "%.2f:1".format(it) }
internal val Admission.eliminationRate: String?
    get() = retestGapValue?.let { rate -> "%.1f%%".format((rate - 1.0) / rate * 100.0) }
