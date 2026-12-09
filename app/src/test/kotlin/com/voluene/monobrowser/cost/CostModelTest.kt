package com.voluene.monobrowser.cost

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class CostModelTest {
    @Test fun cpuBusyTimeCountsTasksWakeupsAndFrames() {
        val c = CostCounters(taskMs = 1000, fires = 100, frames = 50)
        assertEquals(1000 + 100 * 0.5 + 50 * 2.0, CostModel.cpuBusyMs(c), 1e-9)
    }

    @Test fun busyFractionIsShareOfActiveTimeAndCapped() {
        assertEquals(0.1, CostModel.busyFraction(CostCounters(taskMs = 100, activeMs = 1000)), 1e-9)
        assertEquals(1.0, CostModel.busyFraction(CostCounters(taskMs = 5000, activeMs = 1000)), 1e-9)
        assertEquals(0.0, CostModel.busyFraction(CostCounters(taskMs = 100)), 1e-9)
    }

    @Test fun energyOfCpuNetworkAndMedia() {
        val mb = 1024 * 1024L
        val e = CostModel.energy(CostCounters(bytes = 10 * mb, cellBytes = 2 * mb, taskMs = 10_000, videoMs = 60_000, audioMs = 100_000))
        assertEquals(10.0 * CostModel.CPU_MAH_PER_SEC, e.cpu, 1e-9)
        assertEquals(8 * CostModel.WIFI_MAH_PER_MB + 2 * CostModel.CELL_MAH_PER_MB, e.network, 1e-9)
        assertEquals(60 * CostModel.VIDEO_MAH_PER_SEC + 100 * CostModel.AUDIO_MAH_PER_SEC, e.media, 1e-9)
        assertEquals(e.cpu + e.network + e.media, e.total, 1e-12)
    }

    @Test fun cellularBytesNeverExceedTheTotal() {
        val mb = 1024 * 1024L
        val e = CostModel.energy(CostCounters(bytes = mb, cellBytes = 5 * mb))
        assertEquals(CostModel.CELL_MAH_PER_MB, e.network, 1e-9)
    }

    @Test fun mobileDataCostsMoreThanWifi() {
        val mb = 1024 * 1024L
        assertTrue(CostModel.energy(CostCounters(bytes = mb, cellBytes = mb)).total > CostModel.energy(CostCounters(bytes = mb)).total * 5)
    }

    @Test fun emptyCountersCostNothing() {
        assertEquals(0.0, CostModel.energy(CostCounters.EMPTY).total, 0.0)
        assertTrue(CostCounters.EMPTY.isEmpty)
    }

    @Test fun ratePerHour() {
        assertEquals(36.0, CostModel.perHour(0.01, 1000), 1e-9)
        assertEquals(0.0, CostModel.perHour(1.0, 0), 0.0)
    }

    @Test fun anIdlePageDoesNotDrainAndAFullyBusyOneIsAboutAPercentPer20Minutes() {
        // A fully busy main thread: 0.035 mAh/s = 126 mAh/h, 42 mAh in 20 minutes = ~1 % of a 4000 mAh battery.
        val perHour = CostModel.perHour(CostModel.energy(CostCounters(taskMs = 1000)).total, 1000)
        assertEquals(126.0, perHour, 1e-6)
        assertEquals(1.05, CostModel.percentOver(20.0, perHour, 4000.0), 1e-9)
    }

    @Test fun capacityFromChargeCounterAndLevel() {
        // 1,800,000 uAh left at 50 % = a 3600 mAh battery.
        assertEquals(3600.0, CostModel.capacityMah(1_800_000, 50), 1e-9)
        assertEquals(CostModel.DEFAULT_CAPACITY_MAH, CostModel.capacityMah(0, 50), 0.0)
        assertEquals(CostModel.DEFAULT_CAPACITY_MAH, CostModel.capacityMah(1_800_000, 5), 0.0) // too low a level to trust
        assertEquals(CostModel.DEFAULT_CAPACITY_MAH, CostModel.capacityMah(1_000_000, 100), 0.0) // a 1000 mAh "battery": not plausible
        assertEquals(CostModel.DEFAULT_CAPACITY_MAH, CostModel.capacityMah(Long.MIN_VALUE, 50), 0.0)
        assertEquals(CostModel.DEFAULT_CAPACITY_MAH, CostModel.capacityMah(900_000_000, 50), 0.0) // 1.8 million mAh
    }

    @Test fun batteryPercent() {
        assertEquals(2.5, CostModel.batteryPercent(100.0, 4000.0), 1e-9)
        assertEquals(0.0, CostModel.batteryPercent(100.0, 0.0), 0.0)
    }

    @Test fun countersAddFieldByField() {
        val a = CostCounters(1, 2, 3, 4, 5, 6, 7, 8, 9, 10)
        assertEquals(CostCounters(2, 4, 6, 8, 10, 12, 14, 16, 18, 20), a + a)
    }
}
