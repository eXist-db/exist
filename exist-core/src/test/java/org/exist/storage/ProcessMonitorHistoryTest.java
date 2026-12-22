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

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Set;
import java.util.stream.Collectors;

import static org.exist.storage.ProcessMonitor.MAX_HISTORY_ENTRIES;
import static org.exist.storage.ProcessMonitor.MAX_HISTORY_TIMESPAN;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessMonitorHistoryTest {

    @Test
    void historyTimespanIsAtMostOneHour() {
        final ProcessMonitor monitor = new ProcessMonitor();
        monitor.setHistoryTimespan(MAX_HISTORY_TIMESPAN + 1);
        assertEquals(MAX_HISTORY_TIMESPAN, monitor.getHistoryTimespan());
        monitor.setHistoryTimespan(Long.MAX_VALUE);
        assertEquals(MAX_HISTORY_TIMESPAN, monitor.getHistoryTimespan());
        monitor.setHistoryTimespan(MAX_HISTORY_TIMESPAN);
        assertEquals(MAX_HISTORY_TIMESPAN, monitor.getHistoryTimespan());
        monitor.setHistoryTimespan(5 * 60 * 1000);
        assertEquals(5 * 60 * 1000, monitor.getHistoryTimespan());
    }

    @Test
    void negativeValuesAreTakenAsZero() {
        final ProcessMonitor monitor = new ProcessMonitor();
        monitor.setHistoryTimespan(-1);
        assertEquals(0, monitor.getHistoryTimespan());
        monitor.setMinTime(-1);
        assertEquals(0, monitor.getMinTime());
        monitor.setMinTime(250);
        assertEquals(250, monitor.getMinTime());
    }

    @Test
    void historyHoldsAtMostTheMaximumNumberOfEntries() {
        final ProcessMonitor monitor = new ProcessMonitor();
        final int added = MAX_HISTORY_ENTRIES + 100;
        for (int i = 0; i < added; i++) {
            // later entries expire later, so the first ones are those dropped
            monitor.addToHistory(new ProcessMonitor.QueryHistory("query-" + i, 60_000 + i * 10L));
        }
        final ProcessMonitor.QueryHistory[] history = monitor.getRecentQueryHistory();
        assertEquals(MAX_HISTORY_ENTRIES, history.length);
        final Set<String> kept = Arrays.stream(history).map(ProcessMonitor.QueryHistory::getSource).collect(Collectors.toSet());
        assertTrue(kept.contains("query-" + (added - 1)));
        assertTrue(kept.contains("query-100"));
        assertTrue(!kept.contains("query-99"));
    }
}
