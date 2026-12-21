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
package org.exist.start;

import com.sun.net.httpserver.HttpServer;
import org.junit.After;
import org.junit.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.nio.charset.StandardCharsets;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

public class HealthCheckTest {

    private static final String PING_OK_REPORT =
            "<jmx:jmx xmlns:jmx=\"http://exist-db.org/jmx\" version=\"1\">\n" +
            "    <jmx:SanityReport name=\"org.exist.management.exist.tasks:type=SanityReport\">\n" +
            "        <jmx:Status>PING_OK</jmx:Status>\n" +
            "    </jmx:SanityReport>\n" +
            "</jmx:jmx>";

    private static final String PING_TIMEOUT_REPORT =
            "<jmx:jmx xmlns:jmx=\"http://exist-db.org/jmx\" version=\"1\">\n" +
            "    <jmx:error>no response on ping after 5000ms</jmx:error>\n" +
            "    <jmx:SanityReport name=\"org.exist.management.exist.tasks:type=SanityReport\">\n" +
            "        <jmx:Status>PING_OK</jmx:Status>\n" +
            "    </jmx:SanityReport>\n" +
            "</jmx:jmx>";

    private HttpServer server;

    @After
    public void stop() {
        if (server != null) {
            server.stop(0);
        }
    }

    private String serve(final int status, final String body, final long delayMs) throws IOException {
        server = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        server.createContext("/exist/status", exchange -> {
            try {
                Thread.sleep(delayMs);
            } catch (final InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            final byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
            exchange.sendResponseHeaders(status, bytes.length);
            try (final OutputStream out = exchange.getResponseBody()) {
                out.write(bytes);
            }
        });
        server.start();
        return HealthCheck.defaultUrl(Integer.toString(server.getAddress().getPort()));
    }

    @Test
    public void healthyWhenThePingIsAnswered() throws IOException {
        assertNull(HealthCheck.check(serve(200, PING_OK_REPORT, 0), 1_000, 1_000));
    }

    @Test
    public void unhealthyWhenThePingTimesOut() throws IOException {
        final String problem = HealthCheck.check(serve(200, PING_TIMEOUT_REPORT, 0), 1_000, 1_000);
        assertNotNull(problem);
        assertTrue(problem, problem.contains("ping"));
    }

    @Test
    public void unhealthyOnAnErrorStatus() throws IOException {
        assertEquals("HTTP 403", HealthCheck.check(serve(403, "Access denied", 0), 1_000, 1_000).substring(0, 8));
        server.stop(0);
        assertNotNull(HealthCheck.check(serve(500, PING_OK_REPORT, 0), 1_000, 1_000));
    }

    @Test
    public void unhealthyWhenTheServerIsSlow() throws IOException {
        final String problem = HealthCheck.check(serve(200, PING_OK_REPORT, 2_000), 1_000, 300);
        assertNotNull(problem);
        assertTrue(problem, problem.contains("Timeout"));
    }

    @Test
    public void unhealthyWhenNothingListens() throws IOException {
        final int port;
        try (final ServerSocket socket = new ServerSocket(0, 1, InetAddress.getLoopbackAddress())) {
            port = socket.getLocalPort();
        }
        assertNotNull(HealthCheck.check(HealthCheck.defaultUrl(Integer.toString(port)), 1_000, 1_000));
    }

    @Test
    public void defaultUrlAsksTheStatusServletOnLoopback() {
        assertEquals("http://127.0.0.1:8080/exist/status?operation=ping&t=5000", HealthCheck.defaultUrl("8080"));
    }
}
