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
package org.exist.xquery.functions.fn;

import org.exist.EXistException;
import org.exist.security.PermissionDeniedException;
import org.exist.security.Subject;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.XPathException;
import org.junit.BeforeClass;
import org.junit.Test;
import org.junit.ClassRule;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.exist.security.ExternalAccess.NETWORK_ACCESS_DENIED;

/**
 * fn:doc, fn:doc-available and fn:json-doc read a document outside the database only for a user
 * who may access where it is. A Java test, because it needs files on the file system.
 */
public class DocExternalAccessTest {

    @ClassRule
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String SECRET = "secret on the file system";

    @ClassRule
    public static final TemporaryFolder TEMPORARY_FOLDER = new TemporaryFolder();

    private static Path directory;

    private static String xml;
    private static String json;

    @BeforeClass
    public static void writeFiles() throws IOException {
        directory = TEMPORARY_FOLDER.getRoot().toPath();
        final Path xmlFile = directory.resolve("secret.xml");
        Files.write(xmlFile, ("<secret>" + SECRET + "</secret>").getBytes(StandardCharsets.UTF_8));
        xml = xmlFile.toUri().toString();

        final Path jsonFile = directory.resolve("secret.json");
        Files.write(jsonFile, ("{\"secret\": \"" + SECRET + "\"}").getBytes(StandardCharsets.UTF_8));
        json = jsonFile.toUri().toString();
    }

    private static String query(final Subject subject, final String query) throws EXistException, PermissionDeniedException, XPathException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(subject))) {
            return pool.getXQueryService().execute(broker, query, null).getStringValue();
        }
    }

    private static Subject dba() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getSystemSubject();
    }

    private static Subject guest() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getGuestSubject();
    }

    private static void assertGuestDenied(final String query) {
        assertThatThrownBy(() -> query(guest(), query))
                .isInstanceOf(XPathException.class)
                .hasMessageNotContaining(SECRET);
    }

    @Test
    public void dbaReadsFile() throws Exception {
        assertThat(query(dba(), "doc('" + xml + "')")).isEqualTo(SECRET);
        assertThat(query(dba(), "doc-available('" + xml + "')")).isEqualTo("true");
        assertThat(query(dba(), "json-doc('" + json + "')?secret")).isEqualTo(SECRET);
    }

    @Test
    public void guestDoesNotReadFile() throws Exception {
        assertGuestDenied("doc('" + xml + "')");
        assertGuestDenied("json-doc('" + json + "')?secret");
        assertThat(query(guest(), "doc-available('" + xml + "')")).isEqualTo("false");
    }

    @Test
    public void guestDoesNotReadFileWithUpperCaseScheme() {
        assertGuestDenied("doc('FILE" + xml.substring("file".length()) + "')");
        assertGuestDenied("json-doc('FILE" + json.substring("file".length()) + "')?secret");
    }

    @Test
    public void guestDoesNotReadFileThroughBaseUri() {
        final String prolog = "declare base-uri '" + directory.toUri() + "'; ";
        assertGuestDenied(prolog + "doc('secret.xml')");
        assertGuestDenied(prolog + "json-doc('secret.json')?secret");
    }

    @Test
    public void guestDoesNotReadTheConfigurationOnTheClassPath() throws Exception {
        // the test conf.xml is in a directory on the class path, as $EXIST_HOME/etc is on a server's
        for (final String query : new String[] {"doc('resource:conf.xml')/*/name()", "string-length(unparsed-text('resource:conf.xml'))"}) {
            assertThatThrownBy(() -> query(guest(), query))
                    .as(query)
                    .isInstanceOf(XPathException.class)
                    .hasMessageContaining("not allowed to read from the class path");
        }
        assertThat(query(dba(), "doc('resource:conf.xml')/*/name()")).isEqualTo("exist");
    }

    @Test
    public void guestIsDeniedRemoteUrlBeforeAnythingConnects() {
        // nothing listens on that port: a refused connection would say so, not "not allowed"
        assertThatThrownBy(() -> query(guest(), "doc('http://127.0.0.1:1/x.xml')"))
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
        assertThatThrownBy(() -> query(guest(), "json-doc('http://127.0.0.1:1/x.json')"))
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
    }
}
