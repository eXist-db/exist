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

package org.exist.dom.memtree;

import org.junit.jupiter.api.parallel.Execution;
import org.junit.jupiter.api.parallel.ExecutionMode;
import org.apache.xerces.dom.AttrNSImpl;
import org.exist.Namespaces;
import org.exist.util.ExistSAXParserFactory;
import org.exist.xquery.XPathException;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.value.AnyURIValue;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.apache.commons.io.input.UnsynchronizedByteArrayInputStream;
import org.w3c.dom.*;
import org.xml.sax.*;

import javax.xml.XMLConstants;
import javax.xml.parsers.*;
import java.io.IOException;
import java.io.InputStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * @author Adam Retter <adam@evolvedbinary.com>
 */
@Execution(ExecutionMode.CONCURRENT)
class DocumentImplTest {

    private static final String DOC_WITH_NAMESPACES =
            """
            <repo:meta xmlns="http://exist-db.org/xquery/repo" xmlns:repo="http://exist-db.org/xquery/repo">
                <repo:description>some description or other</repo:description>
            </repo:meta>""";

    @Test
    void checkNamespaces_xerces() throws IOException, ParserConfigurationException, SAXException {
        final Document doc;
        try(final InputStream is = new UnsynchronizedByteArrayInputStream(DOC_WITH_NAMESPACES.getBytes(UTF_8))) {
            doc = parseXerces(is);
        }

        final Element elem = doc.getDocumentElement();
        final NamedNodeMap attrs = elem.getAttributes();
        assertEquals(2, attrs.getLength());

        int index = 0;

        final Attr attr1 = (Attr)attrs.item(index++);
        assertEquals(Node.ATTRIBUTE_NODE, attr1.getNodeType());
        assertInstanceOf(AttrNSImpl.class, attr1);
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, attr1.getNamespaceURI());
        assertNull(attr1.getPrefix());
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE, attr1.getLocalName());
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE, attr1.getNodeName());
        assertEquals("http://exist-db.org/xquery/repo", attr1.getValue());

        final Attr attr2 = (Attr)attrs.item(index++);
        assertEquals(Node.ATTRIBUTE_NODE, attr2.getNodeType());
        assertInstanceOf(AttrNSImpl.class, attr2);
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, attr2.getNamespaceURI());
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE, attr2.getPrefix());
        assertEquals("repo", attr2.getLocalName());
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE + ":repo", attr2.getNodeName());
        assertEquals("http://exist-db.org/xquery/repo", attr2.getValue());

    }

    @Test
    void checkNamespaces_saxon() throws IOException, ParserConfigurationException, SAXException, IllegalAccessException, InstantiationException, ClassNotFoundException {
        final Document doc;
        try(final InputStream is = new UnsynchronizedByteArrayInputStream(DOC_WITH_NAMESPACES.getBytes(UTF_8))) {
            doc = parseSaxon(is);
        }

        final Element elem = doc.getDocumentElement();
        final NamedNodeMap attrs = elem.getAttributes();
        // Saxon 12 no longer includes the implicit xml namespace declaration
        assertEquals(2, attrs.getLength());

        int index = 0;

        final Attr attr1 = (Attr)attrs.item(index++);
        assertEquals(Node.ATTRIBUTE_NODE, attr1.getNodeType());
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, attr1.getNamespaceURI());
        assertNull(attr1.getPrefix());
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE, attr1.getLocalName());
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE, attr1.getNodeName());
        assertEquals("http://exist-db.org/xquery/repo", attr1.getValue());

        final Attr attr2 = (Attr)attrs.item(index++);
        assertEquals(Node.ATTRIBUTE_NODE, attr2.getNodeType());
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, attr2.getNamespaceURI());
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE, attr2.getPrefix());
        assertEquals("repo", attr2.getLocalName());
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE + ":repo", attr2.getNodeName());
        assertEquals("http://exist-db.org/xquery/repo", attr2.getValue());
    }

    @Test
    void checkNamespaces_exist() throws IOException, SAXException, ParserConfigurationException {
        final DocumentImpl doc;
        try(final InputStream is = new UnsynchronizedByteArrayInputStream(DOC_WITH_NAMESPACES.getBytes(UTF_8))) {
            doc = parseExist(is);
        }

        final ElementImpl elem = (ElementImpl)doc.getDocumentElement();
        final NamedNodeMap attrs = elem.getAttributes();
        assertEquals(1, attrs.getLength());
//        assertEquals(2, attrs.getLength());

        int index = 0;

        final Attr attr1 = (Attr)attrs.item(index++);
        assertEquals(NodeImpl.NAMESPACE_NODE, attr1.getNodeType());
        assertInstanceOf(NamespaceNode.class, attr1);
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, attr1.getNamespaceURI());
        assertNull(attr1.getPrefix());
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE, attr1.getLocalName());
        assertEquals(XMLConstants.XMLNS_ATTRIBUTE, attr1.getNodeName());
        assertEquals("http://exist-db.org/xquery/repo", attr1.getValue());

