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
package org.exist.util.io;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Random;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * The temporary file of a stream cache is gone once the cache has been invalidated, for each cache a
 * configuration can name.
 *
 * <p>The cache that used to map its file left it behind on Windows, which does not delete a mapped file,
 * at least 64 MB for each cache (#7163). This is an integration test because the integration build is the
 * one that runs on Windows.</p>
 */
@SuppressWarnings("PMD.ClassNamingConventions") // Failsafe *IT suffix; not a JUnit *Test class
class MemoryMappedFileFilterInputStreamCacheIT {

    @FunctionalInterface
    private interface CacheFactory {
        AbstractFilterInputStreamCache create(InputStream src) throws IOException;
    }

    @SuppressWarnings("deprecation")
    static Stream<Arguments> caches() {
        return Stream.of(
                Arguments.of("FileFilterInputStreamCache",
                        (CacheFactory) src -> new FileFilterInputStreamCache(src)),
                Arguments.of("MemoryMappedFileFilterInputStreamCache",
                        (CacheFactory) src -> new MemoryMappedFileFilterInputStreamCache(src)));
    }

    private static FilterInputStreamCache write(final AbstractFilterInputStreamCache cache, final byte[] data)
            throws IOException {
        cache.write(data, 0, data.length);
        return cache;
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("caches")
    void theTemporaryFileIsGoneAfterInvalidate(final String name, final CacheFactory factory) throws Exception {
        final byte[] data = new byte[100_000];
        new Random(11).nextBytes(data);

        final AbstractFilterInputStreamCache cache = factory.create(new ByteArrayInputStream(new byte[0]));
        final Path file = ((FileFilterInputStreamCache) cache).getFilePath();
        write(cache, data);

        // what was written reads back, from the start and from the middle
        assertEquals(data.length, cache.getLength());
        final byte[] all = new byte[data.length];
        cache.copyTo(0, all, 0, all.length);
        assertArrayEquals(data, all);
        assertEquals(data[50_000], cache.get(50_000));

        cache.invalidate();

        assertFalse(Files.exists(file), "the temporary file of " + name + " is gone after invalidate()");
    }
}
