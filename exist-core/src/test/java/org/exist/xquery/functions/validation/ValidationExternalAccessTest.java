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
import static org.exist.security.ExternalAccess.NETWORK_ACCESS_DENIED;

/**
 * The validation functions parse a document the caller supplies, and fetch what that document, or
 * the caller, points to: an external entity, a DTD, a schema, the instance or the grammar itself.
 * None of that may reach the file system of the server or a remote host for a user who may not
 * access it. A Java test, because it needs a file on the file system and a socket to connect to.
 */
public class ValidationExternalAccessTest {

    @ClassRule
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String SECRET = "secret on the file system";
    private static final String PARSER_FEATURES = org.exist.util.XMLReaderPool.XmlParser.XML_PARSER_FEATURES_PROPERTY;

    private Object features;

    @Rule
    public final TemporaryFolder temporaryFolder = new TemporaryFolder();

    private Path directory;

    private String secretText;
    private String secretXml;

    private ServerSocket server;
    private final AtomicInteger connections = new AtomicInteger();
    private String remote;

    @Before
    public void setup() throws IOException {
        // what is tested is who may fetch an entity, which matters where conf.xml enables them;
        // JaxpExternalEntitiesTest tests what happens where it does not
        final org.exist.util.Configuration config = existEmbeddedServer.getBrokerPool().getConfiguration();
        features = config.getProperty(PARSER_FEATURES);
        final java.util.Map<String, Boolean> enabled = new java.util.HashMap<>();
        enabled.put(org.exist.Namespaces.SAX_EXTERNAL_GENERAL_ENTITIES, true);
        enabled.put(org.exist.Namespaces.SAX_EXTERNAL_PARAMETER_ENTITIES, true);
        config.setProperty(PARSER_FEATURES, enabled);

        directory = temporaryFolder.getRoot().toPath();
        final Path textFile = directory.resolve("secret.txt");
        Files.write(textFile, (SECRET).getBytes(StandardCharsets.UTF_8));
        secretText = textFile.toUri().toString();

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
        existEmbeddedServer.getBrokerPool().getConfiguration().setProperty(PARSER_FEATURES, features);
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

    private static String binary(final String xml) {
        // in an XQuery string literal & starts a reference
        return "util:string-to-binary('" + xml.replace("&", "&amp;").replace("'", "''") + "')";
    }

    private static String entity(final String systemId) {
        return "<!DOCTYPE r [<!ELEMENT r (#PCDATA)><!ENTITY x SYSTEM \"" + systemId + "\">]><r>&x;</r>";
    }

    private static String parameterEntity(final String systemId) {
        return "<!DOCTYPE r [<!ELEMENT r (#PCDATA)><!ENTITY % p SYSTEM \"" + systemId + "\"> %p;]><r/>";
    }

    private static String dtd(final String systemId) {
        return "<!DOCTYPE r SYSTEM \"" + systemId + "\"><r/>";
    }

    private static String schemaLocation(final String location) {
        return "<r xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:noNamespaceSchemaLocation=\"" + location + "\"/>";
    }

    @Test
    public void guestDoesNotReadFileThroughExternalEntity() throws Exception {
        final String instance = binary(entity(secretText));
        assertThat(query(guest(), "validation:jaxp-parse(" + instance + ", false(), ())")).doesNotContain(SECRET);
        assertThat(query(guest(), "validation:jaxp-report(" + instance + ", false())")).doesNotContain(SECRET);
        assertThat(query(guest(), "validation:jaxp(" + instance + ", false())")).doesNotContain(SECRET);
    }

    @Test
    public void guestDoesNotConnectThroughExternalEntity() throws Exception {
        query(guest(), "validation:jaxp-report(" + binary(entity(remote + "/entity.txt")) + ", false())");
        assertThat(connections).as("external general entity").hasValue(0);
    }

    @Test
    public void guestDoesNotConnectThroughParameterEntity() throws Exception {
        query(guest(), "validation:jaxp-report(" + binary(parameterEntity(remote + "/p.dtd")) + ", false())");
        assertThat(connections).as("external parameter entity").hasValue(0);
    }

    @Test
    public void guestDoesNotConnectThroughDtd() throws Exception {
        query(guest(), "validation:jaxp-report(" + binary(dtd(remote + "/r.dtd")) + ", false())");
        assertThat(connections).as("external DTD").hasValue(0);
    }

    @Test
    public void guestDoesNotConnectThroughSchemaLocation() throws Exception {
        query(guest(), "validation:jaxp-report(" + binary(schemaLocation(remote + "/r.xsd")) + ", false())");
        assertThat(connections).as("schema location").hasValue(0);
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
    public void dbaReadsFileThroughExternalEntity() throws Exception {
        assertThat(query(dba(), "validation:jaxp-parse(" + binary(entity(secretText)) + ", false(), ())")).contains(SECRET);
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
    public void guestDoesNotConnectWithSystemCatalog() throws Exception {
        query(guest(), "validation:jaxp-report(" + binary(entity(remote + "/entity.txt")) + ", false(), ())");
        assertThat(connections).as("external general entity").hasValue(0);
        query(guest(), "validation:jaxp-report(" + binary(dtd(remote + "/r.dtd")) + ", false(), ())");
        assertThat(connections).as("external DTD").hasValue(0);
        query(guest(), "validation:jaxp-report(" + binary(schemaLocation(remote + "/r.xsd")) + ", false(), ())");
        assertThat(connections).as("schema location").hasValue(0);
    }

    @Test
    public void guestDoesNotReachOutsideThroughOwnCatalog() throws Exception {
        final String catalog = "<catalog xmlns=\"urn:oasis:names:tc:entity:xmlns:xml:catalog\">"
                + "<system systemId=\"http://example.com/mapped.txt\" uri=\"" + secretText + "\"/>"
                + "<system systemId=\"http://example.com/mapped.dtd\" uri=\"" + remote + "/mapped.dtd\"/>"
                + "</catalog>";
        query(dba(), "let $c := xmldb:create-collection('/db', 'test-validation-external') return ("
                + "sm:chmod(xs:anyURI($c), 'rwxr-xr-x'), "
                + "sm:chmod(xs:anyURI(xmldb:store($c, 'catalog.xml', '" + catalog + "')), 'rw-r--r--'))");
        final String catalogUri = "xs:anyURI('/db/test-validation-external/catalog.xml')";

        assertThat(query(guest(), "validation:jaxp-parse(" + binary(entity("http://example.com/mapped.txt")) + ", false(), " + catalogUri + ")"))
                .doesNotContain(SECRET);
        query(guest(), "validation:jaxp-report(" + binary(dtd("http://example.com/mapped.dtd")) + ", false(), " + catalogUri + ")");
        assertThat(connections).as("DTD mapped to a remote URL").hasValue(0);

        assertThat(query(dba(), "validation:jaxp-parse(" + binary(entity("http://example.com/mapped.txt")) + ", false(), " + catalogUri + ")"))
                .contains(SECRET);
    }

    /**
     * Store a catalog and what it maps to, readable by the guest, and return the catalog's URI as an XQuery expression.
     */
    private static String storeCatalog(final String collection, final String catalogEntries) throws Exception {
        final String catalog = "<catalog xmlns=\"urn:oasis:names:tc:entity:xmlns:xml:catalog\">" + catalogEntries + "</catalog>";
        query(dba(), "let $c := xmldb:create-collection('/db', '" + collection + "') return ("
                + "sm:chmod(xs:anyURI($c), 'rwxr-xr-x'), "
                + "sm:chmod(xs:anyURI(xmldb:store($c, 'catalog.xml', '" + catalog + "')), 'rw-r--r--'), "
                + "sm:chmod(xs:anyURI(xmldb:store($c, 'm.xsd', <xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema' targetNamespace='urn:probe:ns'><xs:element name='r'/></xs:schema>)), 'rw-r--r--'), "
                + "sm:chmod(xs:anyURI(xmldb:store($c, 'plain.xsd', <xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'><xs:element name='r'/></xs:schema>)), 'rw-r--r--'), "
                + "sm:chmod(xs:anyURI(xmldb:store($c, 'm.dtd', '<!ELEMENT r EMPTY>', 'application/xml-dtd')), 'rw-r--r--'))");
        return "xs:anyURI('/db/" + collection + "/catalog.xml')";
    }

    @Test
    public void guestDoesNotConnectThroughSystemIdBesideAnotherMapping() throws Exception {
        // the catalog maps the namespace, not the schema location: the location is fetched as it is
        final String catalogUri = storeCatalog("test-validation-ns", "<uri name=\"urn:probe:ns\" uri=\"/db/test-validation-ns/m.xsd\"/>");
        final String instance = "<r xmlns=\"urn:probe:ns\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\""
                + " xsi:schemaLocation=\"urn:probe:ns " + remote + "/r.xsd\"/>";
        final String report = query(guest(), "validation:jaxp-report(" + binary(instance) + ", false(), " + catalogUri + ")");
        assertThat(connections).as("schema location beside a namespace mapping").hasValue(0);
        assertThat(report).contains(NETWORK_ACCESS_DENIED);

        final String fileInstance = "<r xmlns=\"urn:probe:ns\" xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\""
                + " xsi:schemaLocation=\"urn:probe:ns " + secretText + "\"/>";
        assertThat(query(guest(), "validation:jaxp-report(" + binary(fileInstance) + ", false(), " + catalogUri + ")"))
                .contains("not allowed to read from the file system");
    }

    @Test
    public void guestUsesWhatTheCatalogMapsTheSystemIdTo() throws Exception {
        final String catalogUri = storeCatalog("test-validation-sys",
                "<system systemId=\"http://example.com/r.xsd\" uri=\"/db/test-validation-sys/plain.xsd\"/>"
                + "<public publicId=\"-//probe//DTD r//EN\" uri=\"/db/test-validation-sys/m.dtd\"/>");
        final String mappedSystem = "<r xmlns:xsi=\"http://www.w3.org/2001/XMLSchema-instance\" xsi:noNamespaceSchemaLocation=\"http://example.com/r.xsd\"/>";
        assertThat(query(guest(), "validation:jaxp(" + binary(mappedSystem) + ", false(), " + catalogUri + ")")).isEqualTo("true()");

        // mapped by its public id: the catalog's copy is used, the system id is not fetched
        final String mappedPublic = "<!DOCTYPE r PUBLIC \"-//probe//DTD r//EN\" \"" + remote + "/r.dtd\"><r/>";
        assertThat(query(guest(), "validation:jaxp(" + binary(mappedPublic) + ", false(), " + catalogUri + ")")).isEqualTo("true()");
        assertThat(connections).as("system id of a DTD mapped by its public id").hasValue(0);
    }

    @Test
    public void guestDoesNotReachOutsideWithJaxv() throws Exception {
        final String schema = "<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\">"
                + "<xs:include schemaLocation=\"" + remote + "/included.xsd\"/>"
                + "<xs:element name=\"r\" type=\"xs:string\"/></xs:schema>";
        query(guest(), "validation:jaxv-report(<r/>, " + binary(schema) + ")");
        assertThat(connections).as("schema include").hasValue(0);

        final String plainSchema = "<xs:schema xmlns:xs=\"http://www.w3.org/2001/XMLSchema\"><xs:element name=\"r\" type=\"xs:string\"/></xs:schema>";
        final String report = query(guest(), "validation:jaxv-report(" + binary(entity(secretText)) + ", " + binary(plainSchema) + ")");
        assertThat(report).doesNotContain(SECRET);
        query(guest(), "validation:jaxv-report(" + binary(entity(remote + "/entity.txt")) + ", " + binary(plainSchema) + ")");
        assertThat(connections).as("external entity of the instance").hasValue(0);
    }

    @Test
    public void guestDoesNotReachOutsideWithJing() throws Exception {
        final String grammar = "<element name=\"r\" xmlns=\"http://relaxng.org/ns/structure/1.0\"><text/></element>";
        query(guest(), "validation:jing-report(" + binary(entity(remote + "/entity.txt")) + ", " + binary(grammar) + ")");
        assertThat(connections).as("external entity of the instance").hasValue(0);

        final String including = "<grammar xmlns=\"http://relaxng.org/ns/structure/1.0\"><include href=\"" + remote + "/included.rng\"/>"
                + "<start><element name=\"r\"><text/></element></start></grammar>";
        query(guest(), "validation:jing-report(<r/>, " + binary(including) + ")");
        assertThat(connections).as("grammar include").hasValue(0);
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

    @Test
    public void guestIsToldWhy() throws Exception {
        assertThat(query(guest(), "validation:jaxp-report(" + binary(entity(secretText)) + ", false())"))
                .contains("not allowed to read from the file system");
        assertThat(query(guest(), "validation:jaxp-report(" + binary(dtd(remote + "/r.dtd")) + ", false())"))
                .contains(NETWORK_ACCESS_DENIED);
    }
}
