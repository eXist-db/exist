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
package org.exist.xmlrpc;

import org.exist.security.PermissionDeniedException;
import org.exist.security.Submission;
import org.exist.test.ExistEmbeddedServer;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.charset.StandardCharsets;
import java.util.HashMap;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

/**
 * Who may submit a query or an update to the XML-RPC API, or name a stylesheet, is configured for the
 * database, and can be restricted further for the servlet with xquery-submission, xupdate-submission
 * and xsl-submission. A Java test, because this is about what the transport lets through.
 */
class XmlRpcSubmissionTest {

    @RegisterExtension
    static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String COLLECTION = "/db/test-xmlrpc-submission";
    private static final String XUPDATE = "<xu:modifications version=\"1.0\" xmlns:xu=\"http://www.xmldb.org/xupdate\">"
            + "<xu:append select=\"/r\"><a/></xu:append></xu:modifications>";

    @BeforeAll
    static void setup() throws Exception {
        // the database allows everything, so that it is the setting of the servlet which decides
        configure(Submission.ENABLED);

        connection(Submission.ENABLED, Submission.ENABLED, "admin").executeQuery(
                "let $c := xmldb:create-collection('/db', 'test-xmlrpc-submission') return ("
                        + "sm:chmod(xs:anyURI($c), 'rwxrwxrwx'), "
                        + "sm:chmod(xs:anyURI(xmldb:store($c, 'r.xml', <r/>)), 'rw-rw-rw-'), "
                        + "sm:chmod(xs:anyURI(xmldb:store($c, 's.xsl', <xsl:stylesheet xmlns:xsl='http://www.w3.org/1999/XSL/Transform' version='1.0'>"
                        + "<xsl:template match='/'><transformed/></xsl:template></xsl:stylesheet>)), 'rw-r--r--'), "
                        + "sm:chmod(xs:anyURI(xmldb:store($c, 'stored.xq', '1 + 1', 'application/xquery')), 'rwxr-xr-x'))",
                new HashMap<>());
    }

    private static void configure(final Submission database) {
        final org.exist.util.Configuration configuration = existEmbeddedServer.getBrokerPool().getConfiguration();
        configuration.setProperty(Submission.PROPERTY_XQUERY_SUBMISSION, database);
        configuration.setProperty(Submission.PROPERTY_XUPDATE_SUBMISSION, database);
        configuration.setProperty(Submission.PROPERTY_XSL_SUBMISSION, database);
    }

    private static RpcConnection connection(final Submission xquerySubmission, final Submission xupdateSubmission, final String user) throws Exception {
        final XmldbRequestProcessorFactory factory = new XmldbRequestProcessorFactory("exist", true, xquerySubmission, xupdateSubmission);
        final String password = "admin".equals(user) ? "" : user;
        return new RpcConnection(factory, null, factory.authenticate(user, password));
    }

    @Test
    void databaseDecidesUnlessConfigured() throws Exception {
        final XmldbRequestProcessorFactory factory = new XmldbRequestProcessorFactory("exist", true);
        final org.exist.util.Configuration configuration = existEmbeddedServer.getBrokerPool().getConfiguration();

        assertThat(factory.getXQuerySubmission()).isEqualTo(Submission.xquery(configuration));
        assertThat(factory.getXUpdateSubmission()).isEqualTo(Submission.xupdate(configuration));
        assertThat(factory.getXslSubmission()).isEqualTo(Submission.xsl(configuration));
    }


    @Test
    void servletCannotAllowMoreThanTheDatabase() throws Exception {
        try {
            configure(Submission.AUTHENTICATED);
            XmldbRequestProcessorFactory factory = new XmldbRequestProcessorFactory("exist", true, Submission.ENABLED, Submission.ENABLED, Submission.ENABLED);
            assertThat(factory.getXQuerySubmission()).isEqualTo(Submission.AUTHENTICATED);
            assertThat(factory.getXUpdateSubmission()).isEqualTo(Submission.AUTHENTICATED);
            assertThat(factory.getXslSubmission()).isEqualTo(Submission.AUTHENTICATED);

            final RpcConnection guest = new RpcConnection(factory, null, factory.authenticate("guest", "guest"));
            assertThatThrownBy(() -> guest.executeQuery("1 + 1", new HashMap<>()))
                    .hasStackTraceContaining("not allowed to submit XQuery");

            configure(Submission.DISABLED);
            factory = new XmldbRequestProcessorFactory("exist", true, Submission.ENABLED, Submission.AUTHENTICATED, null);
            assertThat(factory.getXQuerySubmission()).isEqualTo(Submission.DISABLED);
            assertThat(factory.getXUpdateSubmission()).isEqualTo(Submission.DISABLED);
            assertThat(factory.getXslSubmission()).isEqualTo(Submission.DISABLED);
        } finally {
            configure(Submission.ENABLED);
        }
    }

