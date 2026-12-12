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
import org.exist.source.StringSource;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.test.Util;
import org.exist.xquery.value.Sequence;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.IOException;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A recursive call (of a function item, or static tail recursion) returns a deferred call, which runs a copy of
 * the function, possibly after the call that returned it has released the state it populated (see
 * {@link CallScopedState}). What stays registered must not grow with the number of calls: if each run left its copy
 * of the function and its arguments registered, they would be kept until the context is reset, and a compiled
 * query that {@code util:eval} keeps for reuse is never reset.
 */
public class CallScopedStateReleaseTest {

    private static final String COLLECTION = "/db/call-scoped-state";
    private static final int EVALUATIONS = 100;

    /** At most this many expressions may stay registered, however many calls a query makes. */
    private static final int BOUND = 10;

    /** Calls a function item recursively: 2 + 1 + 0 = 3 per evaluation. */
    private static final String RECURSIVE_CODE = """
            declare function local:f($f as function(*), $n as xs:integer) as xs:integer {
                $n + (if ($n > 0) then $f($f, $n - 1) else 0)
            };
            let $f := local:f#2 return $f($f, 2)""";

    /** The same function, called statically: only the calls it makes of itself are dynamic. */
    private static final String STATIC_THEN_RECURSIVE_CODE = """
            declare function local:f($f as function(*), $n as xs:integer) as xs:integer {
                $n + (if ($n > 0) then $f($f, $n - 1) else 0)
            };
            local:f(local:f#2, 2)""";

    private static final String LIBRARY = """
            xquery version "3.1";
            module namespace lk = "http://exist-db.org/test/call-scoped-state";

            declare variable $lk:config := map { "apply": lk:apply#3 };

            declare variable $lk:inline := function($f, $i, $n) {
                count(doc('/db/call-scoped-state/d.xml')//p[@n][@k]) + $i
                    + (if ($n > 0) then $f($f, $i, $n - 1) else 0) - $i
            };

            declare function lk:apply($f, $i, $n) {
                count(doc('/db/call-scoped-state/d.xml')//p[@n]) + (if ($n > 0) then $f($f, $i, $n - 1) else 0)
            };
            """;

    /** 10 p elements with @n, 5 of them also with @k. */
    private static final String DOCUMENT =
            "<d>{ for $i in 1 to 10 return <p n='{$i}'>{ if ($i mod 2 = 0) then attribute k { $i } else () }</p> }</d>";

    @RegisterExtension
    public final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    @BeforeEach
    public void setUp() throws EXistException, PermissionDeniedException, XPathException {
        execute("xmldb:store(xmldb:create-collection('/db', 'call-scoped-state'), 'd.xml', " + DOCUMENT + ")");
        execute("xmldb:store('" + COLLECTION + "', 'lk.xqm', ``[" + LIBRARY + "]``, 'application/xquery')");
    }

    @Test
    void evalWithCacheReleasesRecursiveCallsOfAFunctionItem()
            throws EXistException, PermissionDeniedException, XPathException, IOException {
        assertEvalKeepsBoundedState(RECURSIVE_CODE, "util:eval($code, true())");
    }

    @Test
    void evalWithCacheReleasesRecursiveCallsOfAFunctionItemFromAStaticCall()
            throws EXistException, PermissionDeniedException, XPathException, IOException {
        assertEvalKeepsBoundedState(STATIC_THEN_RECURSIVE_CODE, "util:eval($code, true())");
    }

    @Test
    void evalAndSerializeReleasesRecursiveCallsOfAFunctionItem()
            throws EXistException, PermissionDeniedException, XPathException, IOException {
        assertEvalKeepsBoundedState(RECURSIVE_CODE, "xs:integer(util:eval-and-serialize($code, map { 'method': 'text' }))");
    }

