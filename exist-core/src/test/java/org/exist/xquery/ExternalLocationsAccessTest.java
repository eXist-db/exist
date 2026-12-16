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
package org.exist.xquery;

import org.exist.EXistException;
import org.exist.security.PermissionDeniedException;
import org.exist.security.Subject;
import org.exist.source.FileSource;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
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
 * Ways to make the server read a file or fetch a URL which do not go through a function that
 * checks: a module import, the stylesheet of a transformation, an XInclude. They are refused where
 * the location is opened, in {@link org.exist.source.SourceFactory}, or where the stylesheet
 * or the included document is fetched.
 */
public class ExternalLocationsAccessTest {

    @ClassRule
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String SECRET = "secret on the file system";
    /** nothing listens on that port: a refused connection would say so, not "not allowed" */
    private static final String URL = "http://127.0.0.1:1/x";

    @ClassRule
    public static final TemporaryFolder TEMPORARY_FOLDER = new TemporaryFolder();

    private static Path directory;

    private static Path module;
    private static Path mainModule;
    private static Path stylesheet;
    private static Path xml;

    @BeforeClass
    public static void setUp() throws Exception {
        directory = TEMPORARY_FOLDER.getRoot().toPath();
        module = directory.resolve("mod.xqm");
        Files.write(module, ("module namespace m = 'urn:m'; declare function m:f() { '" + SECRET + "' };").getBytes(StandardCharsets.UTF_8));

        mainModule = directory.resolve("main.xq");
        Files.write(mainModule, ("import module namespace m = 'urn:m' at 'mod.xqm'; m:f()").getBytes(StandardCharsets.UTF_8));

        stylesheet = directory.resolve("t.xsl");
        Files.write(stylesheet, ("<xsl:stylesheet xmlns:xsl='http://www.w3.org/1999/XSL/Transform' version='1.0'>"
                + "<xsl:template match='/'><out>" + SECRET + "</out></xsl:template></xsl:stylesheet>").getBytes(StandardCharsets.UTF_8));

        xml = directory.resolve("secret.xml");
        Files.write(xml, ("<secret>" + SECRET + "</secret>").getBytes(StandardCharsets.UTF_8));

        // a document everybody can read, which includes a file and a URL
        query(dba(), "xmldb:store('/db', 'xi-file.xml', <r xmlns:xi='http://www.w3.org/2001/XInclude'><xi:include href='" + xml.toUri() + "'/></r>),"
                + " sm:chmod(xs:anyURI('/db/xi-file.xml'), 'rw-r--r--'),"
                + " xmldb:store('/db', 'xi-url.xml', <r xmlns:xi='http://www.w3.org/2001/XInclude'><xi:include href='" + URL + "'/></r>),"
                + " sm:chmod(xs:anyURI('/db/xi-url.xml'), 'rw-r--r--')");
    }