//        final Attr attr2 = (Attr)attrs.item(index++);
//        assertEquals(NodeImpl.NAMESPACE_NODE, attr2.getNodeType());
//        assertTrue(attr2 instanceof NamespaceNode);
//        assertEquals(XMLConstants.XMLNS_ATTRIBUTE_NS_URI, attr2.getNamespaceURI());
//        assertEquals(XMLConstants.XMLNS_ATTRIBUTE, attr2.getPrefix());
//        assertEquals("repo", attr2.getLocalName());
//        assertEquals(XMLConstants.XMLNS_ATTRIBUTE + ":repo", attr2.getNodeName());
//        assertEquals("http://exist-db.org/xquery/repo", attr2.getValue());
    }

    @ParameterizedTest
    @ValueSource(strings = {"<root/>", "<root base='other'/>", "<root xmlns:p='urn:other' p:base='other'/>"})
    void useDocumentUriWhenXmlBaseIsMissing(final String xml)
            throws ParserConfigurationException, SAXException, IOException {
        final DocumentImpl doc = parseExist(xml);
        doc.setDocumentURI("https://example.org/input.xml");

        assertEquals(doc.getDocumentURI(), doc.getBaseURI());
    }

    @ParameterizedTest
    @ValueSource(strings = {"", "relative/", "https://example.org/base/"})
    void explicitXmlBaseTakesPrecedence(final String base)
            throws ParserConfigurationException, SAXException, IOException {
        final DocumentImpl doc = parseExist("<root xml:base='" + base + "'/>");
        doc.setDocumentURI("https://example.org/input.xml");

        assertEquals(base, doc.getBaseURI());
    }

    @Test
    void useContextBaseUriWhenDocumentUriIsMissing()
            throws ParserConfigurationException, SAXException, IOException, XPathException {
        final DocumentImpl doc = parseExist("<root/>");
        final XQueryContext context = new XQueryContext();
        context.setBaseURI(new AnyURIValue("https://example.org/query/"));
        doc.setContext(context);

        assertEquals("https://example.org/query/", doc.getBaseURI());
    }

    private DocumentImpl parseExist(final String xml) throws ParserConfigurationException, SAXException, IOException {
        try (final InputStream is = new UnsynchronizedByteArrayInputStream(xml.getBytes(UTF_8))) {
            return parseExist(is);
        }
    }

    private Document parseXerces(final InputStream is) throws ParserConfigurationException, SAXException, IOException {
        final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        final DocumentBuilder builder = factory.newDocumentBuilder();
        assertTrue(builder.isNamespaceAware());
        return builder.parse(is);
    }

    private Document parseSaxon(final InputStream is) throws IOException, SAXException, ClassNotFoundException, IllegalAccessException, InstantiationException {
        final Class clazz = Class.forName("net.sf.saxon.dom.DocumentBuilderImpl");
        final DocumentBuilder builder = (DocumentBuilder)clazz.newInstance();
        assertTrue(builder.isNamespaceAware());
        return builder.parse(is);
    }

    private DocumentImpl parseExist(final InputStream is) throws ParserConfigurationException, SAXException, IOException {
        final SAXParserFactory saxParserFactory = ExistSAXParserFactory.getSAXParserFactory();
        final SAXParser saxParser  = saxParserFactory.newSAXParser();
        final XMLReader reader = saxParser.getXMLReader();
        reader.setFeature("http://xml.org/sax/features/namespaces", true);
        assertTrue(saxParser.isNamespaceAware());
        final InputSource src = new InputSource(is);
        final SAXAdapter adapter = new SAXAdapter();
        reader.setContentHandler(adapter);

        reader.setProperty(Namespaces.SAX_LEXICAL_HANDLER, adapter);
        reader.parse(src);
        return adapter.getDocument();
    }
}
