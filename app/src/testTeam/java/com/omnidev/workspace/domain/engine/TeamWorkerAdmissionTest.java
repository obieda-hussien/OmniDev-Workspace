package com.omnidev.workspace.domain.engine;

import org.junit.Test;
import static org.junit.Assert.assertEquals;

public class TeamWorkerAdmissionTest {
    private static final long GIB = 1024L * 1024L * 1024L;

    @Test public void constrainedAndFourGiBDevicesRunOne() {
        assertEquals(1, TeamWorkerAdmission.nextBatchSize(3, true, false, false, 8 * GIB));
        assertEquals(1, TeamWorkerAdmission.nextBatchSize(3, false, true, false, 8 * GIB));
        assertEquals(1, TeamWorkerAdmission.nextBatchSize(3, false, false, false, 4 * GIB));
        assertEquals(3, TeamWorkerAdmission.nextBatchSize(3, false, false, false, 4 * GIB + 1));
    }

    @Test public void systemPressureOnlyCapsTheNextAdmission() {
        int current = TeamWorkerAdmission.nextBatchSize(3, false, false, false, 8 * GIB);
        int next = TeamWorkerAdmission.nextBatchSize(3, false, false, true, 8 * GIB);
        assertEquals(3, current);
        assertEquals(1, next);
        assertEquals(3, TeamWorkerAdmission.nextBatchSize(3, false, false, false, 8 * GIB));
    }

    @Test public void unknownMemoryKeepsNormalLimitAndEmptyWaveStaysEmpty() {
        assertEquals(3, TeamWorkerAdmission.nextBatchSize(3, false, false, false, 0));
        assertEquals(0, TeamWorkerAdmission.nextBatchSize(0, true, true, true, 4 * GIB));
        assertEquals(2, TeamWorkerAdmission.nextBatchSize(2, false, false, false, 0));
    }
}
