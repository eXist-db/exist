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
package org.exist.http;

import java.io.*;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.Optional;
import java.util.StringJoiner;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import javax.xml.parsers.ParserConfigurationException;

import org.apache.commons.codec.binary.Base64;
import org.eclipse.jetty.http.HttpStatus;
import org.exist.EXistException;
import org.exist.Namespaces;
import org.exist.collections.Collection;
import org.exist.collections.triggers.TriggerException;
import org.exist.dom.memtree.SAXAdapter;
import org.exist.security.PermissionDeniedException;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.storage.txn.Txn;
import org.exist.test.ExistEmbeddedServer;
import org.exist.test.ExistWebServer;
import org.exist.util.ExistSAXParserFactory;
import org.exist.util.LockException;
import org.exist.util.MimeType;
import org.exist.util.StringInputSource;
import org.exist.xmldb.XmldbURI;
import org.junit.jupiter.api.condition.DisabledOnOs;
import org.junit.jupiter.api.condition.OS;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.XMLReader;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;

import javax.xml.parsers.SAXParserFactory;
import javax.xml.parsers.SAXParser;
import javax.xml.transform.Source;
import org.xmlunit.builder.DiffBuilder;
import org.xmlunit.builder.Input;
import org.xmlunit.diff.Diff;
import org.junit.jupiter.api.extension.RegisterExtension;

import static java.nio.charset.StandardCharsets.UTF_8;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A test case for accessing a remote server via REST-Style Web API.
 * @author <a href="mailto:pierrick.brihaye@free.fr">wolf
 * @author Pierrick Brihaye</a>
 */
public class RESTServiceTest {

    @RegisterExtension
    public static final ExistWebServer existWebServer = new ExistWebServer(true, false, true, true);

    private static final String XML_DATA = "<test>"
            + "<para>\u00E4\u00E4\u00FC\u00FC\u00F6\u00F6\u00C4\u00C4\u00D6\u00D6\u00DC\u00DC</para>"
            + "</test>";

    private static final String XUPDATE = "<xu:modifications xmlns:xu=\"http://www.xmldb.org/xupdate\" version=\"1.0\">"
            + "<xu:append select=\"/test\" child=\"1\">"
            + "<para>Inserted paragraph.</para>"
            + "</xu:append>" + "</xu:modifications>";

    private static final String QUERY_REQUEST = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
            + "<query xmlns=\"" + Namespaces.EXIST_NS + "\">"
            + "<properties>"
            + "<property name=\"indent\" value=\"yes\"/>"
            + "<property name=\"encoding\" value=\"UTF-8\"/>"
            + "</properties>"
            + "<text>"
            + "xquery version \"1.0\";"
            + "(::pragma exist:serialize indent=no ::)"
            + "//para"
            + "</text>" + "</query>";

    private static final String QUERY_REQUEST_ERROR = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
            + "<query xmlns=\"" + Namespaces.EXIST_NS + "\">"
            + "<properties>"
            + "<property name=\"indent\" value=\"yes\"/>"
            + "<property name=\"encoding\" value=\"UTF-8\"/>"
            + "</properties>"
            + "<text>"
            + "xquery version \"1.0\";"
            + "//undeclared:para"
            + "</text>" + "</query>";

    private static final String TEST_MODULE =
            """
            module namespace t="http://test.foo";
            declare variable $t:VAR := 'World!';\
            """;

    private static final String TEST_XQUERY =
            """
            xquery version "1.0";
            declare option exist:serialize "method=text media-type=text/text";
            import module namespace request="http://exist-db.org/xquery/request";
            import module namespace t="http://test.foo" at "module.xq";
            let $param := request:get-parameter('p', ())
            return
            	($param, ' ', $t:VAR)""";

    private static final String TEST_XQUERY_PARAMETER =
            """
            xquery version "1.0";
            declare namespace request="http://exist-db.org/xquery/request";
            import module namespace requestparametermod="http://exist-db.org/xquery/requestparametermod" at "requestparametermod.xqm";
            concat("xql=", request:get-parameter("doc",())),
            concat("xqm=", $requestparametermod:request)""";

    private static final String TEST_XQUERY_PARAMETER_MODULE =
            """
            module namespace requestparametermod = "http://exist-db.org/xquery/requestparametermod";
            declare namespace request="http://exist-db.org/xquery/request";
            declare variable $requestparametermod:request := request:get-parameter("doc",());
            """;

    private static final String TEST_XQUERY_WITH_PATH_PARAMETER =
            """
            xquery version "1.0";
            declare namespace request="http://exist-db.org/xquery/request";
            declare option exist:serialize "method=text media-type=text/text";
            ("pathInfo=", request:get-path-info(), "
            ",\
            "servletPath=", request:get-servlet-path(), "
            ")""";

    private static final String TEST_XQUERY_WITH_PATH_AND_CONTENT =
            """
            xquery version "3.0";
            declare namespace request="http://exist-db.org/xquery/request";
            declare option exist:serialize "method=text media-type=text/text";
            request:get-data()//data/text() || ' ' || request:get-path-info()""";

    private static final String AUTH_QUERY =
            """
            import module namespace request="http://exist-db.org/xquery/request";
            import module namespace sm="http://exist-db.org/xquery/securitymanager";
            <authorization>
                {sm:id()}
                <header>{request:get-header('Authorization')}</header>
            </authorization>
            """;

    private static final String XML_WITH_DOCTYPE =
            """
            <!DOCTYPE bookmap PUBLIC "-//OASIS//DTD DITA BookMap//EN" "bookmap.dtd">
            <bookmap id="bookmap-1"/>""";


    private static final XmldbURI TEST_DOCTYPE_COLLECTION_URI = XmldbURI.ROOT_COLLECTION_URI.append("rest-test-doctype");
    private static final XmldbURI TEST_XML_DOC_WITH_DOCTYPE_URI = XmldbURI.create("test-with-doctype.xml");

    private static final XmldbURI TEST_XSLPI_COLLECTION_URI = XmldbURI.ROOT_COLLECTION_URI.append("rest-test-xslpi");

    private static final String XSLT_WITH_XSLPI =
            """
            <?xml version="1.0" encoding="UTF-8"?>
            <xsl:stylesheet xmlns:xsl="http://www.w3.org/1999/XSL/Transform" xmlns:xs="http://www.w3.org/2001/XMLSchema" exclude-result-prefixes="xs" version="2.0">
              <xsl:output method="xml" indent="no" media-type="application/xml" omit-xml-declaration="yes"/>
              <xsl:template match="processing-instruction()" priority="2"/>
              <xsl:template match="bookmap">
                <copied>
                  <xsl:copy>
                    <xsl:apply-templates select="node()|@*"/>
                  </xsl:copy>
                </copied>
              </xsl:template>
              <xsl:template match="node()|@*">
                <xsl:copy>
                  <xsl:apply-templates select="node()|@*"/>
                </xsl:copy>
              </xsl:template>
            </xsl:stylesheet>""";

    private static final XmldbURI TEST_XSLT_DOC_WITH_XSLPI_URI = XmldbURI.create("test-with-xslpi.xslt");

    private static final XmldbURI TEST_XSL_HTML_COLLECTION_URI = XmldbURI.ROOT_COLLECTION_URI.append("rest-test-xsl-html");
    private static final XmldbURI TEST_XSL_HTML_DOC_URI = XmldbURI.create("script.xml");
    private static final XmldbURI TEST_XSL_HTML_STYLESHEET_URI = XmldbURI.create("html-output.xsl");

    private static final String XML_WITH_SCRIPT =
            "<html xmlns=\"http://www.w3.org/1999/xhtml\"><body><script><![CDATA[if (a < b) f()]]></script></body></html>";

    private static final String XSLT_OUTPUT_HTML =
            """
            <xsl:stylesheet version="1.0" xmlns:xsl="http://www.w3.org/1999/XSL/Transform">
              <xsl:output method="html" html-version="5.0"/>
              <xsl:template match="@*|node()"><xsl:copy><xsl:apply-templates select="@*|node()"/></xsl:copy></xsl:template>
            </xsl:stylesheet>""";

    private static final String XML_WITH_XSLPI =
            "<?xml-stylesheet type=\"text/xsl\" href=\"" + TEST_XSLT_DOC_WITH_XSLPI_URI.lastSegmentString() + "\"?>\n" +
            "<bookmap id=\"bookmap-1\"/>";

    private static final XmldbURI TEST_XML_DOC_WITH_XSLPI_URI = XmldbURI.create("test-with-xslpi.xml");

    private static final String XML_WITH_XMLDECL =
            """
            <?xml version="1.1" encoding="ISO-8859-1" standalone="yes"?>
            <bookmap id="bookmap-2"/>""";

    private static final XmldbURI TEST_XMLDECL_COLLECTION_URI = XmldbURI.ROOT_COLLECTION_URI.append("rest-test-xmldecl");
    private static final XmldbURI TEST_XML_DOC_WITH_XMLDECL_URI = XmldbURI.create("test-with-xmldecl.xml");

