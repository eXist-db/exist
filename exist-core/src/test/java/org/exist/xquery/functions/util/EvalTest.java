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

import org.exist.test.ExistXmldbEmbeddedServer;
import org.exist.xmldb.*;
import org.exist.xquery.ErrorCodes;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.exist.xquery.XPathException;
import org.w3c.dom.Node;

import org.xmldb.api.base.Collection;
import org.xmldb.api.DatabaseManager;
import org.xmldb.api.base.Resource;
import org.xmldb.api.base.ResourceSet;
import org.xmldb.api.base.XMLDBException;
import org.xmldb.api.modules.BinaryResource;
import org.xmldb.api.modules.CollectionManagementService;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;



/**
 *
 * @author jim.fuller@webcomposite.com
 */
public class EvalTest {

    @RegisterExtension
    public static final ExistXmldbEmbeddedServer existEmbeddedServer = new ExistXmldbEmbeddedServer(false, true, true);

    private static Resource invokableQuery;

    private final static String INVOKABLE_QUERY_FILENAME = "invokable.xql";
    private final static String INVOKABLE_QUERY_EXTERNAL_VAR_NAME = "some-value";

    @BeforeAll
    static void setUp() throws Exception {
        invokableQuery = existEmbeddedServer.getRoot().createResource(INVOKABLE_QUERY_FILENAME, BinaryResource.class);
        invokableQuery.setContent(
            "declare variable $" + INVOKABLE_QUERY_EXTERNAL_VAR_NAME + " external;\n" + "<hello>{$" + INVOKABLE_QUERY_EXTERNAL_VAR_NAME + "}</hello>"
        );
        ((EXistResource) invokableQuery).setMimeType("application/xquery");
        existEmbeddedServer.getRoot().storeResource(invokableQuery);
    }

    @AfterAll
    static void tearDown() throws Exception {
        existEmbeddedServer.getRoot().removeResource(invokableQuery);
    }

    @Test
    void eval() throws XPathException, XMLDBException {
        final String query = """
                let $query := 'let $a := 1 return $a'
                return
                util:eval($query)""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        final String r = (String) result.getResource(0).getContent();
        assertEquals("1", r);
    }

    @Test
    void evalWithExternalVars() throws XPathException, XMLDBException {
        final String query = "let $value := 'world' return\n" +
                "\tutil:eval(xs:anyURI('/db/" + INVOKABLE_QUERY_FILENAME + "'), false(), (xs:QName('" + INVOKABLE_QUERY_EXTERNAL_VAR_NAME + "'), $value))";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);

        final LocalXMLResource res = (LocalXMLResource)result.getResource(0);
        final Node n = res.getContentAsDOM();
        assertEquals("hello", n.getLocalName());
        assertEquals("world", n.getFirstChild().getNodeValue());
    }

    @Test
    void evalwithPI() throws XPathException, XMLDBException {
        final String query = """
                let $query := 'let $a := <test><?pi test?></test> return count($a//processing-instruction())'
                return
                util:eval($query)""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        final String r = (String) result.getResource(0).getContent();
        assertEquals("1", r);
    }

    @Test
    void evalInline() throws XPathException, XMLDBException {
        final String query = """
                let $xml := document{<test><a><b/></a></test>}
                let $query := 'count(.//*)'
                return
                util:eval-inline($xml,$query)""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        final String r = (String) result.getResource(0).getContent();
        assertEquals("3", r);
    }

    @Test
    void testEvalWithContextVariable() throws XPathException, XMLDBException {
        final String query = """
                let $xml := <test><a/><b/></test>
                let $context := <static-context>
                <variable name='xml'>{$xml}</variable>
                </static-context>
                let $query := 'count($xml//*) mod 2 = 0'
                return
                util:eval-with-context($query, $context, false())""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        final String r = (String) result.getResource(0).getContent();
        assertEquals("true", r);
    }

