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
package org.exist.xquery.modules.file;

import org.exist.source.StringSource;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.xquery.CompiledXQuery;
import org.exist.xquery.XQuery;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.value.Sequence;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * A file that a query has read with {@code file:read-binary} can be deleted once that query has finished.
 *
 * <p>The value used to map the file into memory, and Windows does not delete a mapped file until the
 * mapping has been collected, so {@code file:delete} returned {@code false} with no error, and deleting
 * the file from Java failed, for as long as that took. On Linux and macOS this passes either way; the
 * test is the guard for Windows.</p>
 *
 * @see <a href="https://github.com/eXist-db/exist/issues/7162">#7162</a>
 */
class ReadBinaryThenDeleteTest {

    @RegisterExtension
    static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    @TempDir
    Path dir;

    private Path newFile() throws Exception {
        final byte[] content = new byte[64 * 1024];
        new Random(3).nextBytes(content);
        return Files.write(dir.resolve("read-then-delete.bin"), content);
    }

    /** Runs the query, then the cleanup tasks that close what it opened, as the end of a request does. */
    private Sequence run(final String query) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        final XQuery xquery = pool.getXQueryService();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQueryContext context = new XQueryContext(pool);
            final CompiledXQuery compiled = xquery.compile(context, new StringSource(query));
            try {
                return xquery.execute(broker, compiled, null);
            } finally {
                context.runCleanupTasks();
            }
        }
    }

    private void readBinary(final Path file) throws Exception {
        final Sequence result = run("""
                import module namespace file = "http://exist-db.org/xquery/file";
                file:read-binary('%s')
                """.formatted(file.toAbsolutePath()));
        assertEquals(1, result.getItemCount());
    }

    @Test
    void theFileCanBeDeletedByTheNextQuery() throws Exception {
        final Path file = newFile();
        readBinary(file);

        final Sequence deleted = run("""
                import module namespace file = "http://exist-db.org/xquery/file";
                file:delete('%s')
                """.formatted(file.toAbsolutePath()));
        assertTrue(deleted.itemAt(0).toJavaObject(Boolean.class), "file:delete");
        assertFalse(Files.exists(file));
    }

    @Test
    void theFileCanBeDeletedFromJava() throws Exception {
        final Path file = newFile();
        readBinary(file);

        assertDoesNotThrow(() -> Files.delete(file));
    }
}
