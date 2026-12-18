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

import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.value.Sequence;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Steps register an update listener with the query's context, which keeps them until the query ends. A function
 * item resets the function body after every call: the steps in it must not register a listener again after each
 * reset, or the context's list of listeners grows with the number of calls, and every registration copies the
 * whole list.
 */
class UpdateListenerCountTest {

    @RegisterExtension
    static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String DOC = "/db/update-listener-count.xml";
    private static final String INDEXED_COLLECTION = "/db/update-listener-count-indexed";

    private static final String FUNCTIONS =
            "declare function local:steps($d) { "
            + "  count($d/data/a/following-sibling::b) + count($d/data/b/preceding-sibling::a) "
            + "  + count($d/data/b/@n) + count($d//b/parent::data) "
            + "}; ";

    @BeforeAll
    static void storeDocument() throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            pool.getXQueryService().execute(broker,
                    "xmldb:store('/db', 'update-listener-count.xml', <data><a/><b n='1'/><a/><b n='2'/></data>)",
                    null);
            pool.getXQueryService().execute(broker, """
                    xmldb:store(xmldb:create-collection('/db/system/config/db', 'update-listener-count-indexed'),
                        'collection.xconf',
                        <collection xmlns="http://exist-db.org/collection-config/1.0">
                            <index><create qname="@n" type="xs:string"/></index>
                        </collection>),
                    xmldb:store(xmldb:create-collection('/db', 'update-listener-count-indexed'), 'data.xml',
                        <data><a n='2'/><b n='1'/><a n='1'/><b n='2'/></data>)""", null);
        }
    }

    /**
     * A step whose nodes an index lookup preloads (here a range index on {@code @n}) holds state a function item
     * call populates, which the call releases when it is finished; the release keeps the step's listener.
     */
    @Test
    void indexedStepsInFunctionItemCallsDoNotAddListeners() throws Exception {
        final String query = "let $f := function($d) { count($d//b[@n = '1']) + count($d//a[@n = '2']) } "
                + "return sum(for $i in 1 to %d return $f(collection('" + INDEXED_COLLECTION + "')))";
        assertListenersIndependentOfCalls(query);
    }

    @Test
    void namedFunctionItemCallsDoNotAddListeners() throws Exception {
        final String query = FUNCTIONS + "let $f := local:steps#1 return sum(for $i in 1 to %d return $f(doc('"
                + DOC + "')))";
        assertListenersIndependentOfCalls(query);
    }

    @Test
    void inlineFunctionCallsDoNotAddListeners() throws Exception {
        final String query = "let $f := function($d) { count($d/data/a/following-sibling::b) "
                + "+ count($d/data/b/@n) } return sum(for $i in 1 to %d return $f(doc('" + DOC + "')))";
        assertListenersIndependentOfCalls(query);
    }

    @Test
    void listenersAreRegisteredAgainAfterTheQueryEnds() throws Exception {
        final String query = FUNCTIONS + "let $f := local:steps#1 return sum(for $i in 1 to 3 return $f(doc('"
                + DOC + "')))";
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQuery xquery = pool.getXQueryService();
            final XQueryContext context = new XQueryContext(pool);
            final CompiledXQuery compiled = xquery.compile(broker, context, query);

            xquery.execute(broker, compiled, null, null, false);
            final int first = context.getUpdateListenerCount();
            assertTrue(first > 0, "the steps registered no update listener");

            // what the end of a query does: the context unsubscribes its listeners, which clears them in the steps
            context.reset();
            assertEquals(0, context.getUpdateListenerCount());

            // the same compiled query, run again, registers the steps' listeners with the context again
            xquery.execute(broker, compiled, null, null, false);
            assertEquals(first, context.getUpdateListenerCount());
            context.reset();
        }
    }

    private static void assertListenersIndependentOfCalls(final String queryTemplate) throws Exception {
        final int few = listenerCount(String.format(queryTemplate, 2));
        final int many = listenerCount(String.format(queryTemplate, 200));
        assertTrue(few > 0, "the steps registered no update listener");
        assertEquals(few, many, "update listeners registered after 2 calls and after 200 calls");
    }

    /**
     * Runs the query without resetting its context at the end, and counts the listeners registered with it.
     */
    private static int listenerCount(final String query) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQuery xquery = pool.getXQueryService();
            final XQueryContext context = new XQueryContext(pool);
            final CompiledXQuery compiled = xquery.compile(broker, context, query);
            try {
                final Sequence result = xquery.execute(broker, compiled, null, null, false);
                assertEquals(1, result.getItemCount());
                return context.getUpdateListenerCount();
            } finally {
                context.reset();
            }
        }
    }
}