    @Test
    void testEvalSupplyingContext() throws XPathException, XMLDBException {
        final String query = """
                let $xml := <test><a/></test>
                let $context := <static-context>
                <default-context>{$xml}</default-context>
                </static-context>
                let $query := 'count(.//*) mod 2 = 0'
                return
                util:eval-with-context($query, $context, false())""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        final String r = (String) result.getResource(0).getContent();
        assertEquals("true", r);
    }

    @Test
    void testEvalSupplyingContextAndVariable() throws XPathException, XMLDBException {
        final String query = """
                let $xml := <test><a/></test>
                let $context := <static-context>
                <variable name='xml'>{$xml}</variable>
                <default-context>{$xml}</default-context>
                </static-context>
                let $query := 'count($xml//*) + count(.//*)'
                return
                util:eval-with-context($query, $context, false())""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        final String r = (String) result.getResource(0).getContent();
        assertEquals("3", r);
    }

    /**
     * A cached compiled query must not keep the variable bindings of an earlier call (#6679).
     */
    @Test
    void evalWithContextCachedQuerySeesItsOwnBinding() throws XMLDBException {
        final String query = """
                declare function local:lookup($x as xs:string) as xs:string {
                    let $query := 'declare variable $x as xs:string external; $x'
                    let $ctx := <static-context><variable name="x">{ $x }</variable></static-context>
                    return util:eval-with-context($query, $ctx, true())
                };
                let $warm := local:lookup("first")
                return (local:lookup("second"), local:lookup("third"))""";
        // run twice: the second run reuses the query compiled and cached by the first
        for (int i = 0; i < 2; i++) {
            final ResourceSet result = existEmbeddedServer.executeQuery(query);
            assertEquals(2, result.getSize());
            assertEquals("second", (String) result.getResource(0).getContent());
            assertEquals("third", (String) result.getResource(1).getContent());
        }
    }

    /**
     * A cached compiled query of {@code util:eval} with external variables must not keep the variable bindings of
     * an earlier call either (#6679). The wrapper's parameter is not named like the eval'd external variable:
     * otherwise the eval'd {@code $x} would find the wrapper's local {@code $x} and the test would pass without the fix.
     */
    @Test
    void evalExternalVarsCachedQuerySeesItsOwnBinding() throws XMLDBException {
        final String query = """
                declare function local:lookup($v as xs:string) as xs:string {
                    util:eval('declare variable $x as xs:string external; $x', true(), (xs:QName('x'), $v))
                };
                let $warm := local:lookup("first")
                return (local:lookup("second"), local:lookup("third"))""";
        for (int i = 0; i < 2; i++) {
            final ResourceSet result = existEmbeddedServer.executeQuery(query);
            assertEquals(2, result.getSize());
            assertEquals("second", (String) result.getResource(0).getContent());
            assertEquals("third", (String) result.getResource(1).getContent());
        }
    }

