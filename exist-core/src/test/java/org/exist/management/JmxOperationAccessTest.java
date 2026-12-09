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
package org.exist.management;

import org.exist.EXistException;
import org.exist.http.AbstractHttpTest;
import org.exist.management.client.JMXTokenProvider;
import org.exist.management.client.JMXtoXML;
import org.exist.storage.BrokerPool;
import org.exist.test.ExistWebServer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Calling an operation through the status servlet needs the token, also from localhost, and is limited to the
 * MBeans the servlet allows. The test client connects over loopback, as a reverse proxy on the same host or the
 * database fetching its own URL would.
 */
public class JmxOperationAccessTest extends AbstractHttpTest {

    @RegisterExtension
    public static final ExistWebServer existWebServer = new ExistWebServer(true, false, true, true, false);

    private static final String DATABASE = "org.exist.management.exist:type=Database";
    private static final String PROCESS_REPORT = "org.exist.management.exist:type=ProcessReport";
    private static final String MEMORY = "java.lang:type=Memory";
    private static final String HOTSPOT = "com.sun.management:type=HotSpotDiagnostic";

    private static String token;

    @BeforeAll
    static void readToken() {
        final JMXtoXML client = new JMXtoXML();
        client.connect();
        token = new JMXTokenProvider(client, null).getToken().orElseThrow();
    }

