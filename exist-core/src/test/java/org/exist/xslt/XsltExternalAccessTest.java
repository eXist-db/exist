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
package org.exist.xslt;

import org.exist.EXistException;
import org.exist.security.PermissionDeniedException;
import org.exist.security.Subject;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.XPathException;
import org.exist.xquery.value.Sequence;
import org.junit.Before;
import org.junit.Test;
import org.junit.Rule;
import org.junit.ClassRule;
import org.junit.rules.TemporaryFolder;

import java.io.IOException;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.exist.security.ExternalAccess.NETWORK_ACCESS_DENIED;

/**
 * A stylesheet which is run by the transform module must not reach the file system of the server
 * for a user who is not a dba: neither to write with xsl:result-document, nor to read with
 * unparsed-text(). A Java test, because it has to look at the file system.
 */
public class XsltExternalAccessTest {

    @ClassRule
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String SECRET = "secret on the file system";

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    private Path directory;

    private Path written;
    private Path secret;
    private Path secretXml;
    private Path imported;

    @Before
    public void writeSecret() throws IOException {
        directory = temporaryFolder.getRoot().toPath();
        written = directory.resolve("written.xml");
        secret = directory.resolve("secret.txt");
        Files.write(secret, (SECRET).getBytes(StandardCharsets.UTF_8));
        secretXml = directory.resolve("secret.xml");
        Files.write(secretXml, ("<secret>" + SECRET + "</secret>").getBytes(StandardCharsets.UTF_8));
        imported = directory.resolve("imported.xsl");
        Files.write(imported, (String.format("<xsl:stylesheet xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\" version=\"2.0\">\n" +
                "    <xsl:template match=\"/\"><imported>%s</imported></xsl:template>\n" +
                "</xsl:stylesheet>\n", SECRET)).getBytes(StandardCharsets.UTF_8));
    }

    private static String resultDocument(final String href) {
        return String.format("<xsl:stylesheet xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\" version=\"2.0\">\n" +
                "    <xsl:template match=\"/\">\n" +
                "        <xsl:result-document href=\"%s\"><written/></xsl:result-document>\n" +
                "        <done/>\n" +
                "    </xsl:template>\n" +
                "</xsl:stylesheet>\n", href);
    }

    private static String unparsedText(final String href) {
        return String.format("<xsl:stylesheet xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\" version=\"2.0\">\n" +
                "    <xsl:template match=\"/\">\n" +
                "        <r><xsl:value-of select=\"unparsed-text('%s')\"/></r>\n" +
                "    </xsl:template>\n" +
                "</xsl:stylesheet>\n", href);
    }

    private static String select(final String expression) {
        return String.format("<xsl:stylesheet xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\" version=\"2.0\">\n" +
                "    <xsl:template match=\"/\">\n" +
                "        <r><xsl:value-of select=\"%s\"/></r>\n" +
                "    </xsl:template>\n" +
                "</xsl:stylesheet>\n", expression);
    }

    private static String importing(final String href) {
        return String.format("<xsl:stylesheet xmlns:xsl=\"http://www.w3.org/1999/XSL/Transform\" version=\"2.0\">\n" +
                "    <xsl:import href=\"%s\"/>\n" +
                "</xsl:stylesheet>\n", href);
    }

    private static String transform(final String stylesheet) {
        return "transform:transform(<a/>, " + stylesheet + ", ())";
    }

    private static String fnTransform(final String stylesheet) {
        return "fn:transform(map { 'stylesheet-node': document { " + stylesheet + " }, 'source-node': document { <a/> } })?output";
    }

    private static String streamTransform(final String stylesheet) {
        // stream-transform writes to the HTTP response, which there is none of here: it fails
        // after the transformation has run, which is all that matters
        return "transform:stream-transform(<a/>, " + stylesheet + ", ())";
    }

