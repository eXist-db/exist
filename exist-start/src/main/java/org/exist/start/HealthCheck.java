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

import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.nio.charset.StandardCharsets;

/**
 * Health check for a running eXist-db, as used by the Docker image.
 *
 * Asks the status servlet to ping the database over HTTP: no login and no query, so it works
 * whatever the database allows guest to do. The status servlet answers a ping without its token
 * only to requests from the server itself, so the check has to run on the same host or in the same
 * container.
 *
 * Exits with 0 when the servlet answers with HTTP 200 and the database answered the ping in time,
 * and with 1 otherwise.
 *
 * Usage: {@code java org.exist.start.HealthCheck [url]}. Without a URL, the status servlet on
 * {@code 127.0.0.1} at the port in the system property {@code jetty.port} (default 8080) is asked.
 */
public final class HealthCheck {

    static final String PING_OK = "PING_OK";
    static final int CONNECT_TIMEOUT_MS = 5_000;
    static final int READ_TIMEOUT_MS = 10_000;
    /** how long the database may take to answer the ping, in milliseconds; below the read timeout */
    static final int PING_TIMEOUT_MS = 5_000;
    private static final int MAX_BODY_BYTES = 1024 * 1024;

    private HealthCheck() {
    }

    public static void main(final String[] args) {
        final String url = args.length > 0 ? args[0] : defaultUrl(System.getProperty("jetty.port", "8080"));
        final String problem = check(url, CONNECT_TIMEOUT_MS, READ_TIMEOUT_MS);
        if (problem != null) {
            System.err.println("eXist-db is not healthy: " + problem);
            System.exit(1);
        }
        System.exit(0);
    }

    static String defaultUrl(final String port) {
        return "http://127.0.0.1:" + port + "/exist/status?operation=ping&t=" + PING_TIMEOUT_MS;
    }

    /**
     * Ask the status servlet to ping the database.
     *
     * @param url the ping URL of the status servlet
     * @param connectTimeout connect timeout in milliseconds
     * @param readTimeout read timeout in milliseconds
     *
     * @return null if the database is healthy, otherwise what is wrong
     */
    static String check(final String url, final int connectTimeout, final int readTimeout) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) URI.create(url).toURL().openConnection();
            connection.setConnectTimeout(connectTimeout);
            connection.setReadTimeout(readTimeout);
            connection.setInstanceFollowRedirects(false);
            final int status = connection.getResponseCode();
            if (status != HttpURLConnection.HTTP_OK) {
                return "HTTP " + status + " from " + url;
            }
            final String body;
            try (final InputStream in = connection.getInputStream()) {
                body = new String(readAtMost(in, MAX_BODY_BYTES), StandardCharsets.UTF_8);
            }
            if (body.contains("<jmx:error") || !body.contains(PING_OK)) {
                return "no answer to the ping from the database";
            }
            return null;
        } catch (final IOException | IllegalArgumentException e) {
            return e.getClass().getSimpleName() + ": " + e.getMessage();
        } finally {
            if (connection != null) {
                connection.disconnect();
            }
        }
    }

    private static byte[] readAtMost(final InputStream in, final int max) throws IOException {
        final byte[] buf = new byte[max];
        int total = 0;
        int read;
        while (total < max && (read = in.read(buf, total, max - total)) != -1) {
            total += read;
        }
        final byte[] result = new byte[total];
        System.arraycopy(buf, 0, result, 0, total);
        return result;
    }
}
