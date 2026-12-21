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
package org.exist.xquery.functions.xmldb;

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
import java.net.URISyntaxException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.exist.security.ExternalAccess.NETWORK_ACCESS_DENIED;

/**
 * xmldb:store and xmldb:store-files-from-pattern copy a file or a URL from outside the database
 * into it only for a user who may access where it is. The collection is writable by everybody, so
 * that it is never the permission of the collection which denies.
 */
public class XmldbStoreExternalAccessTest {

    @ClassRule
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(null, allowAnyUriConfig(), null, true, true);

    /**
     * On 6.x xmldb:store takes an xs:anyURI only if the xmldb module allows it in conf.xml; the
     * shipped conf.xml does not. With it allowed, the URI must still pass the check of the user.
     */
    private static Path allowAnyUriConfig() {
        try {
            return Paths.get(XmldbStoreExternalAccessTest.class.getClassLoader().getResource("org/exist/xmldb/allowAnyUri.xml").toURI());
        } catch (final URISyntaxException e) {
            throw new IllegalStateException(e);
        }
    }

    private static final String COLLECTION = "/db/store-external-access";
    private static final String SECRET = "secret on the file system";

    @ClassRule
    public static final TemporaryFolder TEMPORARY_FOLDER = new TemporaryFolder();

    private static Path directory;

    private static String fileUri;

    @BeforeClass
    public static void setUp() throws Exception {
        directory = TEMPORARY_FOLDER.getRoot().toPath();
        final Path file = directory.resolve("secret.xml");
        Files.write(file, ("<secret>" + SECRET + "</secret>").getBytes(StandardCharsets.UTF_8));
        fileUri = file.toUri().toString();

        query(dba(), String.format("(\n" +
                "    xmldb:create-collection('/db', 'store-external-access'),\n" +
                "    sm:chmod(xs:anyURI('%s'), 'rwxrwxrwx')\n" +
                ")\n", COLLECTION));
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

    private static String store(final String name, final String contents) {
        return String.format("xmldb:store('%s', '%s', %s)", COLLECTION, name, contents);
    }

    private static String storeFromPattern() {
        return String.format("xmldb:store-files-from-pattern('%s', '%s', '*.xml')", COLLECTION, directory.toString().replace("'", "''"));
    }

    private static void assertGuestDenied(final String name, final String query) throws Exception {
        assertThatThrownBy(() -> query(guest(), query))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining("not allowed to read from the file system")
                .hasMessageNotContaining(SECRET)
                .hasMessageNotContaining(directory.toString());
        assertThat(query(dba(), String.format("doc-available('%s/%s')", COLLECTION, name))).isEqualTo("false");
    }

    @Test
    public void dbaStoresFile() throws Exception {
        assertThat(query(dba(), store("dba-file.xml", "xs:anyURI('" + fileUri + "')")))
                .isEqualTo(COLLECTION + "/dba-file.xml");
        assertThat(query(dba(), String.format("doc('%s/dba-file.xml')/secret/string()", COLLECTION))).isEqualTo(SECRET);
    }

    @Test
    public void dbaStoresFilesFromPattern() throws Exception {
        assertThat(query(dba(), storeFromPattern())).isEqualTo(COLLECTION + "/secret.xml");
        assertThat(query(dba(), String.format("doc('%s/secret.xml')/secret/string()", COLLECTION))).isEqualTo(SECRET);
        query(dba(), String.format("xmldb:remove('%s', 'secret.xml')", COLLECTION));
    }

    @Test
    public void guestDoesNotStoreFile() throws Exception {
        assertGuestDenied("guest-file.xml", store("guest-file.xml", "xs:anyURI('" + fileUri + "')"));
    }

    @Test
    public void guestDoesNotStoreFileWithUpperCaseScheme() throws Exception {
        final String upperCase = "FILE" + fileUri.substring("file".length());
        assertGuestDenied("guest-upper.xml", store("guest-upper.xml", "xs:anyURI('" + upperCase + "')"));
    }

    @Test
    public void guestDoesNotStoreFilesFromPattern() throws Exception {
        assertGuestDenied("secret.xml", storeFromPattern());
    }

    @Test
    public void guestIsDeniedRemoteUrlBeforeAnythingConnects() {
        // nothing listens on that port: a refused connection would say so, not "not allowed"
        assertThatThrownBy(() -> query(guest(), store("guest-remote.xml", "xs:anyURI('http://127.0.0.1:1/x.xml')")))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
    }

    @Test
    public void guestStoresContentOfTheQuery() throws Exception {
        assertThat(query(guest(), store("guest-node.xml", "<a>node</a>"))).isEqualTo(COLLECTION + "/guest-node.xml");
        assertThat(query(guest(), store("guest-string.txt", "'string'"))).isEqualTo(COLLECTION + "/guest-string.txt");
        assertThat(query(dba(), String.format("doc('%s/guest-node.xml')/a/string()", COLLECTION))).isEqualTo("node");
    }
}
