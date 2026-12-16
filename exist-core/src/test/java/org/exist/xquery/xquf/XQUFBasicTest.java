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
package org.exist.xquery.xquf;

import org.exist.TestUtils;
import org.exist.test.ExistXmldbEmbeddedServer;
import org.exist.xmldb.EXistResource;
import org.exist.xmldb.IndexQueryService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.xmldb.api.DatabaseManager;
import org.xmldb.api.base.Collection;
import org.xmldb.api.base.ResourceSet;
import org.xmldb.api.base.XMLDBException;
import org.xmldb.api.modules.BinaryResource;
import org.xmldb.api.modules.CollectionManagementService;
import org.xmldb.api.modules.XMLResource;
import org.xmldb.api.modules.XQueryService;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Tests for W3C XQuery Update Facility 3.0 expressions.
 *
 * Tests insert, delete, replace, replace value of, rename, and copy-modify
 * expressions against persistent (stored) documents.
 */
public class XQUFBasicTest {

    @RegisterExtension
    public static final ExistXmldbEmbeddedServer existEmbeddedServer = new ExistXmldbEmbeddedServer(false, true, true);

    /** A library module declaring an updating function, for the tests that import it. */
    private static final String LIBRARY_MODULE = """
            xquery version "3.0";
            module namespace m = "http://example.com/xquf-lib";
            declare updating function m:add-child($parent as element()) {
                insert node <added/> into $parent
            };
            """;

    /** A stored document with a comment before its document element. */
    private static final String DOCUMENT_CONTENT = "<!-- to be replaced --><document><p>Contains stuff.</p></document>";

    private Collection testCollection;

    @BeforeEach
    public void setUp() throws Exception {
        final CollectionManagementService service =
                existEmbeddedServer.getRoot().getService(CollectionManagementService.class);
        testCollection = service.createCollection("test");
    }

    @AfterEach
    public void tearDown() throws XMLDBException {
        final CollectionManagementService service =
                existEmbeddedServer.getRoot().getService(CollectionManagementService.class);
        service.removeCollection("test");
        testCollection = null;
    }

    private XQueryService storeXMLStringAndGetQueryService(final String documentName,
            final String content) throws XMLDBException {
        final XMLResource doc = testCollection.createResource(documentName, XMLResource.class);
        doc.setContent(content);
        testCollection.storeResource(doc);
        return testCollection.getService(XQueryService.class);
    }

    private ResourceSet assertQueryResultCount(final XQueryService service, final String resource,
            final String query, final int expected) throws XMLDBException {
        final ResourceSet result = service.queryResource(resource, query);
        assertEquals(expected, result.getSize(), query);
        return result;
    }

    private String queryAndGetString(final XQueryService service, final String query) throws XMLDBException {
        final ResourceSet result = service.query(query);
        assertEquals(1L, result.getSize(), "Expected single result for: " + query);
        return result.getResource(0).getContent().toString();
    }

    // === Insert tests ===

    @Test
    public void insertNodeInto() throws XMLDBException {
        final String docName = "insert-into.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a/></root>");

        assertQueryResultCount(service, docName, "insert node <b/> into /root", 0);