    private static final XmldbURI TEST_INDENT_COLLECTION_URI = XmldbURI.ROOT_COLLECTION_URI.append("rest-test-indent");
    private static final String XML_FOR_INDENT = "<root><child>text</child></root>";
    private static final XmldbURI TEST_XML_DOC_FOR_INDENT_URI = XmldbURI.create("test-indent.xml");

    private static String credentials;
    private static String badCredentials;

    private static final String TEST_ENCODED_XML_DOC_CONTENT = "<foo/>";
    private static final String ENCODED_NAME = "AéB";
    private static final XmldbURI GET_METHOD_ENCODED_COLLECTION_URI = XmldbURI.ROOT_COLLECTION_URI.append("test-get-method-encoded").append(ENCODED_NAME);
    private static final XmldbURI GET_METHOD_ENCODED_DOC_URI = GET_METHOD_ENCODED_COLLECTION_URI.append(ENCODED_NAME + ".xml");
    private static final XmldbURI PUT_METHOD_ENCODED_COLLECTION_URI = XmldbURI.ROOT_COLLECTION_URI.append("test-put-method-encoded").append(ENCODED_NAME);
    private static final XmldbURI PUT_METHOD_ENCODED_DOC_URI = PUT_METHOD_ENCODED_COLLECTION_URI.append(ENCODED_NAME + ".xml");
    private static final XmldbURI DELETE_METHOD_ENCODED_COLLECTION_URI = XmldbURI.ROOT_COLLECTION_URI.append("test-delete-method-encoded").append(ENCODED_NAME);
    private static final XmldbURI DELETE_METHOD_ENCODED_DOC_URI = DELETE_METHOD_ENCODED_COLLECTION_URI.append(ENCODED_NAME + ".xml");

    private static String getServerUri() {
        return "http://localhost:" + existWebServer.getPort() + "/rest";
    }

    private static String getServerUriRedirected() {
        return "http://localhost:" + existWebServer.getPort();
    }

    private static String getCollectionUri() {
        return getServerUri() + XmldbURI.ROOT_COLLECTION + "/test";
    }

    private static String getCollectionUriRedirected() {
        return getServerUriRedirected() + XmldbURI.ROOT_COLLECTION + "/test";
    }

    private static String getResourceUri() {
        return getServerUri() + XmldbURI.ROOT_COLLECTION + "/test/test.xml";
    }

    private static String getResourceWithDocTypeUri() {
        return getServerUri() + TEST_DOCTYPE_COLLECTION_URI.append(TEST_XML_DOC_WITH_DOCTYPE_URI);
    }

    private static String getResourceWithXmlDeclUri() {
        return getServerUri() + TEST_XMLDECL_COLLECTION_URI.append(TEST_XML_DOC_WITH_XMLDECL_URI);
    }

    private static String getResourceForIndentUri() {
        return getServerUri() + TEST_INDENT_COLLECTION_URI.append(TEST_XML_DOC_FOR_INDENT_URI);
    }

    /* About path components of URIs:

     ** reserved characters # http://tools.ietf.org/html/rfc3986#section-2.2
     *
     *  gen-delims  = ":" / "/" / "?" / "#" / "[" / "]" / "@"
     *  sub-delims  = "!" / "$" / "&" / "'" / "(" / ")"
     *              / "*" / "+" / "," / ";" / "="
     *  reserved    = gen-delims / sub-delims
        RCHAR=": / ? # [ ] @ ! $ & ' ( ) *  + , ; ="

     ** path-segment # http://tools.ietf.org/html/rfc3986#section-3.3
     *
     *  unreserved  = ALPHA / DIGIT / "-" / "." / "_" / "~"
     *  pct-encoded = "%" HEXDIG HEXDIG
     *  sub-delims  = "!" / "$" / "&" / "'" / "(" / ")"
     *              / "*" / "+" / "," / ";" / "="
     *  pchar       = unreserved / pct-encoded / sub-delims / ":" / "@"

     ** So, characters literally allowed in a path-segment are:
        PCHAR="A-Z a-z 0-9 - . _ ~ ! $ & ' ( ) *  + , ; = : @"

     ** All the rest has to be percent-encoded
     *  the percent sign itself MUST start a code
     *  reserved+ chars in need of encoding - in a path-segment - are:
     *       /   ?   #   [   ]   %
     *  %20 %2F %3F %23 %5B %5D %25

     ** Interoperability /rest/ space:
     *  most webbrowsers act mostly correct
     *  curl does _no_ encoding on its own
     *  all browsers send a bare / as is (user error? will separate path-segments)
     *  all browsers send a bare ? as is (user error? will start the query-string)
     *  no browser sends a bare # at all (user error? will start the fragment-identifier)
     *  chrome and msie send [] verbatim (wrong? apache can accommodate...)
     *  all browsers send a bare % as is (user error? will start an escape, apache returns Bad Request)

     ** Interoperability /webdav/ space:
     *  the GET and PUT methods mirror /rest/ space
     *  These characters are not allowed in an NFTS filename
        INTFS='/ \ : *   ? " < > |'
     *  of those, Macintosh HFS only prohibits the colon
     *  most other UN*X FSs only prohibit the slash
     *  Quick test with bash on Linux extfs:
        TWDAV="$PCHAR $RCHAR $INTFS %"
     *  set -f; for fn in $TWDAV; do echo T__${fn}__ > /tmp/T__${fn}__; done
     *  only the slash will error out (twice)
     *  anything in this set can be thrown at webdav!

     ** Beware, some chars valid in a path-segment must not be in a filename (mostly NTFS)
     */
    // Below String mostly contains the PCHAR set literally; the colon fails though, so its omitted...
    // Also in the mix: some (mandatory except %27) escapes, some multibyte UTF-8 characters
    // and a superficial directory traversal and a superficial double slash too
    private static String getResourceUriPlus() {
        return getServerUri() + XmldbURI.ROOT_COLLECTION + "/test//../test/A-Za-z0-9_~!$&'()*+,;=@%20%23%25%27%2F%3F%5B%5Däöü.xml";
    }

