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
package org.expath.exist;

import com.sun.net.httpserver.HttpServer;
import org.exist.EXistException;
import org.exist.security.AuthenticationException;
import org.exist.security.ExternalAccess;
import org.exist.security.PermissionDeniedException;
import org.exist.security.Subject;
import org.exist.security.internal.aider.UserAider;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.XPathException;
import org.junit.After;
import org.junit.AfterClass;
import org.junit.Before;
import org.junit.BeforeClass;
import org.junit.ClassRule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;
import static org.junit.Assert.fail;

/**
 * http:send-request leaves the database on behalf of the calling user: it sends a request only for a
 * user who may let the server reach a remote URL, and reads an http:body/@src, which the EXPath
 * library always takes from the file system, only for a user who may read there.
 */
public class SendRequestExternalAccessTest {

    @ClassRule
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    @ClassRule
    public static final TemporaryFolder TEMPORARY_FOLDER = new TemporaryFolder();

    private static final String USER = "netuser";
    private static final String MEMBER = "netmember";
    private static final String SECRET = "secret on the file system";
    private static final String HTTP_NS = "declare namespace http = 'http://expath.org/ns/http-client'; ";

    private static Path secretFile;
    private static HttpServer httpServer;
    private static String url;
    /** method and body of every request the server received */
    private static final List<String> received = new CopyOnWriteArrayList<>();

    @BeforeClass
    public static void setUp() throws IOException {
        secretFile = TEMPORARY_FOLDER.getRoot().toPath().resolve("secret.txt");
        Files.write(secretFile, SECRET.getBytes(StandardCharsets.UTF_8));

        httpServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        httpServer.createContext("/", exchange -> {
            received.add(exchange.getRequestMethod() + " " + new String(readAll(exchange.getRequestBody()), StandardCharsets.UTF_8));
            final byte[] response = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain");
            exchange.sendResponseHeaders(200, response.length);
            try (final OutputStream os = exchange.getResponseBody()) {
                os.write(response);
            }
        });
        httpServer.start();
        url = "http://127.0.0.1:" + httpServer.getAddress().getPort() + "/";
    }

    private static byte[] readAll(final InputStream in) throws IOException {
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final byte[] buffer = new byte[8192];
        int read;
        while ((read = in.read(buffer)) != -1) {
            bytes.write(buffer, 0, read);
        }
        return bytes.toByteArray();
    }

    @AfterClass
    public static void tearDown() {
        httpServer.stop(0);
    }

    @Before
    @After
    public void reset() {
        received.clear();
        // as the test conf.xml says
        setNetworkAccessGroup(new ExternalAccess.NetworkAccessGroup(ExternalAccess.NetworkAccessGroup.DEFAULT_GROUP));
    }

    private static void setNetworkAccessGroup(final ExternalAccess.NetworkAccessGroup networkAccessGroup) {
        existEmbeddedServer.getBrokerPool().getConfiguration().setProperty(ExternalAccess.PROPERTY_NETWORK_ACCESS_GROUP, networkAccessGroup);
    }

