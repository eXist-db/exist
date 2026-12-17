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
package org.exist.xquery.value;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.Random;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * What a file-backed binary value gives to its readers: the bytes of the file through
 * {@code streamBinaryTo} and through {@code getInputStream}, in one read or in many, across the chunk
 * boundaries of the stream, with {@code skip}, {@code mark} and {@code reset}, and independently of any
 * other stream over the same value.
 */
class BinaryValueFromFileStreamTest {

    // larger than the chunk the stream reads in, and not a multiple of it
    private static final int LENGTH = 200_000;

    private Path file;
    private byte[] content;
    private BinaryValue value;

    @BeforeEach
    void open() throws Exception {
        file = Files.createTempFile("bvff-stream", ".bin");
        content = new byte[LENGTH];
        final Random random = new Random(7);
        for (int i = 0; i < LENGTH; i++) {
            content[i] = (byte) random.nextInt(256);
        }
        Files.write(file, content);
        value = open(file);
    }

    private static BinaryValue open(final Path file) throws Exception {
        return BinaryValueFromFile.getInstance(new MockBinaryValueManager(), new Base64BinaryValueType(), file);
    }

    @AfterEach
    void close() throws Exception {
        value.close();
        Files.deleteIfExists(file);
    }

    @Test
    void streamBinaryToWritesTheWholeFile() throws Exception {
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        value.streamBinaryTo(out);
        assertArrayEquals(content, out.toByteArray());
    }

    @Test
    void streamBinaryToCanBeRepeated() throws Exception {
        for (int i = 0; i < 2; i++) {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            value.streamBinaryTo(out);
            assertArrayEquals(content, out.toByteArray());
        }
    }

    @Test
    void readsTheWholeFileInOneRead() throws Exception {
        try (final InputStream in = value.getInputStream()) {
            assertEquals(LENGTH, in.available());
            final byte[] all = new byte[LENGTH];
            assertEquals(LENGTH, in.read(all));
            assertArrayEquals(content, all);
            assertEquals(-1, in.read());
            assertEquals(-1, in.read(new byte[1]));
        }
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 7, 4096, 65_535, 65_536, 65_537, 150_000})
    void readsInPiecesOfEverySize(final int piece) throws Exception {
        try (final InputStream in = value.getInputStream()) {
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            final byte[] part = new byte[piece];
            int read;
            while ((read = in.read(part)) != -1) {
                out.write(part, 0, read);
            }
            assertArrayEquals(content, out.toByteArray());
        }
    }

    @Test
    void readsSingleBytesAcrossTheChunkBoundaries() throws Exception {
        try (final InputStream in = value.getInputStream()) {
            for (int i = 0; i < LENGTH; i++) {
                assertEquals(content[i] & 0xFF, in.read(), "byte " + i);
            }
            assertEquals(-1, in.read());
            assertEquals(0, in.available());
        }
    }

    @Test
    void skipMovesForwardAndStopsAtTheEnd() throws Exception {
        try (final InputStream in = value.getInputStream()) {
            assertEquals(70_000, in.skip(70_000));
            assertEquals(content[70_000] & 0xFF, in.read());
            assertEquals(LENGTH - 70_001, in.available());
            assertEquals(LENGTH - 70_001, in.skip(1_000_000));
            assertEquals(-1, in.read());
        }
    }

    @Test
    void skippingZeroOrANegativeCountSkipsNothing() throws Exception {
        try (final InputStream in = value.getInputStream()) {
            assertEquals(100, in.skip(100));
            assertEquals(0, in.skip(0));
            assertEquals(0, in.skip(-5));
            assertEquals(content[100] & 0xFF, in.read());
        }
    }

    @Test
    void resetReturnsToTheMark() throws Exception {
        try (final InputStream in = value.getInputStream()) {
            assertEquals(100_000, in.skip(100_000));
            in.mark(0);
            final byte[] first = new byte[5_000];
            assertEquals(5_000, in.read(first));
            in.reset();
            final byte[] second = new byte[5_000];
            assertEquals(5_000, in.read(second));
            assertArrayEquals(first, second);
        }
    }

    @Test
    void streamsOverTheSameValueAreIndependent() throws Exception {
        try (final InputStream a = value.getInputStream(); final InputStream b = value.getInputStream()) {
            assertEquals(content[0] & 0xFF, a.read());
            assertEquals(40_000, b.skip(40_000));
            assertEquals(content[1] & 0xFF, a.read());
            assertEquals(content[40_000] & 0xFF, b.read());
        }
    }

    @Test
    void aClosedStreamCannotBeReadOrClosedAgain() throws Exception {
        final InputStream in = value.getInputStream();
        in.close();
        assertThrows(IOException.class, in::read);
        assertThrows(IOException.class, () -> in.read(new byte[1]));
        assertThrows(IOException.class, in::close);
    }

    @Test
    void anEmptyFileHasNoBytes() throws Exception {
        final Path empty = Files.createTempFile("bvff-empty", ".bin");
        try {
            final BinaryValue emptyValue = open(empty);
            final ByteArrayOutputStream out = new ByteArrayOutputStream();
            emptyValue.streamBinaryTo(out);
            assertEquals(0, out.size());
            try (final InputStream in = emptyValue.getInputStream()) {
                assertEquals(0, in.available());
                assertEquals(-1, in.read());
            }
            emptyValue.close();
        } finally {
            Files.deleteIfExists(empty);
        }
    }

    /**
     * {@code InputStream.read()} returns the byte as a value from 0 to 255, and -1 only at the end. A byte
     * above 127 must not come back negative: it would read as the end of the stream.
     */
    @Test
    void singleByteReadsAreUnsigned() throws Exception {
        final Path all = Files.createTempFile("bvff-bytes", ".bin");
        try {
            final byte[] bytes = new byte[256 * 3];
            for (int i = 0; i < bytes.length; i++) {
                bytes[i] = (byte) i;
            }
            Files.write(all, bytes);
            final BinaryValue allBytes = open(all);
            try (final InputStream in = allBytes.getInputStream()) {
                for (int i = 0; i < bytes.length; i++) {
                    assertEquals(i & 0xFF, in.read(), "byte " + i);
                }
                assertEquals(-1, in.read());
            }
            allBytes.close();
        } finally {
            Files.deleteIfExists(all);
        }
    }

    /**
     * The stream reads the file through the value's channel, so it stops with the value: closing the value
     * ends the streams that were taken from it.
     */
    @Test
    void aStreamOfAClosedValueCannotBeRead() throws Exception {
        final InputStream in = value.getInputStream();
        value.close();
        assertThrows(IOException.class, () -> in.read(new byte[16]));
    }

    /**
     * The stream knows the size the file had when it was opened. If the file has become shorter by the time a
     * read reaches the missing part, that is the end of the data, not a byte left over from an earlier read.
     */
    @Test
    void aFileThatBecameShorterEndsTheData() throws Exception {
        try (final InputStream in = value.getInputStream()) {
            assertEquals(content[0] & 0xFF, in.read());
            try (final FileChannel channel = FileChannel.open(file, StandardOpenOption.WRITE)) {
                channel.truncate(100);
            }
            assertEquals(150_000, in.skip(150_000));
            assertEquals(-1, in.read());
            assertEquals(-1, in.read(new byte[16]));
        }
    }
}