    private static String param(final String name, final String value) {
        return name + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8);
    }

    private static int get(final String... params) throws IOException {
        final String uri = "http://localhost:" + existWebServer.getPort() + "/exist/status?" + String.join("&", params);
        final HttpRequest request = HttpRequest.newBuilder(URI.create(uri)).GET().build();
        return withHttpClient(client -> executeForStatus(client, request));
    }

    private static HttpResponseResult getWithBody(final String... params) throws IOException {
        final String uri = "http://localhost:" + existWebServer.getPort() + "/exist/status?" + String.join("&", params);
        final HttpRequest request = HttpRequest.newBuilder(URI.create(uri)).GET().build();
        return withHttpClient(client -> executeForStatusAndBody(client, request));
    }

    private static void assertDatabaseIsRunning() throws IOException, EXistException {
        assertEquals(HttpURLConnection.HTTP_OK, get(param("operation", "ping")));
        assertTrue(BrokerPool.getInstance().isOperational());
    }

    @Test
    void shutdownFromLocalhostWithoutTokenIsRefused() throws IOException, EXistException {
        assertEquals(HttpURLConnection.HTTP_FORBIDDEN, get(param("operation", "shutdown"), param("mbean", DATABASE)));
        assertDatabaseIsRunning();
    }

    @Test
    void shutdownWithTokenIsRefused() throws IOException, EXistException {
        assertEquals(HttpURLConnection.HTTP_FORBIDDEN,
                get(param("operation", "shutdown"), param("mbean", DATABASE), param("token", token)));
        assertDatabaseIsRunning();
    }

    @Test
    void heapDumpWithTokenIsRefused(@TempDir final Path dir) throws IOException {
        final Path dump = dir.resolve("heap.hprof");
        assertEquals(HttpURLConnection.HTTP_FORBIDDEN, get(param("operation", "dumpHeap"), param("mbean", HOTSPOT),
                param("args", dump.toString()), param("args", "true"), param("token", token)));
        assertFalse(Files.exists(dump));
    }

    @Test
    void operationWithWrongTokenIsRefused() throws IOException {
        assertEquals(HttpURLConnection.HTTP_FORBIDDEN,
                get(param("operation", "gc"), param("mbean", MEMORY), param("token", token + "x")));
    }

    @Test
    void gcFromLocalhostWithoutTokenIsRefused() throws IOException {
        assertEquals(HttpURLConnection.HTTP_FORBIDDEN, get(param("operation", "gc"), param("mbean", MEMORY)));
    }

    @Test
    void killQueryFromLocalhostWithoutTokenIsRefused() throws IOException {
        assertEquals(HttpURLConnection.HTTP_FORBIDDEN,
                get(param("operation", "killQuery"), param("mbean", PROCESS_REPORT), param("args", "-1")));
    }

    @Test
    void operationWithoutMBeanFromLocalhostWithoutTokenIsRefused() throws IOException {
        assertEquals(HttpURLConnection.HTTP_FORBIDDEN, get(param("operation", "shutdown")));
    }

    @Test
    void pingNamingAnMBeanNeedsTheToken() throws IOException {
        assertEquals(HttpURLConnection.HTTP_FORBIDDEN, get(param("operation", "ping"), param("mbean", DATABASE)));
    }

    @Test
    void oneDisallowedMBeanAmongSeveralIsRefused() throws IOException, EXistException {
        assertEquals(HttpURLConnection.HTTP_FORBIDDEN, get(param("operation", "shutdown"), param("mbean", MEMORY),
                param("mbean", DATABASE), param("token", token)));
        assertDatabaseIsRunning();
    }

    @Test
    void gcWithTokenIsAllowed() throws IOException {
        final HttpResponseResult result = getWithBody(param("operation", "gc"), param("mbean", MEMORY), param("token", token));
        assertEquals(HttpURLConnection.HTTP_OK, result.statusCode());
        assertTrue(result.body().contains("result"), result.body());
    }

    @Test
    void killQueryWithTokenIsAllowed() throws IOException {
        // no query has this id, so nothing is killed
        assertEquals(HttpURLConnection.HTTP_OK, get(param("operation", "killQuery"), param("mbean", PROCESS_REPORT),
                param("args", "-1"), param("token", token)));
    }

    private static void configure(final long minTime, final long historyTimespan, final boolean trackURI) throws IOException {
        assertEquals(HttpURLConnection.HTTP_OK, get(param("operation", "configure"), param("mbean", PROCESS_REPORT),
                param("args", Long.toString(minTime)), param("args", Long.toString(historyTimespan)),
                param("args", Boolean.toString(trackURI)), param("token", token)));
    }

    private static void restoreDefaults() throws IOException {
        configure(100, 2 * 60 * 1000, false);
    }

    @Test
    void configureKeepsTheHistoryWithinBounds() throws IOException {
        try {
            configure(-5, 2 * 60 * 60 * 1000, false);
            final String report = getWithBody(param("c", "processes"), param("token", token)).body();
            assertTrue(report.contains("<jmx:HistoryTimespan>3600000</jmx:HistoryTimespan>"), report);
            assertTrue(report.contains("<jmx:MinTime>0</jmx:MinTime>"), report);
        } finally {
            restoreDefaults();
        }
    }

    @Test
    void trackedRequestURIsAreShownOnlyWithTheToken() throws IOException {
        final String marker = "secret-in-the-query-string";
        try {
            configure(0, 2 * 60 * 1000, true);

            final URI rest = URI.create(getRestUri(existWebServer) + "/db?"
                    + param("_query", "(util:wait(50), 'done')") + "&" + param("apikey", marker));
            final HttpRequest query = authenticatedRequest(rest, "admin", "").GET().build();
            final int status = withHttpClient(client -> executeForStatus(client, query));
            assertEquals(HttpURLConnection.HTTP_OK, status);

            final String withToken = getWithBody(param("c", "processes"), param("token", token)).body();
            assertTrue(withToken.contains(marker), withToken);

            final String withoutToken = getWithBody(param("c", "processes")).body();
            assertTrue(withoutToken.contains("RecentQueryHistory"), withoutToken);
            assertFalse(withoutToken.contains(marker), withoutToken);
            assertFalse(withoutToken.contains("requestURI"), withoutToken);
        } finally {
            restoreDefaults();
        }
    }

    @Test
    void otherOperationOnAnAllowedMBeanIsRefused() throws IOException {
        assertEquals(HttpURLConnection.HTTP_FORBIDDEN, get(param("operation", "killQuery"), param("mbean", MEMORY),
                param("args", "1"), param("token", token)));
        assertEquals(HttpURLConnection.HTTP_FORBIDDEN, get(param("operation", "gc"), param("operation", "killQuery"),
                param("mbean", MEMORY), param("token", token)));
    }

    @Test
    void reportWithoutTokenHasOnlyWhatMonitoringNeeds() throws IOException {
        final String withoutToken = getWithBody().body();
        assertTrue(withoutToken.contains("SanityReport"), withoutToken);
        assertTrue(withoutToken.contains("ProcessReport"), withoutToken);
        assertFalse(withoutToken.contains("SystemProperties"), withoutToken);
        assertFalse(withoutToken.contains("InputArguments"), withoutToken);

        for (final String category : new String[]{"all", "runtime", "system", "operatingsystem", "disk"}) {
            assertEquals(HttpURLConnection.HTTP_FORBIDDEN, get(param("c", category)), category);
            assertEquals(HttpURLConnection.HTTP_FORBIDDEN, get(param("c", "memory"), param("c", category)), category);
        }

        final String withToken = getWithBody(param("token", token)).body();
        assertTrue(withToken.contains("SystemProperties"), "all with the token");
        assertEquals(HttpURLConnection.HTTP_OK, get(param("c", "runtime"), param("token", token)));
    }

    @Test
    void reportsAndPingFromLocalhostNeedNoToken() throws IOException {
        assertEquals(HttpURLConnection.HTTP_OK, get(param("c", "instances")));
        assertEquals(HttpURLConnection.HTTP_OK, get(param("c", "processes"), param("c", "memory")));
        assertEquals(HttpURLConnection.HTTP_OK, get(param("operation", "ping")));
        assertEquals(HttpURLConnection.HTTP_OK, get(param("operation", "ping"), param("t", "1000")));
    }
}
