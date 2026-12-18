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

import org.apache.http.HttpResponse;
import org.apache.http.HttpStatus;
import org.apache.http.client.fluent.Executor;
import org.apache.http.client.fluent.Request;
import org.apache.http.impl.client.CloseableHttpClient;
import org.apache.http.impl.client.HttpClientBuilder;
import org.apache.http.util.EntityUtils;
import org.exist.EXistException;
import org.exist.management.client.JMXtoXML;
import org.exist.storage.BrokerPool;
import org.exist.test.ExistWebServer;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Base64;
import java.util.Properties;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

/**
 * Calling an operation through the status servlet needs the token, also from localhost, and is limited to the
 * MBeans the servlet allows. The test client connects over loopback, as a reverse proxy on the same host or the
 * database fetching its own URL would.
 */
public class JmxOperationAccessTest {

    @ClassRule
    public static final ExistWebServer existWebServer = new ExistWebServer(true, false, true, true, false);

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    private static final String DATABASE = "org.exist.management.exist:type=Database";
    private static final String PROCESS_REPORT = "org.exist.management.exist:type=ProcessReport";
    private static final String MEMORY = "java.lang:type=Memory";
    private static final String HOTSPOT = "com.sun.management:type=HotSpotDiagnostic";

    private static String token;

    @BeforeClass
    public static void readToken() throws IOException {
        // the servlet writes its token file when it starts
        assertEquals(HttpStatus.SC_OK, get(param("operation", "ping")));

        final JMXtoXML client = new JMXtoXML();
        client.connect();
        final String dataDir = client.getDataDir();
        assertNotNull(dataDir);
        final Properties properties = new Properties();
        try (final InputStream in = Files.newInputStream(Paths.get(dataDir).resolve("jmxservlet.token"))) {
            properties.load(in);
        }
        token = properties.getProperty("token");
        assertNotNull(token);
    }