    /**
     * A cached compiled query falls back to the default of an external variable, or reports that it has no value,
     * when the call that compiled it had bound the variable and a later one does not (#7141).
     */
    @Test
    void evalCachedQueryCompiledWithBinding() throws XMLDBException {
        final String query = """
                let $with-default := 'declare variable $x external := "default"; $x'
                let $without-default := 'declare variable $x external; $x'
                return (
                    util:eval($with-default, true(), (xs:QName('x'), 'first')),
                    util:eval($with-default, true()),
                    util:eval($without-default, true(), (xs:QName('x'), 'first')),
                    try { util:eval($without-default, true()) } catch err:XPDY0002 { 'no value' }
                )""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(4, result.getSize());
        assertEquals("first", result.getResource(0).getContent());
        assertEquals("default", result.getResource(1).getContent());
        assertEquals("first", result.getResource(2).getContent());
        assertEquals("no value", result.getResource(3).getContent());
    }

    /**
     * A local variable of the calling query hides an external variable of that name, also in a cached query. The
     * default is not evaluated if the query was compiled where the local variable is visible.
     */
    @ParameterizedTest
    @ValueSource(strings = {"declare variable $x external; $x", "declare variable $x external := error(); $x"})
    void evalLocalVariableOfCallerHidesExternalVariable(final String query) throws XMLDBException {
        final ResourceSet result = existEmbeddedServer.executeQuery(
                "for $x in ('a', 'b') return util:eval('" + query + "', true())");
        assertEquals(2, result.getSize());
        assertEquals("a", result.getResource(0).getContent());
        assertEquals("b", result.getResource(1).getContent());
    }

    /**
     * In a cached query that was compiled without a value, a local variable of the calling query hides the external
     * variable in the body, but not in the functions.
     */
    @Test
    void evalLocalVariableOfCallerIsNotVisibleInFunctions() throws XMLDBException {
        final String query = """
                let $q := 'declare variable $x external := "d"; declare function local:f() { $x }; local:f(), $x'
                return (
                    util:eval($q, true()),
                    for $x in 'a' return util:eval($q, true())
                )""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(4, result.getSize());
        assertEquals("d", result.getResource(0).getContent());
        assertEquals("d", result.getResource(1).getContent());
        assertEquals("d", result.getResource(2).getContent());
        assertEquals("a", result.getResource(3).getContent());
    }

    /**
     * A global variable of the calling query is still usable after a query that declares it as external fails
     * its static analysis.
     */
    @Test
    void evalFailingDefaultKeepsGlobalVariableOfCaller() throws XMLDBException {
        final String query = """
                declare variable $x := 1;
                let $r := try {
                    util:eval('declare variable $x external := $undefined; $x')
                } catch * { 'failed' }
                return ($r, util:eval('$x'))""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        assertEquals(2, result.getSize());
        assertEquals("failed", result.getResource(0).getContent());
        assertEquals("1", result.getResource(1).getContent());
    }

    /**
     * The default of an external variable can refer to the global variable of the calling query that supplies it.
     */
    @Test
    void evalDefaultRefersToGlobalVariableOfCaller() throws XMLDBException {
        final ResourceSet result = existEmbeddedServer.executeQuery(
                "declare variable $x := 1; util:eval('declare variable $x external := $x; $x')");
        assertEquals(1, result.getSize());
        assertEquals("1", result.getResource(0).getContent());
    }

    @Test
    void testEvalSupplyingContextItem() throws XPathException, XMLDBException {
        final String query = """
                let $context := 'London'
                let $query := '.'
                return
                util:eval-with-context($query, (), false(), $context)""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        final String r = (String) result.getResource(0).getContent();
        assertEquals("London", r);
    }

    @Test
    void evalInContextWithPreDeclaredNamespace() throws XMLDBException {
        createCollection("testEvalInContextWithPreDeclaredNamespace");
        final String query =
            "xquery version \"1.0\";\r\n" +
            "declare namespace db = \"http://docbook.org/ns/docbook\";\r\n" +
            "import module namespace util = \"http://exist-db.org/xquery/util\";\r\n" +
            "let $q := \"/db:article\" return\r\n" +
            "util:eval($q)";
        existEmbeddedServer.executeQuery(query);
    }

    @Test
    void evalInContextWithPreDeclaredNamespaceAcrossLocalFunctionBoundary() throws XMLDBException {
        createCollection("testEvalInContextWithPreDeclaredNamespace");
        final String query =
            "xquery version \"1.0\";\r\n" +
            "import module namespace util = \"http://exist-db.org/xquery/util\";\r\n" +
            "declare namespace db = \"http://docbook.org/ns/docbook\";\r\n" +
            "declare function local:process($q as xs:string) {\r\n" +
            "\tutil:eval($q)\r\n" +
            "};\r\n" +
            "let $q := \"/db:article\" return\r\n" +
            "local:process($q)";
        existEmbeddedServer.executeQuery(query);
    }

