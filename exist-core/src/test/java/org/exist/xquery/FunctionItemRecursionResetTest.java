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

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import org.exist.EXistException;
import org.exist.dom.QName;
import org.exist.security.PermissionDeniedException;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.value.Sequence;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;

/**
 * A function item in a module global variable that calls itself through a dynamic call leaves no
 * evaluation state in the function body once the query has run.
 *
 * <p>The nested calls return deferred results, which run the body after the dynamic call that made
 * them has returned. If the function item is reset before that, the body fills its state again
 * afterwards, and the function is marked as reset, so the resets that follow (by the enclosing call
 * and at the end of the query) skip it. The state is then kept for as long as the compiled query
 * is: in the query pool, the nodes the body selected, per compiled query.</p>
 *
 * <p>The state checked is the result a predicate in the body caches
 * ({@link Predicate#getCachedResult()}, holding the selected nodes), which the predicate's reset
 * clears.</p>
 */
class FunctionItemRecursionResetTest {

    @RegisterExtension
    public static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String MODULE_NS = "http://exist-db.org/xquery/test/function-item-recursion";

    private static final String MODULE = """
            module namespace fir = "http://exist-db.org/xquery/test/function-item-recursion";
            declare variable $fir:f := fir:f#2;
            declare function fir:f($f as function(*), $n as xs:integer) as xs:integer {
                count(doc('/db/function-item-recursion.xml')//p[@n])
                    + (if ($n > 0) then $f($f, $n - 1) else 0)
            };
            """;

    private static final String QUERY = """
            import module namespace fir = "http://exist-db.org/xquery/test/function-item-recursion"
                at "xmldb:exist:///db/function-item-recursion.xqm";
            sum(for $i in 1 to 3 return $fir:f($fir:f, 2))
            """;

    private static DBBroker broker;

    @BeforeAll
    static void storeFixture() throws EXistException, PermissionDeniedException, XPathException {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
        pool.getXQueryService().execute(broker, "xmldb:store('/db', 'function-item-recursion.xml', "
                + "<test>{ for $i in 1 to 10 return <p n='{ $i }'/> }</test>), "
                + "xmldb:store('/db', 'function-item-recursion.xqm', \"" + MODULE.replace("\"", "\"\"")
                + "\", 'application/xquery')", null);
    }

    @AfterAll
    static void removeFixture() throws EXistException, PermissionDeniedException, XPathException {
        broker.getBrokerPool().getXQueryService().execute(broker,
                "xmldb:remove('/db', 'function-item-recursion.xml'), "
                + "xmldb:remove('/db', 'function-item-recursion.xqm')", null);
        broker.close();
        broker = null;
    }

    @Test
    void bodyStateIsClearedAfterTheQuery() throws Exception {
        final XQuery xquery = broker.getBrokerPool().getXQueryService();
        final XQueryContext context = new XQueryContext(broker.getBrokerPool());
        final CompiledXQuery compiled = xquery.compile(context, QUERY);
        final UserDefinedFunction function = ((ExternalModule) context.getModules(MODULE_NS)[0])
                .getFunction(new QName("f", MODULE_NS, "fir"), 2, context);

        final Sequence result = xquery.execute(broker, compiled, null);
        assertEquals("90", result.getStringValue());

        final List<Predicate> predicates = new ArrayList<>();
        function.getFunctionBody().accept(new DefaultExpressionVisitor() {
            @Override
            public void visitLocationStep(final LocationStep locationStep) {
                final Predicate[] stepPredicates = locationStep.getPredicates();
                if (stepPredicates != null) {
                    predicates.addAll(List.of(stepPredicates));
                }
                super.visitLocationStep(locationStep);
            }
        });
        assertFalse(predicates.isEmpty(), "the body has a predicate");

        for (final Predicate predicate : predicates) {
            assertNull(predicate.getCachedResult(), "result cached by predicate " + predicate);
        }
    }
}
