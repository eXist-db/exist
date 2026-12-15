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

import com.evolvedbinary.j8fu.tuple.Tuple2;
import org.exist.Namespaces;
import org.exist.resolver.ResolverFactory;
import org.exist.security.Subject;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.exist.util.Configuration;
import org.exist.util.XMLReaderObjectFactory;
import org.exist.util.XMLReaderPool;
import org.exist.xquery.XPathException;
import org.xml.sax.InputSource;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import static com.evolvedbinary.j8fu.tuple.Tuple.Tuple;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * The functions validation:jaxp* follow the parser features of conf.xml, for a dba as well: who validates
 * a document has not chosen what its entities point to. The files of the system catalog are the exception.
 */
class JaxpExternalEntitiesTest {

    @RegisterExtension
    static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String SECRET = "secret on the file system";
    private static final String XHTML = "<html xmlns='http://www.w3.org/1999/xhtml'><head><title>t</title></head><body><p>[&nbsp;]</p></body></html>";

    private Path directory;
    private Path secretText;
    private Path secretDtd;
    private Object features;
    private Object resolver;

    @BeforeEach
    void setup() throws Exception {
        directory = Files.createTempDirectory("jaxp-entities");
        secretText = file("secret.txt", SECRET);
        secretDtd = file("secret.dtd", "<!ENTITY x '" + SECRET + "'>");

        final Configuration config = config();
        features = config.getProperty(XMLReaderPool.XmlParser.XML_PARSER_FEATURES_PROPERTY);
        resolver = config.getProperty(XMLReaderObjectFactory.CATALOG_RESOLVER);

        // as shipped
        final Path catalog = Paths.get("../exist-jetty-config/src/main/resources/webapp/WEB-INF/catalog.xml").toRealPath();
        config.setProperty(XMLReaderObjectFactory.CATALOG_RESOLVER, resolver(catalog));
        features(false, false);
    }

    @AfterEach
    void restore() {
        config().setProperty(XMLReaderPool.XmlParser.XML_PARSER_FEATURES_PROPERTY, features);
        config().setProperty(XMLReaderObjectFactory.CATALOG_RESOLVER, resolver);
        org.exist.util.FileUtils.deleteQuietly(directory);
    }

    private static Configuration config() {
        return existEmbeddedServer.getBrokerPool().getConfiguration();
    }

    private static Object resolver(final Path catalog) throws Exception {
        final Tuple2<String, Optional<InputSource>> entry = Tuple(catalog.toUri().toString(), Optional.empty());
        return ResolverFactory.newResolver(Collections.singletonList(entry));
    }

    private static void features(final boolean general, final boolean parameter) {
        final Map<String, Boolean> values = new HashMap<>();
        values.put(Namespaces.SAX_EXTERNAL_GENERAL_ENTITIES, general);
        values.put(Namespaces.SAX_EXTERNAL_PARAMETER_ENTITIES, parameter);
        config().setProperty(XMLReaderPool.XmlParser.XML_PARSER_FEATURES_PROPERTY, values);
    }

    private Path file(final String name, final String content) throws Exception {
        return Files.write(directory.resolve(name), content.getBytes(StandardCharsets.UTF_8));
    }

    private static String binary(final String xml) {
        return "util:string-to-binary('" + xml.replace("&", "&amp;").replace("'", "''") + "')";
    }

    /** Runs as a dba, who may read the file system. */
    private static String query(final String query) throws Exception {
        return query(existEmbeddedServer.getBrokerPool().getSecurityManager().getSystemSubject(), query);
    }

