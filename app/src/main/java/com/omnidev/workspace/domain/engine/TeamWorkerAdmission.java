package com.omnidev.workspace.domain.engine;

/** Pure admission policy; only unscheduled workers are subject to a newly sampled limit. */
final class TeamWorkerAdmission {
    static final int NORMAL_CAP = 3;
    private static final long CONSTRAINED_RAM_BYTES = 4L * 1024 * 1024 * 1024;

    private TeamWorkerAdmission() {}

    static int nextBatchSize(int remainingInSafeWave, boolean forceSerial,
                             boolean lowRamDevice, boolean underMemoryPressure, long totalRamBytes) {
        boolean constrained = forceSerial || lowRamDevice || underMemoryPressure
            || (totalRamBytes > 0 && totalRamBytes <= CONSTRAINED_RAM_BYTES);
        return Math.min(Math.max(remainingInSafeWave, 0), constrained ? 1 : NORMAL_CAP);
    }
}