    private static String query(final Subject subject, final String query) throws EXistException, PermissionDeniedException, XPathException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(subject))) {
            return pool.getXQueryService().execute(broker, HTTP_NS + query, null).getStringValue();
        }
    }

    private static void assertDenied(final Subject subject, final String query, final String message) throws Exception {
        try {
            query(subject, query);
            fail("expected to be denied: " + query);
        } catch (final XPathException e) {
            assertTrue(e.getMessage(), e.getMessage().contains(message));
            assertFalse(e.getMessage(), e.getMessage().contains(SECRET));
        }
    }

    private static Subject dba() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getSystemSubject();
    }

    /** a user who is logged in, not a dba, not a member of the system-network group */
    private static Subject user() throws EXistException, PermissionDeniedException, AuthenticationException {
        return account(USER);
    }

    /** a user who is logged in, not a dba, a member of the system-network group */
    private static Subject member() throws EXistException, PermissionDeniedException, AuthenticationException {
        return account(MEMBER, ExternalAccess.NetworkAccessGroup.DEFAULT_GROUP);
    }

    private static Subject account(final String name, final String... groups) throws EXistException, PermissionDeniedException, AuthenticationException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        if (!pool.getSecurityManager().hasAccount(name)) {
            try (final DBBroker broker = pool.get(Optional.of(dba()))) {
                final UserAider aider = new UserAider(name);
                aider.setPassword(name);
                for (final String group : groups) {
                    aider.addGroup(group);
                }
                pool.getSecurityManager().addAccount(broker, aider);
            }
        }
        return pool.getSecurityManager().authenticate(name, name);
    }

    private static Subject guest() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getGuestSubject();
    }

    private static String get() {
        return "http:send-request(<http:request method='GET' href='" + url + "'/>)[2]";
    }

    private static String post(final String body) {
        return "http:send-request(<http:request method='POST' href='" + url + "'>" + body + "</http:request>)[2]";
    }

    private static String bodyFrom(final String src) {
        return "<http:body media-type='text/plain' src='" + src + "'/>";
    }

    @Test
    public void dbaSendsRequests() throws Exception {
        assertEquals("ok", query(dba(), get()));
        assertEquals("ok", query(dba(), post("<http:body media-type='text/plain'>hello</http:body>")));
        assertEquals(Arrays.asList("GET ", "POST hello"), received);
    }

    @Test
    public void dbaSendsFile() throws Exception {
        assertEquals("ok", query(dba(), post(bodyFrom(secretFile.toUri().toString()))));
        assertEquals(Arrays.asList("POST " + SECRET), received);
    }

    @Test
    public void guestSendsNothingByDefault() throws Exception {
        assertDenied(guest(), get(), "not allowed to read from a remote URL");
        assertDenied(guest(), post("<http:body media-type='text/plain'>hello</http:body>"), "not allowed to write to a remote URL");
        assertDenied(guest(), "http:send-request(<http:request method='GET'/>, '" + url + "')", "not allowed to read from a remote URL");
        assertTrue(received.isEmpty());
    }

    @Test
    public void networkGroupIsCreatedAtStartup() {
        assertTrue(existEmbeddedServer.getBrokerPool().getSecurityManager().hasGroup(ExternalAccess.NetworkAccessGroup.DEFAULT_GROUP));
    }

    @Test
    public void memberSendsRequests() throws Exception {
        assertEquals("ok", query(member(), get()));
        assertEquals("ok", query(member(), post("<http:body media-type='text/plain'>hello</http:body>")));
        assertEquals(Arrays.asList("GET ", "POST hello"), received);
    }

    @Test
    public void userWhoIsNoMemberSendsNothing() throws Exception {
        assertDenied(user(), get(), "not allowed to read from a remote URL");
        assertDenied(user(), post("<http:body media-type='text/plain'>hello</http:body>"), "not allowed to write to a remote URL");
        assertTrue(received.isEmpty());
    }

    @Test
    public void memberSendsNothingWhenNetworkAccessGroupIsDba() throws Exception {
        setNetworkAccessGroup(ExternalAccess.NetworkAccessGroup.parse("dba"));
        assertDenied(member(), get(), "not allowed to read from a remote URL");
        assertDenied(member(), post("<http:body media-type='text/plain'>hello</http:body>"), "not allowed to write to a remote URL");
        assertTrue(received.isEmpty());
    }

    @Test
    public void memberDoesNotSendFile() throws Exception {
        // the request itself is allowed for a member: only the file is refused
        assertDenied(member(), post(bodyFrom(secretFile.toUri().toString())), "not allowed to read from the file system");
        assertTrue(received.isEmpty());
    }

    @Test
    public void memberDoesNotReadFile() throws Exception {
        // GET, so that only the body source can be what is refused
        final String fileUri = secretFile.toUri().toString();
        final String path = secretFile.toUri().getRawPath();
        // the EXPath library reads the path of the URI from the file system, whatever the scheme
        for (final String src : Arrays.asList(fileUri, "FILE" + fileUri.substring("file".length()), path, "http://example.org" + path)) {
            assertDenied(member(), "http:send-request(<http:request method='GET' href='" + url + "'>" + bodyFrom(src) + "</http:request>)[2]",
                    "not allowed to read from the file system");
        }
        assertTrue(received.isEmpty());
    }

    @Test
    public void memberDoesNotReadFileInMultipart() throws Exception {
        assertDenied(member(), "http:send-request(<http:request method='GET' href='" + url + "'>"
                + "<http:multipart media-type='multipart/mixed' boundary='xyz'>"
                + "<http:header name='Content-ID' value='a'/>" + bodyFrom(secretFile.toUri().toString())
                + "</http:multipart></http:request>)[2]", "not allowed to read from the file system");
        assertTrue(received.isEmpty());
    }
}