    private static String param(final String name, final String value) {
        try {
            return name + "=" + URLEncoder.encode(value, StandardCharsets.UTF_8.name());
        } catch (final java.io.UnsupportedEncodingException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String uri(final String... params) {
        return "http://localhost:" + existWebServer.getPort() + "/exist/status?" + String.join("&", params);
    }

    private static HttpResponse execute(final CloseableHttpClient client, final String... params) throws IOException {
        return Executor.newInstance(client).execute(Request.Get(uri(params))).returnResponse();
    }

    private static int get(final String... params) throws IOException {
        try (final CloseableHttpClient client = HttpClientBuilder.create().disableAutomaticRetries().build()) {
            return execute(client, params).getStatusLine().getStatusCode();
        }
    }

    private static void assertDatabaseIsRunning() throws IOException, EXistException {
        assertEquals(HttpStatus.SC_OK, get(param("operation", "ping")));
        assertTrue(BrokerPool.getInstance().isOperational());
    }

    @Test
    public void shutdownFromLocalhostWithoutTokenIsRefused() throws IOException, EXistException {
        assertEquals(HttpStatus.SC_FORBIDDEN, get(param("operation", "shutdown"), param("mbean", DATABASE)));
        assertDatabaseIsRunning();
    }

    @Test
    public void shutdownWithTokenIsRefused() throws IOException, EXistException {
        assertEquals(HttpStatus.SC_FORBIDDEN,
                get(param("operation", "shutdown"), param("mbean", DATABASE), param("token", token)));
        assertDatabaseIsRunning();
    }

    @Test
    public void heapDumpWithTokenIsRefused() throws IOException {
        final Path dump = temporaryFolder.getRoot().toPath().resolve("heap.hprof");
        assertEquals(HttpStatus.SC_FORBIDDEN, get(param("operation", "dumpHeap"), param("mbean", HOTSPOT),
                param("args", dump.toString()), param("args", "true"), param("token", token)));
        assertFalse(Files.exists(dump));
    }

    @Test
    public void operationWithWrongTokenIsRefused() throws IOException {
        assertEquals(HttpStatus.SC_FORBIDDEN,
                get(param("operation", "gc"), param("mbean", MEMORY), param("token", token + "x")));
    }

    @Test
    public void operationWithEmptyTokenIsRefused() throws IOException {
        assertEquals(HttpStatus.SC_FORBIDDEN,
                get(param("operation", "gc"), param("mbean", MEMORY), param("token", "")));
    }

    @Test
    public void gcFromLocalhostWithoutTokenIsRefused() throws IOException {
        assertEquals(HttpStatus.SC_FORBIDDEN, get(param("operation", "gc"), param("mbean", MEMORY)));
    }

    @Test
    public void killQueryFromLocalhostWithoutTokenIsRefused() throws IOException {
        assertEquals(HttpStatus.SC_FORBIDDEN,
                get(param("operation", "killQuery"), param("mbean", PROCESS_REPORT), param("args", "-1")));
    }

    @Test
    public void operationWithoutMBeanFromLocalhostWithoutTokenIsRefused() throws IOException {
        assertEquals(HttpStatus.SC_FORBIDDEN, get(param("operation", "shutdown")));
    }

    @Test
    public void pingNamingAnMBeanNeedsTheToken() throws IOException {
        assertEquals(HttpStatus.SC_FORBIDDEN, get(param("operation", "ping"), param("mbean", DATABASE)));
    }

    @Test
    public void oneDisallowedMBeanAmongSeveralIsRefused() throws IOException, EXistException {
        assertEquals(HttpStatus.SC_FORBIDDEN, get(param("operation", "shutdown"), param("mbean", MEMORY),
                param("mbean", DATABASE), param("token", token)));
        assertDatabaseIsRunning();
    }

    @Test
    public void gcWithTokenIsAllowed() throws IOException {
        try (final CloseableHttpClient client = HttpClientBuilder.create().disableAutomaticRetries().build()) {
            final HttpResponse response = execute(client, param("operation", "gc"), param("mbean", MEMORY), param("token", token));
            assertEquals(HttpStatus.SC_OK, response.getStatusLine().getStatusCode());
            final String body = EntityUtils.toString(response.getEntity(), StandardCharsets.UTF_8);
            assertTrue(body, body.contains("result"));
        }
    }

    @Test
    public void killQueryWithTokenIsAllowed() throws IOException {
        // no query has this id, so nothing is killed
        assertEquals(HttpStatus.SC_OK, get(param("operation", "killQuery"), param("mbean", PROCESS_REPORT),
                param("args", "-1"), param("token", token)));
    }

    private static String body(final String... params) throws IOException {
        try (final CloseableHttpClient client = HttpClientBuilder.create().disableAutomaticRetries().build()) {
            final HttpResponse response = execute(client, params);
            assertEquals(HttpStatus.SC_OK, response.getStatusLine().getStatusCode());
            return EntityUtils.toString(response.getEntity(), StandardCharsets.UTF_8);
        }
    }

    private static void configure(final long minTime, final long historyTimespan, final boolean trackURI) throws IOException {
        assertEquals(HttpStatus.SC_OK, get(param("operation", "configure"), param("mbean", PROCESS_REPORT),
                param("args", Long.toString(minTime)), param("args", Long.toString(historyTimespan)),
                param("args", Boolean.toString(trackURI)), param("token", token)));
    }

    private static void restoreDefaults() throws IOException {
        configure(100, 2 * 60 * 1000, false);
    }

    @Test
    public void configureKeepsTheHistoryWithinBounds() throws IOException {
        try {
            configure(-5, 2 * 60 * 60 * 1000, false);
            final String report = body(param("c", "processes"), param("token", token));
            assertTrue(report, report.contains("<jmx:HistoryTimespan>3600000</jmx:HistoryTimespan>"));
            assertTrue(report, report.contains("<jmx:MinTime>0</jmx:MinTime>"));
        } finally {
            restoreDefaults();
        }
    }

    @Test
    public void trackedRequestURIsAreShownOnlyWithTheToken() throws IOException {
        final String marker = "secret-in-the-query-string";
        try {
            configure(0, 2 * 60 * 1000, true);

            final String rest = "http://localhost:" + existWebServer.getPort() + "/exist/rest/db?"
                    + param("_query", "(util:wait(50), 'done')") + "&" + param("apikey", marker);
            final String auth = "Basic " + Base64.getEncoder().encodeToString("admin:".getBytes(StandardCharsets.UTF_8));
            try (final CloseableHttpClient client = HttpClientBuilder.create().disableAutomaticRetries().build()) {
                final HttpResponse response = Executor.newInstance(client)
                        .execute(Request.Get(rest).addHeader("Authorization", auth)).returnResponse();
                assertEquals(HttpStatus.SC_OK, response.getStatusLine().getStatusCode());
            }

            final String withToken = body(param("c", "processes"), param("token", token));
            assertTrue(withToken, withToken.contains(marker));

            final String withoutToken = body(param("c", "processes"));
            assertTrue(withoutToken, withoutToken.contains("RecentQueryHistory"));
            assertFalse(withoutToken, withoutToken.contains(marker));
            assertFalse(withoutToken, withoutToken.contains("requestURI"));
        } finally {
            restoreDefaults();
        }
    }

    @Test
    public void otherOperationOnAnAllowedMBeanIsRefused() throws IOException {
        assertEquals(HttpStatus.SC_FORBIDDEN, get(param("operation", "killQuery"), param("mbean", MEMORY),
                param("args", "1"), param("token", token)));
        assertEquals(HttpStatus.SC_FORBIDDEN, get(param("operation", "gc"), param("operation", "killQuery"),
                param("mbean", MEMORY), param("token", token)));
    }

    @Test
    public void reportWithoutTokenLeavesOutWhatTheJvmWasStartedWith() throws IOException {
        for (final String category : new String[]{"all", "runtime"}) {
            final String withoutToken = body(param("c", category));
            assertTrue(withoutToken, withoutToken.contains("RuntimeImpl"));
            assertFalse(withoutToken, withoutToken.contains("<jmx:SystemProperties>"));
            assertFalse(withoutToken, withoutToken.contains("<jmx:InputArguments>"));
            assertFalse(withoutToken, withoutToken.contains("<jmx:ClassPath>"));
            assertFalse(withoutToken, withoutToken.contains("<jmx:LibraryPath>"));

            final String withToken = body(param("c", category), param("token", token));
            assertTrue(category + " with the token", withToken.contains("<jmx:SystemProperties>"));
            assertTrue(category + " with the token", withToken.contains("<jmx:ClassPath>"));
        }
    }

    @Test
    public void reportsAndPingFromLocalhostNeedNoToken() throws IOException {
        assertEquals(HttpStatus.SC_OK, get(param("c", "instances")));
        assertEquals(HttpStatus.SC_OK, get(param("c", "processes"), param("c", "memory")));
        assertEquals(HttpStatus.SC_OK, get(param("operation", "ping")));
        assertEquals(HttpStatus.SC_OK, get(param("operation", "ping"), param("t", "1000")));
    }
}