    @ParameterizedTest(name = "xquery-submission {0}, {1}: allowed {2}")
    @CsvSource({
            "AUTHENTICATED, guest, false",
            "AUTHENTICATED, admin, true",
            "DISABLED,                 admin, false",
            "DISABLED,                 guest, false",
            "ENABLED,                  guest, true",
    })
    void query(final Submission submission, final String user, final boolean allowed) throws Exception {
        final RpcConnection connection = connection(submission, Submission.ENABLED, user);
        final byte[] query = "1 + 1".getBytes(StandardCharsets.UTF_8);

        if (allowed) {
            assertThatCode(() -> connection.executeQuery("1 + 1", new HashMap<>())).doesNotThrowAnyException();
            assertThatCode(() -> connection.queryPT(query, new HashMap<>())).doesNotThrowAnyException();
            assertThatCode(() -> connection.compile("1 + 1", new HashMap<>())).doesNotThrowAnyException();
        } else {
            assertThatThrownBy(() -> connection.executeQuery("1 + 1", new HashMap<>()))
                    .hasStackTraceContaining("not allowed to submit XQuery");
            assertThatThrownBy(() -> connection.queryPT(query, new HashMap<>()))
                    .hasStackTraceContaining("not allowed to submit XQuery");
            assertThatThrownBy(() -> connection.query(query, 10, 1, new HashMap<>()))
                    .hasStackTraceContaining("not allowed to submit XQuery");
        }
    }

    @ParameterizedTest(name = "xupdate-submission {0}, {1}: allowed {2}")
    @CsvSource({
            "AUTHENTICATED, guest, false",
            "AUTHENTICATED, admin, true",
            "DISABLED,                 admin, false",
            "ENABLED,                  guest, true",
    })
    void update(final Submission submission, final String user, final boolean allowed) throws Exception {
        final RpcConnection connection = connection(Submission.ENABLED, submission, user);
        final byte[] xupdate = XUPDATE.getBytes(StandardCharsets.UTF_8);

        if (allowed) {
            assertThat(connection.xupdateResource(COLLECTION + "/r.xml", xupdate, "UTF-8")).isEqualTo(1);
            assertThat(connection.xupdate(COLLECTION, xupdate)).isEqualTo(1);
        } else {
            assertThatThrownBy(() -> connection.xupdateResource(COLLECTION + "/r.xml", xupdate, "UTF-8"))
                    .isInstanceOf(PermissionDeniedException.class)
                    .hasMessageContaining("not allowed to submit XUpdate");
            assertThatThrownBy(() -> connection.xupdate(COLLECTION, xupdate))
                    .isInstanceOf(PermissionDeniedException.class)
                    .hasMessageContaining("not allowed to submit XUpdate");
        }
    }

    @ParameterizedTest(name = "xsl-submission {0}, {1}: allowed {2}")
    @CsvSource({
            "AUTHENTICATED, guest, false",
            "AUTHENTICATED, admin, true",
            "DISABLED,      admin, false",
            "ENABLED,       guest, true",
    })
    void stylesheet(final Submission submission, final String user, final boolean allowed) throws Exception {
        final XmldbRequestProcessorFactory factory = new XmldbRequestProcessorFactory("exist", true, Submission.ENABLED, Submission.ENABLED, submission);
        final RpcConnection connection = new RpcConnection(factory, null, factory.authenticate(user, "admin".equals(user) ? "" : user));
        final String document = COLLECTION + "/r.xml";
        final HashMap<String, Object> documentsOwn = new HashMap<>();
        documentsOwn.put("process-xsl-pi", "yes");

        if (allowed) {
            assertThat(connection.getDocumentAsString(document, 0, COLLECTION + "/s.xsl")).contains("<transformed/>");
            assertThatCode(() -> connection.getDocumentAsString(document, documentsOwn)).doesNotThrowAnyException();
        } else {
            assertThatThrownBy(() -> connection.getDocumentAsString(document, 0, COLLECTION + "/s.xsl"))
                    .hasStackTraceContaining("not allowed to submit a stylesheet");
            assertThatThrownBy(() -> connection.getDocumentAsString(document, documentsOwn))
                    .hasStackTraceContaining("not allowed to submit a stylesheet");
        }
        // a document without a stylesheet is not affected
        assertThat(connection.getDocumentAsString(document, new HashMap<>())).contains("<r");
    }

    @Test
    void guestStillReadsAndExecutesWhatIsStored() throws Exception {
        final RpcConnection connection = connection(Submission.DISABLED, Submission.DISABLED, "guest");

        assertThat(connection.hasDocument(COLLECTION + "/r.xml")).isTrue();
        assertThat(connection.getCollectionDesc(COLLECTION)).isNotEmpty();
        assertThatCode(() -> connection.execute(COLLECTION + "/stored.xq", new HashMap<>())).doesNotThrowAnyException();
    }
}
