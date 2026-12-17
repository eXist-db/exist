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
import org.exist.xquery.value.Item;
import org.exist.xquery.value.Sequence;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Disabled;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import java.lang.ref.WeakReference;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.TimeUnit;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Once a query has run and its compiled form is back in the query pool, nothing the run produced may stay
 * reachable from it: the pool keeps the compiled expression tree for as long as it keeps the query, so
 * any result, node set or argument left in the tree is held for that long.
 *
 * <p>The check is generic: it keeps weak references to the result sequence and its first items, drops
 * every strong reference, collects, and expects the references to be cleared. It needs no knowledge of
 * which expression keeps what, so it also covers expressions added later.</p>
 */
class PooledQueryRetentionTest {

    @RegisterExtension
    static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    @BeforeAll
    static void storeDocument() throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            pool.getXQueryService().execute(broker, """
                    xmldb:store('/db', 'pooled-retention.xml',
                        <t>{ for $i in 1 to 10 return <p n='{ $i }'/> }</t>)
                    """, null);
        }
    }

    @AfterAll
    static void removeDocument() throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            pool.getXQueryService().execute(broker, "xmldb:remove('/db', 'pooled-retention.xml')", null);
        }
    }

    static Stream<String> queries() {
        return Stream.of(
                """
                doc('/db/pooled-retention.xml')//p[@n]
                """,
                """
                for $p in doc('/db/pooled-retention.xml')//p
                return $p/@n
                """,
                """
                let $f := function($d) { $d//p[@n] }
                return $f(doc('/db/pooled-retention.xml'))
                """,
                """
                map { 'a': doc('/db/pooled-retention.xml')//p[@n] }?a
                """,
                """
                for-each(1 to 3, function($i) { doc('/db/pooled-retention.xml')//p[@n = $i] })
                """,
                """
                fold-left(1 to 3, (), function($a, $i) { ($a, doc('/db/pooled-retention.xml')//p[@n = $i]) })
                """,
                """
                util:eval("doc('/db/pooled-retention.xml')//p[@n]", true())
                """);
    }

    /**
     * The shapes that leave their result behind on the pooled query until the function item call state
     * of #7154 is released: a function item that calls itself, and static recursion, tail or not.
     */
    static Stream<String> queriesPendingCallState() {
        return Stream.of(
                """
                let $f := function($f, $n) {
                    if ($n eq 0) then doc('/db/pooled-retention.xml')//p[@n] else $f($f, $n - 1)
                }
                return $f($f, 3)
                """,
                """
                declare function local:l($n, $s) {
                    if ($n eq 0) then $s else local:l($n - 1, $s)
                };
                local:l(3, doc('/db/pooled-retention.xml')//p[@n])
                """,
                """
                declare function local:l($n, $s) {
                    if ($n eq 0) then $s else (local:l($n - 1, $s), $s)
                };
                local:l(2, doc('/db/pooled-retention.xml')//p[@n])
                """);
    }

    @ParameterizedTest
    @MethodSource("queries")
    void resultIsNotReachableFromThePooledQuery(final String query) throws Exception {
        assertNothingRetained(query);
    }

    /**
     * Pending #7154: it releases the state these shapes leave on the expression tree. Remove this
     * annotation, and merge the two sources, once it is in.
     */
    @Disabled("Pending #7154: recursion keeps its result on the pooled query until call state is released")
    @ParameterizedTest
    @MethodSource("queriesPendingCallState")
    void resultOfRecursionIsNotReachableFromThePooledQuery(final String query) throws Exception {
        assertNothingRetained(query);
    }

    private static void assertNothingRetained(final String query) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final XQueryPool queryPool = pool.getXQueryPool();
        final XQuery xquery = pool.getXQueryService();
        final Source source = new StringSource(query);
        final List<WeakReference<Object>> references = new ArrayList<>();
        final int itemCount = run(pool, queryPool, xquery, source, references);
        assertTrue(itemCount > 0, "the query returns items");

        // collection is a request, not a promise: ask again, for up to five seconds, until the references are cleared
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        long retained;
        do {
            System.gc();
            Thread.sleep(100);
            retained = references.stream().filter(r -> r.get() != null).count();
        } while (retained > 0 && System.nanoTime() < deadline);
        assertEquals(0, retained, "references to the result still held by the pooled query: " + query);
    }

    private static int run(final BrokerPool pool, final XQueryPool queryPool, final XQuery xquery, final Source source,
            final List<WeakReference<Object>> references) throws Exception {
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQueryContext context = new XQueryContext(pool);
            final CompiledXQuery compiled = xquery.compile(context, source);
            final Sequence results = xquery.execute(broker, compiled, null);
            final int count = results.getItemCount();
            references.add(new WeakReference<>(results));
            for (int i = 0; i < Math.min(count, 5); i++) {
                final Item item = results.itemAt(i);
                references.add(new WeakReference<>(item));
            }
            context.runCleanupTasks();
            queryPool.returnCompiledXQuery(source, compiled);
            return count;
        }
    }
}
