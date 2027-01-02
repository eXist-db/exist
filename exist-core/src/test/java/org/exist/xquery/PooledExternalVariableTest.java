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

import org.exist.source.Source;
import org.exist.source.StringSource;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.storage.XQueryPool;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.value.Sequence;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A query from the {@link XQueryPool} must fall back to the default of an external variable, or report that it has no
 * value, whether or not the run that compiled it had bound the variable (#7141). Its predicates must follow the value
 * of each run, not the one the query was compiled with (#7250).
 */
class PooledExternalVariableTest {

    @RegisterExtension
    static final ExistEmbeddedServer server = new ExistEmbeddedServer(true, true);

    private static final String MODULE_NS = "http://exist-db.org/test/pooled-external-variable";

    @TempDir
    Path moduleDir;

    @Test
    void defaultIsUsedAfterCompilingBound() throws Exception {
        final String query = "declare variable $x as xs:string external := 'default'; $x";
        assertEquals("first", run(query, "x", "first"));
        assertEquals("default", run(query, "x", null));
        assertEquals("third", run(query, "x", "third"));
    }

    @Test
    void defaultIsUsedAfterCompilingUnbound() throws Exception {
        final String query = "declare variable $x as xs:string external := 'default'; string($x)";
        assertEquals("default", run(query, "x", null));
        assertEquals("second", run(query, "x", "second"));
        assertEquals("default", run(query, "x", null));
    }

    @Test
    void missingValueIsReportedAfterCompilingBound() throws Exception {
        final String query = "declare variable $x as xs:string external; $x";
        assertEquals("first", run(query, "x", "first"));
        final XPathException e = assertThrows(XPathException.class, () -> run(query, "x", null));
        assertEquals(ErrorCodes.XPDY0002, e.getErrorCode());
        assertEquals("third", run(query, "x", "third"));
    }

    @Test
    void defaultOfModuleVariableIsUsedAfterCompilingBound() throws Exception {
        final String query = importModule("with-default.xqm",
                "declare variable $m:x as xs:string external := 'default';");
        assertEquals("first", run(query, "m:x", "first"));
        assertEquals("default", run(query, "m:x", null));
        assertEquals("third", run(query, "m:x", "third"));
    }

    @Test
    void missingValueOfModuleVariableIsReportedAfterCompilingBound() throws Exception {
        final String query = importModule("without-default.xqm",
                "declare variable $m:x as xs:string external;");
        assertEquals("first", run(query, "m:x", "first"));
        final XPathException e = assertThrows(XPathException.class, () -> run(query, "m:x", null));
        assertEquals(ErrorCodes.XPDY0002, e.getErrorCode());
        assertEquals("third", run(query, "m:x", "third"));
    }

    @Test
    void predicateFollowsTheValueAfterCompilingWithNumber() throws Exception {
        final String query = "declare variable $x external := true(); string-join((10, 20, 30)[$x], ' ')";
        assertEquals("20", run(query, "x", 2));
        assertEquals("10 20 30", run(query, "x", "a"));
        assertEquals("", run(query, "x", false));
        assertEquals("10 20 30", run(query, "x", null));
        assertEquals("30", run(query, "x", 3));
    }

    @Test
    void predicateFollowsTheValueAfterCompilingWithString() throws Exception {
        final String query = "declare variable $x external; string-join((10, 20, 30)[$x], ' ')";
        assertEquals("10 20 30", run(query, "x", "a"));
        assertEquals("20", run(query, "x", 2));
        assertEquals("10 20 30", run(query, "x", true));
    }

    @Test
    void predicateOfStepFollowsTheValue() throws Exception {
        final String doc = storeDocument("number.xml");
        final String query = "declare variable $x external; string-join(" + doc + "//a[$x]/string(), ' ')";
        assertEquals("1 3", run(query, "x", 1));
        assertEquals("1 2 3 4", run(query, "x", "a"));
        assertEquals("2 4", run(query, "x", 2));
    }

    @ParameterizedTest
    @ValueSource(strings = {"//a[$x]", "//(a)[$x]", "//a/self::a[$x]"})
    void predicateFollowsTheValueAfterCompilingWithNodes(final String path) throws Exception {
        final String doc = storeDocument("nodes.xml");
        final String query = "declare variable $x external; string-join(" + doc + path + "/string(), ' ')";
        // not asserted: a predicate does not take nodes from elsewhere in the document as true, pooled or not (#7178)
        run(query, "x", evaluate(doc + "//b[1]"));
        assertEquals("1 2 3 4", run(query, "x", "a"));
        assertEquals("", run(query, "x", false));
        assertEquals("1 2 3 4", run(query, "x", evaluate("(" + doc + "//b[1], 'a')")));
    }

    @Test
    void nodesAreTrueForAtomicValuesAndInAnd() throws Exception {
        final String doc = storeDocument("true.xml");
        final Sequence nodes = evaluate(doc + "//b[1]");
        assertEquals("1 2", run("declare variable $x external; string-join((1, 2)[$x], ' ')", "x", nodes));
        assertEquals("1 2 4", run("declare variable $x external; string-join(" + doc
                + "//a[$x and . != '3']/string(), ' ')", "x", nodes));
    }

    @Test
    void predicateOnNodesInMemoryFollowsTheValueAfterCompilingWithBoolean() throws Exception {
        final String doc = storeDocument("in-memory.xml");
        final String query = "declare variable $x external; string-join((<i>1</i>, <i>2</i>)[$x], ' ')";
        assertEquals("1 2", run(query, "x", true));
        assertEquals("1 2", run(query, "x", evaluate(doc + "//b[1]")));
        assertEquals("2", run(query, "x", 2));
    }

    @ParameterizedTest
    @ValueSource(strings = {"$x", "(($x))", "$x[1]", "(1 ! $x)", "(if (true()) then $x else false())",
            "(if (false()) then false() else $x)"})
    void operandOfAndIsNotAPositionAfterCompilingWithBoolean(final String operand) throws Exception {
        final String doc = storeDocument("and.xml");
        final String query = "declare variable $x external; string-join(" + doc + "//a[" + operand
                + " and . != '3']/string(), ' ')";
        assertEquals("1 2 4", run(query, "x", true));
        assertEquals("1 2 4", run(query, "x", 2));
    }

    @ParameterizedTest
    @ValueSource(strings = {"$x", "(($x))"})
    void indexDoesNotPreSelectBeforeAPositionAfterCompilingWithBoolean(final String predicate) throws Exception {
        evaluate("""
                xmldb:create-collection('/db/system/config/db', 'pooled'),
                xmldb:store('/db/system/config/db/pooled', 'collection.xconf',
                    <collection xmlns="http://exist-db.org/collection-config/1.0">
                        <index xmlns:xs="http://www.w3.org/2001/XMLSchema"><create qname="a" type="xs:string"/></index>
                    </collection>),
                xmldb:create-collection('/db', 'pooled'),
                xmldb:store('/db/pooled', 'index.xml', <r><a>1</a><a>2</a></r>)""");
        final String query = "declare variable $x external; string-join(collection('/db/pooled')//a[" + predicate
                + "][. = '2'], ' ')";
        assertEquals("2", run(query, "x", true));
        assertEquals("2", run(query, "x", 2));
        assertEquals("", run(query, "x", 1));
    }

    private static String storeDocument(final String name) throws Exception {
        final String path = evaluate("xmldb:store('/db', '" + name
                + "', <r><b><a>1</a><a>2</a></b><b><a>3</a><a>4</a></b></r>)").getStringValue();
        return "doc('" + path + "')";
    }

    private static Sequence evaluate(final String query) throws Exception {
        final BrokerPool pool = server.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            return pool.getXQueryService().execute(broker, query, null);
        }
    }

    private String importModule(final String name, final String declaration) throws Exception {
        final Path module = moduleDir.resolve(name);
        Files.writeString(module, "module namespace m = '" + MODULE_NS + "'; " + declaration
                + " declare function m:x() { $m:x };");
        return "import module namespace m = '" + MODULE_NS + "' at '" + module.toUri() + "'; m:x()";
    }

    /** As the REST server does: borrow or create the query, bind the variable, compile if needed, run, return. */
    private static String run(final String query, final String name, @Nullable final Object value) throws Exception {
        final BrokerPool pool = server.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final Source source = new StringSource(query);
            final XQueryPool xqueryPool = pool.getXQueryPool();
            final XQuery xquery = pool.getXQueryService();
            CompiledXQuery compiled = xqueryPool.borrowCompiledXQuery(broker, source);
            final XQueryContext context = (compiled == null) ? new XQueryContext(pool) : compiled.getContext();
            context.declareNamespace("m", MODULE_NS);
            if (value != null) {
                context.declareVariable(name, value);
            }
            if (compiled == null) {
                compiled = xquery.compile(context, source);
            }
            try {
                return xquery.execute(broker, compiled, null).getStringValue();
            } finally {
                context.runCleanupTasks();
                xqueryPool.returnCompiledXQuery(source, compiled);
            }
        }
    }
}