    /**
     * Evaluates the recursive code many times from one query, and checks what the compiled code kept for reuse
     * still has registered: the context of kept code is never reset, so anything a call leaves registered stays.
     */
    private void assertEvalKeepsBoundedState(final String code, final String evaluation)
            throws EXistException, PermissionDeniedException, XPathException, IOException {
        final String main = "let $code := ``[" + code + "]``\n"
                + "return sum(for $i in 1 to " + EVALUATIONS + " return " + evaluation + ")";
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            for (int run = 0; run < 3; run++) {
                final int registered = Util.withCompiledQuery(broker, new StringSource(main), compiled -> {
                    final Sequence result = pool.getXQueryService().execute(broker, compiled, null);
                    assertEquals(3 * EVALUATIONS, result.itemAt(0).toJavaObject(Integer.class));
                    final StringSource source = new StringSource(code);
                    final CompiledXQuery kept = compiled.getContext().borrowEvalQuery(broker, source);
                    assertNotNull(kept);
                    try {
                        return kept.getContext().markCallScopedState();
                    } finally {
                        compiled.getContext().returnEvalQuery(source, kept);
                    }
                });
                assertTrue(registered <= BOUND, "kept eval code has " + registered + " registered after run " + run
                        + " of " + EVALUATIONS + " evaluations");
            }
        }
    }

    /**
     * Function items held in module variables and called recursively, many times from a query that is borrowed
     * from and returned to the XQuery pool: what the calls register does not grow with the number of calls, and
     * resetting the query releases all of it.
     */
    @Test
    void recursiveCallsOfFunctionItemsInModuleVariables()
            throws EXistException, PermissionDeniedException, XPathException, IOException {
        final int fewCalls = registeredAfter(moduleQuery(5), expectedModuleQueryResult(5));
        final int manyCalls = registeredAfter(moduleQuery(200), expectedModuleQueryResult(200));
        assertEquals(fewCalls, manyCalls, "registered state grows with the number of calls");
        assertTrue(manyCalls <= BOUND, manyCalls + " registered");

        final String main = moduleQuery(20);
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            for (int run = 0; run < 20; run++) {
                final int registered = Util.withCompiledQuery(broker, new StringSource(main), compiled -> {
                    final Sequence result = pool.getXQueryService().execute(broker, compiled, null);
                    assertEquals(expectedModuleQueryResult(20), result.itemAt(0).toJavaObject(Integer.class));
                    return compiled.getContext().markCallScopedState();
                });
                assertEquals(0, registered, "registered state after run " + run);
            }
        }
    }

    /**
     * A statically called function that calls itself in tail position: each run of it is deferred and run by the
     * trampoline of the enclosing call, through a copy of the function, which keeps nothing registered.
     */
    @Test
    void staticTailRecursion() throws EXistException, PermissionDeniedException, XPathException {
        final int fewCalls = registeredAfter(staticTailRecursionQuery(5), 5 * 10);
        final int manyCalls = registeredAfter(staticTailRecursionQuery(1000), 1000 * 10);
        assertEquals(fewCalls, manyCalls, "registered state grows with the number of calls");
        assertTrue(manyCalls <= BOUND, manyCalls + " registered");
    }

    private static String staticTailRecursionQuery(final int calls) {
        return """
                declare function local:count($n as xs:integer, $total as xs:integer) as xs:integer {
                    if ($n eq 0) then $total
                    else local:count($n - 1, $total + count(doc('/db/call-scoped-state/d.xml')//p[@n]))
                };
                local:count(%d, 0)""".formatted(calls);
    }

    /**
     * Runs a query without resetting its context, so what the calls left registered is still there.
     */
    private int registeredAfter(final String query, final int expected)
            throws EXistException, PermissionDeniedException, XPathException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQuery xquery = pool.getXQueryService();
            final XQueryContext context = new XQueryContext(pool);
            final CompiledXQuery compiled = xquery.compile(context, query);
            try {
                final Sequence result = xquery.execute(broker, compiled, null, false);
                assertEquals(expected, result.itemAt(0).toJavaObject(Integer.class));
                return context.markCallScopedState();
            } finally {
                context.reset();
                assertEquals(0, context.markCallScopedState());
            }
        }
    }

    private static String moduleQuery(final int calls) {
        return """
                import module namespace lk = "http://exist-db.org/test/call-scoped-state"
                    at "xmldb:exist:///db/call-scoped-state/lk.xqm";
                sum((
                    for $i in 1 to %1$d return $lk:config?apply($lk:config?apply, $i, 2),
                    for $i in 1 to %1$d return $lk:inline($lk:inline, $i, 2)
                ))""".formatted(calls);
    }

    /** Each call counts 3 times: lk:apply 10 p elements, the inline function 5. */
    private static int expectedModuleQueryResult(final int calls) {
        return calls * 3 * (10 + 5);
    }

    private Sequence execute(final String query) throws EXistException, PermissionDeniedException, XPathException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            return pool.getXQueryService().execute(broker, query, null);
        }
    }
}