    private static String query(final Subject subject, final String query) throws EXistException, PermissionDeniedException, XPathException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(subject))) {
            final Sequence result = pool.getXQueryService().execute(broker, query, null);
            return result.getStringValue();
        }
    }

    private static Subject dba() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getSystemSubject();
    }

    private static Subject guest() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getGuestSubject();
    }

    @Test
    public void guestDoesNotWriteResultDocumentToFile() {
        assertThatThrownBy(() -> query(guest(), transform(resultDocument(written.toUri().toString()))))
                .isInstanceOf(XPathException.class);
        assertThat(written).doesNotExist();
    }

    @Test
    public void guestDoesNotWriteResultDocumentToFileWithUpperCaseScheme() {
        final String href = "FILE" + written.toUri().toString().substring("file".length());
        assertThatThrownBy(() -> query(guest(), transform(resultDocument(href))))
                .isInstanceOf(XPathException.class);
        assertThat(written).doesNotExist();
    }

    @Test
    public void guestDoesNotWriteResultDocumentToFileWithStreamTransform() {
        assertThatThrownBy(() -> query(guest(), streamTransform(resultDocument(written.toUri().toString()))))
                .isInstanceOf(XPathException.class);
        assertThat(written).doesNotExist();
    }

    @Test
    public void dbaWritesResultDocumentToFile() throws Exception {
        query(dba(), transform(resultDocument(written.toUri().toString())));
        assertThat(written).exists().content().contains("<written/>");
    }

    @Test
    public void resultDocumentWithoutSchemeIsNotWrittenToFile() throws IOException {
        // a path without a scheme is not a file, not even for a dba
        final String path = written.toUri().getRawPath();
        assertThatThrownBy(() -> query(dba(), transform(resultDocument(path))))
                .isInstanceOf(XPathException.class);
        assertThat(written).doesNotExist();

        assertThatThrownBy(() -> query(dba(), transform(resultDocument("relative-written.xml"))))
                .isInstanceOf(XPathException.class);
        assertThat(Paths.get("relative-written.xml")).doesNotExist();
    }

    @Test
    public void guestDoesNotReadFileWithUnparsedText() {
        assertThatThrownBy(() -> query(guest(), transform(unparsedText(secret.toUri().toString()))))
                .isInstanceOf(XPathException.class)
                .hasMessageNotContaining(SECRET);
    }

    @Test
    public void dbaReadsFileWithUnparsedText() throws Exception {
        assertThat(query(dba(), transform(unparsedText(secret.toUri().toString())))).isEqualTo(SECRET);
    }

    @Test
    public void guestDoesNotReadFileWithUnparsedTextInFnTransform() {
        assertThatThrownBy(() -> query(guest(), fnTransform(unparsedText(secret.toUri().toString()))))
                .isInstanceOf(XPathException.class)
                .hasMessageNotContaining(SECRET);
    }

    @Test
    public void dbaReadsFileWithUnparsedTextInFnTransform() throws Exception {
        assertThat(query(dba(), fnTransform(unparsedText(secret.toUri().toString())))).isEqualTo(SECRET);
    }

    @Test
    public void fnTransformDoesNotWriteResultDocumentToFile() throws Exception {
        // fn:transform returns result documents in its result map, for everybody
        query(dba(), fnTransform(resultDocument(written.toUri().toString())));
        assertThat(written).doesNotExist();
        query(guest(), fnTransform(resultDocument(written.toUri().toString())));
        assertThat(written).doesNotExist();
    }

    private void assertGuestDenied(final String query) {
        assertThatThrownBy(() -> query(guest(), query))
                .isInstanceOf(XPathException.class)
                .hasMessageNotContaining(SECRET);
    }

    /**
     * In XSLT 2.0 a document() which cannot be retrieved is a recoverable error, and Saxon 9.9
     * recovers with an empty sequence: guest gets nothing instead of an error.
     */
    private void assertGuestGetsNothing(final String query) throws Exception {
        assertThat(query(guest(), query)).isEmpty();
    }

    @Test
    public void documentFunction() throws Exception {
        final String stylesheet = select("document('" + secretXml.toUri() + "')");
        assertGuestGetsNothing(transform(stylesheet));
        assertGuestGetsNothing(fnTransform(stylesheet));
        assertThat(query(dba(), transform(stylesheet))).isEqualTo(SECRET);
        assertThat(query(dba(), fnTransform(stylesheet))).isEqualTo(SECRET);
    }

    @Test
    public void docFunction() throws Exception {
        final String stylesheet = select("doc('" + secretXml.toUri() + "')");
        assertGuestDenied(transform(stylesheet));
        assertGuestDenied(fnTransform(stylesheet));
        assertThat(query(dba(), transform(stylesheet))).isEqualTo(SECRET);
        assertThat(query(dba(), fnTransform(stylesheet))).isEqualTo(SECRET);
    }

    @Test
    public void collectionFunction() throws Exception {
        final String stylesheet = select("collection('" + directory.toUri() + "?select=secret.xml')");
        assertGuestDenied(transform(stylesheet));
        assertGuestDenied(fnTransform(stylesheet));
        assertThat(query(dba(), transform(stylesheet))).isEqualTo(SECRET);
    }

    @Test
    public void importedStylesheet() throws Exception {
        final String stylesheet = importing(imported.toUri().toString());
        assertGuestDenied(transform(stylesheet));
        assertGuestDenied(fnTransform(stylesheet));
        assertThat(query(dba(), transform(stylesheet))).isEqualTo(SECRET);
        assertThat(query(dba(), fnTransform(stylesheet))).isEqualTo(SECRET);
    }

    /**
     * document() recovers from the refusal with an empty sequence (see above), so what shows that
     * it was refused is that nothing connected.
     */
    @Test
    public void documentFunctionDoesNotConnect() throws Exception {
        try (final ServerSocket server = new ServerSocket(0, 50, InetAddress.getLoopbackAddress())) {
            final AtomicInteger connections = new AtomicInteger();
            final Thread acceptor = new Thread(() -> {
                while (!server.isClosed()) {
                    try (final Socket socket = server.accept()) {
                        connections.incrementAndGet();
                    } catch (final IOException e) {
                        // closed
                    }
                }
            });
            acceptor.setDaemon(true);
            acceptor.start();

            final String stylesheet = select("document('http://127.0.0.1:" + server.getLocalPort() + "/x.xml')");
            assertGuestGetsNothing(transform(stylesheet));
            assertGuestGetsNothing(fnTransform(stylesheet));
            assertThat(connections).hasValue(0);
        }
    }

    @Test
    public void remoteUrlIsDeniedBeforeAnythingConnects() {
        // nothing listens on that port: a refused connection would say so, not "not allowed"
        final String text = "unparsed-text('http://127.0.0.1:1/x.txt')";
        assertThatThrownBy(() -> query(guest(), transform(select(text))))
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
        assertThatThrownBy(() -> query(guest(), fnTransform(select(text))))
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
        assertThatThrownBy(() -> query(guest(), transform(importing("http://127.0.0.1:1/x.xsl"))))
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
    }
}