    //should fail with - Error while evaluating expression: /db:article. XPST0081: No namespace defined for prefix db [at line 5, column 9]
    @Test
    void evalInContextWithPreDeclaredNamespaceAcrossModuleBoundary() throws XMLDBException {
        Collection testHome = createCollection("testEvalInContextWithPreDeclaredNamespace");
        final String processorModule =
                "xquery version \"1.0\";\r\n" +
                        "module namespace processor = \"http://processor\";\r\n" +
                        "import module namespace util = \"http://exist-db.org/xquery/util\";\r\n" +
                        "declare function processor:process($q as xs:string) {\r\n" +
                        "\tutil:eval($q)\r\n" +
                        "};";

        writeModule(testHome, "processor.xqm", processorModule);

        final String query =
                "xquery version \"1.0\";\r\n" +
                        "import module namespace processor = \"http://processor\" at \"xmldb:exist://" + testHome.getName() + "/processor.xqm\";\r\n" +
                        "declare namespace db = \"http://docbook.org/ns/docbook\";\r\n" +
                        "let $q := \"/db:article\" return\r\n" +
                        "processor:process($q)";

        assertThrows(XMLDBException.class, () -> existEmbeddedServer.executeQuery(query));
    }

    /**
     * The original issue was caused by VariableReference inside util:eval
     * not calling XQueryContext#popNamespaceContext when a variable
     * reference could not be resolved, which led to the wrong
     * namespaces being present in the XQueryContext the next time
     * the same query was executed
     */
    @Test
    void evalWithMissingVariableReferenceShouldReportTheSameErrorEachTime() throws XMLDBException {
        final String testHomeName = "testEvalWithMissingVariableReferenceShouldReportTheSameErrorEachTime";
        final Collection testHome = createCollection(testHomeName);

        final String configModuleName = "config-test.xqm";
        final String configModule = "xquery version \"1.0\";\r\n" +
            "module namespace ct = \"http://config/test\";\r\n" +
            "declare variable $ct:var1 := request:get-parameter(\"var1\", ());";

        writeModule(testHome, configModuleName, configModule);

        final String testModuleName = "test.xqy";
        final String testModule = "import module namespace ct = \"http://config/test\" at \"xmldb:exist:///db/" + testHomeName + "/" + configModuleName + "\";\r\n" +
            "declare namespace x = \"http://x\";\r\n" +
            "declare function local:hello() {\r\n" +
            " (\r\n" +
            "<x:hello>hello</x:hello>,\r\n" +
            "util:eval(\"$ct:var1\")\r\n" +
            ")\r\n" +
            "};\r\n" +
            "local:hello()";

        writeModule(testHome, testModuleName, testModule);

        //run the 1st time
        try {
            executeModule(testHome, testModuleName);
        } catch(final XMLDBException e) {
            final Throwable cause = e.getCause();
            assertInstanceOf(XPathException.class, cause);
            assertEquals(ErrorCodes.XPDY0002, ((XPathException) cause).getErrorCode());
        }

        //run a 2nd time, error code should be the same!
        try {
            executeModule(testHome, testModuleName);
        } catch(final XMLDBException e) {
            final Throwable cause = e.getCause();
            assertInstanceOf(XPathException.class, cause);
            assertEquals(ErrorCodes.XPDY0002, ((XPathException)cause).getErrorCode());
        }
    }

    private Collection createCollection(String collectionName) throws XMLDBException {
        Collection collection = existEmbeddedServer.getRoot().getChildCollection(collectionName);
        if (collection == null) {
            CollectionManagementService cmService = existEmbeddedServer.getRoot().getService(CollectionManagementService.class);
            cmService.createCollection(collectionName);
        }

        collection = DatabaseManager.getCollection(XmldbURI.LOCAL_DB + "/" + collectionName, "admin", "");
        assertNotNull(collection);
        return collection;
    }

