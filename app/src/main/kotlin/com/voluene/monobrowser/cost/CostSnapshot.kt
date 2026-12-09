package com.voluene.monobrowser.cost

/** What the cost screens show of the open tabs (see `TabManager.costSnapshot`). */
data class CostSnapshot(
    /** Every tab with measurements, private ones included (numbers only: the screens decide what to name). */
    val tabs: Map<Long, TabCostView> = emptyMap(),
    /** The battery's size in mAh the percentages are relative to. */
    val capacityMah: Double = CostModel.DEFAULT_CAPACITY_MAH,
)

/** The cost of the page in the Site information sheet: the tab, and its site over [days] days (null for private tabs). */
data class SiteCostPanel(
    val tab: TabCostView?,
    val site: CostCounters?,
    val capacityMah: Double,
)

/** What Android itself counts for this app since it started: real numbers, but for the whole app, not per tab. */
data class AppTotals(
    /** Bytes sent and received by the app's uid (the WebView's network stack runs inside it); null when the device does not say. */
    val networkBytes: Long?,
    /** CPU time of the app's own process, ms. The page renderer is a separate process and is not in it. */
    val cpuMs: Long,
)