        assertQueryResultCount(service, docName, "/root/b", 1);
        assertQueryResultCount(service, docName, "/root/*", 2);
    }

    @Test
    public void insertNodesInto() throws XMLDBException {
        final String docName = "insert-nodes.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root/>");

        assertQueryResultCount(service, docName, "insert nodes (<a/>, <b/>) into /root", 0);

        assertQueryResultCount(service, docName, "/root/*", 2);
    }

    @Test
    public void insertNodeBefore() throws XMLDBException {
        final String docName = "insert-before.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><b/></root>");

        assertQueryResultCount(service, docName, "insert node <a/> before /root/b", 0);

        // Verify <a/> comes before <b/>
        final ResourceSet result = service.queryResource(docName, "/root/*[1]");
        assertEquals(1L, result.getSize());
        assertEquals("<a/>", result.getResource(0).getContent().toString());
    }

    @Test
    public void insertNodeAfter() throws XMLDBException {
        final String docName = "insert-after.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a/></root>");

        assertQueryResultCount(service, docName, "insert node <b/> after /root/a", 0);

        final ResourceSet result = service.queryResource(docName, "/root/*[2]");
        assertEquals(1L, result.getSize());
        assertEquals("<b/>", result.getResource(0).getContent().toString());
    }

    @Test
    public void insertNodeAsFirstInto() throws XMLDBException {
        final String docName = "insert-first.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><b/></root>");

        assertQueryResultCount(service, docName, "insert node <a/> as first into /root", 0);

        final ResourceSet result = service.queryResource(docName, "/root/*[1]");
        assertEquals(1L, result.getSize());
        assertEquals("<a/>", result.getResource(0).getContent().toString());
    }

    @Test
    public void insertNodeAsLastInto() throws XMLDBException {
        final String docName = "insert-last.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a/></root>");

        assertQueryResultCount(service, docName, "insert node <b/> as last into /root", 0);

        final ResourceSet result = service.queryResource(docName, "/root/*[last()]");
        assertEquals(1L, result.getSize());
        assertEquals("<b/>", result.getResource(0).getContent().toString());
    }

    @Test
    public void insertTextNode() throws XMLDBException {
        final String docName = "insert-text.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root/>");

        assertQueryResultCount(service, docName, "insert node text {'hello'} into /root", 0);

        final ResourceSet result = service.queryResource(docName, "string(/root)");
        assertEquals(1L, result.getSize());
        assertEquals("hello", result.getResource(0).getContent().toString());
    }

    // === Delete tests ===

    @Test
    public void deleteNode() throws XMLDBException {
        final String docName = "delete.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a/><b/><c/></root>");

        assertQueryResultCount(service, docName, "delete node /root/b", 0);

        assertQueryResultCount(service, docName, "/root/*", 2);
        assertQueryResultCount(service, docName, "/root/b", 0);
    }

    @Test
    public void deleteNodes() throws XMLDBException {
        final String docName = "delete-nodes.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a/><b/><c/></root>");

        assertQueryResultCount(service, docName, "delete nodes /root/*[position() > 1]", 0);

        assertQueryResultCount(service, docName, "/root/*", 1);
        assertQueryResultCount(service, docName, "/root/a", 1);
    }

    // === Replace node tests ===

    @Test
    public void replaceNode() throws XMLDBException {
        final String docName = "replace.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a>old</a></root>");

        assertQueryResultCount(service, docName, "replace node /root/a with <b>new</b>", 0);

        assertQueryResultCount(service, docName, "/root/a", 0);
        assertQueryResultCount(service, docName, "/root/b", 1);

        final ResourceSet result = service.queryResource(docName, "string(/root/b)");
        assertEquals("new", result.getResource(0).getContent().toString());
    }

    // === Replace value of tests ===

    @Test
    public void replaceValueOfElement() throws XMLDBException {
        final String docName = "replace-value.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a>old</a></root>");

        assertQueryResultCount(service, docName, "replace value of node /root/a with 'new'", 0);

        final ResourceSet result = service.queryResource(docName, "string(/root/a)");
        assertEquals("new", result.getResource(0).getContent().toString());
    }

    @Test
    public void replaceValueOfAttribute() throws XMLDBException {
        final String docName = "replace-attr-value.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root x='old'/>");

        assertQueryResultCount(service, docName, "replace value of node /root/@x with 'new'", 0);

        final ResourceSet result = service.queryResource(docName, "string(/root/@x)");
        assertEquals("new", result.getResource(0).getContent().toString());
    }

    @Test
    public void replaceValueOfText() throws XMLDBException {
        final String docName = "replace-text-value.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root>old</root>");

        assertQueryResultCount(service, docName, "replace value of node /root/text() with 'new'", 0);

        final ResourceSet result = service.queryResource(docName, "string(/root)");
        assertEquals("new", result.getResource(0).getContent().toString());
    }

    // === Rename tests ===

    @Test
    public void renameElement() throws XMLDBException {
        final String docName = "rename.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><oldname>content</oldname></root>");

        assertQueryResultCount(service, docName, "rename node /root/oldname as 'newname'", 0);

        assertQueryResultCount(service, docName, "/root/oldname", 0);
        assertQueryResultCount(service, docName, "/root/newname", 1);

        final ResourceSet result = service.queryResource(docName, "string(/root/newname)");
        assertEquals("content", result.getResource(0).getContent().toString());
    }

    @Test
    public void renameAttribute() throws XMLDBException {
        final String docName = "rename-attr.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root oldattr='value'/>");

        assertQueryResultCount(service, docName, "rename node /root/@oldattr as 'newattr'", 0);

        assertQueryResultCount(service, docName, "/root/@oldattr", 0);
        assertQueryResultCount(service, docName, "/root/@newattr", 1);

        final ResourceSet result = service.queryResource(docName, "string(/root/@newattr)");
        assertEquals("value", result.getResource(0).getContent().toString());
    }

    // === Transform (copy-modify) tests ===

    @Test
    public void copyModifyReplaceValue() throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);

        final String query =
                """
                let $node := <root><a>old</a></root>
                return copy $c := $node
                modify replace value of node $c/a with 'new'
                return $c""";

        final String result = queryAndGetString(service, query);
        assertTrue(result.contains("new"), "Expected result to contain 'new', got: " + result);
        assertFalse(result.contains("old"), "Expected result to NOT contain 'old', got: " + result);
    }

    @Test
    public void copyModifyDoesNotAffectOriginal() throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);

        final String query =
                """
                let $node := <root><a>original</a></root>
                let $copy := copy $c := $node
                             modify replace value of node $c/a with 'modified'
                             return $c
                return ($node/a/text(), '|', $copy/a/text())""";

        final ResourceSet result = service.query(query);
        assertEquals(3L, result.getSize());
        assertEquals("original", result.getResource(0).getContent().toString());
        assertEquals("modified", result.getResource(2).getContent().toString());
    }

    @Test
    public void copyModifyDelete() throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);

        final String query =
                """
                let $node := <root><a/><b/><c/></root>
                return copy $c := $node
                modify delete node $c/b
                return count($c/*)""";

        final String result = queryAndGetString(service, query);
        assertEquals("2", result);
    }

    @Test
    public void copyModifyInsert() throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);

        final String query =
                """
                let $node := <root><a/></root>
                return copy $c := $node
                modify insert node <b/> into $c
                return count($c/*)""";

        final String result = queryAndGetString(service, query);
        assertEquals("2", result);
    }

    @Test
    public void copyModifyRename() throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);

        final String query =
                """
                let $node := <root><old/></root>
                return copy $c := $node
                modify rename node $c/old as 'new'
                return local-name($c/*[1])""";

        final String result = queryAndGetString(service, query);
        assertEquals("new", result);
    }

    @Test
    public void copyModifyMultipleBindings() throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);

        final String query =
                """
                let $a := <x>1</x>
                let $b := <y>2</y>
                return copy $ca := $a, $cb := $b
                modify (replace value of node $ca with '10', replace value of node $cb with '20')
                return ($ca, $cb)""";

        final ResourceSet result = service.query(query);
        assertEquals(2L, result.getSize());
        assertTrue(result.getResource(0).getContent().toString().contains("10"));
        assertTrue(result.getResource(1).getContent().toString().contains("20"));
    }

    // === Combined update tests ===

    @Test
    public void multipleUpdatesInFlwor() throws XMLDBException {
        final String docName = "multi-update.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName,
                "<root><item n='1'/><item n='2'/><item n='3'/></root>");

        // Delete all items, then insert a new one
        assertQueryResultCount(service, docName, "delete nodes /root/item", 0);
        assertQueryResultCount(service, docName, "/root/item", 0);

        assertQueryResultCount(service, docName, "insert node <item n='new'/> into /root", 0);
        assertQueryResultCount(service, docName, "/root/item[@n='new']", 1);
    }

    // === Error condition tests ===

    @Test
    public void replaceNodeDocumentTarget() throws XMLDBException {
        assertThrows(XMLDBException.class, () -> {
            final String docName = "error-doc-target.xml";
            final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root/>");

            // Replacing a document node should fail with XUTY0008
            service.queryResource(docName, "replace node / with <new/>");
        });
    }

    @Test
    public void replaceValueOfDocumentTarget() throws XMLDBException {
        assertThrows(XMLDBException.class, () -> {
            final String docName = "error-doc-target2.xml";
            final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root/>");

            service.queryResource(docName, "replace value of node / with 'text'");
        });
    }

    // === XUST0001 static analysis tests ===

    @Test
    public void xust0001InsertInNonUpdatingFunction() throws XMLDBException {
        assertThrows(XMLDBException.class, () -> {
            final String docName = "xust0001-func.xml";
            final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a/></root>");

            // Non-updating function containing an insert expression should fail with XUST0001
            service.queryResource(docName,
                    """
                    declare function local:f($e as element()) { insert node <b/> into $e };
                    local:f(/root)""");
        });
    }

    @Test
    public void xust0001DeleteInLogicalOp() throws XMLDBException {
        assertThrows(XMLDBException.class, () -> {
            final String docName = "xust0001-logical.xml";
            final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a/></root>");

            // Delete expression in logical AND operand should fail with XUST0001
            service.queryResource(docName, "fn:false() and (delete node /root/a)");
        });
    }

    @Test
    public void xust0001InsertInForInput() throws XMLDBException {
        assertThrows(XMLDBException.class, () -> {
            final String docName = "xust0001-for.xml";
            final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a/></root>");

            // Insert expression in for clause input should fail with XUST0001
            service.queryResource(docName, "for $x in (insert node <b/> into /root) return $x");
        });
    }

    @Test
    public void xust0001InsertInFunctionArgument() throws XMLDBException {
        assertThrows(XMLDBException.class, () -> {
            final String docName = "xust0001-arg.xml";
            final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a/></root>");

            // Insert expression as function argument should fail with XUST0001
            service.queryResource(docName, "fn:count(insert node <b/> into /root)");
        });
    }

    @Test
    public void xust0001MixedConditionalBranches() throws XMLDBException {
        final String docName = "xust0001-cond.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a/></root>");

        // Mixed updating/non-updating branches should fail with XUST0001
        try {
            service.queryResource(docName,
                    "if (fn:false()) then 'not updating' else insert node <b/> into /root");
            fail("Expected XMLDBException for XUST0001 but query succeeded");
        } catch (XMLDBException e) {
            assertTrue(e.getMessage().contains("XUST0001"), "Expected XUST0001, got: " + e.getMessage());
        }
    }

    @Test
    public void updatingFunctionKeywordSyntax() throws XMLDBException {
        final String docName = "updating-func-keyword.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a/></root>");

        // W3C 1.0 keyword syntax: declare updating function
        service.queryResource(docName,
                """
                declare updating function local:add($e as element()) {
                  insert node <b/> into $e
                };
                local:add(/root)""");
        assertQueryResultCount(service, docName, "/root/b", 1);
    }

    @Test
    public void updatingFunctionAnnotationSyntax() throws XMLDBException {
        final String docName = "updating-func-annot.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a/></root>");

        // W3C 3.0 annotation syntax: declare %updating function
        service.queryResource(docName,
                """
                declare %updating function local:add($e as element()) {
                  insert node <c/> into $e
                };
                local:add(/root)""");
        assertQueryResultCount(service, docName, "/root/c", 1);
    }

    @Test
    public void xust0028UpdatingFunctionWithReturnType() throws XMLDBException {
        assertThrows(XMLDBException.class, () -> {
            final String docName = "xust0028.xml";
            final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root/>");

            // XUST0028: updating function must not declare a return type
            service.queryResource(docName,
                    """
                    declare updating function local:f() as item()* {
                      insert node <a/> into /root
                    };
                    local:f()""");
        });
    }

    @Test
    public void xust0002UpdatingFunctionNonUpdatingBody() throws XMLDBException {
        assertThrows(XMLDBException.class, () -> {
            final String docName = "xust0002.xml";
            final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root/>");

            // XUST0002: body of updating function must be updating or vacuous
            service.queryResource(docName,
                    """
                    declare updating function local:f($x as xs:integer) {
                      $x + 1
                    };
                    local:f(1)""");
        });
    }

    @Test
    public void xust0001InsertInFlworReturnIsAllowed() throws XMLDBException {
        final String docName = "xust0001-return.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<root><a/></root>");

        // Insert expression in FLWOR return clause IS allowed (at top level)
        assertQueryResultCount(service, docName, "for $x in /root/a return insert node <b/> into /root", 0);
        assertQueryResultCount(service, docName, "/root/b", 1);
    }

    @Test
    @Timeout(10)
    public void copyModifyMultipleInsertAfterSameNode() throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);

        final String query =
                """
                let $doc := <employee><empnum>E1</empnum><pnum>P1</pnum><hours>40</hours></employee>
                return copy $c := $doc
                modify (
                  insert node (<type>Part Time</type>,<age>26</age>) after $c/empnum[1],
                  insert node (<type>Full Time</type>,<age>30</age>) after $c/empnum[1]
                ) return $c""";

        final ResourceSet result = service.query(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        assertTrue(xml.contains("Part Time"), "Should contain Part Time");
        assertTrue(xml.contains("Full Time"), "Should contain Full Time");
    }

    // === Multi-step update + query tests (complex-deletes regression) ===

    @Test
    public void deletePIMultiStepPrecedingSiblingTextCount() throws Exception {
        // Simulates the XQTS multi-step pattern: update query mutates an in-memory doc,
        // then a separate verification query reads it.
        // This is the pattern that fails in complex-deletes-q3.
        final XQueryService service = testCollection.getService(XQueryService.class);

        // Parse document externally (like the XQTS runner does with SAXParser)
        final String xml = "<root>A<!-- c1 -->B<?pi x?>C<child/>D</root>";
        final org.exist.dom.memtree.SAXAdapter adapter = new org.exist.dom.memtree.SAXAdapter();
        final javax.xml.parsers.SAXParser saxParser = javax.xml.parsers.SAXParserFactory.newDefaultInstance().newSAXParser();
        saxParser.getXMLReader().setContentHandler(adapter);
        saxParser.getXMLReader().setProperty("http://xml.org/sax/properties/lexical-handler", adapter);
        saxParser.getXMLReader().parse(new org.xml.sax.InputSource(
                new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        final org.exist.dom.memtree.DocumentImpl doc = adapter.getDocument();

        // Step 1: Run update query with document as external variable
        service.declareVariable("doc", doc);
        service.query("declare variable $doc external; delete nodes $doc//processing-instruction('pi')");

        // Step 2: Run verification query on the same document
        service.declareVariable("doc", doc);
        final ResourceSet result = service.query(
                "declare variable $doc external; count($doc//child/preceding-sibling::text())");
        assertEquals(1L, result.getSize(), "Expected single result");
        final String count = result.getResource(0).getContent().toString();

        // After deleting the PI between B and C, B+C merge per W3C spec → 2 text nodes: A, BC
        assertEquals("2", count, "Text node count after PI deletion");
    }

    @Test
    public void deletePIMultiStepComplexDeletesQ3() throws Exception {
        // Full complex-deletes-q3 pattern with doc-level PIs,
        // using BrokerPool + XQuery service directly with context sequence (like the XQTS runner).
        final String xml =
                """
                <!-- Comment-1 --><?a-pi pi-1?><!-- Comment-2 -->\
                <far-north> text-1A
                    <!-- Comment-3 --> text-1B
                    <?a-pi pi-2?> text-1C
                  <north mark="n0"> text-2A
                    <near-north> text-3A
                      <center mark="c0"> text-4A
                        <near-south-west/> text-4B
                            <!--Comment-5--> text-4C
                            <?a-pi pi-4?> text-4D
                        <near-south> text-5A
                        </near-south> text-4E
                      </center> text-3E
                    </near-north> text-2D
                  </north> text-1D
                </far-north>
                <!-- Comment-6 --><?a-pi pi-6?><!-- Comment-7 -->""";

        // Parse using SAXAdapter (same as XQTS runner)
        final javax.xml.parsers.SAXParserFactory spf = javax.xml.parsers.SAXParserFactory.newInstance();
        spf.setNamespaceAware(true);
        final org.exist.dom.memtree.SAXAdapter adapter = new org.exist.dom.memtree.SAXAdapter();
        final javax.xml.parsers.SAXParser saxParser = spf.newSAXParser();
        saxParser.getXMLReader().setContentHandler(adapter);
        saxParser.getXMLReader().setProperty("http://xml.org/sax/properties/lexical-handler", adapter);
        saxParser.getXMLReader().parse(new org.xml.sax.InputSource(
                new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        final org.exist.dom.memtree.DocumentImpl doc = adapter.getDocument();

        // Use BrokerPool + XQuery service directly (like the XQTS runner)
        final org.exist.storage.BrokerPool pool = org.exist.storage.BrokerPool.getInstance();
        try (final org.exist.storage.DBBroker broker = pool.getBroker()) {
            final org.exist.xquery.XQuery xqueryService = pool.getXQueryService();

            // Step 1: Delete all PIs with target "a-pi"
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                ctx.declareVariable("input-context", doc);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx,
                        """
                        declare variable $input-context external;
                        delete nodes $input-context//processing-instruction('a-pi')""");
                xqueryService.execute(broker, compiled, doc);
                ctx.runCleanupTasks();
            }

            // Step 2: Snapshot step (like ". " in the XQTS test)
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                ctx.declareVariable("input-context", doc);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx, ". ");
                xqueryService.execute(broker, compiled, doc);
                ctx.runCleanupTasks();
            }

            // Step 3: Verification query - just count
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx,
                        "count(.//(north | near-south)/preceding-sibling::text())");
                final org.exist.xquery.value.Sequence result = xqueryService.execute(broker, compiled, doc);
                final String countStr = result.itemAt(0).getStringValue();

                // Also get the individual text values for debug
                final org.exist.xquery.XQueryContext ctx2 = new org.exist.xquery.XQueryContext(pool);
                final org.exist.xquery.CompiledXQuery compiled2 = xqueryService.compile(ctx2,
                        """
                        for $t in .//(north | near-south)/preceding-sibling::text()
                        return concat('[', $t, ']')""");
                final org.exist.xquery.value.Sequence result2 = xqueryService.execute(broker, compiled2, doc);
                final StringBuilder texts = new StringBuilder();
                for (int i = 0; i < result2.getItemCount(); i++) {
                    if (i > 0) texts.append(", ");
                    texts.append(result2.itemAt(i).getStringValue());
                }

                // Also check what .//(north | near-south) returns
                final org.exist.xquery.XQueryContext ctx3 = new org.exist.xquery.XQueryContext(pool);
                final org.exist.xquery.CompiledXQuery compiled3 = xqueryService.compile(ctx3,
                        "for $n in .//(north | near-south) return name($n)");
                final org.exist.xquery.value.Sequence result3 = xqueryService.execute(broker, compiled3, doc);
                final StringBuilder names = new StringBuilder();
                for (int i = 0; i < result3.getItemCount(); i++) {
                    if (i > 0) names.append(", ");
                    names.append(result3.itemAt(i).getStringValue());
                }

                // W3C spec requires text node merging: after deleting PI between text-1B and text-1C,
                // they merge into one. Same for text-4C and text-4D. So: north has 2 preceding text,
                // near-south has 3 preceding text = 5 total.
                assertEquals("5", countStr, "count=" + countStr + ", texts=" + texts + ", targets=" + names);
                ctx.runCleanupTasks();
                ctx2.runCleanupTasks();
                ctx3.runCleanupTasks();
            }
        }
    }

    // === Delete + axis traversal tests (single-query, copy-modify) ===

    @Test
    public void deletePIPrecedingSiblingTextCount() throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);

        // Simulate complex-deletes-q3: delete PIs, then count preceding-sibling text nodes
        final String query =
                """
                let $doc := <root>A<!-- c1 -->B<?pi x?>C<child/>D</root>
                return copy $c := $doc
                modify delete nodes $c//processing-instruction()
                return count($c/child/preceding-sibling::text())""";

        final String result = queryAndGetString(service, query);
        // After deleting PI between B and C, B+C merge per W3C spec → 2 text nodes: A, BC
        assertEquals("2", result);
    }

    @Test
    public void deleteElementChildTextCount() throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);

        // Simulate complex-deletes-q10: delete element, count remaining text children
        final String query =
                """
                let $doc := <root>A<a/>B<b/>C<target/>D</root>
                return copy $c := $doc
                modify delete nodes $c/target
                return count($c/text())""";

        final String result = queryAndGetString(service, query);
        // After deleting <target/>, C+D merge per W3C spec → 3 text nodes: A, B, CD
        assertEquals("3", result);
    }

    @Test
    public void deletePIDescendantAndPrecedingSibling() throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);

        // Full complex-deletes-q3 pattern: delete PIs, then use //child/preceding-sibling::text()
        final String query =
                """
                let $doc := <root>A<!-- c1 -->B<?mypi x?>C<child/>D</root>
                return copy $c := $doc
                modify delete nodes $c//processing-instruction('mypi')
                return count($c//child/preceding-sibling::text())""";

        final String result = queryAndGetString(service, query);
        // After deleting PI between B and C, B+C merge per W3C spec → 2 text nodes: A, BC
        assertEquals("2", result);
    }

    @Test
    public void deletePIComplexDeletesQ3Pattern() throws XMLDBException {
        // Exact pattern from complex-deletes-q3 using copy-modify
        final XQueryService service = testCollection.getService(XQueryService.class);

        // Uses the full TopMany.xml-like structure with mixed PIs, comments, text, elements
        final String query =
                """
                let $doc := <far-north> text-1A
                    <!-- Comment-3 --> text-1B
                    <?a-pi pi-2?> text-1C
                  <north mark='n0'> text-2A
                    <near-north> text-3A
                      <center mark='c0'> text-4A
                        <near-south-west/> text-4B
                            <!--Comment-5--> text-4C
                            <?a-pi pi-4?> text-4D
                        <near-south> text-5A
                        </near-south> text-4E
                      </center> text-3E
                    </near-north> text-2D
                  </north> text-1D
                </far-north>
                return copy $c := $doc
                modify delete nodes $c//processing-instruction('a-pi')
                return (
                  let $a := $c//(north | near-south)/preceding-sibling::comment()
                  return <result count='{count($a)}'>{$a}</result>,
                  let $a := $c//(north | near-south)/preceding-sibling::text()
                  return <result count='{count($a)}'>{$a}</result>
                )""";

        final ResourceSet result = service.query(query);
        assertEquals(2L, result.getSize(), "Expected 2 result elements");

        final String commentResult = result.getResource(0).getContent().toString();
        System.err.println("deletePI comments: " + commentResult);
        // With //(north | near-south), both north AND near-south are found as descendants.
        // north/preceding-sibling::comment() = <!-- Comment-3 --> (1 comment)
        // near-south/preceding-sibling::comment() = <!--Comment-5--> (1 comment, after PI deletion)
        // Wait: near-south is at center level. Its preceding siblings include:
        //   near-south-west, text-4B, <!--Comment-5--> (after PI deletion, text-4C+text-4D merged)
        // So near-south has 1 preceding-sibling comment.
        // Total = 2 comments.
        assertTrue(commentResult.contains("count=\"2\""), "Comment count should be 2, got: " + commentResult);

        final String textResult = result.getResource(1).getContent().toString();
        // After deleting PIs, adjacent text nodes merge per W3C spec:
        // north: text-1A, (text-1B+text-1C merged) = 2 preceding text siblings
        // near-south: text-4A, text-4B, (text-4C+text-4D merged) = 3 preceding text siblings
        // Total = 5
        assertTrue(textResult.contains("count=\"5\""), "Text count should be 5, got: " + textResult);
    }

    @Test
    public void deleteAttributesSingleElement() throws XMLDBException {
        // Simplest case: delete one attribute from one element
        final XQueryService service = testCollection.getService(XQueryService.class);

        final String query =
                """
                let $doc := <a x='1' y='2' z='3'/>
                return copy $c := $doc
                modify delete nodes $c/@y
                return count($c/@*)""";

        assertEquals("2", queryAndGetString(service, query));
    }

    @Test
    public void deleteAttributesTwoElements() throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);

        // Delete one attr from each of two elements
        final String query =
                """
                let $doc := <root><a x='1' y='2' z='3'/><b p='4' q='5' r='6'/></root>
                return copy $c := $doc
                modify delete nodes ($c/a/@y, $c/b/@q)
                return (count($c/a/@*), count($c/b/@*))""";

        final ResourceSet result = service.query(query);
        assertEquals("2", result.getResource(0).getContent().toString(), "a should have 2 attrs");
        assertEquals("2", result.getResource(1).getContent().toString(), "b should have 2 attrs");
    }

    @Test
    public void deleteAttributesThreeElementsExplicit() throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);

        final String query =
                """
                let $doc := <root>\
                  <a mark='w0' a1='v1' a2='v2' a3='v3'/>\
                  <b mark='c0' b1='v1' b2='v2' b3='v3'/>\
                  <c mark='s0' c1='v1' c2='v2'/>\
                </root>
                return copy $c := $doc
                modify delete nodes ($c/a/@a2, $c/b/@b2, $c/c/@c2)
                return (count($c/a/@*), count($c/b/@*), count($c/c/@*))""";

        final ResourceSet result = service.query(query);
        assertEquals("3", result.getResource(0).getContent().toString(), "a");
        assertEquals("3", result.getResource(1).getContent().toString(), "b");
        assertEquals("2", result.getResource(2).getContent().toString(), "c");
    }

    // === Insert before — multiple inserts at same target (regression for hang) ===

    @Test
    @Timeout(10)
    public void insertMultipleGroupsBeforeSameTarget() throws XMLDBException {
        final String docName = "insert-multi-before.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName,
                "<employee><empnum>E1</empnum><pnum>P1</pnum><hours>40</hours></employee>");

        // Two insert-before expressions targeting the same node — this should not hang
        assertQueryResultCount(service, docName,
                """
                let $var := /employee
                return (
                  insert node (<type>Part Time</type>,<age>26</age>) before $var/empnum[1],
                  insert node (<type>Full Time</type>,<age>30</age>) before $var/empnum[1]
                )""", 0);

        // Verify the inserts happened
        final ResourceSet result = service.queryResource(docName, "count(/employee/*)");
        assertEquals(1L, result.getSize());
        // 3 original + 4 inserted = 7
        assertEquals("7", result.getResource(0).getContent().toString());
    }

    @Test
    @Timeout(10)
    public void insertMultipleGroupsBeforeSameTargetInMemory() throws XMLDBException {
        final String docName = "dummy.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, "<dummy/>");

        // Test insert into in copy-modify
        assertEquals("2", service.query(
                """
                copy $c := <employee><empnum>E1</empnum></employee>
                modify insert node <type>PT</type> into $c
                return count($c/*)""").getResource(0).getContent().toString(), "insert into");

        // Test insert after in copy-modify
        assertEquals("4", service.query(
                """
                copy $c := <employee><empnum>E1</empnum><pnum>P1</pnum><hours>40</hours></employee>
                modify insert node <type>PT</type> after $c/empnum[1]
                return count($c/*)""").getResource(0).getContent().toString(), "insert after");

        // Test insert before in copy-modify
        assertEquals("4", service.query(
                """
                copy $c := <employee><empnum>E1</empnum><pnum>P1</pnum><hours>40</hours></employee>
                modify insert node <type>Part Time</type> before $c/empnum[1]
                return count($c/*)""").getResource(0).getContent().toString(), "insert before");

        // Test insert as first into in copy-modify
        assertEquals("4", service.query(
                """
                copy $c := <employee><empnum>E1</empnum><pnum>P1</pnum><hours>40</hours></employee>
                modify insert node <type>PT</type> as first into $c
                return count($c/*)""").getResource(0).getContent().toString(), "insert as first");

        // Now test two inserts using comma expression
        final String query =
                """
                let $doc := <employee><empnum>E1</empnum><pnum>P1</pnum><hours>40</hours></employee>
                return copy $c := $doc
                modify (
                  insert node (<type>Part Time</type>,<age>26</age>) before $c/empnum[1],
                  insert node (<type>Full Time</type>,<age>30</age>) before $c/empnum[1]
                )
                return count($c/*)""";

        final ResourceSet result = service.query(query);
        assertEquals(1L, result.getSize());
        // 3 original + 4 inserted = 7
        assertEquals("7", result.getResource(0).getContent().toString());
    }

    // === XQTS-style in-memory insert-after test (mimics id-insert-expr-021) ===

    @Test
    public void inMemoryInsertAfterTwoElements() throws Exception {
        // Parse document using SAXAdapter (same as XQTS runner)
        final String xml = "<root><a>1</a><b>2</b><c>3</c></root>";
        final org.exist.dom.memtree.SAXAdapter adapter = new org.exist.dom.memtree.SAXAdapter();
        final javax.xml.parsers.SAXParser saxParser = javax.xml.parsers.SAXParserFactory.newDefaultInstance().newSAXParser();
        saxParser.getXMLReader().setContentHandler(adapter);
        saxParser.getXMLReader().setProperty("http://xml.org/sax/properties/lexical-handler", adapter);
        saxParser.getXMLReader().parse(new org.xml.sax.InputSource(
                new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        final org.exist.dom.memtree.DocumentImpl doc = adapter.getDocument();

        final org.exist.storage.BrokerPool pool = org.exist.storage.BrokerPool.getInstance();
        try (final org.exist.storage.DBBroker broker = pool.getBroker()) {
            final org.exist.xquery.XQuery xqueryService = pool.getXQueryService();

            // Step 1: Insert two elements after <a>
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx,
                        "insert node (<x>10</x>,<y>20</y>) after ./root/a");
                xqueryService.execute(broker, compiled, doc);
                ctx.runCleanupTasks();
            }

            // Step 2: Query all children of root in order
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx,
                        "string-join(for $e in ./root/* return concat(name($e), '=', string($e)), ',')");
                final org.exist.xquery.value.Sequence result = xqueryService.execute(broker, compiled, doc);
                final String output = result.itemAt(0).getStringValue();
                // Expected order: a=1, x=10, y=20, b=2, c=3
                assertEquals("a=1,x=10,y=20,b=2,c=3", output);
            }
        }
    }

    @Test
    public void inMemoryInsertAttributeNamespacedElement() throws Exception {
        // Test 094: insert attribute into element in default namespace
        // Use real books3.xml content with comments, PIs, entities
        final java.io.File books3 = new java.io.File(
                System.getProperty("user.home") + "/workspace/exist-xqts-runner/work/qt4tests-master/upd/TestSources/books3.xml");
        final byte[] xml;
        if (books3.exists()) {
            xml = java.nio.file.Files.readAllBytes(books3.toPath());
        } else {
            // Fallback simplified version
            xml = ("""
                <?xml version="1.0"?>
                <BOOKLIST xmlns="http://ns.example.com/books">
                <BOOKS>
                \t<ITEM CAT="MMP">
                \t    <!-- the first book -->
                \t    <?pi data?>
                \t    <TITLE>Pride and Prejudice</TITLE>
                \t</ITEM>
                </BOOKS>
                <CATEGORIES DESC="Miscellaneous categories">
                   <CATEGORY CODE="P" DESC="Paperback"/>
                </CATEGORIES>
                </BOOKLIST>""").getBytes(java.nio.charset.StandardCharsets.UTF_8);
        }
        final org.exist.dom.memtree.SAXAdapter adapter = new org.exist.dom.memtree.SAXAdapter();
        final javax.xml.parsers.SAXParserFactory spf = javax.xml.parsers.SAXParserFactory.newInstance();
        spf.setNamespaceAware(true);
        final javax.xml.parsers.SAXParser nsParser = spf.newSAXParser();
        nsParser.getXMLReader().setContentHandler(adapter);
        nsParser.getXMLReader().setProperty("http://xml.org/sax/properties/lexical-handler", adapter);
        nsParser.getXMLReader().parse(new org.xml.sax.InputSource(
                new java.io.ByteArrayInputStream(xml)));
        final org.exist.dom.memtree.DocumentImpl doc = adapter.getDocument();

        // Check document-level children before update
        int docChildren = 0;
        org.w3c.dom.Node docChild = doc.getFirstChild();
        while (docChild != null) {
            System.out.println("Before update - doc child " + docChildren + ": type=" + docChild.getNodeType()
                    + " name=" + docChild.getNodeName());
            docChildren++;
            docChild = docChild.getNextSibling();
        }
        System.out.println("Before update: " + docChildren + " document-level children");

        final org.exist.storage.BrokerPool pool = org.exist.storage.BrokerPool.getInstance();
        try (final org.exist.storage.DBBroker broker = pool.getBroker()) {
            final org.exist.xquery.XQuery xqueryService = pool.getXQueryService();

            // Insert ITEMS attribute into BOOKS (count should be 3)
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx,
                        """
                        declare namespace books='http://ns.example.com/books';
                        insert node attribute ITEMS { count(.//books:ITEM) } into .//books:BOOKS""");
                xqueryService.execute(broker, compiled, doc);
                ctx.runCleanupTasks();
            }

            // Check document-level children after update
            docChildren = 0;
            docChild = doc.getFirstChild();
            while (docChild != null) {
                System.out.println("After update - doc child " + docChildren + ": type=" + docChild.getNodeType()
                        + " name=" + docChild.getNodeName() + " value='" + (docChild.getNodeValue() != null ? docChild.getNodeValue().replace("\n", "\\n") : "null") + "'");
                docChildren++;
                docChild = docChild.getNextSibling();
            }
            System.out.println("After update: " + docChildren + " document-level children");

            // First, run the verification query "." and get the result
            final org.exist.xquery.value.Sequence verifyResult;
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx, " .");
                verifyResult = xqueryService.execute(broker, compiled, doc);
                System.out.println("Verify result count: " + verifyResult.getItemCount());
                System.out.println("Verify result type: " + verifyResult.itemAt(0).getType());
            }

            // Then serialize via $result external variable (same as XQTS runner)
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                ctx.declareVariable("result", verifyResult);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx,
                        """
                        declare variable $result external;
                        let $local:default-serialization :=
                          <output:serialization-parameters xmlns:output='http://www.w3.org/2010/xslt-xquery-serialization'>\
                            <output:method value='xml'/>\
                            <output:indent value='no'/>\
                            <output:omit-xml-declaration value='yes'/>\
                          </output:serialization-parameters>
                        return fn:serialize($result, $local:default-serialization)""");
                final org.exist.xquery.value.Sequence result = xqueryService.execute(broker, compiled, null);
                final String serialized = result.itemAt(0).getStringValue();
                System.out.println("Test 094 serialized length: " + serialized.length());
                System.out.println("Test 094 first 200: " + serialized.substring(0, Math.min(200, serialized.length())));
                System.out.println("Test 094 last 100: " + serialized.substring(Math.max(0, serialized.length() - 100)));
                assertTrue(serialized.contains("ITEMS=\"6\"") || serialized.contains("ITEMS=\"1\"") || serialized.contains("ITEMS=\"3\""), "BOOKS element should have ITEMS attribute");
                // Check if fn:serialize adds a trailing newline for document nodes
                System.out.println("Last char code: " + (int) serialized.charAt(serialized.length() - 1));
                System.out.println("Ends with newline: " + serialized.endsWith("\n"));
                // Check that wrapping in ignorable-wrapper produces 1 child
                final String wrapped = "<ignorable-wrapper>" + serialized + "</ignorable-wrapper>";
                final javax.xml.parsers.DocumentBuilderFactory dbf = javax.xml.parsers.DocumentBuilderFactory.newInstance();
                dbf.setNamespaceAware(true);
                final javax.xml.parsers.DocumentBuilder db = dbf.newDocumentBuilder();
                final org.w3c.dom.Document wrappedDoc = db.parse(new org.xml.sax.InputSource(
                        new java.io.ByteArrayInputStream(wrapped.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
                final int wrapperChildCount = wrappedDoc.getDocumentElement().getChildNodes().getLength();
                System.out.println("Wrapper child count: " + wrapperChildCount);
                if (wrapperChildCount != 1) {
                    for (int i = 0; i < wrapperChildCount; i++) {
                        final org.w3c.dom.Node ch = wrappedDoc.getDocumentElement().getChildNodes().item(i);
                        System.out.println("Wrapper child " + i + ": type=" + ch.getNodeType()
                                + " name=" + ch.getNodeName()
                                + " value='" + (ch.getNodeValue() != null ? ch.getNodeValue().substring(0, Math.min(50, ch.getNodeValue().length())).replace("\n", "\\n") : "null") + "'");
                    }
                }
                assertEquals(1, wrapperChildCount, "Wrapper should have exactly 1 child");
            }
        }
    }

    @Test
    public void inMemoryInsertIntoOrdering() throws Exception {
        // Test 052: INSERT_INTO should go between INSERT_INTO_AS_FIRST and INSERT_INTO_AS_LAST
        final org.exist.storage.BrokerPool pool = org.exist.storage.BrokerPool.getInstance();
        try (final org.exist.storage.DBBroker broker = pool.getBroker()) {
            final org.exist.xquery.XQuery xqueryService = pool.getXQueryService();

            final String xml = "<root><a/><b/></root>";
            final org.exist.dom.memtree.SAXAdapter adapter = new org.exist.dom.memtree.SAXAdapter();
            final javax.xml.parsers.SAXParser saxParser = javax.xml.parsers.SAXParserFactory.newDefaultInstance().newSAXParser();
            saxParser.getXMLReader().setContentHandler(adapter);
            saxParser.getXMLReader().setProperty("http://xml.org/sax/properties/lexical-handler", adapter);
            saxParser.getXMLReader().parse(new org.xml.sax.InputSource(
                    new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
            final org.exist.dom.memtree.DocumentImpl doc = adapter.getDocument();

            // Apply multiple inserts: as first, as last, and plain into
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx,
                        """
                        insert node <first/> as first into ./root,\
                        insert node <last/> as last into ./root,\
                        insert node <mid/> into ./root""");
                xqueryService.execute(broker, compiled, doc);
                ctx.runCleanupTasks();
            }

            // Check ordering
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx,
                        "string-join(./root/*/name(), ',')");
                final org.exist.xquery.value.Sequence result = xqueryService.execute(broker, compiled, doc);
                final String output = result.itemAt(0).getStringValue();
                System.out.println("Test 052 ordering: " + output);
                // first must be first, last must be last, mid must be between them
                assertTrue(output.startsWith("first,"), "first should be first");
                assertTrue(output.endsWith(",last"), "last should be last");
                assertFalse(output.indexOf("mid") > output.indexOf("last"), "mid should not come after last");
            }
        }
    }

    @Test
    public void inMemoryInsertAfterDescendantAxis() throws Exception {
        // Test that //element finds inserted nodes (descendant axis traversal)
        final String xml = "<employee><hours>70</hours><hours>20</hours></employee>";
        final org.exist.dom.memtree.SAXAdapter adapter = new org.exist.dom.memtree.SAXAdapter();
        final javax.xml.parsers.SAXParser saxParser = javax.xml.parsers.SAXParserFactory.newDefaultInstance().newSAXParser();
        saxParser.getXMLReader().setContentHandler(adapter);
        saxParser.getXMLReader().setProperty("http://xml.org/sax/properties/lexical-handler", adapter);
        saxParser.getXMLReader().parse(new org.xml.sax.InputSource(
                new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        final org.exist.dom.memtree.DocumentImpl doc = adapter.getDocument();

        final org.exist.storage.BrokerPool pool = org.exist.storage.BrokerPool.getInstance();
        try (final org.exist.storage.DBBroker broker = pool.getBroker()) {
            final org.exist.xquery.XQuery xqueryService = pool.getXQueryService();

            // Insert two hours after hours[1]
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx,
                        "insert node (<hours>15</hours>,<hours>25</hours>) after ./employee/hours[1]");
                xqueryService.execute(broker, compiled, doc);
                ctx.runCleanupTasks();
            }

            // Query //hours and check order
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx,
                        "string-join(for $h in .//hours return string($h), ',')");
                final org.exist.xquery.value.Sequence result = xqueryService.execute(broker, compiled, doc);
                final String output = result.itemAt(0).getStringValue();
                // Expected order: 70, 15, 25, 20
                assertEquals("70,15,25,20", output);
            }
        }
    }

    @Test
    public void inMemoryReplaceAttribute() throws Exception {
        final String xml = "<employee name=\"Jane\" gender=\"female\"><empnum>E1</empnum></employee>";
        final org.exist.dom.memtree.SAXAdapter adapter = new org.exist.dom.memtree.SAXAdapter();
        final javax.xml.parsers.SAXParser saxParser = javax.xml.parsers.SAXParserFactory.newDefaultInstance().newSAXParser();
        saxParser.getXMLReader().setContentHandler(adapter);
        saxParser.getXMLReader().setProperty("http://xml.org/sax/properties/lexical-handler", adapter);
        saxParser.getXMLReader().parse(new org.xml.sax.InputSource(
                new java.io.ByteArrayInputStream(xml.getBytes(java.nio.charset.StandardCharsets.UTF_8))));
        final org.exist.dom.memtree.DocumentImpl doc = adapter.getDocument();

        final org.exist.storage.BrokerPool pool = org.exist.storage.BrokerPool.getInstance();
        try (final org.exist.storage.DBBroker broker = pool.getBroker()) {
            final org.exist.xquery.XQuery xqueryService = pool.getXQueryService();

            // Replace attribute name with name1
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx,
                        "replace node ./employee/@name with attribute name1 {\"new name\"}");
                xqueryService.execute(broker, compiled, doc);
                ctx.runCleanupTasks();
            }

            // Verify: check the result
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx,
                        "string(./employee/@name1)");
                final org.exist.xquery.value.Sequence result = xqueryService.execute(broker, compiled, doc);
                assertEquals("new name", result.itemAt(0).getStringValue());
            }

            // Verify: old attribute is gone
            {
                final org.exist.xquery.XQueryContext ctx = new org.exist.xquery.XQueryContext(pool);
                final org.exist.xquery.CompiledXQuery compiled = xqueryService.compile(ctx,
                        "count(./employee/@name)");
                final org.exist.xquery.value.Sequence result = xqueryService.execute(broker, compiled, doc);
                assertEquals("0", result.itemAt(0).getStringValue());
            }
        }
    }

    /**
     * Verify that constructed in-memory elements have no parent
     * (explicitlyCreated=false makes getParentNode() return null),
     * and that replace node correctly raises XUDY0009.
     */
    @Test
    public void replaceNodeParentlessElementXUDY0009() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("xudy0009.xml", "<dummy/>");
        final String query =
                """
                let $var := <hours/>
                return replace node $var with <other/>""";
        try {
            service.query(query);
            fail("Expected XUDY0009 error for parentless element");
        } catch (final XMLDBException e) {
            assertTrue(e.getMessage().contains("XUDY0009"), "Expected XUDY0009 but got: " + e.getMessage());
        }
    }

    /**
     * Verify XUTY0008 is raised when replace target is multiple nodes.
     */
    @Test
    public void replaceNodeMultipleTargetsXUTY0008() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("xuty0008.xml", "<root><a/><b/></root>");
        final String query =
                """
                let $doc := doc('/db/test/xuty0008.xml')
                return replace node $doc/root/child::* with <c/>""";
        try {
            service.query(query);
            fail("Expected XUTY0008 error for multiple targets");
        } catch (final XMLDBException e) {
            assertTrue(e.getMessage().contains("XUTY0008"), "Expected XUTY0008 but got: " + e.getMessage());
        }
    }

    // === Compatibility tests: replaceNode + replaceElementContent interaction ===

    @Test
    public void replaceValueOfElementAndReplaceNodeChildPersistent() throws XMLDBException {
        // Matches compatibility-027: replace value of node + replace node on child
        final String docName = "compat027.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName,
                "<employee name=\"Jane\" gender=\"female\"><empnum>E1</empnum><pnum>P1</pnum><hours>40</hours></employee>");

        // replace value of element replaces ALL children; replaceNode of child should be skipped
        service.query(
                """
                let $var := doc('/db/test/compat027.xml')/employee
                return (
                  replace value of node $var with 'on leave',
                  replace node $var/empnum with <empnum>on leave</empnum>
                )""");

        final ResourceSet result = service.query("doc('/db/test/compat027.xml')/employee");
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        assertTrue(xml.contains("on leave"), "Expected text 'on leave' in employee, got: " + xml);
        // The element should have only text content (no child elements) after replaceElementContent
        assertFalse(xml.contains("<empnum"), "Expected no <empnum> child after replaceElementContent, got: " + xml);
    }

    @Test
    public void replaceValueOfElementAndInsertChildPersistent() throws XMLDBException {
        // Matches compatibility-029: replace value of node + insert into
        final String docName = "compat029.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName,
                "<employee name=\"Jane\"><empnum>E1</empnum></employee>");

        service.query(
                """
                let $var := doc('/db/test/compat029.xml')/employee
                return (
                  replace value of node $var with 'on leave',
                  insert node <!-- this employee is on leave --> into $var
                )""");

        final ResourceSet result = service.query("doc('/db/test/compat029.xml')/employee");
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        assertTrue(xml.contains("on leave"), "Expected text 'on leave' in employee, got: " + xml);
        // replaceElementContent should supersede the insert
        assertFalse(xml.contains("<!--"), "Expected no comment after replaceElementContent, got: " + xml);
    }

    // === Namespace propagation in copy-modify ===

    @Test
    public void propagateNamespacesInsertInheritsFromCopiedParent() throws XMLDBException {
        // Simplified propagateNamespaces01: inserted nodes inherit namespaces from copied parent
        final XQueryService service = testCollection.getService(XQueryService.class);

        final String query =
                """
                declare copy-namespaces preserve, inherit;
                copy $data := <v xmlns:a="a-one" xmlns:b="b-one"/>
                modify insert node <w/> into $data
                return namespace-uri-for-prefix('a', $data/w)""";

        final ResourceSet result = service.query(query);
        assertEquals(1L, result.getSize(), "Expected single result");
        final String val = result.getResource(0).getContent().toString();
        assertEquals("a-one", val, "Inserted <w> should inherit xmlns:a from copied <v>");
    }

    @Test
    public void propagateNamespacesFull() throws XMLDBException {
        // Full propagateNamespaces01 test
        final XQueryService service = testCollection.getService(XQueryService.class);

        final String query =
                """
                declare copy-namespaces preserve, inherit;
                copy $data := <v xmlns:a="a-one" xmlns:b="b-one"/>
                modify
                  insert node <w><x xmlns:a="a-two"><y xmlns:b="b-two"><z/></y></x></w> into $data
                return
                  let $w := $data/w
                  let $x := $w/x
                  let $y := $x/y
                  let $z := $y/z
                  return
                    <result>
                      <w>{namespace-uri-for-prefix('a', $w), namespace-uri-for-prefix('b',$w)}</w>
                      <x>{namespace-uri-for-prefix('a', $x), namespace-uri-for-prefix('b',$x)}</x>
                      <y>{namespace-uri-for-prefix('a', $y), namespace-uri-for-prefix('b',$y)}</y>
                      <z>{namespace-uri-for-prefix('a', $z), namespace-uri-for-prefix('b',$z)}</z>
                    </result>""";

        final ResourceSet result = service.query(query);
        assertEquals(1L, result.getSize(), "Expected single result");
        final String xml = result.getResource(0).getContent().toString();
        // Check output contains expected namespace values
        final String xmlNorm = xml.replaceAll("\\s+", " ").trim();
        assertTrue(xmlNorm.contains("<w>a-one b-one</w>"), "w should have a=a-one, got: " + xmlNorm);
        assertTrue(xmlNorm.contains("<x>a-two b-one</x>"), "x should have a=a-two, got: " + xmlNorm);
        assertTrue(xmlNorm.contains("<y>a-two b-two</y>"), "y should have a=a-two b=b-two, got: " + xmlNorm);
        assertTrue(xmlNorm.contains("<z>a-two b-two</z>"), "z should have a=a-two b=b-two, got: " + xmlNorm);
    }

    @Test
    public void propagateNamespaces01XqtsExact() throws XMLDBException {
        // Exact XQTS propagateNamespaces01 query with boundary-space preserve
        final XQueryService service = testCollection.getService(XQueryService.class);
        final String query = """
                declare copy-namespaces preserve, inherit;
                declare boundary-space preserve;
                copy $data := <v xmlns:a="a-one" xmlns:b="b-one"/>
                modify insert node <w> <x xmlns:a="a-two"> <y xmlns:b="b-two"><z/></y> </x> </w> into $data
                return let $w := $data/w let $x := $w/x let $y := $x/y let $z := $y/z
                return <result>
                <w>{namespace-uri-for-prefix("a", $w), namespace-uri-for-prefix("b",$w)}</w>
                <x>{namespace-uri-for-prefix("a", $x), namespace-uri-for-prefix("b",$x)}</x>
                <y>{namespace-uri-for-prefix("a", $y), namespace-uri-for-prefix("b",$y)}</y>
                <z>{namespace-uri-for-prefix("a", $z), namespace-uri-for-prefix("b",$z)}</z>
                </result>""";

        final ResourceSet result = service.query(query);
        System.err.println("propagateNamespaces01_xqts_exact: result size = " + result.getSize());
        for (long i = 0; i < result.getSize(); i++) {
            System.err.println("Result[" + i + "] = " + result.getResource(i).getContent().toString());
        }
        assertEquals(1L, result.getSize(), "Expected single result");
        final String xml = result.getResource(0).getContent().toString();
        assertTrue(xml.contains("<w>"), "Result should contain w element");
    }

    @Test
    public void applyUpdates001InMemoryInsertThenDelete() throws XMLDBException {
        // applyUpdates-001 pattern but with copy-modify (in-memory path)
        final XQueryService service = testCollection.getService(XQueryService.class);
        final String query =
                """
                copy $data := <employee name="Jane Doe 1" gender="female">
                   <empnum>E1</empnum>
                   <pnum>P1</pnum>
                   <hours>40</hours>
                </employee>
                modify (
                  insert node comment { 'Testing' } into $data/hours,
                  delete node $data/hours/text()
                )
                return $data/hours""";
        final ResourceSet result = service.query(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("applyUpdates001_inMemory result: " + xml);
        assertTrue(xml.contains("<!--Testing-->"), "hours should contain comment");
        assertFalse(xml.contains("40"), "hours should not contain '40'");
    }

    @Test
    public void applyUpdates013InMemoryInsertDeleteAttributeSameName() throws XMLDBException {
        // applyUpdates-013: insert attribute name="Sylvia" and delete @name
        final XQueryService service = testCollection.getService(XQueryService.class);
        final String query =
                """
                copy $data := <employee name="Jane Doe 1" gender="female">
                   <empnum>E1</empnum>
                   <pnum>P1</pnum>
                   <hours>40</hours>
                </employee>
                modify (
                  insert node attribute name {'Sylvia'} into $data,
                  delete node $data/@name
                )
                return $data""";
        final ResourceSet result = service.query(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("applyUpdates013_inMemory result: " + xml);
        assertTrue(xml.contains("name=\"Sylvia\""), "should have name='Sylvia'");
        assertFalse(xml.contains("Jane Doe 1"), "should not have 'Jane Doe 1'");
    }

    @Test
    public void applyUpdates001PersistentInsertThenDelete() throws XMLDBException {
        // applyUpdates-001: insert comment into hours, delete hours/text()
        final XQueryService service = storeXMLStringAndGetQueryService("works-mod.xml",
                """
                <employee name="Jane Doe 1" gender="female">
                   <empnum>E1</empnum>
                   <pnum>P1</pnum>
                   <hours>40</hours>
                </employee>""");

        // Run the update: insert comment into hours AND delete hours/text()
        service.query(
                """
                let $var := doc('/db/test/works-mod.xml')/employee
                return (
                  insert node comment { 'Testing' } into $var/hours,
                  delete node $var/hours/text()
                )""");

        // Verify: hours should have comment but no text node
        final ResourceSet result = service.query(
                "doc('/db/test/works-mod.xml')/employee/hours");
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("applyUpdates001 result: " + xml);
        assertTrue(xml.contains("<!--Testing-->"), "hours should contain comment");
        assertFalse(xml.contains("40"), "hours should not contain '40'");
    }

    @Test
    public void transformExpr034CopyDocumentRename() throws XMLDBException {
        // id-transform-expr-034: copy a document, rename its root element
        final String query =
                """
                let $doc := document { <works><employee name="Jane"/></works> }
                return copy $var1 := $doc
                       modify rename node $var1/works as "workers"
                       return $var1""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        assertTrue(xml.contains("<workers"), "Root should be renamed to 'workers'");
        assertTrue(xml.contains("employee"), "Should preserve children");
    }

    @Test
    public void transformExpr035CopyAttributeReplaceValue() throws XMLDBException {
        // id-transform-expr-035: copy an attribute, replace its value
        final String query =
                """
                let $var := <employee name="Jane Doe 1"/>
                return copy $var1 := $var/@name
                       modify replace value of node $var1 with "Ursula Le Guin"
                       return <newemp>{ $var1 }</newemp>""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        assertEquals("<newemp name=\"Ursula Le Guin\"/>", xml);
    }

    @Test
    public void transformExprXUDY0014TargetOutsideCopy() throws XMLDBException {
        // XUDY0014: update target must be created by the copy clause
        final String query =
                """
                let $outside := <root><a>1</a></root>
                return copy $c := <x><y/></x>
                       modify replace value of node $outside/a with "2"
                       return $c""";
        try {
            existEmbeddedServer.executeQuery(query);
            fail("Expected XUDY0014");
        } catch (final XMLDBException e) {
            assertTrue(e.getMessage().contains("XUDY0014"), "Should raise XUDY0014");
        }
    }

    @Test
    public void commaExpr015TwoReplaceValuesSnapshotIsolation() throws XMLDBException {
        // id-comma-expr-015: two replace value ops referencing each other's targets
        // Tests W3C snapshot semantics: content expressions evaluated BEFORE updates applied
        final String query =
                """
                let $doc := <works>
                  <employee name="Jane">
                    <hours>40</hours>
                  </employee>
                  <employee name="John">
                    <hours>70</hours>
                    <hours>20</hours>
                  </employee>
                </works>
                return copy $c := $doc
                modify (
                  let $var1 := $c/employee[1]
                  let $var2 := $c/employee[2]
                  return (
                    replace value of node $var1/hours[1] with $var2/hours[1],
                    replace value of node $var2/hours[2] with $var1/hours[1]
                  )
                )
                return ($c/employee[1]/hours, $c/employee[2]/hours)""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(3L, result.getSize());
        // employee[1]/hours[1]: was 40, replaced with $var2/hours[1]=70
        assertEquals("70", result.getResource(0).getContent().toString().replaceAll("</?hours>", ""));
        // employee[2]/hours[1]: unchanged = 70
        assertEquals("70", result.getResource(1).getContent().toString().replaceAll("</?hours>", ""));
        // employee[2]/hours[2]: was 20, replaced with $var1/hours[1]=40 (original, snapshot)
        assertEquals("40", result.getResource(2).getContent().toString().replaceAll("</?hours>", ""));
    }

    @Test
    public void replaceNode029ReplaceTextNodes() throws XMLDBException {
        // id-replace-expr-029: replace text nodes
        final String query =
                """
                copy $c := <employee name="Jane Doe 1" gender="female">
                   <empnum>E1</empnum>
                   <pnum>P1</pnum>
                   <hours>40</hours>
                </employee>
                modify (
                  replace node $c/empnum[1]/text() with "E1000",
                  replace node $c/hours[1]/text() with 10
                )
                return $c""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        assertTrue(xml.contains("<empnum>E1000</empnum>"), "empnum should be E1000");
        assertTrue(xml.contains("<hours>10</hours>"), "hours should be 10");
    }

    @Test
    public void deleteMultipleAttributesForLoop() throws XMLDBException {
        // Delete attributes on multiple elements using for loop (workaround for //(@attr) bug)
        final String query =
                """
                let $doc := <root>
                  <a x="1" y="2" z="3"/>
                  <b x="4" y="5" z="6"/>
                </root>
                return copy $c := $doc
                modify (
                  for $e in $c//* return delete nodes ($e/@y, $e/@z)
                )
                return $c""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        // After deleting @y and @z, only @x should remain
        assertTrue(xml.contains("<a x=\"1\""), "a should have only x");
        assertFalse(xml.contains("y=\"2\""), "a should not have y");
        assertFalse(xml.contains("z=\"3\""), "a should not have z");
        assertTrue(xml.contains("<b x=\"4\""), "b should have only x");
        assertFalse(xml.contains("y=\"5\""), "b should not have y");
        assertFalse(xml.contains("z=\"6\""), "b should not have z");
    }

    @Test
    public void deleteDocumentNodeIsNoOp() throws XMLDBException {
        // complex-deletes-q14: delete document node is a no-op
        final String query =
                """
                let $doc := document { <root><a/><b/></root> }
                return copy $c := $doc
                modify delete nodes $c
                return $c""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("deleteDocumentNode: " + xml);
        assertTrue(xml.contains("<root>"), "Document should be preserved");
    }

    @Test
    public void replaceValueOfElementWithMarkup() throws XMLDBException {
        // complex-replacevalues-q14: replace value with string that looks like markup
        final String query =
                """
                copy $c := <root><target>old</target></root>
                modify replace value of node $c/target with "<notANode>value</notANode>"
                return $c/target""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("replaceValueMarkup: " + xml);
        // The markup string should be escaped text, not parsed as XML
        assertTrue(xml.contains("&lt;notANode&gt;value&lt;/notANode&gt;"), "Should contain escaped markup");
    }

    /**
     * Test insert + delete on same parent element in a single PUL.
     * Reproduces XQTS applyUpdates-001: insert comment into element then delete its text child.
     * After PUL application, the element should contain only the comment (text deleted).
     * Verifies that getFirstChildFor can find appended children when positional children are deleted.
     */
    @Test
    public void applyUpdates001InsertCommentDeleteText() throws XMLDBException {
        final String query =
                """
                copy $c := <employee><hours>40</hours></employee>
                modify (
                  insert node comment { 'Testing' } into $c/hours,
                  delete node $c/hours/text()
                )
                return $c/hours""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("applyUpdates001: " + xml);
        // Should contain the comment but NOT the text "40"
        assertTrue(xml.contains("<!--Testing-->"), "Should contain comment");
        assertFalse(xml.contains("40"), "Should not contain original text '40'");
    }

    /**
     * Test delete text + insert comment (reverse order) on same parent.
     * Reproduces XQTS applyUpdates-002.
     */
    @Test
    public void applyUpdates002DeleteTextInsertComment() throws XMLDBException {
        final String query =
                """
                copy $c := <employee><hours>40</hours></employee>
                modify (
                  delete node $c/hours/text(),
                  insert node comment { 'Testing' } into $c/hours
                )
                return $c/hours""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("applyUpdates002: " + xml);
        assertTrue(xml.contains("<!--Testing-->"), "Should contain comment");
        assertFalse(xml.contains("40"), "Should not contain original text '40'");
    }

    /**
     * Test rename on elements accessed via in-memory document navigation.
     * Reproduces XQTS complex-renames-q4: rename one of multiple matching elements.
     */
    @Test
    public void renameInMemoryElementSingleFromMultiple() throws XMLDBException {
        final String query =
                """
                copy $c := <root><a mark='1'/><a mark='2'/></root>
                modify rename node ($c//a)[1] as 'b'
                return <result>
                  <a-count>{count($c//a)}</a-count>
                  <b-count>{count($c//b)}</b-count>
                </result>""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("renameInMemory: " + xml);
        assertTrue(xml.contains("<a-count>1</a-count>"), "Should have 1 'a' element");
        assertTrue(xml.contains("<b-count>1</b-count>"), "Should have 1 'b' element");
    }

    /**
     * Test replace value on in-memory elements via for loop.
     * Reproduces XQTS complex-replacevalues-q8 pattern.
     */
    @Test
    public void replaceValueInMemoryElementsForLoop() throws XMLDBException {
        final String query =
                """
                copy $c := <root><item>old1</item><item>old2</item></root>
                modify for $a in $c//item return replace value of node $a with 'new'
                return $c""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("replaceValueForLoop: " + xml);
        assertFalse(xml.contains("old1"), "Should not contain 'old1'");
        assertFalse(xml.contains("old2"), "Should not contain 'old2'");
        assertTrue(xml.contains("<item>new</item>"), "Should contain 'new'");
    }

    /**
     * Test delete document-level comments using >> (follows) operator.
     * Reproduces XQTS complex-deletes-q2: delete trailing comments.
     */
    @Test
    public void deleteDocumentCommentsFollowsOperator() throws XMLDBException {
        // Simulates the structure: document has root element, then comments after it
        // Basic test: just make sure >> operator works
        final String followsTest =
                """
                let $doc := parse-xml('<root><a/><b/></root>')
                return count($doc/root/*[. >> $doc/root/a])""";
        final ResourceSet result = existEmbeddedServer.executeQuery(followsTest);
        assertEquals(1L, result.getSize());
        assertEquals("1", result.getResource(0).getContent().toString());
    }

    /**
     * Test replace value of element on persistent document via top-level PUL.
     * Reproduces XQTS complex-replacevalues-q8 on stored documents.
     */
    @Test
    public void replaceValuePersistentForLoop() throws XMLDBException {
        final XQueryService queryService = storeXMLStringAndGetQueryService(
                "topMany.xml",
                "<root><se mark='1se'/><se mark='2se'/></root>");
        queryService.setProperty("base-uri", testCollection.getName());

        // Update: replace value of all se elements
        queryService.query(
                "let $doc := doc('" + testCollection.getName() + """
                /topMany.xml')
                for $a in $doc//se
                return replace value of node $a with 'content'""");

        // Verify
        final ResourceSet result = queryService.query(
                "let $doc := doc('" + testCollection.getName() + """
                /topMany.xml')
                return <result>{$doc//se}</result>""");
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("replaceValuePersistent: " + xml);
        assertTrue(xml.contains("<se mark=\"1se\">content</se>"), "First se should have content");
        assertTrue(xml.contains("<se mark=\"2se\">content</se>"), "Second se should have content");
    }

    /**
     * Test replace value on in-memory document via top-level PUL (not copy-modify).
     * Simulates what the XQTS runner does: parse XML, apply top-level update, query result.
     * This is a two-step query: first update, then verify in separate query.
     */
    @Test
    public void replaceValueTopLevelPULInMemoryDoc() throws XMLDBException {
        // Store the XML in the database first, so we can do a two-step update+verify
        final XQueryService queryService = storeXMLStringAndGetQueryService(
                "inmem.xml",
                "<root><se mark='1se'/><se mark='2se'/></root>");
        queryService.setProperty("base-uri", testCollection.getName());

        // Step 1: use copy-modify to simulate top-level PUL on in-memory doc
        final ResourceSet result = existEmbeddedServer.executeQuery(
                """
                let $doc := parse-xml('<root><se mark="1se"/><se mark="2se"/></root>')
                return
                  copy $c := $doc
                  modify for $a in $c//se return replace value of node $a with 'content'
                  return <result>{$c//se}</result>""");
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("replaceValueTopLevelPUL: " + xml);
        assertTrue(xml.contains("<se mark=\"1se\">content</se>"), "First se should have content");
        assertTrue(xml.contains("<se mark=\"2se\">content</se>"), "Second se should have content");
    }

    /**
     * Test rename on persistent document via top-level PUL.
     * Reproduces XQTS complex-renames-q2 on stored documents.
     */
    @Test
    public void renamePersistentMultipleElements() throws XMLDBException {
        final XQueryService queryService = storeXMLStringAndGetQueryService(
                "topMany.xml",
                "<root><se mark='1se'/><se mark='2se'/></root>");
        queryService.setProperty("base-uri", testCollection.getName());

        // Update: rename all se elements to 'renamed'
        queryService.query(
                "let $doc := doc('" + testCollection.getName() + """
                /topMany.xml')
                for $a in $doc//se
                return rename node $a as 'renamed'""");

        // Verify
        final ResourceSet result = queryService.query(
                "let $doc := doc('" + testCollection.getName() + """
                /topMany.xml')
                return <result>
                  <se-count>{count($doc//se)}</se-count>
                  <renamed-count>{count($doc//renamed)}</renamed-count>
                </result>""");
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("renamePersistent: " + xml);
        assertTrue(xml.contains("<se-count>0</se-count>"), "Should have 0 'se' elements");
        assertTrue(xml.contains("<renamed-count>2</renamed-count>"), "Should have 2 'renamed' elements");
    }

    /**
     * XQTS update10keywords: XQuery Update keywords can be used as variable names.
     */
    @Test
    public void updateKeywordsAsVariableNames() throws XMLDBException {
        final ResourceSet result = existEmbeddedServer.executeQuery(
                """
                let $ascending := 1 let $descending := 2 let $greatest := 3
                let $least := 4 let $satisfies := 5 let $revalidation := 6
                let $skip := 7 let $strict := 8 let $lax := 9
                let $insert := 10 let $delete := 11 let $replace := 12
                let $rename := 13 let $copy := 14 let $modify := 15
                let $value := 16 let $into := 17 let $with := 18
                let $after := 19 let $before := 20 let $first := 21
                let $last := 22 let $nodes := 23 let $updating := 24
                return $ascending + $descending""");
        assertEquals(1L, result.getSize());
        assertEquals("3", result.getResource(0).getContent().toString());
    }

    /**
     * XQTS propagateNamespaces01: namespace propagation in copy-modify insert.
     */
    @Test
    public void propagateNamespacesPreserveInherit() throws XMLDBException {
        final ResourceSet result = existEmbeddedServer.executeQuery(
                """
                declare copy-namespaces preserve, inherit;
                copy $data := <v xmlns:a="a-one" xmlns:b="b-one"/>
                modify insert node <w> <x xmlns:a="a-two"> <y xmlns:b="b-two"><z/></y> </x> </w> into $data
                return
                  let $w := $data/w
                  let $x := $w/x
                  let $y := $x/y
                  let $z := $y/z
                  return <result>
                    <w>{namespace-uri-for-prefix('a', $w), namespace-uri-for-prefix('b',$w)}</w>
                    <x>{namespace-uri-for-prefix('a', $x), namespace-uri-for-prefix('b',$x)}</x>
                    <y>{namespace-uri-for-prefix('a', $y), namespace-uri-for-prefix('b',$y)}</y>
                    <z>{namespace-uri-for-prefix('a', $z), namespace-uri-for-prefix('b',$z)}</z>
                  </result>""");
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("propagateNamespaces: " + xml);
        // With preserve+inherit, inserted children should inherit parent's namespaces
        assertTrue(xml.contains("<w>a-one b-one</w>"), "w should inherit a-one");
        assertTrue(xml.contains("<x>a-two b-one</x>"), "x should override a with a-two");
        assertTrue(xml.contains("<y>a-two b-two</y>"), "y should override b with b-two");
        assertTrue(xml.contains("<z>a-two b-two</z>"), "z should inherit from y");
    }

    /**
     * Simulate XQTS FullAxis complex-replacevalues-q8: replaceValue on multiple sibling
     * empty elements, then verify with following-sibling axis and predicate filter.
     */
    @Test
    public void replaceValueEmptyElementsFollowingSiblingAxis() throws XMLDBException {
        final ResourceSet result = existEmbeddedServer.executeQuery(
                """
                let $doc := parse-xml('
                <center mark="c0">
                  <near-south> text-5A
                    <south mark="s0"> text-6A <far-south/> text-6B </south> text-5B
                  </near-south> text-4E
                  <south-east mark="1se"/> text-4G
                  <south-east mark="2se"/> text-4H
                </center>')
                return
                  copy $c := $doc
                  modify for $a in $c//south-east return replace value of node $a with 'very south east'
                  return (
                    let $a := $c//near-south/following-sibling::node()
                    return <result count="{count($a)}">{$a}</result>,
                    let $a := $c//south-east[. = 'very south east']
                    return <result count="{count($a)}">{$a}</result>
                  )""");

        assertEquals(2L, result.getSize());
        final String r1 = result.getResource(0).getContent().toString();
        final String r2 = result.getResource(1).getContent().toString();
        System.err.println("replaceValueFollowingSibling r1: " + r1);
        System.err.println("replaceValueFollowingSibling r2: " + r2);

        // r2 should find both south-east elements with the replaced text
        assertTrue(r2.contains("<south-east mark=\"1se\">very south east</south-east>"), "Should find south-east with replaced value");
        assertTrue(r2.contains("count=\"2\""), "Should find both south-east elements");
    }

    /**
     * Test that //(element | element) union expressions with descendant axis work correctly.
     * Note: //(@attr) with parenthesized attribute expressions is a pre-existing eXist
     * limitation where the // axis handling incorrectly overwrites the attribute axis.
     * The non-parenthesized //@x form works correctly. See PR #6106 for the fix.
     */
    @Test
    public void parenthesizedAttributeUnionWithDescendant() throws XMLDBException {
        // //@x (non-parenthesized) should work correctly
        final ResourceSet result = existEmbeddedServer.executeQuery(
                """
                let $doc := <root>
                  <a x='1' y='2'/>
                  <b><c x='3' z='4'/></b>
                </root>
                return <r>{count($doc//@x)}</r>""");
        assertEquals(1L, result.getSize());
        assertEquals("<r>2</r>", result.getResource(0).getContent().toString(), "//@x should find 2");

        // //(element-name | element-name) should find descendants
        final ResourceSet result2 = existEmbeddedServer.executeQuery(
                """
                let $doc := <root><a><b>1</b><c>2</c></a><d><b>3</b></d></root>
                return <r>{count($doc//(b | c))}</r>""");
        assertEquals(1L, result2.getSize());
        assertEquals("<r>3</r>",
                result2.getResource(0).getContent().toString(), "//(b | c) should find 3 elements");

        // //(element-union) in nested structure should find all matching descendants
        final ResourceSet result3 = existEmbeddedServer.executeQuery(
                """
                let $doc := <far-north>
                    <!-- Comment-3 -->
                  <north mark='n0'>
                    <near-north>
                      <center mark='c0'>
                        <!--Comment-5-->
                        <near-south/>
                      </center>
                    </near-north>
                  </north>
                </far-north>
                return (
                  <found>{for $n in $doc//(north | near-south) return local-name($n)}</found>,
                  <comments>{count($doc//(north | near-south)/preceding-sibling::comment())}</comments>
                )""");
        assertEquals(2L, result3.getSize());
        assertTrue(result3.getResource(0).getContent().toString().contains("north")
                && result3.getResource(0).getContent().toString().contains("near-south"), "Should find both elements");
        assertEquals("<comments>2</comments>", result3.getResource(1).getContent().toString(), "Should find 2 preceding-sibling comments");
    }

    // ---- Mutual exclusion: legacy + XQUF in same module ----

    @Test
    public void mixedLegacyAndXQUFIsRejected() throws XMLDBException {
        final XQueryService queryService =
                existEmbeddedServer.getRoot().getService(XQueryService.class);
        try {
            queryService.query(
                    """
                    let $doc := <root><a/></root>
                    return (update insert <b/> into $doc, insert node <c/> into $doc)""");
            fail("Should reject mixing legacy and XQUF syntax");
        } catch (final XMLDBException e) {
            assertTrue(e.getMessage().contains("legacy") || e.getMessage().contains("W3C"), "Should report syntax conflict");
        }
    }

    @Test
    public void mixedXQUFThenLegacyIsRejected() throws XMLDBException {
        final XQueryService queryService =
                existEmbeddedServer.getRoot().getService(XQueryService.class);
        try {
            queryService.query(
                    """
                    let $doc := <root><a/></root>
                    return (insert node <b/> into $doc, update insert <c/> into $doc)""");
            fail("Should reject mixing XQUF and legacy syntax");
        } catch (final XMLDBException e) {
            assertTrue(e.getMessage().contains("legacy") || e.getMessage().contains("W3C"), "Should report syntax conflict");
        }
    }

    @Test
    public void pureXQUFIsAccepted() throws XMLDBException {
        final XQueryService queryService =
                existEmbeddedServer.getRoot().getService(XQueryService.class);
        // Should not throw - pure XQUF is fine
        assertDoesNotThrow(() -> queryService.query(
                """
                copy $c := <root><a/></root>
                modify insert node <b/> into $c
                return $c"""));
    }

    @Test
    public void pureLegacyIsAccepted() throws XMLDBException {
        final XQueryService queryService =
                storeXMLStringAndGetQueryService("test-legacy.xml", "<root><a/></root>");
        // Should not throw - pure legacy is fine
        assertDoesNotThrow(() -> queryService.query("update insert <b/> into doc('/db/test/test-legacy.xml')/root"));
    }

    // === Namespace propagation diagnostic tests ===

    /**
     * XQTS propagateNamespaces01: preserve, inherit.
     * After inserting content into a copied element, namespace bindings
     * from the parent should propagate to the inserted children.
     */
    @Test
    public void propagateNamespaces01PreserveInherit() throws XMLDBException {
        final String query =
                """
                declare copy-namespaces preserve, inherit;
                declare boundary-space preserve;
                copy $data := <v xmlns:a="a-one" xmlns:b="b-one"/>
                modify insert node <w> <x xmlns:a="a-two"> <y xmlns:b="b-two"><z/></y> </x> </w> into $data
                return let $w := $data/w let $x := $w/x let $y := $x/y let $z := $y/z
                return <result>
                  <w>{namespace-uri-for-prefix('a', $w), namespace-uri-for-prefix('b',$w)}</w>
                  <x>{namespace-uri-for-prefix('a', $x), namespace-uri-for-prefix('b',$x)}</x>
                  <y>{namespace-uri-for-prefix('a', $y), namespace-uri-for-prefix('b',$y)}</y>
                  <z>{namespace-uri-for-prefix('a', $z), namespace-uri-for-prefix('b',$z)}</z>
                </result>""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("propagateNS01 (preserve,inherit): " + xml);
        // Expected: <w>a-one b-one</w> <x>a-two b-one</x> <y>a-two b-two</y> <z>a-two b-two</z>
        assertTrue(xml.contains("<w>a-one b-one</w>"), "w should inherit a-one");
        assertTrue(xml.contains("<x>a-two b-one</x>"), "x should have a-two and inherit b-one");
        assertTrue(xml.contains("<y>a-two b-two</y>"), "y should have a-two b-two");
        assertTrue(xml.contains("<z>a-two b-two</z>"), "z should have a-two b-two");
    }

    /**
     * XQTS propagateNamespaces02: preserve, no-inherit.
     * Inserted children should NOT inherit ns from insertion target,
     * but internal ns scoping within inserted content should still work.
     */
    @Test
    public void propagateNamespaces02PreserveNoInherit() throws XMLDBException {
        final String query =
                """
                declare copy-namespaces preserve, no-inherit;
                declare boundary-space preserve;
                copy $data := <v xmlns:a="a-one" xmlns:b="b-one"/>
                modify insert node <w> <x xmlns:a="a-two"> <y xmlns:b="b-two"><z/></y> </x> </w> into $data
                return let $w := $data/w let $x := $w/x let $y := $x/y let $z := $y/z
                return <result>
                  <w>{namespace-uri-for-prefix('a', $w), namespace-uri-for-prefix('b',$w)}</w>
                  <x>{namespace-uri-for-prefix('a', $x), namespace-uri-for-prefix('b',$x)}</x>
                  <y>{namespace-uri-for-prefix('a', $y), namespace-uri-for-prefix('b',$y)}</y>
                  <z>{namespace-uri-for-prefix('a', $z), namespace-uri-for-prefix('b',$z)}</z>
                </result>""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("propagateNS02 (preserve,no-inherit): " + xml);
        // Expected: <w/> <x>a-two</x> <y>a-two b-two</y> <z>a-two b-two</z>
        assertTrue(xml.contains("<w/>"), "w should be empty (no-inherit blocks parent ns)");
        assertTrue(xml.contains("<x>a-two</x>"), "x should have own a-two only");
        assertTrue(xml.contains("<y>a-two b-two</y>"), "y should see a-two from x and own b-two");
        assertTrue(xml.contains("<z>a-two b-two</z>"), "z should see a-two b-two from ancestors");
    }

    /**
     * XQTS propagateNamespaces03: no-preserve, inherit.
     * Copy strips unused ns from copied element; inserted content
     * is also deep-copied with no-preserve stripping.
     */
    @Test
    public void propagateNamespaces03NoPreserveInherit() throws XMLDBException {
        final String query =
                """
                declare copy-namespaces no-preserve, inherit;
                declare boundary-space preserve;
                copy $data := <v xmlns:a="a-one" xmlns:b="b-one"/>
                modify insert node <w> <x xmlns:a="a-two"> <y xmlns:b="b-two"><z/></y> </x> </w> into $data
                return let $w := $data/w let $x := $w/x let $y := $x/y let $z := $y/z
                return <result>
                  <w>{namespace-uri-for-prefix('a', $w), namespace-uri-for-prefix('b',$w)}</w>
                  <x>{namespace-uri-for-prefix('a', $x), namespace-uri-for-prefix('b',$x)}</x>
                  <y>{namespace-uri-for-prefix('a', $y), namespace-uri-for-prefix('b',$y)}</y>
                  <z>{namespace-uri-for-prefix('a', $z), namespace-uri-for-prefix('b',$z)}</z>
                </result>""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("propagateNS03 (no-preserve,inherit): " + xml);
        // Expected: all empty — no-preserve strips unused ns, nothing to propagate
        assertTrue(xml.contains("<w/>"), "w should be empty");
        assertTrue(xml.contains("<x/>") || xml.contains("<x></x>"), "x should be empty");
        assertTrue(xml.contains("<y/>") || xml.contains("<y></y>"), "y should be empty");
        assertTrue(xml.contains("<z/>") || xml.contains("<z></z>"), "z should be empty");
    }

    /**
     * XQTS propagateNamespaces04: no-preserve, no-inherit.
     * Both modes strip — all elements should have no namespace bindings.
     */
    @Test
    public void propagateNamespaces04NoPreserveNoInherit() throws XMLDBException {
        final String query =
                """
                declare copy-namespaces no-preserve, no-inherit;
                declare boundary-space preserve;
                copy $data := <v xmlns:a="a-one" xmlns:b="b-one"/>
                modify insert node <w> <x xmlns:a="a-two"> <y xmlns:b="b-two"><z/></y> </x> </w> into $data
                return let $w := $data/w let $x := $w/x let $y := $x/y let $z := $y/z
                return <result>
                  <w>{namespace-uri-for-prefix('a', $w), namespace-uri-for-prefix('b',$w)}</w>
                  <x>{namespace-uri-for-prefix('a', $x), namespace-uri-for-prefix('b',$x)}</x>
                  <y>{namespace-uri-for-prefix('a', $y), namespace-uri-for-prefix('b',$y)}</y>
                  <z>{namespace-uri-for-prefix('a', $z), namespace-uri-for-prefix('b',$z)}</z>
                </result>""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("propagateNS04 (no-preserve,no-inherit): " + xml);
        // Expected: all empty
        assertTrue(xml.contains("<w/>"), "w should be empty");
        assertTrue(xml.contains("<x/>") || xml.contains("<x></x>"), "x should be empty");
        assertTrue(xml.contains("<y/>") || xml.contains("<y></y>"), "y should be empty");
        assertTrue(xml.contains("<z/>") || xml.contains("<z></z>"), "z should be empty");
    }

    /**
     * XQTS attribute-errors-q14: Simultaneous attribute replacements
     * where one replaces @name with @salary and another replaces @gender with @name.
     */
    @Test
    public void attributeReplaceSwap() throws XMLDBException {
        final String query =
                """
                copy $in := <employee name="Jane Doe 1" gender="female">\
                  <empnum>E1</empnum><pnum>P1</pnum>\
                </employee>
                modify (\
                  replace node $in/@name with attribute {'salary'} {'10'},\
                  replace node $in/@gender with attribute {'name'} {'Blodwyn Jones'}\
                )
                return $in""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        System.err.println("attrReplaceSwap: " + xml);
        assertTrue(xml.contains("salary=\"10\""), "Should have salary attr");
        assertTrue(xml.contains("name=\"Blodwyn Jones\""), "Should have name attr with new value");
        assertFalse(xml.contains("gender="), "Should NOT have gender attr");
    }

    // ======================== FullAxis tests ========================

    /**
     * Baseline: following axis from document element (no updates).
     */
    @Test
    public void followingAxisFromDocElementBaseline() throws XMLDBException {
        final String query =
                """
                let $doc := document {
                  <!--Comment-1-->, <?a-pi pi-1?>,
                  <root><child/></root>,
                  <!--Comment-2-->, <?b-pi pi-2?>
                }
                return let $a := $doc/*/following::node()
                return <result count="{count($a)}">{$a}</result>""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        assertTrue(xml.contains("count=\"2\""), "Should have count 2, got: " + xml);
    }

    /**
     * Following axis from document element after deleting trailing comments.
     * Based on XQTS upd-FullAxis/complex-deletes-q2.
     */
    @Test
    public void followingAxisAfterDeleteTrailingComments() throws XMLDBException {
        final String query =
                """
                let $doc := document {
                  <!--Comment-1-->, <?a-pi pi-1?>, <!--Comment-2-->,
                  <root><child/></root>,
                  <!--Comment-3-->, <?b-pi pi-2?>, <!--Comment-4-->
                }
                return copy $d := $doc
                modify delete nodes $d/comment()[. >> $d/*]
                return let $a := $d/*/following::node()
                return <result count="{count($a)}">{$a}</result>""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        // After deleting trailing comments, only PI-2 should remain as following
        assertTrue(xml.contains("count=\"1\""), "Should have count 1, got: " + xml);
        assertTrue(xml.contains("pi-2"), "Should contain the PI");
    }

    /**
     * Following axis from document element after replacing trailing comment values.
     * Based on XQTS upd-FullAxis/complex-replacevalues-q2.
     */
    @Test
    public void followingAxisAfterReplaceTrailingCommentValues() throws XMLDBException {
        final String query =
                """
                let $doc := document {
                  <!--Comment-1-->, <?a-pi pi-1?>, <!--Comment-2-->,
                  <root><child/></root>,
                  <!--Comment-3-->, <?b-pi pi-2?>, <!--Comment-4-->
                }
                return copy $d := $doc
                modify (
                  for $c in $d/comment()[. >> $d/*]
                  return replace value of node $c with 'Replaced'
                )
                return let $a := $d/*/following::node()
                return <result count="{count($a)}">{$a}</result>""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        // Trailing comments replaced + PI = 3 following nodes
        assertTrue(xml.contains("count=\"3\""), "Should have count 3");
        assertTrue(xml.contains("Replaced"), "Should contain replaced comment");
        assertTrue(xml.contains("pi-2"), "Should contain the PI");
    }

    /**
     * Preceding axis after replacing text nodes with empty strings.
     * Based on XQTS upd-FullAxis/complex-replacevalues-q7.
     * Verifies that soft-deleted nodes from mergeAdjacentTextNodes don't crash selectPreceding.
     */
    @Test
    public void precedingAxisAfterReplaceTextWithEmpty() throws XMLDBException {
        final String query =
                """
                let $doc := document {
                  <root>\
                    <a>text-a</a>\
                    <!--comment-1-->\
                    text-after-comment\
                    <b>\
                      <c>text-c</c>\
                      <?pi-1 data?>\
                      text-after-pi\
                      <target/>\
                    </b>\
                  </root>
                }
                return copy $d := $doc
                modify (
                  for $t in $d//text()[preceding-sibling::node()[1]/(self::comment() | self::processing-instruction())]
                  return replace value of node $t with ''
                )
                return let $a := $d//target/preceding::text()
                return <result count="{count($a)}">{for $t in $a return <t>{$t}</t>}</result>""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(1L, result.getSize());
        final String xml = result.getResource(0).getContent().toString();
        // Should not crash with "node not found"
        assertTrue(xml.contains("text-a"), "Should have text-a in preceding");
        assertTrue(xml.contains("text-c"), "Should have text-c in preceding");
    }


    // ---- Updating functions declared in a library module ----

    private void storeLibraryModule() throws XMLDBException {
        final BinaryResource module = testCollection.createResource("lib.xqm", BinaryResource.class);
        module.setContent(LIBRARY_MODULE.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        ((EXistResource) module).setMimeType("application/xquery");
        testCollection.storeResource(module);
    }

    /** An updating function imported from a library module must update the document it is given. */
    @Test
    public void libraryModuleUpdatingFunctionAppliesToAStoredDocument() throws XMLDBException {
        storeLibraryModule();
        final XQueryService service = storeXMLStringAndGetQueryService("lib-target.xml", "<root/>");
        service.query("""
                import module namespace m = "http://example.com/xquf-lib" at "xmldb:exist:///db/test/lib.xqm";
                m:add-child(doc("/db/test/lib-target.xml")/root)
                """);
        final ResourceSet result = service.query("count(doc('/db/test/lib-target.xml')/root/added)");
        assertEquals("1", result.getResource(0).getContent().toString());
    }

    /** The same function used in a copy-modify expression must modify the copy. */
    @Test
    public void libraryModuleUpdatingFunctionAppliesInsideCopyModify() throws XMLDBException {
        storeLibraryModule();
        final XQueryService service = testCollection.getService(XQueryService.class);
        final ResourceSet result = service.query("""
                import module namespace m = "http://example.com/xquf-lib" at "xmldb:exist:///db/test/lib.xqm";
                count(copy $c := <root/> modify m:add-child($c) return $c/added)
                """);
        assertEquals("1", result.getResource(0).getContent().toString());
    }

    // ---- Vacuous branches of a conditional (XUST0001) ----

    private void assertStaticError(final String query, final String code) throws XMLDBException {
        try {
            testCollection.getService(XQueryService.class).query(query);
            fail("expected " + code + " from: " + query);
        } catch (final XMLDBException e) {
            assertTrue(e.getMessage().contains(code), "expected " + code + " but got: " + e.getMessage());
        }
    }

    /** A range is not vacuous, so it cannot share a conditional with an updating branch. */
    @Test
    public void aRangeIsNotAVacuousBranch() throws XMLDBException {
        assertStaticError("let $x := <a/> return if (current-date() > xs:date('2000-01-01')) "
                + "then insert node <b/> into $x else (1 to 10)", "XUST0001");
    }

    /** Nor is a call to a function that takes no arguments. */
    @Test
    public void aZeroArgumentCallIsNotAVacuousBranch() throws XMLDBException {
        assertStaticError("let $x := <a/> return if (current-date() > xs:date('2000-01-01')) "
                + "then insert node <b/> into $x else current-date()", "XUST0001");
    }

    /** The empty sequence is vacuous, and may. */
    @Test
    public void theEmptySequenceIsAVacuousBranch() throws XMLDBException {
        final ResourceSet result = testCollection.getService(XQueryService.class).query(
                "count(copy $c := <a/> modify (if (current-date() > xs:date('2000-01-01')) "
                        + "then insert node <b/> into $c else ()) return $c/b)");
        assertEquals("1", result.getResource(0).getContent().toString());
    }

    // ---- Review of #6214: superseded deletes, repeated stored inserts, atomic content, fn:put ----

    private String serialized(final String query) throws XMLDBException {
        final ResourceSet result = testCollection.getService(XQueryService.class).query(query);
        return result.getResource(0).getContent().toString().replaceAll(">\\s+<", "><");
    }

    /** replace value of an element detaches its children, so deleting one of them does nothing. */
    @Test
    public void aDeleteSupersededByReplaceValueOfTheParentIsANoOp() throws XMLDBException {
        assertEquals("<a>new</a>", serialized(
                "copy $c := <a><b/><c/></a> modify (replace value of node $c with 'new', delete node $c/b) return $c"));
    }

    /** replace value of an element leaves its attributes, so replacing one still applies. */
    @Test
    public void anAttributeReplaceIsNotSupersededByReplaceValueOfItsElement() throws XMLDBException {
        assertEquals("<a y=\"2\">new</a>", serialized(
                "copy $c := <a x='1'><b/></a> modify (replace value of node $c with 'new', "
                        + "replace node $c/@x with attribute y {'2'}) return $c"));
    }

    @Test
    public void aDeleteSupersededByReplaceValueOfTheParentIsANoOpOnAStoredDocument() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("superseded.xml", "<a><b/><c/></a>");
        service.query("let $a := doc('/db/test/superseded.xml')/a "
                + "return (replace value of node $a with 'new', delete node $a/b)");
        assertEquals("<a>new</a>", serialized("doc('/db/test/superseded.xml')/a"));
    }

    /*
     * In memory, each primitive applies to the node it was created for, whatever the primitives
     * applied before it did to the tree, in the order of upd:applyUpdates. The expected results
     * are BaseX 12.4's.
     */

    @Test
    public void inMemoryInsertAsFirstThenReplaceValueOfASibling() throws XMLDBException {
        assertEquals("<a><z/><b>1</b><d/></a>", serialized(
                "copy $c := <a><b/><d/></a> modify (insert node <z/> as first into $c, replace value of node $c/b with '1') return $c"));
    }

    @Test
    public void inMemoryReplaceValueThenDeleteOfASibling() throws XMLDBException {
        assertEquals("<a><b>1</b></a>", serialized(
                "copy $c := <a><b/><d/></a> modify (replace value of node $c/b with '1', delete node $c/d) return $c"));
    }

    @Test
    public void inMemoryInsertBeforeThenRenameOfASibling() throws XMLDBException {
        assertEquals("<a><z/><b/><e/></a>", serialized(
                "copy $c := <a><b/><d/></a> modify (insert node <z/> before $c/b, rename node $c/d as 'e') return $c"));
    }

    @Test
    public void inMemoryInsertAfterThenReplaceOfASibling() throws XMLDBException {
        assertEquals("<a><b/><z/><y/></a>", serialized(
                "copy $c := <a><b/><d/></a> modify (insert node <z/> after $c/b, replace node $c/d with <y/>) return $c"));
    }

    @Test
    public void inMemoryInsertsAtTwoLevelsThenDelete() throws XMLDBException {
        assertEquals("<a><z/><b><x/></b></a>", serialized(
                "copy $c := <a><b/><d/></a> modify (insert node <x/> into $c/b, insert node <z/> as first into $c, delete node $c/d) return $c"));
    }

    @Test
    public void inMemoryReplaceWithTwoNodesThenReplaceValueOfASibling() throws XMLDBException {
        assertEquals("<a><p/><q/><d>v</d></a>", serialized(
                "copy $c := <a><b/><d/></a> modify (replace node $c/b with (<p/>, <q/>), replace value of node $c/d with 'v') return $c"));
    }

    /** Content from the copy itself is copied before the tree changes. */
    @Test
    public void inMemoryMoveANodeWithinTheCopy() throws XMLDBException {
        assertEquals("<a><b><d/></b><c/></a>", serialized(
                "copy $c := <a><b/><c><d/></c></a> modify (insert node $c/c/d into $c/b, delete node $c/c/d) return $c"));
    }

    /** Text nodes are merged only after all primitives: the delete removes only the original text. */
    @Test
    public void inMemoryInsertTextBeforeATextNodeThatIsDeleted() throws XMLDBException {
        assertEquals("<a>x<b/></a>", serialized(
                "copy $c := <a>t<b/></a> modify (insert node 'x' before $c/text(), delete node $c/text()) return $c"));
    }

    @Test
    public void inMemoryAttributesFollowedThroughShifts() throws XMLDBException {
        assertEquals("p=p q=q y=2", serialized("let $a := copy $c := <a x='1' y='2' w='4'/> "
                + "modify (replace node $c/@x with (attribute p {'p'}, attribute q {'q'}), delete node $c/@w) return $c "
                + "return string-join(for $at in $a/@* order by name($at) return name($at) || '=' || $at, ' ')"));
        assertEquals("n=n y=Y", serialized("let $a := copy $c := <a><b x='1'/><c y='2'/></a> "
                + "modify (insert node attribute n {'n'} into $c/b, replace value of node $c/c/@y with 'Y', delete node $c/b/@x) return $c "
                + "return string-join(for $at in $a//@* order by name($at) return name($at) || '=' || $at, ' ')"));
    }

    @Test
    public void inMemoryInsertIntoANodeThatIsReplaced() throws XMLDBException {
        assertEquals("<a><y/><c/></a>", serialized(
                "copy $c := <a><b/><c/></a> modify (insert node <x/> into $c/b, replace node $c/b with <y/>) return $c"));
    }

    @Test
    public void inMemoryPrimitivesAtSeveralLevels() throws XMLDBException {
        assertEquals("<a><b><C/></b><z/><e/></a>", serialized(
                "copy $c := <a><b><c/><d/></b><e/></a> modify (replace node $c/b/c with <C/>, delete node $c/b/d, insert node <z/> after $c/b) return $c"));
    }

    /** Each insert must see the element as the previous one left it. */
    @Test
    public void twoInsertsIntoOneStoredElementBothApply() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("two-inserts.xml", "<root><e/><f><x/></f></root>");
        service.query("let $r := doc('/db/test/two-inserts.xml')/root "
                + "return (insert node <p1/> into $r/e, insert node <p2/> into $r/e, "
                + "insert node <p1/> into $r/f, insert node <p2/> into $r/f)");
        assertEquals("<e><p1/><p2/></e>", serialized("doc('/db/test/two-inserts.xml')/root/e"));
        assertEquals("<f><x/><p1/><p2/></f>", serialized("doc('/db/test/two-inserts.xml')/root/f"));
    }

    /** XQUF 3.0 application order: as last is applied last, on stored documents as in memory. */
    @Test
    public void asLastStaysLastOnAStoredDocument() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("as-last.xml", "<root><e/></root>");
        service.query("let $e := doc('/db/test/as-last.xml')/root/e "
                + "return (insert node <last/> as last into $e, insert node <plain/> into $e, "
                + "insert node <first/> as first into $e)");
        assertEquals("<e><first/><plain/><last/></e>", serialized("doc('/db/test/as-last.xml')/root/e"));
    }

    /** A prolog may declare revalidation once. */
    @Test
    public void aSecondRevalidationDeclaration() throws XMLDBException {
        assertStaticError("declare revalidation skip; declare revalidation skip; 1", "XUST0003");
        // XUST0003 rather than XUST0026, although strict is not supported either
        assertStaticError("declare revalidation strict; declare revalidation strict; 1", "XUST0003");
    }

    /** eXist-db does not implement schema validation, so skip is the only revalidation mode it supports. */
    @Test
    public void anUnsupportedRevalidationMode() throws XMLDBException {
        assertStaticError("declare revalidation strict; 1", "XUST0026");
        assertStaticError("declare revalidation lax; 1", "XUST0026");
        assertEquals("1", serialized("declare revalidation skip; 1"));
    }

    /** fn:put is an updating function, so it cannot be combined with a non-updating expression. */
    @Test
    public void fnPutIsUpdating() throws XMLDBException {
        assertStaticError("12, fn:put(document { <test/> }, '/db/test/put-updating.xml')", "XUST0001");
    }

    @Test
    public void fnPutToALocationOutsideTheDatabase() throws XMLDBException {
        assertStaticError("fn:put(document { <test/> }, \"http:\\\\invalid>URI\\someURI\")", "FOUP0002");
        assertStaticError("fn:put(document { <test/> }, 'file:///tmp/put.xml')", "FOUP0002");
    }

    /** fn:put of a constructed document stores it: its node is in memory, but its target is the database. */
    @Test
    public void fnPutStoresAConstructedDocument() throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);
        service.query("fn:put(document { <test it='now'/> }, '/db/test/put-constructed.xml')");
        assertEquals("now", queryAndGetString(service, "string(doc('/db/test/put-constructed.xml')/test/@it)"));
    }

    /** A relative URI is resolved against the static base URI, as fn:doc resolves it. */
    @Test
    public void fnPutResolvesARelativeUriAsFnDocDoes() throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);
        service.query("declare base-uri 'xmldb:exist:///db/test/'; fn:put(document { <test it='now'/> }, 'sandpit/put.xml')");
        assertEquals("now", queryAndGetString(service, "declare base-uri 'xmldb:exist:///db/test/'; string(doc('sandpit/put.xml')/test/@it)"));
        assertEquals("now", queryAndGetString(service, "string(doc('/db/test/sandpit/put.xml')/test/@it)"));
    }

    /** An unprefixed new name puts an attribute in no namespace: the default element namespace is for elements. */
    @Test
    public void renamingAnAttributeIgnoresTheDefaultElementNamespace() throws XMLDBException {
        assertEquals("|b|urn:e", serialized("declare default element namespace 'urn:e'; "
                + "let $c := copy $e := <r a='1'><x/></r> modify (rename node $e/@a as 'b', rename node $e/x as 'y') return $e "
                + "return string-join((namespace-uri($c/@*), name($c/@*), namespace-uri($c/*)), '|')"));
    }

    /** An attribute is an ID by its name: renaming xml:id makes id() stop finding its element. */
    @Test
    public void renamingXmlIdInMemory() throws XMLDBException {
        assertEquals("1 0", serialized("let $d := document { <r><a xml:id='x1'/></r> } "
                + "let $c := copy $e := $d modify rename node $e//@xml:id as 'ex-id' return $e "
                + "return count($d/id('x1')) || ' ' || count($c/id('x1'))"));
    }

    @Test
    public void renamingXmlIdOnAStoredDocument() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("rename-id.xml", "<r><a xml:id='x1'/></r>");
        assertEquals("1", queryAndGetString(service, "count(doc('/db/test/rename-id.xml')/id('x1'))"));
        service.query("rename node doc('/db/test/rename-id.xml')//@xml:id as 'ex-id'");
        assertEquals("0", queryAndGetString(service, "count(doc('/db/test/rename-id.xml')/id('x1'))"));
    }

    /** A node deleted twice in one list is deleted once; the second primitive finds nothing to do. */
    @Test
    public void repeatedDeleteOfAStoredNode() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("repeated-delete.xml", "<root><a/><b/></root>");
        service.query("let $a := doc('/db/test/repeated-delete.xml')/root/a return delete nodes ($a, $a)");
        assertEquals("<root><b/></root>", serialized("doc('/db/test/repeated-delete.xml')/root"));
    }

    /** Deleting a document node is a no-op: it has no parent. */
    @Test
    public void deleteOfAStoredDocumentNodeIsANoOp() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("delete-doc.xml", "<root><a/></root>");
        service.query("delete node doc('/db/test/delete-doc.xml')");
        assertEquals("<root><a/></root>", serialized("doc('/db/test/delete-doc.xml')/root"));
    }

    /** After the updates, adjacent text nodes are merged and empty ones removed, on stored documents as in memory. */
    @Test
    public void adjacentStoredTextNodesAreMerged() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("text-merge.xml", "<root><a>x<b/>y</a><c/></root>");
        service.query("let $r := doc('/db/test/text-merge.xml')/root "
                + "return (delete node $r/a/b, insert node 'z' into $r/c, insert node text { '' } into $r/c)");
        assertEquals("1 xy 1 z", queryAndGetString(service, "let $r := doc('/db/test/text-merge.xml')/root "
                + "return string-join((count($r/a/text()), $r/a/text(), count($r/c/text()), $r/c/text()), ' ')"));
    }

    @Test
    public void replaceAStoredNodeWithSeveralNodes() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("replace-many.xml", "<root><a/><b/></root>");
        service.query("replace node doc('/db/test/replace-many.xml')/root/a with (<x/>, <y/>)");
        assertEquals("<root><x/><y/><b/></root>", serialized("doc('/db/test/replace-many.xml')/root"));
    }

    @Test
    public void replaceAStoredAttributeWithSeveralAttributes() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("replace-attrs.xml", "<root a='1' b='2'/>");
        service.query("replace node doc('/db/test/replace-attrs.xml')/root/@a with (attribute x {'3'}, attribute y {'4'})");
        assertEquals("b=2 x=3 y=4", queryAndGetString(service,
                "string-join(for $a in doc('/db/test/replace-attrs.xml')/root/@* order by name($a) return name($a) || '=' || $a, ' ')"));
    }

    /** A node both replaced and deleted in one list is replaced; the delete does not remove the replacement. */
    @Test
    public void replaceAndDeleteOfTheSameStoredNode() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("replace-delete.xml", "<root><a/><b/></root>");
        service.query("let $a := doc('/db/test/replace-delete.xml')/root/a return (replace node $a with <x/>, delete node $a)");
        assertEquals("<root><x/><b/></root>", serialized("doc('/db/test/replace-delete.xml')/root"));
    }

    @Test
    public void replaceValueOfAStoredCommentAndProcessingInstruction() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("replace-value-cpi.xml", "<root><!--old--><?p old?></root>");
        service.query("let $r := doc('/db/test/replace-value-cpi.xml')/root "
                + "return (replace value of node $r/comment() with 'new', replace value of node $r/processing-instruction() with 'new')");
        assertEquals("<root><!--new--><?p new?></root>", serialized("doc('/db/test/replace-value-cpi.xml')/root"));
    }

    /**
     * A renamed element is bound to its new namespace, and keeps the bindings it already had,
     * so a second rename leaves the first one's binding in place (as BaseX does).
     */
    @Test
    public void renameAStoredElementIntoANamespace() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("rename-ns.xml", "<root><a/></root>");
        service.query("rename node doc('/db/test/rename-ns.xml')/root/a as QName('urn:x', 'x:a')");
        assertEquals("urn:x x:a", queryAndGetString(service,
                "let $a := doc('/db/test/rename-ns.xml')/root/* return namespace-uri($a) || ' ' || name($a)"));
        assertEquals("<root><x:a xmlns:x=\"urn:x\"/></root>", serialized("doc('/db/test/rename-ns.xml')/root"));
        service.query("rename node doc('/db/test/rename-ns.xml')/root/*:a as QName('urn:y', 'b')");
        assertEquals("<root><b xmlns=\"urn:y\" xmlns:x=\"urn:x\"/></root>", serialized("doc('/db/test/rename-ns.xml')/root"));
    }

    @Test
    public void renameAStoredProcessingInstruction() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("rename-pi.xml", "<root><?old data?></root>");
        service.query("rename node doc('/db/test/rename-pi.xml')/root/processing-instruction() as 'new'");
        assertEquals("<root><?new data?></root>", serialized("doc('/db/test/rename-pi.xml')/root"));
    }

    /** The old attribute is deleted and the inserted one of the same name kept, as in upd:applyUpdates. */
    @Test
    public void insertAndDeleteOfAStoredAttributeWithTheSameName() throws XMLDBException {
        final XQueryService service = storeXMLStringAndGetQueryService("attr-insert-delete.xml", "<root name='old' other='1'/>");
        service.query("let $r := doc('/db/test/attr-insert-delete.xml')/root "
                + "return (insert node attribute name {'new'} into $r, delete node $r/@name)");
        assertEquals("name=new other=1", queryAndGetString(service,
                "string-join(for $a in doc('/db/test/attr-insert-delete.xml')/root/@* order by name($a) return name($a) || '=' || $a, ' ')"));
    }

    /** Insert content follows element-constructor content: adjacent atomic values become one text node. */
    @Test
    public void insertedAtomicValuesAreJoinedWithSpaces() throws XMLDBException {
        assertEquals("<r>1 2<x/>3</r>", serialized("copy $c := <r/> modify insert node (1, 2, <x/>, 3) into $c return $c"));
        final XQueryService service = storeXMLStringAndGetQueryService("atomics.xml", "<root><g/></root>");
        service.query("insert node (1, 2, 3) into doc('/db/test/atomics.xml')/root/g");
        assertEquals("<g>1 2 3</g>", serialized("doc('/db/test/atomics.xml')/root/g"));
    }

    @Test
    public void replacementAtomicValuesAreJoinedWithSpaces() throws XMLDBException {
        assertEquals("<r>1 2 3</r>", serialized("copy $c := <r><a/></r> modify replace node $c/a with (1, 2, 3) return $c"));
    }

    /** An atomic replacement for an attribute becomes a text node, which cannot replace an attribute. */
    @Test
    public void anAtomicValueCannotReplaceAnAttribute() throws XMLDBException {
        try {
            testCollection.getService(XQueryService.class).query(
                    "copy $c := <r x='1'/> modify replace node $c/@x with 5 return $c");
            fail("expected XUTY0011");
        } catch (final XMLDBException e) {
            assertTrue(e.getMessage().contains("XUTY0011"), e.getMessage());
        }
    }

    @Test
    public void fnPutRejectsATextNode() throws XMLDBException {
        try {
            testCollection.getService(XQueryService.class).query("fn:put(<a>hello</a>/text(), '/db/test/put.xml')");
            fail("expected FOUP0001");
        } catch (final XMLDBException e) {
            assertTrue(e.getMessage().contains("FOUP0001"), e.getMessage());
        }
    }

    // === Children of a document node (comments and processing instructions around the document element) ===
    // expected results are BaseX 12.4's

    private String updateCopiedDocument(final String update) throws XMLDBException {
        final XQueryService service = testCollection.getService(XQueryService.class);
        return queryAndGetString(service, """
                serialize(
                  copy $c := document { comment { ' to be replaced ' }, <document><p>Contains stuff.</p></document> }
                  modify (%s)
                  return $c
                )""".formatted(update));
    }

    @Test
    public void replaceNodeOfACommentOfACopiedDocument() throws XMLDBException {
        assertEquals("<!--replaced--><document><p>Contains stuff.</p></document>",
                updateCopiedDocument("replace node $c/comment() with comment { 'replaced' }"));
    }

    @Test
    public void replaceValueOfACommentOfACopiedDocument() throws XMLDBException {
        assertEquals("<!--replaced--><document><p>Contains stuff.</p></document>",
                updateCopiedDocument("replace value of node $c/comment() with 'replaced'"));
    }

    @Test
    public void insertNodeBeforeTheDocumentElementOfACopiedDocument() throws XMLDBException {
        assertEquals("<!-- to be replaced --><!--new--><document><p>Contains stuff.</p></document>",
                updateCopiedDocument("insert node comment { 'new' } before $c/document"));
    }

    @Test
    public void insertNodeAfterTheDocumentElementOfACopiedDocument() throws XMLDBException {
        assertEquals("<!-- to be replaced --><document><p>Contains stuff.</p></document><!--new-->",
                updateCopiedDocument("insert node comment { 'new' } after $c/document"));
    }

    @Test
    public void insertNodeAsFirstIntoACopiedDocument() throws XMLDBException {
        assertEquals("<!--new--><!-- to be replaced --><document><p>Contains stuff.</p></document>",
                updateCopiedDocument("insert node comment { 'new' } as first into $c"));
    }

    @Test
    public void deleteACommentOfACopiedDocument() throws XMLDBException {
        assertEquals("<document><p>Contains stuff.</p></document>",
                updateCopiedDocument("delete node $c/comment()"));
    }

    /**
     * Not supported yet for stored documents: each is rejected, and leaves the document as it was,
     * rather than being applied to the document element.
     */
    @Test
    public void updatingTheChildrenOfAStoredDocumentIsRejected() throws XMLDBException {
        final String docName = "document-children.xml";
        final XQueryService service = storeXMLStringAndGetQueryService(docName, DOCUMENT_CONTENT);
        final String doc = "doc('" + testCollection.getName() + "/" + docName + "')";
        final String[] updates = {
                "replace node " + doc + "/comment() with comment { 'replaced' }",
                "replace value of node " + doc + "/comment() with 'replaced'",
                "insert node comment { 'new' } before " + doc + "/document",
                "insert node comment { 'new' } after " + doc + "/document",
                "insert node comment { 'new' } as first into " + doc,
                "delete node " + doc + "/comment()"
        };
        for (final String update : updates) {
            final XMLDBException e = assertThrows(XMLDBException.class, () -> service.query(update), update);
            assertTrue(e.getMessage().contains("not supported yet"), e.getMessage());
            assertEquals(DOCUMENT_CONTENT, queryAndGetString(service, "serialize(" + doc + ")"), update);
        }
    }
}
