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
package org.exist.storage.serializers;

import org.exist.dom.persistent.LockedDocument;
import org.exist.security.Subject;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.storage.lock.Lock.LockMode;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xmldb.XmldbURI;
import org.junit.Before;
import org.junit.Test;
import org.junit.Rule;
import org.junit.ClassRule;
import org.junit.rules.TemporaryFolder;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.exist.security.ExternalAccess.NETWORK_ACCESS_DENIED;

/**
 * The stylesheet a document is serialized with, the {@code _xsl} parameter of the REST server,
 * is fetched and run on behalf of the user who asks for the document: it must not be fetched from
 * outside the database, and must not write to the file system, for a user who may not do so.
 */
public class SerializerStylesheetExternalAccessTest {

    @ClassRule
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String COLLECTION = "/db/test-serializer-stylesheet";
    private static final XmldbURI DOCUMENT = XmldbURI.create(COLLECTION + "/doc.xml");
    private static final String STORED_STYLESHEET = COLLECTION + "/write.xsl";

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    private Path directory;

    private Path written;
    private Path stylesheetFile;

    @Before
    public void setup() throws Exception {
        directory = temporaryFolder.getRoot().toPath();
        written = directory.resolve("written.xml");
        stylesheetFile = directory.resolve("write.xsl");

        final String stylesheet = String.format("<xsl:stylesheet xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\" version=\"2.0\">\n" +
                "    <xsl:template match=\"/\">\n" +
                "        <xsl:result-document href=\"%s\"><written/></xsl:result-document>\n" +
                "        <done/>\n" +
                "    </xsl:template>\n" +
                "</xsl:stylesheet>\n", written.toUri());
        Files.write(stylesheetFile, (stylesheet).getBytes(StandardCharsets.UTF_8));

        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(dba()))) {
            pool.getXQueryService().execute(broker, String.format("let $collection := xmldb:create-collection(\"/db\", \"test-serializer-stylesheet\")\n" +
                    "return (\n" +
                    "    sm:chmod(xs:anyURI($collection), \"rwxr-xr-x\"),\n" +
                    "    sm:chmod(xs:anyURI(xmldb:store($collection, \"doc.xml\", <a/>)), \"rw-r--r--\"),\n" +
                    "    sm:chmod(xs:anyURI(xmldb:store($collection, \"write.xsl\", %s)), \"rw-r--r--\"),\n" +
                    "    sm:chmod(xs:anyURI(xmldb:store($collection, \"inside.xsl\",\n" +
                    "        <xsl:stylesheet xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\" version=\"2.0\">\n" +
                    "            <xsl:template match=\"/\"><inside/></xsl:template>\n" +
                    "        </xsl:stylesheet>)), \"rw-r--r--\")\n" +
                    ")\n", stylesheet), null);
        }
    }

    private static Subject dba() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getSystemSubject();
    }

    private static Subject guest() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getGuestSubject();
    }

    private static String serialize(final Subject subject, final String stylesheet) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(subject));
             final LockedDocument document = broker.getXMLResource(DOCUMENT, LockMode.READ_LOCK)) {
            final Serializer serializer = broker.borrowSerializer();
            try {
                serializer.setProperty(EXistOutputKeys.STYLESHEET, stylesheet);
                return serializer.serialize(document.getDocument());
            } finally {
                broker.returnSerializer(serializer);
            }
        }
    }

    @Test
    public void guestDoesNotFetchStylesheetFromFile() {
        assertThatThrownBy(() -> serialize(guest(), stylesheetFile.toUri().toString()))
                .hasMessageContaining("not allowed to read from the file system");
        assertThat(written).doesNotExist();
    }

    @Test
    public void guestDoesNotFetchStylesheetFromRemoteUrl() {
        // denied before anything connects: nothing listens on that port
        assertThatThrownBy(() -> serialize(guest(), "http://127.0.0.1:1/write.xsl"))
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
    }

    @Test
    public void guestDoesNotWriteWithStoredStylesheet() {
        assertThatThrownBy(() -> serialize(guest(), STORED_STYLESHEET))
                .isInstanceOf(Exception.class);
        assertThat(written).doesNotExist();
    }

    @Test
    public void dbaWritesWithStylesheetFromFile() throws Exception {
        assertThat(serialize(dba(), stylesheetFile.toUri().toString())).contains("<done/>");
        assertThat(written).exists();
    }

    @Test
    public void guestTransformsWithStoredStylesheetWhichStaysInside() throws Exception {
        assertThat(serialize(guest(), COLLECTION + "/inside.xsl")).contains("<inside/>");
    }
}
