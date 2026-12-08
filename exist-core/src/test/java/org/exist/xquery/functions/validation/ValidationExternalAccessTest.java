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
package org.exist.xquery.functions.validation;

import org.exist.EXistException;
import org.exist.security.PermissionDeniedException;
import org.exist.security.Subject;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.XPathException;
import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;
import org.junit.ClassRule;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The validation functions fetch what the caller points them to: the instance, a grammar or a
 * catalog given as a URI. None of that may reach the file system of the server or a remote host
 * for a user who may not access it. A Java test, because it needs a file on the file system and a
 * socket to connect to.
 */
public class ValidationExternalAccessTest {

    @ClassRule
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String SECRET = "secret on the file system";

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    private Path directory;

    private String secretXml;

    private ServerSocket server;
    private final AtomicInteger connections = new AtomicInteger();
    private String remote;

    @Before
    public void setup() throws IOException {
        directory = temporaryFolder.getRoot().toPath();
        final Path xmlFile = directory.resolve("secret.xml");
        Files.write(xmlFile, ("<secret>" + SECRET + "</secret>").getBytes(StandardCharsets.UTF_8));
        secretXml = xmlFile.toUri().toString();

        // a host on the loopback interface which counts who connects, and hangs up
        server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress());
        remote = "http://127.0.0.1:" + server.getLocalPort();
        final Thread acceptor = new Thread(() -> {
            while (!server.isClosed()) {
                try (final Socket socket = server.accept()) {
                    connections.incrementAndGet();
                } catch (final IOException e) {
                    // closed
                }
            }
        }, "validation-external-access-test");
        acceptor.setDaemon(true);
        acceptor.start();
    }

    @After
    public void closeServer() throws IOException {
        server.close();
    }

    /**
     * Run a query, and return its result or the message of its error: either may disclose.
     */
    private static String query(final Subject subject, final String query) throws EXistException, PermissionDeniedException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(subject))) {
            return pool.getXQueryService().execute(broker,
                    "serialize((" + query + "), map { 'method': 'adaptive' })", null).getStringValue();
        } catch (final XPathException e) {
            return "ERROR: " + e.getMessage();
        }
    }

    private static Subject dba() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getSystemSubject();
    }

    private static Subject guest() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getGuestSubject();
    }

    @Test
    public void guestDoesNotReadFileAsInstance() throws Exception {
        assertThat(query(guest(), "validation:jaxp-parse(xs:anyURI('" + secretXml + "'), false(), ())")).doesNotContain(SECRET);
    }

    @Test
    public void guestDoesNotConnectForInstance() throws Exception {
        query(guest(), "validation:jaxp-report(xs:anyURI('" + remote + "/instance.xml'), false())");
        assertThat(connections).as("jaxp instance").hasValue(0);
        query(guest(), "validation:jaxv-report(xs:anyURI('" + remote + "/instance.xml'), xs:anyURI('/db/no-such.xsd'))");
        assertThat(connections).as("jaxv instance").hasValue(0);
        query(guest(), "validation:jing-report(xs:anyURI('" + remote + "/instance.xml'), xs:anyURI('/db/no-such.rng'))");
        assertThat(connections).as("jing instance").hasValue(0);
    }

    @Test
    public void guestDoesNotConnectForGrammar() throws Exception {
        query(guest(), "validation:jaxv-report(<a/>, xs:anyURI('" + remote + "/grammar.xsd'))");
        assertThat(connections).as("jaxv grammar").hasValue(0);
        query(guest(), "validation:jing-report(<a/>, xs:anyURI('" + remote + "/grammar.rng'))");
        assertThat(connections).as("jing grammar").hasValue(0);
        query(guest(), "validation:pre-parse-grammar(xs:anyURI('" + remote + "/grammar.xsd'))");
        assertThat(connections).as("pre-parse-grammar").hasValue(0);
    }

    @Test
    public void guestDoesNotReadCatalogOutsideTheDatabase() throws Exception {
        final Path catalogFile = directory.resolve("catalog.xml");
        Files.write(catalogFile, ("<catalog xmlns=\"urn:oasis:names:tc:entity:xmlns:xml:catalog\"/>").getBytes(StandardCharsets.UTF_8));
        assertThat(query(guest(), "validation:jaxp-report(<r/>, false(), xs:anyURI('" + catalogFile.toUri() + "'))"))
                .contains("not allowed to read from the file system");
        query(guest(), "validation:jaxp-report(<r/>, false(), xs:anyURI('" + remote + "/catalog.xml'))");
        assertThat(connections).as("catalog").hasValue(0);
    }

    @Test
    public void dbaReadsFileAsInstance() throws Exception {
        assertThat(query(dba(), "validation:jaxp-parse(xs:anyURI('" + secretXml + "'), false(), ())")).contains(SECRET);
    }

    @Test
    public void guestValidatesWithWhatIsInTheDatabase() throws Exception {
        query(dba(), "let $c := xmldb:create-collection('/db', 'test-validation-db') return ("
                + "sm:chmod(xs:anyURI($c), 'rwxr-xr-x'), "
                + "sm:chmod(xs:anyURI(xmldb:store($c, 'r.xsd', <xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'><xs:element name='r' type='xs:integer'/></xs:schema>)), 'rw-r--r--'), "
                + "sm:chmod(xs:anyURI(xmldb:store($c, 'valid.xml', <r xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' xsi:noNamespaceSchemaLocation='r.xsd'>1</r>)), 'rw-r--r--'), "
                + "sm:chmod(xs:anyURI(xmldb:store($c, 'invalid.xml', <r xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' xsi:noNamespaceSchemaLocation='r.xsd'>one</r>)), 'rw-r--r--'))");

        assertThat(query(guest(), "validation:jaxp(doc('/db/test-validation-db/valid.xml'), false())")).isEqualTo("true()");
        assertThat(query(guest(), "validation:jaxp(doc('/db/test-validation-db/invalid.xml'), false())")).isEqualTo("false()");
        assertThat(query(guest(), "validation:jaxv(doc('/db/test-validation-db/valid.xml'), xs:anyURI('/db/test-validation-db/r.xsd'))")).isEqualTo("true()");
        assertThat(query(guest(), "validation:jaxv(doc('/db/test-validation-db/invalid.xml'), doc('/db/test-validation-db/r.xsd'))")).isEqualTo("false()");
    }
}