    private static String query(final Subject subject, final String query) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(subject))) {
            return pool.getXQueryService().execute(broker, "string((" + query + ")[1])", null).getStringValue();
        } catch (final XPathException e) {
            return "ERROR: " + e.getMessage();
        }
    }

    private static String parse(final String xml) throws Exception {
        return query("validation:jaxp-parse(" + binary(xml) + ", false(), ())");
    }

    private String generalEntity() {
        return "<!DOCTYPE r [<!ELEMENT r (#PCDATA)><!ENTITY x SYSTEM '" + secretText.toUri() + "'>]><r>[&x;]</r>";
    }

    private String parameterEntity() {
        return "<!DOCTYPE r [<!ELEMENT r (#PCDATA)><!ENTITY % p SYSTEM '" + secretDtd.toUri() + "'> %p;]><r>[&x;]</r>";
    }

    @Test
    void generalEntityFollowsItsFeature() throws Exception {
        assertThat(parse(generalEntity())).contains("External entity 'x' is not allowed").doesNotContain(SECRET);
        assertThat(query("validation:jaxp(" + binary(generalEntity()) + ", false(), ())")).isEqualTo("false");
        features(true, false);
        assertThat(parse(generalEntity())).isEqualTo("[" + SECRET + "]");
    }

    @Test
    void parameterEntityFollowsItsFeature() throws Exception {
        assertThat(parse(parameterEntity())).contains("External entity '%p' is not allowed").doesNotContain(SECRET);
        features(false, true);
        assertThat(parse(parameterEntity())).isEqualTo("[" + SECRET + "]");
    }

    @Test
    void xhtmlHasItsNamedEntities() throws Exception {
        final String strict = "<!DOCTYPE html PUBLIC '-//W3C//DTD XHTML 1.0 Strict//EN' 'http://www.w3.org/TR/xhtml1/DTD/xhtml1-strict.dtd'>" + XHTML;
        assertThat(parse(strict)).contains("[\u00a0]");
        final String modular = "<!DOCTYPE html PUBLIC '-//W3C//DTD XHTML 1.1//EN' 'http://www.w3.org/TR/xhtml11/DTD/xhtml11.dtd'>" + XHTML;
        assertThat(parse(modular)).contains("[\u00a0]");
        assertThat(query("validation:jaxp(" + binary(strict) + ", false(), ())")).isEqualTo("true");
    }

    @Test
    void catalogOfTheCallerMakesNoException() throws Exception {
        final Path catalog = file("catalog.xml", "<catalog xmlns='urn:oasis:names:tc:entity:xmlns:xml:catalog'>"
                + "<public publicId='-//probe//ENTITIES p//EN' uri='" + secretDtd.toUri() + "'/></catalog>");
        final String instance = "<!DOCTYPE r [<!ELEMENT r (#PCDATA)><!ENTITY % p PUBLIC '-//probe//ENTITIES p//EN' 'p.ent'> %p;]><r>[&x;]</r>";
        final String query = "validation:jaxp-parse(" + binary(instance) + ", false(), xs:anyURI('" + catalog.toUri() + "'))";
        assertThat(query(query)).doesNotContain(SECRET);

        // the same as system catalog
        config().setProperty(XMLReaderObjectFactory.CATALOG_RESOLVER, resolver(catalog));
        assertThat(query(query)).isEqualTo("[" + SECRET + "]");
    }

    @Test
    void schemaOfXsd11ReadsNoEntity() throws Exception {
        // these schemas are checked by another parser than the rest
        final Path schema = file("v11.xsd", "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema' xmlns:vc='http://www.w3.org/2007/XMLSchema-versioning'"
                + " vc:minVersion='1.1'><xs:element name='r'><xs:complexType mixed='true'><xs:assert test='true()'/></xs:complexType></xs:element></xs:schema>");
        final String root = "<r xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' xsi:noNamespaceSchemaLocation='" + schema.toUri() + "'>[&x;]</r>";
        final String general = "<!DOCTYPE r [<!ENTITY x SYSTEM '" + secretText.toUri() + "'>]>" + root;
        final String parameter = "<!DOCTYPE r [<!ENTITY % p SYSTEM '" + secretDtd.toUri() + "'> %p;]>" + root;

        assertThat(parse(general)).contains("is not allowed").doesNotContain(SECRET);
        assertThat(parse(parameter)).doesNotContain(SECRET);
        features(true, true);
        assertThat(parse(general)).contains(SECRET);
        assertThat(parse(parameter)).contains(SECRET);
    }

    /** Valid only if the schema got the secret out of its external entity. */
    private String validatesAgainstSecretInSchema(final String attributes, final String facet) throws Exception {
        final Path schema = file("entity.xsd", "<!DOCTYPE xs:schema [<!ENTITY % p SYSTEM '" + secretDtd.toUri() + "'> %p;]>"
                + "<xs:schema xmlns:xs='http://www.w3.org/2001/XMLSchema'" + attributes + "><xs:element name='r'><xs:simpleType>"
                + "<xs:restriction base='xs:string'><xs:enumeration value='&x;'/>" + facet + "</xs:restriction></xs:simpleType></xs:element></xs:schema>");
        return query("validation:jaxp(" + binary("<r xmlns:xsi='http://www.w3.org/2001/XMLSchema-instance' xsi:noNamespaceSchemaLocation='"
                + schema.toUri() + "'>" + SECRET + "</r>") + ", false(), ())");
    }

    @Test
    void entityOfASchemaFollowsTheFeature() throws Exception {
        assertThat(validatesAgainstSecretInSchema("", "")).isEqualTo("false");
        features(true, true);
        assertThat(validatesAgainstSecretInSchema("", "")).isEqualTo("true");
    }

    @Test
    void entityOfAnXsd11SchemaFollowsTheFeature() throws Exception {
        final String version = " xmlns:vc='http://www.w3.org/2007/XMLSchema-versioning' vc:minVersion='1.1'";
        final String assertion = "<xs:assertion test='true()'/>";
        assertThat(validatesAgainstSecretInSchema(version, assertion)).isEqualTo("false");
        features(true, true);
        assertThat(validatesAgainstSecretInSchema(version, assertion)).isEqualTo("true");
    }

    @Test
    void guestIsToldThatTheFileIsNotForThem() throws Exception {
        final Subject guest = existEmbeddedServer.getBrokerPool().getSecurityManager().getGuestSubject();
        for (final String instance : new String[]{generalEntity(), parameterEntity()}) {
            assertThat(query(guest, "validation:jaxp-parse(" + binary(instance) + ", false(), ())"))
                    .contains("not allowed to read from the file system").doesNotContain(SECRET);
        }
    }

    @Test
    void dtdInTheDatabaseMayConsistOfSeveralFiles() throws Exception {
        final String collection = "/db/test-jaxp-split-dtd";
        query("let $c := xmldb:create-collection('/db', 'test-jaxp-split-dtd') return ("
                + "sm:chmod(xs:anyURI($c), 'rwxr-xr-x'),"
                + "for $f in (xmldb:store($c, 'main.dtd', '<!ENTITY % part SYSTEM \"part.ent\"> %part; <!ELEMENT r (#PCDATA)>', 'application/xml-dtd'),"
                + "xmldb:store($c, 'mapped.dtd', '<!ENTITY % part PUBLIC \"-//probe//ENTITIES part//EN\" \"http://example.com/part.ent\"> %part; <!ELEMENT r (#PCDATA)>', 'application/xml-dtd'),"
                + "xmldb:store($c, 'part.ent', '<!ENTITY x \"from the database\">', 'application/xml-dtd'),"
                + "xmldb:store($c, 'catalog.xml', <catalog xmlns='urn:oasis:names:tc:entity:xmlns:xml:catalog'>"
                + "<public publicId='-//probe//DTD main//EN' uri='" + collection + "/main.dtd'/>"
                + "<public publicId='-//probe//DTD mapped//EN' uri='" + collection + "/mapped.dtd'/>"
                + "<public publicId='-//probe//ENTITIES part//EN' uri='" + collection + "/part.ent'/></catalog>))"
                + "return sm:chmod(xs:anyURI($f), 'rw-r--r--'))");
        final Subject guest = existEmbeddedServer.getBrokerPool().getSecurityManager().getGuestSubject();
        for (final String name : new String[]{"main", "mapped"}) {
            final String instance = "<!DOCTYPE r PUBLIC '-//probe//DTD " + name + "//EN' 'http://example.com/" + name + ".dtd'><r>[&x;]</r>";
            final String query = "validation:jaxp-parse(" + binary(instance) + ", false(), xs:anyURI('" + collection + "/catalog.xml'))";
            assertThat(query(query)).as(name).isEqualTo("[from the database]");
            assertThat(query(guest, query)).as(name + " as guest").isEqualTo("[from the database]");
        }
        final String direct = "<!DOCTYPE r SYSTEM 'xmldb:exist://" + collection + "/main.dtd'><r>[&x;]</r>";
        assertThat(query("validation:jaxp-parse(" + binary(direct) + ", false(), ())")).isEqualTo("[from the database]");
    }

    @Test
    void mappingToAMissingFileDoesNotLetTheSystemIdThrough() throws Exception {
        final Path catalog = file("missing.xml", "<catalog xmlns='urn:oasis:names:tc:entity:xmlns:xml:catalog'>"
                + "<public publicId='-//probe//missing//EN' uri='no-such-file.mod'/></catalog>");
        config().setProperty(XMLReaderObjectFactory.CATALOG_RESOLVER, resolver(catalog));
        final Subject guest = existEmbeddedServer.getBrokerPool().getSecurityManager().getGuestSubject();
        final String mapped = "PUBLIC '-//probe//missing//EN' '";
        final String general = generalEntity().replace("SYSTEM '", mapped);
        final String parameter = parameterEntity().replace("SYSTEM '", mapped);
        final String dtd = "<!DOCTYPE r " + mapped + secretDtd.toUri() + "'><r>[&x;]</r>";
        for (final boolean enabled : new boolean[]{true, false}) {
            features(enabled, enabled);
            for (final String instance : new String[]{general, parameter, dtd}) {
                assertThat(query(guest, "validation:jaxp-parse(" + binary(instance) + ", false(), ())"))
                        .as(instance + " " + enabled).contains("not allowed").doesNotContain(SECRET);
            }
        }
    }
}