    @RegisterExtension
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    @BeforeAll
    static void setup() throws PermissionDeniedException, IOException, TriggerException {
        credentials = Base64.encodeBase64String("admin:".getBytes(UTF_8));
        badCredentials = Base64.encodeBase64String("johndoe:this pw should fail".getBytes(UTF_8));

        final BrokerPool pool =  existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
             final Txn transaction = pool.getTransactionManager().beginTransaction()) {

            try (final Collection col = broker.getOrCreateCollection(transaction, GET_METHOD_ENCODED_COLLECTION_URI)) {
                broker.storeDocument(transaction, GET_METHOD_ENCODED_DOC_URI.lastSegment(), new StringInputSource(TEST_ENCODED_XML_DOC_CONTENT), MimeType.XML_TYPE, col);
                broker.saveCollection(transaction, col);
            }

            try (final Collection col = broker.getOrCreateCollection(transaction, DELETE_METHOD_ENCODED_COLLECTION_URI)) {
                broker.storeDocument(transaction, DELETE_METHOD_ENCODED_DOC_URI.lastSegment(), new StringInputSource(TEST_ENCODED_XML_DOC_CONTENT), MimeType.XML_TYPE, col);
                broker.saveCollection(transaction, col);
            }

            try (final Collection col = broker.getOrCreateCollection(transaction, TEST_DOCTYPE_COLLECTION_URI)) {
                broker.storeDocument(transaction, TEST_XML_DOC_WITH_DOCTYPE_URI, new StringInputSource(XML_WITH_DOCTYPE), MimeType.XML_TYPE, col);
                broker.saveCollection(transaction, col);
            }

            try (final Collection col = broker.getOrCreateCollection(transaction, TEST_XSLPI_COLLECTION_URI)) {
                broker.storeDocument(transaction, TEST_XSLT_DOC_WITH_XSLPI_URI, new StringInputSource(XSLT_WITH_XSLPI), MimeType.XML_TYPE, col);
                broker.storeDocument(transaction, TEST_XML_DOC_WITH_XSLPI_URI, new StringInputSource(XML_WITH_XSLPI), MimeType.XML_TYPE, col);
                broker.saveCollection(transaction, col);
            }

            try (final Collection col = broker.getOrCreateCollection(transaction, TEST_XSL_HTML_COLLECTION_URI)) {
                broker.storeDocument(transaction, TEST_XSL_HTML_STYLESHEET_URI, new StringInputSource(XSLT_OUTPUT_HTML), MimeType.XML_TYPE, col);
                broker.storeDocument(transaction, TEST_XSL_HTML_DOC_URI, new StringInputSource(XML_WITH_SCRIPT), MimeType.XML_TYPE, col);
                broker.saveCollection(transaction, col);
            }

            try (final Collection col = broker.getOrCreateCollection(transaction, TEST_XMLDECL_COLLECTION_URI)) {
                broker.storeDocument(transaction, TEST_XML_DOC_WITH_XMLDECL_URI, new StringInputSource(XML_WITH_XMLDECL), MimeType.XML_TYPE, col);
                broker.saveCollection(transaction, col);
            }

            try (final Collection col = broker.getOrCreateCollection(transaction, TEST_INDENT_COLLECTION_URI)) {
                broker.storeDocument(transaction, TEST_XML_DOC_FOR_INDENT_URI, new StringInputSource(XML_FOR_INDENT), MimeType.XML_TYPE, col);
                broker.saveCollection(transaction, col);
            }

            transaction.commit();
        } catch (EXistException | SAXException | LockException e) {
            throw new RuntimeException(e);
        }
    }

    @Test
    void getFailNoSuchDocument() throws IOException {
        final String uri = getCollectionUri() + "/nosuchdocument.xml";
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.NOT_FOUND_404, r, "Server returned response code " + r);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void xqueryGetWithEmptyPath() throws IOException {
        /* store the documents that we need for this test */
        doPut(TEST_XQUERY_WITH_PATH_PARAMETER, "requestwithpath.xq", HttpStatus.CREATED_201);

        final String path = getCollectionUri() + "/requestwithpath.xq";
        final HttpURLConnection connect = getConnection(path);
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("GET");
            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            final String response = readResponse(connect.getInputStream());
            final String pathInfo = response.substring("pathInfo=".length(), response.indexOf("servletPath=") - 2);
            final String servletPath = response.substring(response.indexOf("servletPath=") + "servletPath=".length(), response.lastIndexOf("\r\n"));

            //check the responses
            assertEquals("/db/test/requestwithpath.xq", servletPath, "XQuery servletPath is: \"" + servletPath + "\" expected: \"/db/test/requestwithpath.xq\"");
            assertEquals("", pathInfo, "XQuery pathInfo is: \"" + pathInfo + "\" expected: \"\"");
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void xqueryPOSTWithEmptyPath() throws IOException {
        /* store the documents that we need for this test */
        doPut(TEST_XQUERY_WITH_PATH_PARAMETER, "requestwithpath.xq", HttpStatus.CREATED_201);

        String path = getCollectionUri() + "/requestwithpath.xq";
        final HttpURLConnection connect = preparePost("boo", path);
try {
        connect.connect();
        final int r = connect.getResponseCode();
        assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
        final String response = readResponse(connect.getInputStream());
        final String pathInfo = response.substring("pathInfo=".length(), response.indexOf("servletPath=")-2);
        final String servletPath = response.substring(response.indexOf("servletPath=") + "servletPath=".length(), response.lastIndexOf("\r\n"));

        //check the responses
        assertEquals("/db/test/requestwithpath.xq", servletPath, "XQuery servletPath is: \"" + servletPath + "\" expected: \"/db/test/requestwithpath.xq\"");
        assertEquals("", pathInfo, "XQuery pathInfo is: \"" + pathInfo + "\" expected: \"\"");
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void xqueryGetWithNonEmptyPath() throws IOException {
        /* store the documents that we need for this test */
        doPut(TEST_XQUERY_WITH_PATH_PARAMETER, "requestwithpath.xq", HttpStatus.CREATED_201);

        final String path = getCollectionUri() + "/requestwithpath.xq/some/path";
        final HttpURLConnection connect = getConnection(path);
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("GET");
            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            final String response = readResponse(connect.getInputStream());
            final String pathInfo = response.substring("pathInfo=".length(), response.indexOf("servletPath=") - 2);
            final String servletPath = response.substring(response.indexOf("servletPath=") + "servletPath=".length(), response.lastIndexOf("\r\n"));

            //check the responses
            assertEquals("/db/test/requestwithpath.xq", servletPath, "XQuery servletPath is: \"" + servletPath + "\" expected: \"/db/test/requestwithpath.xq\"");
            assertEquals("/some/path", pathInfo, "XQuery pathInfo is: \"" + pathInfo + "\" expected: \"/some/path\"");
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void xqueryPOSTWithNonEmptyPath() throws IOException {
        /* store the documents that we need for this test */
        doPut(TEST_XQUERY_WITH_PATH_PARAMETER, "requestwithpath.xq", HttpStatus.CREATED_201);

        final String path = getCollectionUri() + "/requestwithpath.xq/some/path";
        final HttpURLConnection connect = preparePost("boo", path);
        try {
            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            final String response = readResponse(connect.getInputStream());
            final String pathInfo = response.substring("pathInfo=".length(), response.indexOf("servletPath=") - 2);
            final String servletPath = response.substring(response.indexOf("servletPath=") + "servletPath=".length(), response.lastIndexOf("\r\n"));

            //check the responses
            assertEquals("/db/test/requestwithpath.xq", servletPath, "XQuery servletPath is: \"" + servletPath + "\" expected: \"/db/test/requestwithpath.xq\"");
            assertEquals("/some/path", pathInfo, "XQuery pathInfo is: \"" + pathInfo + "\" expected: \"/some/path\"");
        } finally {
            connect.disconnect();
        }
    }


    @Test
    void xqueryGetFailWithNonEmptyPath() throws IOException {
        /* store the documents that we need for this test */
        final HttpURLConnection sconnect = getConnection(getResourceUri());
        try {
            sconnect.setRequestProperty("Authorization", "Basic " + credentials);
            sconnect.setRequestMethod("PUT");
            sconnect.setDoOutput(true);
            sconnect.setRequestProperty("ContentType", "application/xml");
            try (final Writer writer = new OutputStreamWriter(sconnect.getOutputStream(), UTF_8)) {
                writer.write(XML_DATA);
            }

            final String path = getResourceUri() + "/some/path";    // should not be able to get this path
            final HttpURLConnection connect = getConnection(path);
            try {
                connect.setRequestMethod("GET");
                connect.connect();
                final int r = connect.getResponseCode();
                assertEquals(HttpStatus.NOT_FOUND_404, r, "Server returned response code " + r);
            } finally {
                connect.disconnect();
            }
        } finally {
            sconnect.disconnect();
        }
    }

    @Test
    void testPut() throws IOException {
        final int r = uploadData();
        assertEquals(HttpStatus.CREATED_201, r, "Server returned response code " + r);

        doGet();
    }

    @Test
    @DisabledOnOs(value = OS.WINDOWS, disabledReason = "Requires non-Windows platform")
    void testPutPlus() throws IOException {
        final int r = uploadDataPlus();
        assertEquals(HttpStatus.CREATED_201, r, "Server returned response code " + r);

        doGetPlus();
    }

    @Test
    void putFailAgainstCollection() throws IOException {
        final HttpURLConnection connect = getConnection(getCollectionUri());
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("PUT");
            connect.setDoOutput(true);
            connect.setRequestProperty("ContentType", "application/xml");
            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write(XML_DATA);
            }

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.BAD_REQUEST_400, r, "Server returned response code " + r);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void putWithCharset() throws IOException {
        final HttpURLConnection connect = getConnection(getResourceUri());
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("PUT");
            connect.setDoOutput(true);
            connect.setRequestProperty("ContentType", "application/xml; charset=UTF-8");

            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write(XML_DATA);
            }

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.CREATED_201, r, "Server returned response code " + r);

            doGet();
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void putFailAndRechallengeAuthorization() throws IOException {
        final HttpURLConnection connect = getConnection(getResourceUri());
        try {
            connect.setRequestProperty("Authorization", "Basic " + badCredentials);
            connect.setDoOutput(true);
            connect.setRequestMethod("PUT");
            connect.setAllowUserInteraction(false);
            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.UNAUTHORIZED_401, r, "Server returned response code " + r);
            final String auth = connect.getHeaderField("WWW-Authenticate");
            assertEquals("Basic realm=\"exist\"", auth, "WWW-Authenticate = " + auth);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void putAgainstXQuery() throws IOException {
        doPut(TEST_XQUERY_WITH_PATH_AND_CONTENT, "requestwithcontent.xq", HttpStatus.CREATED_201);

        final String path = getCollectionUriRedirected() + "/requestwithcontent.xq/a/b/c";
        final HttpURLConnection connect = getConnection(path);
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("PUT");
            connect.setDoOutput(true);
            connect.setRequestProperty("ContentType", "application/xml");
            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write("<data>test data</data>");
            }

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "doPut: Server returned response code " + r);

            //get the response of the query
            final String response = readResponse(connect.getInputStream());
            assertEquals("test data /a/b/c", response.trim());
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void deleteAgainstXQuery() throws IOException {
        doPut(TEST_XQUERY_WITH_PATH_PARAMETER, "requestwithcontent.xq", HttpStatus.CREATED_201);

        final String path = getCollectionUriRedirected() + "/requestwithcontent.xq/a/b/c";
        final HttpURLConnection connect = getConnection(path);
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("DELETE");

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "doDelete: Server returned response code " + r);

            //get the response of the query
            final String response = readResponse(connect.getInputStream());
            final String pathInfo = response.substring("pathInfo=".length(), response.indexOf("servletPath=")-2);
            assertEquals("/a/b/c", pathInfo);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void headAgainstXQuery() throws IOException {
        doPut(TEST_XQUERY_WITH_PATH_PARAMETER, "requestwithcontent.xq", HttpStatus.CREATED_201);

        final String path = getCollectionUriRedirected() + "/requestwithcontent.xq/a/b/c";
        final HttpURLConnection connect = getConnection(path);
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("HEAD");

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "doHead: Server returned response code " + r);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void xUpdate() throws IOException {
        final HttpURLConnection connect = preparePost(XUPDATE, getResourceUri());
        try {
            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            doGet();
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void queryPost() throws IOException, SAXException, ParserConfigurationException {
        uploadData();

        final HttpURLConnection connect = preparePost(QUERY_REQUEST, getResourceUri());
        try {
            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String data = readResponse(connect.getInputStream());
            final int hits = parseResponse(data);
            assertEquals(1, hits);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void queryPostXQueryError() throws IOException {
        final HttpURLConnection connect = preparePost(QUERY_REQUEST_ERROR, getResourceUri());
        try {
            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.BAD_REQUEST_400, r, "Server returned response code " + r);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void queryGet() throws IOException {
        final String uri = getCollectionUri()
                + "?_query="
                + URLEncoder
                        .encode(
                                "doc('"
                                        + XmldbURI.ROOT_COLLECTION
                                        + "/test/test.xml')//para[. = '\u00E4\u00E4\u00FC\u00FC\u00F6\u00F6\u00C4\u00C4\u00D6\u00D6\u00DC\u00DC']/text()",
                                UTF_8.displayName());
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            readResponse(connect.getInputStream());
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void queryGetXQueryError() throws IOException {
        String uri = getCollectionUri()
                + "?_query="
                + URLEncoder
                .encode(
                        "not-$a:-function()",
                        UTF_8.displayName());
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            int r = connect.getResponseCode();
            assertEquals(HttpStatus.BAD_REQUEST_400, r, "Server returned response code " + r);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void queryGetInvalidHtmlVersionOption() throws IOException {
        final String query = """
                declare namespace output = "http://www.w3.org/2010/xslt-xquery-serialization";
                declare option output:method "html";
                declare option output:html-version "abc";
                <html/>
                """;
        final String uri = getCollectionUri() + "?_wrap=no&_query=" + URLEncoder.encode(query, UTF_8);
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.BAD_REQUEST_400, r, "Server returned response code " + r);
            final String response = readResponse(connect.getErrorStream());
            assertTrue(response.contains("SEPM0016"), "Expected SEPM0016 in: " + response);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void queryWrappedResultReportsExecutionTime() throws IOException {
        final String query = "util:wait(1500)";
        final String uri = getCollectionUri() + "?_wrap=yes&_query=" + URLEncoder.encode(query, UTF_8);
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String response = readResponse(connect.getInputStream());
            final Matcher matcher = Pattern.compile("exist:execution-time=\"(\\d+)\"").matcher(response);
            assertTrue(matcher.find(), "Expected exist:execution-time in: " + response);
            final long executionTime = Long.parseLong(matcher.group(1));
            assertTrue(executionTime >= 1000, "Expected execution-time of at least 1000ms, but was " + executionTime + "ms in: " + response);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void requestModule() throws IOException {
        String uri = getCollectionUri() + "?_query=request:get-uri()&_wrap=no";
        HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String response = readResponse(connect.getInputStream()).trim();
            assertTrue(response.endsWith(XmldbURI.ROOT_COLLECTION + "/test"));
        } finally {
            connect.disconnect();
        }

        uri = getCollectionUri() + "?_query=request:get-url()&_wrap=no";
        try {
            connect = getConnection(uri);
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String response = readResponse(connect.getInputStream()).trim();
            //TODO : the server name may have been renamed by the Web server
            assertTrue(response.endsWith(XmldbURI.ROOT_COLLECTION + "/test"));
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void requestGetParameterFromModule() throws IOException {
        /* store the documents that we need for this test */
        doPut(TEST_XQUERY_PARAMETER, "requestparameter.xql", HttpStatus.CREATED_201);
        doPut(TEST_XQUERY_PARAMETER_MODULE, "requestparametermod.xqm", HttpStatus.CREATED_201);

        /* execute the stored xquery a few times */
        for (int i = 0; i < 5; i++) {
            final HttpURLConnection connect = getConnection(getCollectionUri() + "/requestparameter.xql?doc=somedoc" + i);
            try {
                connect.setRequestProperty("Authorization", "Basic " + credentials);
                connect.setRequestMethod("GET");
                connect.connect();

                final int iHttpResult = connect.getResponseCode();
                assertEquals(HttpStatus.OK_200, iHttpResult, "Server returned response code " + iHttpResult);
                String contentType = connect.getContentType();
                final int semicolon = contentType.indexOf(';');
                if (semicolon > 0) {
                    contentType = contentType.substring(0, semicolon).trim();
                }
                assertEquals("application/xml", contentType, "Server returned content type " + contentType);

                //get the response of the query
                final String response = readResponse(connect.getInputStream());

                final String strXQLRequestParameter = response.substring("xql=".length(), response.indexOf("xqm="));
                final String strXQMRequestParameter = response.substring(response.indexOf("xqm=") + "xqm=".length(), response.lastIndexOf("\r\n"));

                //check the responses
                assertEquals("somedoc" + i, strXQLRequestParameter, "XQuery Request Parameter is: \"" + strXQLRequestParameter + "\" expected: \"somedoc" + i + "\"");
                assertEquals("somedoc" + i, strXQMRequestParameter, "XQuery Module Request Parameter is: \"" + strXQMRequestParameter + "\" expected: \"somedoc" + i + "\"");
            } finally {
                connect.disconnect();
            }
        }
    }

    @Test
    void storedQuery() throws IOException {
        doPut(TEST_MODULE, "module.xq", HttpStatus.CREATED_201);
        doPut(TEST_XQUERY, "test.xq", HttpStatus.CREATED_201);

        assertStoredQuery(false, false);

        // cached:
        assertStoredQuery(true, false);

        // cached and wrapped:
        assertStoredQuery(true, true);
    }

    @Test
    void execQueryWithNoAuth() throws IOException {
        doPut(AUTH_QUERY, "auth.xq", HttpStatus.CREATED_201);

        // allow query to be executed only by owner
        chmod(XmldbURI.ROOT_COLLECTION + "/test/auth.xq", "rwxrw-r--");

        // call the auth.xq
        final String uri = getCollectionUri() + "/auth.xq";
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.UNAUTHORIZED_401, r, "Server returned response code " + r);

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void execGuestQueryWithNoAuth() throws IOException {
        doPut(AUTH_QUERY, "auth.xq", HttpStatus.CREATED_201);

        // allow query to be executed by guest
        chmod(XmldbURI.ROOT_COLLECTION + "/test/auth.xq", "rwxrw-r-x");

        // call the auth.xq
        final String uri = getCollectionUri() + "/auth.xq";
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String response = readResponse(connect.getInputStream());

            final Source expectedSource = Input.from(
                    """
                    <authorization>
                        <sm:id xmlns:sm="http://exist-db.org/xquery/securitymanager">
                            <sm:real>
                                <sm:username>guest</sm:username>
                                <sm:groups>
                                    <sm:group>guest</sm:group>
                                </sm:groups>
                            </sm:real>
                        </sm:id>
                        <header/>
                    </authorization>""").build();
            final Source actualSource = Input.from(response).build();

            final Diff diff = DiffBuilder.compare(expectedSource)
                    .withTest(actualSource)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void execQueryWithBasicAuth() throws IOException {
        doPut(AUTH_QUERY, "auth.xq", HttpStatus.CREATED_201);

        // allow query to be executed only by owner
        chmod(XmldbURI.ROOT_COLLECTION + "/test/auth.xq", "rwxrw-r--");

        // call the auth.xq
        final String uri = getCollectionUri() + "/auth.xq";
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String response = readResponse(connect.getInputStream());

            final Source expectedSource = Input.from(
                    """
                    <authorization>
                        <sm:id xmlns:sm="http://exist-db.org/xquery/securitymanager">
                            <sm:real>
                                <sm:username>admin</sm:username>
                                <sm:groups>
                                    <sm:group>dba</sm:group>
                                </sm:groups>
                            </sm:real>
                        </sm:id>
                        <header>Basic YWRtaW46</header>
                    </authorization>""").build();
            final Source actualSource = Input.from(response).build();

            final Diff diff = DiffBuilder.compare(expectedSource)
                    .withTest(actualSource)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void execQueryWithBasicAuthCaseInsensitive() throws IOException {
        doPut(AUTH_QUERY, "auth.xq", HttpStatus.CREATED_201);

        // allow query to be executed only by owner
        chmod(XmldbURI.ROOT_COLLECTION + "/test/auth.xq", "rwxrw-r--");

        // call the auth.xq
        final String uri = getCollectionUri() + "/auth.xq";
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestProperty("Authorization", "bAsiC " + credentials);  // NOTE(AR): Intentional use of 'bAsiC' to test case-insensitive scheme matching
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String response = readResponse(connect.getInputStream());

            final Source expectedSource = Input.from(
                    """
                    <authorization>
                        <sm:id xmlns:sm="http://exist-db.org/xquery/securitymanager">
                            <sm:real>
                                <sm:username>admin</sm:username>
                                <sm:groups>
                                    <sm:group>dba</sm:group>
                                </sm:groups>
                            </sm:real>
                        </sm:id>
                        <header>bAsiC YWRtaW46</header>
                    </authorization>""").build();
            final Source actualSource = Input.from(response).build();

            final Diff diff = DiffBuilder.compare(expectedSource)
                    .withTest(actualSource)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void execSetUidQueryWithNoAuth() throws IOException {
        doPut(AUTH_QUERY, "auth.xq", HttpStatus.CREATED_201);

        // allow query to be executed setUid as admin by guest
        chmod(XmldbURI.ROOT_COLLECTION + "/test/auth.xq", "rwsr--r-x");

        // call the auth.xq
        final String uri = getCollectionUri() + "/auth.xq";
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String response = readResponse(connect.getInputStream());

            final Source expectedSource = Input.from(
                    """
                    <authorization>
                        <sm:id xmlns:sm="http://exist-db.org/xquery/securitymanager">
                            <sm:real>
                                <sm:username>guest</sm:username>
                                <sm:groups>
                                    <sm:group>guest</sm:group>
                                </sm:groups>
                            </sm:real>
                            <sm:effective>
                                <sm:username>admin</sm:username>
                                <sm:groups>
                                    <sm:group>dba</sm:group>
                                </sm:groups>
                            </sm:effective>
                        </sm:id>
                        <header/>
                    </authorization>""").build();
            final Source actualSource = Input.from(response).build();

            final Diff diff = DiffBuilder.compare(expectedSource)
                    .withTest(actualSource)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void execSetUidQueryWithBasicAuth() throws IOException {
        doPut(AUTH_QUERY, "auth.xq", HttpStatus.CREATED_201);

        // allow query to be executed setUid as admin by guest
        chmod(XmldbURI.ROOT_COLLECTION + "/test/auth.xq", "rwsr--r-x");

        // call the auth.xq
        final String uri = getCollectionUri() + "/auth.xq";
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestMethod("GET");
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String response = readResponse(connect.getInputStream());

            final Source expectedSource = Input.from(
                    """
                    <authorization>
                        <sm:id xmlns:sm="http://exist-db.org/xquery/securitymanager">
                            <sm:real>
                                <sm:username>admin</sm:username>
                                <sm:groups>
                                    <sm:group>dba</sm:group>
                                </sm:groups>
                            </sm:real>
                        </sm:id>
                        <header>Basic YWRtaW46</header>
                    </authorization>""").build();
            final Source actualSource = Input.from(response).build();

            final Diff diff = DiffBuilder.compare(expectedSource)
                    .withTest(actualSource)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void execQueryWithBearerAuth() throws IOException {
        doPut(AUTH_QUERY, "auth.xq", HttpStatus.CREATED_201);

        // allow query to be executed only by owner
        chmod(XmldbURI.ROOT_COLLECTION + "/test/auth.xq", "rwxrw-r--");

        // call the auth.xq
        final String uri = getCollectionUri() + "/auth.xq";
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestProperty("Authorization", "Bearer some-token");
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.UNAUTHORIZED_401, r, "Server returned response code " + r);

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void execSetUidQueryWithBearerAuth() throws IOException {
        doPut(AUTH_QUERY, "auth.xq", HttpStatus.CREATED_201);

        // allow query to be executed setUid as admin by guest
        chmod(XmldbURI.ROOT_COLLECTION + "/test/auth.xq", "rwsr--r-x");

        // call the auth.xq
        final String uri = getCollectionUri() + "/auth.xq";
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestMethod("GET");
            connect.setRequestProperty("Authorization", "Bearer some-token");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String response = readResponse(connect.getInputStream());

            final Source expectedSource = Input.from(
                    """
                    <authorization>
                        <sm:id xmlns:sm="http://exist-db.org/xquery/securitymanager">
                            <sm:real>
                                <sm:username>guest</sm:username>
                                <sm:groups>
                                    <sm:group>guest</sm:group>
                                </sm:groups>
                            </sm:real>
                            <sm:effective>
                                <sm:username>admin</sm:username>
                                <sm:groups>
                                    <sm:group>dba</sm:group>
                                </sm:groups>
                            </sm:effective>
                        </sm:id>
                        <header>Bearer some-token</header>
                    </authorization>""").build();
            final Source actualSource = Input.from(response).build();

            final Diff diff = DiffBuilder.compare(expectedSource)
                    .withTest(actualSource)
                    .checkForSimilar()
                    .build();

            assertFalse(diff.hasDifferences(), diff.toString());

        } finally {
            connect.disconnect();
        }
    }

    // test rest server ability to handle encoded characters
    // all the tests with EncodedPath in function declaration aim to test rest server ability to handle special characters
    @Test
    void doGetEncodedPath() throws IOException {
        final String docUri = getServerUri() + GET_METHOD_ENCODED_DOC_URI.getCollectionPath();
        final HttpURLConnection connect = getConnection(docUri);
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }
            assertEquals("application/xml", contentType, "Server returned content type " + contentType);

            final String response = readResponse(connect.getInputStream());

            //readResponse is appending \r\n to each line that's why its added the expected content
            assertEquals(TEST_ENCODED_XML_DOC_CONTENT + "\r\n",response,"Server returned document content " + response);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void doHeadEncodedPath() throws IOException {
        final String docUri = getServerUri() + GET_METHOD_ENCODED_DOC_URI.getCollectionPath();
        final HttpURLConnection connect = getConnection(docUri);
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void doPutEncodedPath() throws IOException {
        final String docUri = getServerUri() + PUT_METHOD_ENCODED_DOC_URI.getCollectionPath();
        final HttpURLConnection connect = getConnection(docUri);
        final HttpURLConnection getConnect = getConnection(docUri);
        final String data = "<foobar/>";
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("PUT");
            connect.setDoOutput(true);
            connect.setRequestProperty("ContentType", "application/xml");
            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write(data);
            }

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.CREATED_201, r, "doPut: Server returned response code " + r);

            // assert file content updated
            getConnect.setRequestMethod("GET");
            getConnect.connect();

            final int res_code = getConnect.getResponseCode();
            assertEquals(HttpStatus.OK_200, res_code, "Server returned response code " + res_code);

            final String response = readResponse(getConnect.getInputStream());

            //readResponse is appending \r\n to each line that's why its added the expected content
            assertEquals(data + "\r\n",response,"Server returned document content " + response);

        } finally {
            connect.disconnect();
            getConnect.disconnect();
        }
    }

    @Test
    void doPostEncodedPath() throws IOException {
        final String docUri = getServerUri() + GET_METHOD_ENCODED_COLLECTION_URI.getCollectionPath();
        final HttpURLConnection connect = getConnection(docUri);

        final String data = """
                <query xmlns="http://exist.sourceforge.net/NS/exist">
                    <text>
                        //foo
                    </text>
                </query>""";
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("POST");
            connect.setDoOutput(true);
            connect.setRequestProperty("Content-Type", "application/xml");
            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write(data);
            }

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "doPut: Server returned response code " + r);

            final String response = readResponse(connect.getInputStream());

            //readResponse is appending \r\n to each line that's why its added the expected content
            assertTrue(response.contains("exist:hits=\"1\""),"Server returned " + response);

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void doDeleteEncodedPath() throws IOException {
        final String docUri = getServerUri() + DELETE_METHOD_ENCODED_DOC_URI.getCollectionPath();
        final HttpURLConnection connect = getConnection(docUri);
        final HttpURLConnection getConnect = getConnection(docUri);

        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("DELETE");
            connect.setDoOutput(true);

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "doPut: Server returned response code " + r);

            // assert file content updated
            getConnect.setRequestMethod("GET");
            getConnect.connect();


            final int res_code = getConnect.getResponseCode();
            assertEquals(HttpStatus.NOT_FOUND_404, res_code, "Server returned response code " + res_code);

        }finally {
            connect.disconnect();
            getConnect.disconnect();
        }
    }

    /**
     * A POST query requesting JSON serialization (method="json") must return an
     * application/json Content-Type. Regression test: writeResultJSON previously
     * never called response.setContentType(), so the JSON result was emitted with
     * the wrong (or no) media type and output:media-type was silently ignored.
     */
    @Test
    void postQueryJsonContentType() throws IOException {
        final String queryJson = """
                <query xmlns="http://exist.sourceforge.net/NS/exist" method="json">
                    <text>1 + 1</text>
                </query>""";
        final HttpURLConnection connect = getConnection(getCollectionUri());
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("POST");
            connect.setDoOutput(true);
            connect.setRequestProperty("Content-Type", "application/xml");
            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write(queryJson);
            }

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }
            assertEquals("application/json", contentType, "Server returned content type " + contentType);
        } finally {
            connect.disconnect();
        }
    }

    /**
     * The method of a POST envelope takes precedence over the query's own output:method, for
     * the serialized body as well as for the media type: an envelope asking for XML around a
     * query that declares JSON must not send a JSON body as application/xml.
     */
    @Test
    void postQueryEnvelopeMethodOverridesInQueryMethod() throws IOException {
        final String query = """
                <query xmlns="http://exist.sourceforge.net/NS/exist" method="xml">
                    <text><![CDATA[
                        declare namespace output="http://www.w3.org/2010/xslt-xquery-serialization";
                        declare option output:method "json";
                        <root><a>1</a></root>
                    ]]></text>
                </query>""";
        final HttpURLConnection connect = getConnection(getCollectionUri());
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("POST");
            connect.setDoOutput(true);
            connect.setRequestProperty("Content-Type", "application/xml");
            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write(query);
            }

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }
            assertEquals("application/xml", contentType, "Server returned content type " + contentType);

            final String response = readResponse(connect.getInputStream());
            assertTrue(response.contains("<a>1</a>"), "Expected an XML body, got: " + response);
            assertFalse(response.trim().startsWith("{"), "Expected an XML body, got: " + response);
        } finally {
            connect.disconnect();
        }
    }

    /**
     * An explicit media-type must be honored for JSON results rather than being
     * overridden by the application/json default.
     */
    @Test
    void postQueryJsonExplicitMediaType() throws IOException {
        final String queryJson = """
                <query xmlns="http://exist.sourceforge.net/NS/exist" method="json">
                    <properties>
                        <property name="media-type" value="application/vnd.api+json"/>
                    </properties>
                    <text>1 + 1</text>
                </query>""";
        final HttpURLConnection connect = getConnection(getCollectionUri());
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("POST");
            connect.setDoOutput(true);
            connect.setRequestProperty("Content-Type", "application/xml");
            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write(queryJson);
            }

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }
            assertEquals("application/vnd.api+json", contentType, "Server returned content type " + contentType);
        } finally {
            connect.disconnect();
        }
    }

    /**
     * A stored query that declares output:method "json" is served with its own JSON
     * serialization, as application/json.
     *
     * XQuery.execute() merges the query's own serialization options into the output
     * properties under the W3C `method` key. The REST layer's own JSON writer, chosen by
     * `output-as` (the `method` of a `<query>` envelope), wraps the result in a REST
     * envelope and cannot represent maps or arrays, so it must not be used for the
     * query's own `method`; but the media type must still be JSON.
     *
     * See https://github.com/eXist-db/exist/issues/6815
     */
    @Test
    void storedQueryInQueryJsonMethodElement() throws IOException {
        final StoredQueryResponse response = getStoredJsonQuery("inquery-json-element.xq", "<root><a>1</a></root>", null);
        assertEquals("application/json", response.contentType());
        assertEquals("{\"a\":\"1\"}", response.body());
    }

    @Test
    void storedQueryInQueryJsonMethodMap() throws IOException {
        final StoredQueryResponse response = getStoredJsonQuery("inquery-json-map.xq", "map { \"saved\": true() }", null);
        assertEquals("application/json", response.contentType());
        assertEquals("{\"saved\":true}", response.body());
    }

    /**
     * An _indent parameter of the request takes precedence over the query's own output:indent option, which
     * in turn takes precedence over the conf.xml default.
     */
    @Test
    void storedQueryIndentParameterOverridesQueryOption() throws IOException {
        final StoredQueryResponse response = getStoredJsonQuery("inquery-json-indent-param.xq", "array { 1, 2 }", null, "?_indent=yes");
        assertEquals("application/json", response.contentType());
        assertTrue(response.body().contains("\n"), "Expected indented JSON, got: " + response.body());
    }

    @Test
    void storedQueryInQueryJsonMethodArray() throws IOException {
        final StoredQueryResponse response = getStoredJsonQuery("inquery-json-array.xq", "array { 1, 2 }", null);
        assertEquals("application/json", response.contentType());
        assertEquals("[1,2]", response.body());
    }

    @Test
    void storedQueryInQueryJsonMethodString() throws IOException {
        final StoredQueryResponse response = getStoredJsonQuery("inquery-json-string.xq", "\"hello\"", null);
        assertEquals("application/json", response.contentType());
        assertEquals("\"hello\"", response.body());
    }

    /**
     * An in-query output:media-type is honored alongside an in-query output:method.
     */
    @Test
    void storedQueryInQueryJsonExplicitMediaType() throws IOException {
        final StoredQueryResponse response = getStoredJsonQuery("inquery-json-mediatype.xq", "<root><a>1</a></root>", "application/vnd.api+json");
        assertEquals("application/vnd.api+json", response.contentType());
        assertEquals("{\"a\":\"1\"}", response.body());
    }

    /**
     * The query from https://github.com/eXist-db/exist/issues/6815: a map, with output:media-type
     * "application/json" declared as well.
     */
    @Test
    void storedQueryInQueryJsonMapWithJsonMediaType() throws IOException {
        final StoredQueryResponse response = getStoredJsonQuery("inquery-json-map-mediatype.xq", "map { \"saved\": true() }", "application/json");
        assertEquals("application/json", response.contentType());
        assertEquals("{\"saved\":true}", response.body());
    }

    /**
     * A `<query method="json">` envelope asks for the REST layer's own JSON: the result
     * envelope, with each node serialized as XML text, whatever the query declares.
     */
    @Test
    void postQueryEnvelopeJsonMethodAnswersWithEnvelope() throws IOException {
        final String query = """
                <query xmlns="http://exist.sourceforge.net/NS/exist" method="json">
                    <text><![CDATA[<root><a>1</a></root>]]></text>
                    <properties>
                        <property name="indent" value="no"/>
                    </properties>
                </query>""";
        final HttpURLConnection connect = getConnection(getCollectionUri());
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("POST");
            connect.setDoOutput(true);
            connect.setRequestProperty("Content-Type", "application/xml");
            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write(query);
            }

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            assertEquals("application/json", mediaType(connect.getContentType()));

            // the envelope's own layout and timings vary, so match its fields rather than the whole body
            final String body = readResponse(connect.getInputStream());
            assertTrue(Pattern.compile("\"hits\"\\s*:\\s*1").matcher(body).find(), "Expected the REST envelope, got: " + body);
            assertTrue(Pattern.compile("\"data\"\\s*:\\s*\"<root><a>1</a></root>\"").matcher(body).find(),
                    "Expected the node serialized as XML text in data, got: " + body);
        } finally {
            connect.disconnect();
        }
    }

    private record StoredQueryResponse(String contentType, String body) {
    }

    /**
     * Stores a query that declares output:method "json", output:indent "no" (so that its body can be compared
     * exactly) and the media type, if given, and GETs it.
     */
    private StoredQueryResponse getStoredJsonQuery(final String name, final String result, @Nullable final String mediaType) throws IOException {
        return getStoredJsonQuery(name, result, mediaType, "");
    }

    private StoredQueryResponse getStoredJsonQuery(final String name, final String result, @Nullable final String mediaType, final String queryString) throws IOException {
        final String mediaTypeOption = mediaType == null ? "" : "declare option output:media-type \"" + mediaType + "\";\n";
        final String xquery = """
                xquery version "3.1";
                declare namespace output="http://www.w3.org/2010/xslt-xquery-serialization";
                declare option output:method "json";
                declare option output:indent "no";
                """ + mediaTypeOption + result;
        doPut(xquery, name, HttpStatus.CREATED_201);

        final HttpURLConnection connect = getConnection(getCollectionUri() + "/" + name + queryString);
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("GET");
            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            // read the body as sent: readResponse() re-joins its lines with CRLF
            try (final InputStream is = connect.getInputStream()) {
                return new StoredQueryResponse(mediaType(connect.getContentType()), new String(is.readAllBytes(), UTF_8));
            }
        } finally {
            connect.disconnect();
        }
    }

    private static String mediaType(final String contentType) {
        final int semicolon = contentType.indexOf(';');
        return semicolon > 0 ? contentType.substring(0, semicolon).trim() : contentType;
    }

    /**
     * request:negotiate-content-type picks the best server media type for the request's Accept header.
     */
    @Test
    void negotiateContentTypeFromAcceptHeader() throws IOException {
        final String query = """
                <query xmlns="http://exist.sourceforge.net/NS/exist">
                    <text>
                        xquery version "3.1";
                        import module namespace request="http://exist-db.org/xquery/request";
                        request:negotiate-content-type(("application/json", "application/xml"))
                    </text>
                </query>""";
        final HttpURLConnection connect = getConnection(getCollectionUri());
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("POST");
            connect.setDoOutput(true);
            connect.setRequestProperty("Content-Type", "application/xml");
            connect.setRequestProperty("Accept", "application/json;q=0.9, application/xml;q=0.4");
            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write(query);
            }

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            final String response = readResponse(connect.getInputStream());
            assertTrue(response.contains("application/json"), "Expected application/json in: " + response);
        } finally {
            connect.disconnect();
        }
    }

    /**
     * request:parse-accept-header parses the Accept header into a quality-ranked sequence of maps.
     */
    @Test
    void parseAcceptHeaderReturnsRankedMediaTypes() throws IOException {
        final String query = """
                <query xmlns="http://exist.sourceforge.net/NS/exist">
                    <text>
                        xquery version "3.1";
                        import module namespace request="http://exist-db.org/xquery/request";
                        string-join(request:parse-accept-header()?type, ",")
                    </text>
                </query>""";
        final HttpURLConnection connect = getConnection(getCollectionUri());
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("POST");
            connect.setDoOutput(true);
            connect.setRequestProperty("Content-Type", "application/xml");
            connect.setRequestProperty("Accept", "text/html, application/json;q=0.9");
            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write(query);
            }

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            final String response = readResponse(connect.getInputStream());
            assertTrue(response.contains("text/html"), "Expected text/html in: " + response);
            assertTrue(response.contains("application/json"), "Expected application/json in: " + response);
        } finally {
            connect.disconnect();
        }
    }

    /**
     * The start and max attributes of a POSTed query document select the page of results.
     * Regression test for https://github.com/eXist-db/exist/issues/6560 where both were ignored.
     */
    @Test
    void postQueryHonorsStartAndMax() throws IOException {
        final String query = """
                <query xmlns="http://exist.sourceforge.net/NS/exist" start="3" max="5">
                    <text>1 to 10</text>
                </query>""";
        final HttpURLConnection connect = preparePost(query, getCollectionUri());
        try {
            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            final String response = readResponse(connect.getInputStream());
            assertTrue(response.contains("exist:hits=\"10\""), "Expected 10 hits in: " + response);
            assertTrue(response.contains("exist:start=\"3\""), "Expected start 3 in: " + response);
            assertTrue(response.contains("exist:count=\"5\""), "Expected count 5 in: " + response);
            final Matcher m = Pattern.compile("<exist:value[^>]*>(\\d+)</exist:value>").matcher(response);
            final StringJoiner values = new StringJoiner(" ");
            while (m.find()) {
                values.add(m.group(1));
            }
            assertEquals("3 4 5 6 7", values.toString(), "Unexpected page in: " + response);
        } finally {
            connect.disconnect();
        }
    }

    /**
     * An empty start or max attribute of a POSTed query document is ignored and the default applies.
     */
    @ParameterizedTest
    @ValueSource(strings = {"start", "max"})
    void postQueryIgnoresEmptyStartOrMax(final String attribute) throws IOException {
        final String query = """
                <query xmlns="http://exist.sourceforge.net/NS/exist" %s="">
                    <text>1 to 20</text>
                </query>""".formatted(attribute);
        final HttpURLConnection connect = preparePost(query, getCollectionUri());
        try {
            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            final String response = readResponse(connect.getInputStream());
            assertTrue(response.contains("exist:hits=\"20\""), "Expected 20 hits in: " + response);
            assertTrue(response.contains("exist:start=\"1\""), "Expected start 1 in: " + response);
            assertTrue(response.contains("exist:count=\"10\""), "Expected count 10 in: " + response);
        } finally {
            connect.disconnect();
        }
    }

    /**
     * A start or max attribute of a POSTed query document that is not an int is a bad request.
     */
    @ParameterizedTest
    @ValueSource(strings = {"start", "max"})
    void postQueryRejectsNonIntStartOrMax(final String attribute) throws IOException {
        final String query = """
                <query xmlns="http://exist.sourceforge.net/NS/exist" %s="abc">
                    <text>1 to 20</text>
                </query>""".formatted(attribute);
        final HttpURLConnection connect = preparePost(query, getCollectionUri());
        try {
            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.BAD_REQUEST_400, r, "Server returned response code " + r);
            final String response = readResponse(connect.getErrorStream());
            assertTrue(response.contains("Attribute " + attribute + " should be an int"),
                    "Expected error message in: " + response);
        } finally {
            connect.disconnect();
        }
    }

    /**
     * By default there should be NO doctype serialized.
     */
    @Test
    void getDocTypeDefault() throws IOException {
        final HttpURLConnection connect = getConnection(getResourceWithDocTypeUri());
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }
            assertEquals("application/xml", contentType, "Server returned content type " + contentType);

            final String response = readResponse(connect.getInputStream());

            assertEquals("<!DOCTYPE bookmap PUBLIC \"-//OASIS//DTD DITA BookMap//EN\" \"bookmap.dtd\">\r\n" +
                    "<bookmap id=\"bookmap-1\"/>\r\n", response);

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void getDocTypeNo() throws IOException {
        final HttpURLConnection connect = getConnection(getResourceWithDocTypeUri() + "?_output-doctype=no");
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }
            assertEquals("application/xml", contentType, "Server returned content type " + contentType);

            final String response = readResponse(connect.getInputStream());

            assertEquals("<bookmap id=\"bookmap-1\"/>\r\n", response);

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void getDocTypeYes() throws IOException {
        final HttpURLConnection connect = getConnection(getResourceWithDocTypeUri() + "?_output-doctype=yes");
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }
            assertEquals("application/xml", contentType, "Server returned content type " + contentType);

            final String response = readResponse(connect.getInputStream());

            assertEquals(
                    "<!DOCTYPE bookmap PUBLIC \"-//OASIS//DTD DITA BookMap//EN\" \"bookmap.dtd\">\r\n" +
                    "<bookmap id=\"bookmap-1\"/>\r\n", response);

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void getDocWithXslPi() throws IOException {
        // conf.xml serializer/@enable-xsl defaults to "no" — REST must honor that (GH-58)
        final String docWithXslPiUri = getServerUri() + TEST_XSLPI_COLLECTION_URI.append(TEST_XML_DOC_WITH_XSLPI_URI);
        final HttpURLConnection connect = getConnection(docWithXslPiUri);
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }

            assertEquals("application/xml", contentType, "Server returned content type " + contentType);

            final String response = readResponse(connect.getInputStream());

            // Untransformed: xml-stylesheet PI preserved, XSLT wrapper not applied
            assertTrue(response.contains("xml-stylesheet") && response.contains("test-with-xslpi.xslt"),
                    "Expected xml-stylesheet PI in response, got: " + response);
            assertTrue(response.contains("<bookmap") && response.contains("bookmap-1"),
                    "Expected bookmap element in response, got: " + response);
            assertFalse(response.contains("<copied>"),
                    "XSL PI must not be applied when enable-xsl=no, got: " + response);

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void getDocWithXslPiEnabledViaParam() throws IOException {
        // Explicit _xsl=yes overrides conf.xml enable-xsl="no"
        final String response = fetchDocWithXslPiEnabledViaParam();

        final Source expectedSource = Input.from("""
                <?xml version="1.0" encoding="UTF-8"?>
                <copied>
                    <bookmap id="bookmap-1"></bookmap>
                </copied>
                """).build();
        final Source actualSource = Input.from(response).build();

        final Diff diff = DiffBuilder.compare(expectedSource)
                .withTest(actualSource)
                .checkForSimilar()
                .build();

        assertFalse(diff.hasDifferences(), diff.toString());
    }

    @Test
    void getDocWithXslParamHonoursXslOutputMethodHtml() throws IOException {
        final String uri = getServerUri() + TEST_XSL_HTML_COLLECTION_URI.append(TEST_XSL_HTML_DOC_URI)
                + "?" + RESTServerParameter.XSL.queryStringKey() + "="
                + TEST_XSL_HTML_COLLECTION_URI.append(TEST_XSL_HTML_STYLESHEET_URI);
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestMethod("GET");
            // asking for a stylesheet to be applied is for authenticated users by default
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.connect();

            assertEquals(HttpStatus.OK_200, connect.getResponseCode());
            final String response = readResponse(connect.getInputStream());

            assertTrue(response.contains("if (a < b) f()"),
                    "script text must not be escaped by the html output method, got: " + response);
            assertFalse(response.contains("<?xml"),
                    "the html output method writes no XML declaration, got: " + response);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void getDocWithXslPiTwice() throws IOException {
        // NOTE(AR) doing this twice revealed an issue with the Serializer not being correctly reset
        final String first = fetchDocWithXslPiEnabledViaParam();
        final String second = fetchDocWithXslPiEnabledViaParam();
        assertEquals(first, second, "Serializer must produce identical output on repeated GETs");
    }

    private String fetchDocWithXslPiEnabledViaParam() throws IOException {
        final String docWithXslPiUri = getServerUri() + TEST_XSLPI_COLLECTION_URI.append(TEST_XML_DOC_WITH_XSLPI_URI)
                + "?" + RESTServerParameter.XSL.queryStringKey() + "=yes";
        final HttpURLConnection connect = getConnection(docWithXslPiUri);
        try {
            connect.setRequestMethod("GET");
            // asking for a stylesheet to be applied is for authenticated users by default
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }

            // RESTServer forces text/html when an xsl-pi is applied
            assertEquals("text/html", contentType, "Server returned content type " + contentType);

            return readResponse(connect.getInputStream());
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void getStoredHtmlDocWritesCharsetMeta() throws IOException {
        doPut("<html><head/><body/></html>", "head-meta.html", HttpStatus.CREATED_201);

        final HttpURLConnection connect = getConnection(getCollectionUri() + "/head-meta.html");
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String response = readResponse(connect.getInputStream());
            assertTrue(response.contains("<meta charset=\"UTF-8\" />"),
                    "Expected the HTML5 charset meta: " + response);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void getXmlDeclDefault() throws IOException {
        final HttpURLConnection connect = getConnection(getResourceWithXmlDeclUri());
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }
            assertEquals("application/xml", contentType, "Server returned content type " + contentType);

            final String response = readResponse(connect.getInputStream());

            assertEquals("<bookmap id=\"bookmap-2\"/>\r\n", response);

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void omitXmlDeclarationNo() throws IOException {
        final HttpURLConnection connect = getConnection(getResourceWithXmlDeclUri() + "?_omit-xml-declaration=no");
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }
            assertEquals("application/xml", contentType, "Server returned content type " + contentType);

            final String response = readResponse(connect.getInputStream());

            assertEquals("<?xml version=\"1.1\" encoding=\"ISO-8859-1\" standalone=\"yes\"?>\r\n" +
                    "<bookmap id=\"bookmap-2\"/>\r\n", response);

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void omitXmlDeclarationYes() throws IOException {
        final HttpURLConnection connect = getConnection(getResourceWithXmlDeclUri() + "?_omit-xml-declaration=yes");
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }
            assertEquals("application/xml", contentType, "Server returned content type " + contentType);

            final String response = readResponse(connect.getInputStream());

            assertEquals("<bookmap id=\"bookmap-2\"/>\r\n", response);

        } finally {
            connect.disconnect();
        }
    }

    @Test
    void getIndentDefault() throws IOException {
        // conf.xml serializer/@indent defaults to "yes"
        final HttpURLConnection connect = getConnection(getResourceForIndentUri());
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String response = readResponse(connect.getInputStream());
            assertTrue(response.contains("<root>\r\n") || response.contains("<root>\n"),
                    "Expected pretty-printed XML when indent defaults to yes, got: " + response);
            assertTrue(response.contains("<child>") && response.contains("text"));
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void getIndentNo() throws IOException {
        final HttpURLConnection connect = getConnection(getResourceForIndentUri()
                + "?" + RESTServerParameter.Indent.queryStringKey() + "=no");
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String response = readResponse(connect.getInputStream());
            // Compact serialization: no internal newlines between elements
            assertEquals("<root><child>text</child></root>\r\n", response);
        } finally {
            connect.disconnect();
        }
    }

    @Test
    void getIndentYes() throws IOException {
        final HttpURLConnection connect = getConnection(getResourceForIndentUri()
                + "?" + RESTServerParameter.Indent.queryStringKey() + "=yes");
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String response = readResponse(connect.getInputStream());
            assertTrue(response.contains("<root>\r\n") || response.contains("<root>\n"),
                    "Expected pretty-printed XML with _indent=yes, got: " + response);
            assertTrue(response.contains("<child>") && response.contains("text"));
        } finally {
            connect.disconnect();
        }
    }

    private void chmod(final String resourcePath, final String mode) throws IOException {
        final String uri = getCollectionUri() +"?_query=" + URLEncoder.encode(
                "sm:chmod(xs:anyURI('" + resourcePath + "'), '" + mode + "')",
                UTF_8.displayName());
        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestMethod("GET");
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.connect();

            final int responseCode = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, responseCode, "Server returned response code " + responseCode);
        } finally {
            connect.disconnect();
        }
    }

    private void doPut(final String data, final String path, final int responseCode) throws IOException {
        final HttpURLConnection connect = getConnection(getCollectionUri() + '/' + path);
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("PUT");
            connect.setDoOutput(true);
            connect.setRequestProperty("ContentType", "application/xquery");
            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write(data);
            }

            connect.connect();
            final int r = connect.getResponseCode();
            assertEquals(responseCode, r, "doPut: Server returned response code " + r);
        } finally {
            connect.disconnect();
        }
    }

    private void assertStoredQuery(final boolean cacheHeader, final boolean wrap) throws IOException {

        String uri = getCollectionUri() + "/test.xq?p=Hello";
        if(wrap) {
            uri += "&_wrap=yes";
        }

        final HttpURLConnection connect = getConnection(uri);
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);

            final String cached = connect.getHeaderField("X-XQuery-Cached");
            assertNotNull(cached);
            assertEquals(cacheHeader, Boolean.valueOf(cached).booleanValue());

            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }
            if (wrap) {
                assertEquals("application/xml", contentType, "Server returned content type " + contentType);
            } else {
                assertEquals("text/text", contentType, "Server returned content type " + contentType);
            }

            final String response = readResponse(connect.getInputStream());
            if (wrap) {
                assertTrue(response.startsWith("<exist:result "),
                        "Server returned response: " + response);
            } else {
                assertTrue(response.startsWith("Hello World!"),
                        "Server returned response: " + response);
            }
        } finally {
            connect.disconnect();
        }
    }

    private int uploadData() throws IOException {
        final HttpURLConnection connect = getConnection(getResourceUri());
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("PUT");
            connect.setDoOutput(true);
            connect.setRequestProperty("ContentType", "application/xml");
            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write(XML_DATA);
            }

            connect.connect();
            return connect.getResponseCode();
        } finally {
            connect.disconnect();
        }
    }

    private void doGet() throws IOException {
        final HttpURLConnection connect = getConnection(getResourceUri());
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }
            assertEquals("application/xml", contentType, "Server returned content type " + contentType);

            readResponse(connect.getInputStream());
        } finally {
            connect.disconnect();
        }
    }

    private int uploadDataPlus() throws IOException {
        final HttpURLConnection connect = getConnection(getResourceUriPlus());
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("PUT");
            connect.setDoOutput(true);
            connect.setRequestProperty("ContentType", "application/xml");
            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write(XML_DATA);
            }

            connect.connect();
            return connect.getResponseCode();
        } finally {
            connect.disconnect();
        }
    }

    private void doGetPlus() throws IOException {
        final HttpURLConnection connect = getConnection(getResourceUriPlus());
        try {
            connect.setRequestMethod("GET");
            connect.connect();

            final int r = connect.getResponseCode();
            assertEquals(HttpStatus.OK_200, r, "Server returned response code " + r);
            String contentType = connect.getContentType();
            final int semicolon = contentType.indexOf(';');
            if (semicolon > 0) {
                contentType = contentType.substring(0, semicolon).trim();
            }
            assertEquals("application/xml", contentType, "Server returned content type " + contentType);

            readResponse(connect.getInputStream());
        } finally {
            connect.disconnect();
        }
    }

    private HttpURLConnection preparePost(final String content, final String path) throws IOException {
        final HttpURLConnection connect = getConnection(path);
        try {
            connect.setRequestProperty("Authorization", "Basic " + credentials);
            connect.setRequestMethod("POST");
            connect.setDoOutput(true);
            connect.setRequestProperty("Content-Type", "application/xml");

            try (final Writer writer = new OutputStreamWriter(connect.getOutputStream(), UTF_8)) {
                writer.write(content);
            }

            return connect;
        } finally {
            connect.disconnect();
        }
    }

    private String readResponse(final InputStream is) throws IOException {
        try(final BufferedReader reader = new BufferedReader(new InputStreamReader(is, UTF_8))) {
            String line;
            final StringBuilder out = new StringBuilder();
            while ((line = reader.readLine()) != null) {
                out.append(line);
                out.append("\r\n");
            }
            return out.toString();
        }
    }

    private int parseResponse(final String data) throws IOException, SAXException, ParserConfigurationException {
        final SAXParserFactory factory = ExistSAXParserFactory.getSAXParserFactory();
        factory.setNamespaceAware(true);
        final InputSource src = new InputSource(new StringReader(data));
        final SAXParser parser = factory.newSAXParser();
        final XMLReader reader = parser.getXMLReader();
        final SAXAdapter adapter = new SAXAdapter();
        reader.setContentHandler(adapter);
        reader.parse(src);

        final Document doc = adapter.getDocument();

        final Element root = doc.getDocumentElement();
        final String hits = root.getAttributeNS(Namespaces.EXIST_NS, "hits");
        return Integer.parseInt(hits);
    }

    private HttpURLConnection getConnection(final String url) throws IOException {
        final URL u = new URL(url);
        return (HttpURLConnection) u.openConnection();
    }
}