    private static String query(final Subject subject, final String query) throws EXistException, PermissionDeniedException, XPathException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(subject))) {
            return pool.getXQueryService().execute(broker, query, null).getStringValue();
        }
    }

    private static String run(final Subject subject, final Path queryFile) throws EXistException, PermissionDeniedException, XPathException, IOException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(subject))) {
            final XQuery xquery = pool.getXQueryService();
            final XQueryContext context = new XQueryContext(pool);
            // as XQueryServlet does for a query on the file system
            context.setModuleLoadPath(queryFile.getParent().toString());
            final CompiledXQuery compiled = xquery.compile(broker, context, new FileSource(queryFile, false));
            return xquery.execute(broker, compiled, null).getStringValue();
        }
    }

    private static Subject dba() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getSystemSubject();
    }

    private static Subject guest() {
        return existEmbeddedServer.getBrokerPool().getSecurityManager().getGuestSubject();
    }

    private static String importAt(final String location) {
        return "import module namespace m = 'urn:m' at '" + location + "'; m:f()";
    }

    private static String loadAt(final String location) {
        return "load-xquery-module('urn:m', map { 'location-hints': '" + location + "' })?functions(xs:QName('m:f'))?0()";
    }

    @Test
    public void dbaImportsModuleFromFile() throws Exception {
        assertThat(query(dba(), importAt(module.toUri().toString()))).isEqualTo(SECRET);
    }

    @Test
    public void guestDoesNotImportModuleFromFile() {
        for (final String location : new String[] { module.toUri().toString(), module.toString() }) {
            assertThatThrownBy(() -> query(guest(), importAt(location)))
                    .isInstanceOf(XPathException.class)
                    .hasMessageNotContaining(SECRET);
            assertThatThrownBy(() -> query(guest(), "declare namespace m = 'urn:m'; " + loadAt(location)))
                    .isInstanceOf(XPathException.class)
                    .hasMessageNotContaining(SECRET);
        }
    }

    @Test
    public void guestDoesNotImportModuleFromUrl() {
        assertThatThrownBy(() -> query(guest(), importAt(URL)))
                .isInstanceOf(XPathException.class)
                .hasStackTraceContaining(NETWORK_ACCESS_DENIED);
    }

    @Test
    public void guestDoesNotInspectModuleFromFile() {
        try {
            assertThat(query(guest(), "count(inspect:module-functions(xs:anyURI('" + module.toUri() + "')))")).isEqualTo("0");
        } catch (final Exception e) {
            assertThat(e).isInstanceOf(XPathException.class).hasMessageNotContaining(SECRET);
        }
    }

    /**
     * A query which is a file on the server, as a servlet may run it for whoever asks, gets no
     * more than the user who runs it: it imports a module from the file system for a dba only.
     */
    @Test
    public void queryOnTheFileSystemImportsItsModulesForDbaOnly() throws Exception {
        assertThat(run(dba(), mainModule)).isEqualTo(SECRET);
        assertThatThrownBy(() -> run(guest(), mainModule))
                .isInstanceOf(XPathException.class)
                .hasMessageNotContaining(SECRET);
    }

    @Test
    public void dbaTransformsWithStylesheetFromFile() throws Exception {
        assertThat(query(dba(), "transform:transform(<a/>, xs:anyURI('" + stylesheet.toUri() + "'), ())")).isEqualTo(SECRET);
    }

    @Test
    public void guestDoesNotTransformWithStylesheetFromFileOrUrl() {
        assertThatThrownBy(() -> query(guest(), "transform:transform(<a/>, xs:anyURI('" + stylesheet.toUri() + "'), ())"))
                .isInstanceOf(XPathException.class)
                .hasMessageNotContaining(SECRET);
        assertThatThrownBy(() -> query(guest(), "transform:transform(<a/>, xs:anyURI('" + URL + "'), ())"))
                .isInstanceOf(XPathException.class)
                .hasStackTraceContaining(NETWORK_ACCESS_DENIED);
    }

    @Test
    public void dbaGetsXIncludeOfFileExpanded() throws Exception {
        assertThat(query(dba(), "util:expand(doc('/db/xi-file.xml'), 'expand-xincludes=yes')")).isEqualTo(SECRET);
    }

    @Test
    public void guestDoesNotGetXIncludeOfFileExpanded() {
        try {
            assertThat(query(guest(), "util:expand(doc('/db/xi-file.xml'), 'expand-xincludes=yes')")).doesNotContain(SECRET);
        } catch (final Exception e) {
            assertThat(e).hasMessageNotContaining(SECRET).hasStackTraceContaining("not allowed to read from the file system");
        }
    }

    @Test
    public void guestDoesNotGetXIncludeOfUrlFetched() {
        try {
            query(guest(), "util:expand(doc('/db/xi-url.xml'), 'expand-xincludes=yes')");
        } catch (final Exception e) {
            // refused, not: connection refused
            assertThat(e).hasStackTraceContaining(NETWORK_ACCESS_DENIED);
        }
    }
}
