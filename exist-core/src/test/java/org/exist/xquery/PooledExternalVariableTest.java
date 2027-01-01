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
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * A query from the {@link XQueryPool} must fall back to the default of an external variable, or report that it has no
 * value, whether or not the run that compiled it had bound the variable (#7141).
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

    private String importModule(final String name, final String declaration) throws Exception {
        final Path module = moduleDir.resolve(name);
        Files.writeString(module, "module namespace m = '" + MODULE_NS + "'; " + declaration
                + " declare function m:x() { $m:x };");
        return "import module namespace m = '" + MODULE_NS + "' at '" + module.toUri() + "'; m:x()";
    }

    /** As the REST server does: borrow or create the query, bind the variable, compile if needed, run, return. */
    private static String run(final String query, final String name, @Nullable final String value) throws Exception {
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