    @Test
    void evalAndSerialize() throws XMLDBException {
        final String query = """
                let $query := "<elem1>hello</elem1>"
                return
                util:eval-and-serialize($query, ())""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        final Resource r = result.getResource(0);
        assertEquals("<elem1>hello</elem1>", r.getContent());
    }

    @Test
    void evalAndSerializeDefaultOptions() throws XMLDBException {
        String query = """
                let $query := "<elem1>hello</elem1>"
                return
                util:eval-and-serialize($query, map { "method": "adaptive" })""";
        ResourceSet result = existEmbeddedServer.executeQuery(query);
        Resource r = result.getResource(0);
        assertEquals("<elem1>hello</elem1>", r.getContent());

        // test that XQuery Prolog output options override the default provided options
        query = """
                xquery version "3.1";
                declare namespace output = "http://www.w3.org/2010/xslt-xquery-serialization";
                declare option output:method "text";
                let $query := "<elem1>hello</elem1>"
                return
                util:eval-and-serialize($query, map { "method": "adaptive" })""";
        result = existEmbeddedServer.executeQuery(query);
        r = result.getResource(0);
        assertEquals("hello", r.getContent());
    }

    @Test
    void evalAndSerializeJson() throws XMLDBException {
        String query = """
                let $query := "<outer><elem1>hello</elem1></outer>"
                return
                util:eval-and-serialize($query, map { "method": "json" })""";
        ResourceSet result = existEmbeddedServer.executeQuery(query);
        Resource r = result.getResource(0);
        assertEquals("{\"elem1\":\"hello\"}", r.getContent());
    }

    @Test
    void evalAndSerializeAdaptive() throws XMLDBException {
        String query = """
                let $query := 'map { "key": "value"}'
                return
                util:eval-and-serialize($query, map { "method": "adaptive" })""";
        ResourceSet result = existEmbeddedServer.executeQuery(query);
        Resource r = result.getResource(0);
        assertEquals("map{\"key\":\"value\"}", r.getContent());
    }

    @Test
    void evalAndSerializeSubsequence() throws XMLDBException {
        final String query = """
                let $query := "for $i in (1 to 10) return <i>{$i}</i>"
                return
                util:eval-and-serialize($query, (), 1, 4)""";
        final ResourceSet result = existEmbeddedServer.executeQuery(query);
        final Resource r = result.getResource(0);
        assertEquals("<i>1</i><i>2</i><i>3</i><i>4</i>", r.getContent());
    }

    @Test
    void evalErrorInfo() {
        final String query = """
                let $query := "let $msg := 'some error message'
                let $code := xs:QName('some-error')
                return
                    fn:error($code, $msg)"
                return
                    util:eval($query, false(), (), false())""";
        try {
            existEmbeddedServer.executeQuery(query);

            fail("Expected XPathException");

        } catch (final XMLDBException e) {
            assertTrue(e.getMessage().contains("line 6"));
            assertTrue(e.getMessage().contains("column 5"));
        }
    }

    @Test
    void evalPassErrorInfo() {
        final String query = """
                let $query := "let $msg := 'some error message'
                let $code := xs:QName('some-error')
                return
                    fn:error($code, $msg)"
                return
                    util:eval($query, false(), (), true())""";
        try {
            existEmbeddedServer.executeQuery(query);

            fail("Expected XPathException");

        } catch (final XMLDBException e) {
            assertTrue(e.getMessage().contains("line 4"));
            assertTrue(e.getMessage().contains("column 5"));
        }
    }

    private void writeModule(Collection collection, String modulename, String module) throws XMLDBException {
        BinaryResource res = collection.createResource(modulename, BinaryResource.class);
        ((EXistResource) res).setMimeType("application/xquery");
        res.setContent(module.getBytes());
        collection.storeResource(res);
        collection.close();
    }

    private ResourceSet executeModule(final Collection collection, final String moduleName) throws XMLDBException {
        final EXistXPathQueryService service = collection.getService(EXistXPathQueryService.class);
        final XmldbURI moduleUri = ((EXistCollection)collection).getPathURI().append(moduleName);
        return service.executeStoredQuery(moduleUri.toString());
    }
}
