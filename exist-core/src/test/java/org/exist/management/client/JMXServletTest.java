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
package org.exist.management.client;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullAndEmptySource;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.EmptySource;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JMXServletTest {

    @ParameterizedTest
    @CsvSource(textBlock = """
            java.lang:type=Memory,                         gc
            org.exist.management.exist:type=ProcessReport, killQuery
            org.exist.management.exist:type=ProcessReport, configure
            org.exist.management.other:type=ProcessReport, killQuery
            """)
    void invocable(final String mbean, final String operation) {
        assertTrue(JMXServlet.isInvocable(mbean, operation), mbean + " " + operation);
    }

    @ParameterizedTest
    @CsvSource(nullValues = "NULL", textBlock = """
            # an allowed MBean does not allow everything on it
            java.lang:type=Memory,                         killQuery
            java.lang:type=Memory,                         setVerbose
            java.lang:type=Memory,                         GC
            java.lang:type=Memory,                         NULL
            java.lang:type=Memory,                         ''
            org.exist.management.exist:type=ProcessReport, gc
            org.exist.management.exist:type=ProcessReport, ping
            org.exist.management.exist:type=ProcessReport, setTrackRequestURI
            org.exist.management.exist:type=ProcessReport, killquery
            org.exist.management.exist:type=ProcessReport, NULL
            """)
    void operationNotInvocable(final String mbean, final String operation) {
        assertFalse(JMXServlet.isInvocable(mbean, operation), mbean + " " + operation);
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"sanity", "processes", "locking", "memory", "instances", "caches"})
    void openWithoutToken(final String category) {
        assertTrue(JMXServlet.isOpen(category == null ? null : new String[]{category}), String.valueOf(category));
    }

    @ParameterizedTest
    @EmptySource
    @ValueSource(strings = {"all", "runtime", "system", "operatingsystem", "disk", "thread", "classloading",
            "vector", "jetty.threads", "no-such-category", "ALL", "Memory"})
    void notOpenWithoutToken(final String category) {
        assertFalse(JMXServlet.isOpen(new String[]{category}), category);
        assertFalse(JMXServlet.isOpen(new String[]{"memory", category}), "memory and " + category);
    }

    @ParameterizedTest
    @NullAndEmptySource
    @CsvSource(textBlock = """
            # what the advisory shows
            org.exist.management.exist:type=Database
            com.sun.management:type=HotSpotDiagnostic
            # other MBeans
            java.lang:type=Runtime
            java.lang:type=Threading
            JMImplementation:type=MBeanServerDelegate
            org.exist.management.exist:type=CacheManager
            org.exist.management.exist.tasks:type=SanityReport
            # patterns
            java.lang:*
            'java.lang:type=Memory,*'
            *:type=Memory
            org.exist.management.*:type=ProcessReport
            'org.exist.management.exist:type=ProcessReport,*'
            java.lang:type=Memor?
            # further keys, quoted values, other spellings
            'java.lang:type=Memory,name=x'
            'org.exist.management.exist:type=ProcessReport,name=x'
            'java.lang:type="Memory"'
            java.lang:type=memory
            java.lang:name=Memory
            JAVA.LANG:type=Memory
            # instance names
            org.exist.management.:type=ProcessReport
            org.exist.management.a.b:type=ProcessReport
            org.exist.management:type=ProcessReport
            # not an object name
            java.lang
            not an object name
            """)
    void notInvocable(final String mbean) {
        for (final String operation : new String[]{"gc", "killQuery", "configure"}) {
            assertFalse(JMXServlet.isInvocable(mbean, operation), mbean + " " + operation);
        }
    }
}
