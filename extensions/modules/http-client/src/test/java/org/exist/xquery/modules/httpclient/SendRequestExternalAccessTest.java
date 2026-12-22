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
package org.exist.xquery.modules.httpclient;

import com.sun.net.httpserver.HttpServer;
import org.exist.EXistException;
import org.exist.security.AuthenticationException;
import org.exist.security.ExternalAccess;
import org.exist.security.PermissionDeniedException;
import org.exist.security.Subject;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.XPathException;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.io.IOException;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.exist.security.ExternalAccess.NETWORK_ACCESS_DENIED;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * http:send-request leaves the database on behalf of the calling user: it sends a request only for a
 * user who may let the server reach a remote URL, and reads an http:body/@src outside the database
 * only for a user who may read there.
 */
class SendRequestExternalAccessTest {

    @RegisterExtension
    static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String USER = "netuser";
    private static final String MEMBER = "netmember";
    private static final String SECRET = "secret on the file system";
    private static final String HTTP_NS = "declare namespace http = 'http://expath.org/ns/http-client'; ";

    @TempDir
    static Path directory;

    private static Path secretFile;
    private static HttpServer httpServer;
    private static String url;
    /** method and body of every request the server received */
    private static final List<String> received = new CopyOnWriteArrayList<>();

    @BeforeAll
    static void setUp() throws IOException {
        secretFile = directory.resolve("secret.txt");
        Files.writeString(secretFile, SECRET, StandardCharsets.UTF_8);

        httpServer = HttpServer.create(new InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0);
        httpServer.createContext("/", exchange -> {
            received.add(exchange.getRequestMethod() + " " + new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8));
            final byte[] response = "ok".getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().add("Content-Type", "text/plain");
            exchange.sendResponseHeaders(200, response.length);
            try (final var os = exchange.getResponseBody()) {
                os.write(response);
            }
        });
        httpServer.start();
        url = "http://127.0.0.1:" + httpServer.getAddress().getPort() + "/";
    }

    @AfterAll
    static void tearDown() {
        httpServer.stop(0);
    }

    @BeforeEach
    @AfterEach
    void reset() {
        received.clear();
        // as the test conf.xml, generated from the distribution's, says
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

    private static Subject dba() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getSystemSubject();
    }

    /** a user who is logged in, not a dba, not a member of the system-network group */
    private static Subject user() throws EXistException, PermissionDeniedException, XPathException, AuthenticationException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        if (!pool.getSecurityManager().hasAccount(USER)) {
            query(dba(), "sm:create-account('" + USER + "', '" + USER + "', ())");
        }
        return pool.getSecurityManager().authenticate(USER, USER);
    }

    /** a user who is logged in, not a dba, a member of the system-network group */
    private static Subject member() throws EXistException, PermissionDeniedException, XPathException, AuthenticationException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        if (!pool.getSecurityManager().hasAccount(MEMBER)) {
            query(dba(), "sm:create-account('" + MEMBER + "', '" + MEMBER + "', ()), sm:add-group-member('"
                    + ExternalAccess.NetworkAccessGroup.DEFAULT_GROUP + "', '" + MEMBER + "')");
        }
        return pool.getSecurityManager().authenticate(MEMBER, MEMBER);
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
    void dbaSendsRequests() throws Exception {
        assertThat(query(dba(), get())).isEqualTo("ok");
        assertThat(query(dba(), post("<http:body media-type='text/plain'>hello</http:body>"))).isEqualTo("ok");
        assertThat(received).containsExactly("GET ", "POST hello");
    }

    @Test
    void dbaSendsFile() throws Exception {
        assertThat(query(dba(), post(bodyFrom(secretFile.toUri().toString())))).isEqualTo("ok");
        assertThat(received).containsExactly("POST " + SECRET);
    }

    @Test
    void guestSendsNothingByDefault() {
        assertThatThrownBy(() -> query(guest(), get()))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
        assertThatThrownBy(() -> query(guest(), post("<http:body media-type='text/plain'>hello</http:body>")))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
        assertThatThrownBy(() -> query(guest(), "http:send-request(<http:request method='GET'/>, '" + url + "')"))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
        assertThat(received).isEmpty();
    }

    @Test
    void networkGroupIsCreatedAtStartup() {
        assertThat(existEmbeddedServer.getBrokerPool().getSecurityManager().hasGroup(ExternalAccess.NetworkAccessGroup.DEFAULT_GROUP)).isTrue();
    }

    @Test
    void memberSendsRequests() throws Exception {
        assertThat(query(member(), get())).isEqualTo("ok");
        assertThat(query(member(), post("<http:body media-type='text/plain'>hello</http:body>"))).isEqualTo("ok");
        assertThat(received).containsExactly("GET ", "POST hello");
    }

    @Test
    void userWhoIsNoMemberSendsNothing() {
        assertThatThrownBy(() -> query(user(), get()))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
        assertThatThrownBy(() -> query(user(), post("<http:body media-type='text/plain'>hello</http:body>")))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
        assertThat(received).isEmpty();
    }

    @Test
    void memberSendsNothingWhenNetworkAccessGroupIsDba() {
        setNetworkAccessGroup(ExternalAccess.NetworkAccessGroup.parse("dba"));
        assertThatThrownBy(() -> query(member(), get()))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
        assertThatThrownBy(() -> query(member(), post("<http:body media-type='text/plain'>hello</http:body>")))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
        assertThat(received).isEmpty();
    }

    @Test
    void memberDoesNotSendFile() {
        // the request itself is allowed for a member: only the file is refused
        assertThatThrownBy(() -> query(member(), post(bodyFrom(secretFile.toUri().toString()))))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining("not allowed to read from the file system")
                .hasMessageNotContaining(SECRET);
        assertThat(received).isEmpty();
    }

    @Test
    void memberDoesNotReadFile() {
        // GET, so that only the body source can be what is refused
        final String fileUri = secretFile.toUri().toString();
        for (final String src : List.of(fileUri, "FILE" + fileUri.substring("file".length()))) {
            assertThatThrownBy(() -> query(member(), "http:send-request(<http:request method='GET' href='" + url + "'>" + bodyFrom(src) + "</http:request>)[2]"))
                    .isInstanceOf(XPathException.class)
                    .hasMessageContaining("not allowed to read from the file system")
                    .hasMessageNotContaining(SECRET);
        }
        assertThat(received).isEmpty();
    }

    @Test
    void pathWithoutSchemeIsNotTheFileSystem() {
        // for nobody, not even a dba: a file is named with a file: URI
        final String barePath = secretFile.toAbsolutePath().toString();
        assertThatThrownBy(() -> query(dba(), post(bodyFrom(barePath))))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining("Could not resolve");
        assertThat(received).isEmpty();
    }

    @Test
    void pathThatIsNotAUriIsNotTheFileSystem() throws IOException {
        // a Windows path (C:\dir\file) is not a URI either, because of its backslashes; where a backslash is a
        // legal character in a file name, the same shape can be made and tested on any such system; on Windows
        // pathWithoutSchemeIsNotTheFileSystem above has the real thing
        assumeTrue(File.separatorChar == '/');
        final Path backslashed = directory.resolve("back\\slash.txt");
        Files.writeString(backslashed, SECRET, StandardCharsets.UTF_8);
        assertThatThrownBy(() -> query(dba(), post(bodyFrom(backslashed.toAbsolutePath().toString()))))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining("Could not resolve")
                .hasMessageNotContaining(SECRET);
        assertThat(received).isEmpty();
    }

    @Test
    void pathWithSpaceIsNotTheFileSystem() throws IOException {
        // a space makes the string no URI, which must not make it a file for the request builder either
        final Path spaced = directory.resolve("with space.txt");
        Files.writeString(spaced, SECRET, StandardCharsets.UTF_8);
        assertThatThrownBy(() -> query(dba(), post(bodyFrom(spaced.toAbsolutePath().toString()))))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining("Could not resolve")
                .hasMessageNotContaining(SECRET);
        assertThat(received).isEmpty();
    }
}
