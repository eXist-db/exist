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
package org.exist.xquery.functions.util;

import org.exist.EXistException;
import org.exist.security.PermissionDeniedException;
import org.exist.security.Subject;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.XPathException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.exist.security.ExternalAccess.NETWORK_ACCESS_DENIED;

/**
 * util:eval with a URI loads the query from that URI: it must not load it from outside the
 * database for a user who may not access where it is, and its error message must not carry the
 * text of what it loaded. A Java test, because it needs files on the file system.
 */
class EvalExternalAccessTest {

    @RegisterExtension
    static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    /** Not a query: evaluating it fails. */
    private static final String SECRET = "secret on the file system";
    private static final String STORED_SECRET = "secret in the database";

    @TempDir
    static Path directory;

    private static String secret;
    private static String query;

    @BeforeAll
    static void setup() throws Exception {
        final Path secretFile = directory.resolve("secret.txt");
        Files.writeString(secretFile, SECRET, StandardCharsets.UTF_8);
        secret = secretFile.toUri().toString();

        final Path queryFile = directory.resolve("query.xq");
        Files.writeString(queryFile, "1 + 1", StandardCharsets.UTF_8);
        query = queryFile.toUri().toString();

        query(dba(), """
                let $collection := xmldb:create-collection("/db", "test-eval-external")
                return (
                    sm:chmod(xs:anyURI($collection), "rwxr-xr-x"),
                    sm:chmod(xs:anyURI(xmldb:store($collection, "broken.xq", "%s", "application/xquery")), "rwxr-xr-x")
                )
                """.formatted(STORED_SECRET));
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

    private static String eval(final String uri) {
        return "util:eval(xs:anyURI('" + uri + "'))";
    }

    @Test
    void guestDoesNotEvaluateFile() {
        assertThatThrownBy(() -> query(guest(), eval(secret)))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining("not allowed to read from the file system")
                .hasMessageNotContaining(SECRET);
        assertThatThrownBy(() -> query(guest(), eval(query)))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining("not allowed to read from the file system");
    }

    @Test
    void guestDoesNotEvaluateFileWithUpperCaseScheme() {
        assertThatThrownBy(() -> query(guest(), eval("FILE" + secret.substring("file".length()))))
                .isInstanceOf(XPathException.class)
                .hasMessageNotContaining(SECRET);
    }

    @Test
    void guestDoesNotEvaluateRemoteUrl() {
        // nothing listens on that port: a refused connection would say so, not "not allowed"
        assertThatThrownBy(() -> query(guest(), eval("http://127.0.0.1:1/query.xq")))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
    }

    @Test
    void dbaEvaluatesFile() throws Exception {
        assertThat(query(dba(), eval(query))).isEqualTo("2");
    }

    @Test
    void errorDoesNotCarryTheTextOfAFile() {
        assertThatThrownBy(() -> query(dba(), eval(secret)))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining(secret)
                .hasMessageNotContaining(SECRET);
    }

    @Test
    void errorDoesNotCarryTheTextOfAStoredQuery() {
        assertThatThrownBy(() -> query(guest(), eval("/db/test-eval-external/broken.xq")))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining("/db/test-eval-external/broken.xq")
                .hasMessageNotContaining(STORED_SECRET);
    }

    @Test
    void errorCarriesTheExpressionTheCallerSupplied() {
        assertThatThrownBy(() -> query(guest(), "util:eval('1 + (')"))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining("Error while evaluating expression: 1 + (");
    }

    private static String evalWithVariableFrom(final String uri) {
        return "util:eval-with-context('$v', <static-context><variable name='v' source='" + uri + "'/></static-context>, false())";
    }

    @Test
    void variableSource() throws Exception {
        final Path xmlFile = directory.resolve("secret.xml");
        Files.writeString(xmlFile, "<secret>" + SECRET + "</secret>", StandardCharsets.UTF_8);
        final String xml = xmlFile.toUri().toString();

        assertThatThrownBy(() -> query(guest(), evalWithVariableFrom(xml)))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining("not allowed to read from the file system");
        assertThatThrownBy(() -> query(guest(), evalWithVariableFrom("http://127.0.0.1:1/v.xml")))
                .isInstanceOf(XPathException.class)
                .hasMessageContaining(NETWORK_ACCESS_DENIED);
        assertThat(query(dba(), evalWithVariableFrom(xml))).isEqualTo(SECRET);
    }
}
