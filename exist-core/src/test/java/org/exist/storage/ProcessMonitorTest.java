/*
 * eXist-db Open Source Native XML Database
 * Copyright (C) 2001 The eXist-db Authors
 *
 * info@exist-db.org
 * http://www.exist-db.org
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; either
 * version 2.1 of the License, or (at your option) any later version.
 *
 * This library is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the GNU
 * Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public
 * License along with this library; if not, write to the Free Software
 * Foundation, Inc., 51 Franklin Street, Fifth Floor, Boston, MA  02110-1301  USA
 */
package org.exist.storage;

import org.exist.util.Configuration;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

import static org.easymock.EasyMock.expect;
import static org.easymock.EasyMock.mock;
import static org.easymock.EasyMock.replay;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessMonitorTest {

    private final ProcessMonitor processes = new ProcessMonitor();

    @BeforeEach
    void disableShutdownWait() {
        final Configuration configuration = mock(Configuration.class);
        expect(configuration.getProperty(BrokerPool.PROPERTY_SHUTDOWN_DELAY, BrokerPool.DEFAULT_MAX_SHUTDOWN_WAIT))
                .andReturn(-1L);
        replay(configuration);
        processes.configure(configuration);
    }

    @Test
    void unmonitoredJobRemainsRegisteredUntilItEnds() {
        processes.startJob(ProcessMonitor.ACTION_STORE_DOC);

        processes.stopRunningJobs();
        processes.stopRunningJobs();
        assertEquals(1, processes.runningJobs().length);

        processes.endJob();
        assertEquals(0, processes.runningJobs().length);
    }

    @Test
    void stopsMonitoredJobsAlongsideUnmonitoredJobs() throws Exception {
        final ProcessMonitor.Monitor monitor = new ProcessMonitor.Monitor();
        // Each thread can register only one job.
        try (final ExecutorService worker = Executors.newSingleThreadExecutor()) {
            worker.submit(() -> processes.startJob(ProcessMonitor.ACTION_REMOVE_XML, "test.xml"))
                    .get(5, TimeUnit.SECONDS);
            processes.startJob(ProcessMonitor.ACTION_BACKUP, null, monitor);
            assertTrue(monitor.proceed());

            processes.stopRunningJobs();
            assertFalse(monitor.proceed());
            assertEquals(2, processes.runningJobs().length);

            processes.endJob();
            assertEquals("test.xml", processes.runningJobs()[0].getAddInfo());
            worker.submit(processes::endJob).get(5, TimeUnit.SECONDS);
            assertEquals(0, processes.runningJobs().length);
        }
    }
}
