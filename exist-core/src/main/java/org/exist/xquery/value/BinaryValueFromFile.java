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

import org.exist.xquery.Expression;
import org.exist.xquery.XPathException;

import java.io.InputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.InvalidMarkException;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.util.Optional;
import java.util.function.BiConsumer;

/**
 * Representation of an XSD binary value e.g. (xs:base64Binary or xs:hexBinary)
 * whose source is backed by a File
 *
 * @author <a href="mailto:adam@existsolutions.com">Adam Retter</a>
 */
public class BinaryValueFromFile extends BinaryValue {

    private final Path file;
    private final RandomAccessFile fileHandle;
    private final FileChannel channel;
    private final long size;
    private final Optional<BiConsumer<Boolean, Path>> closeListener;

    // Number of outstanding references. Starts at 1 (the value itself); incremented when the value is
    // lent to something that closes what it is given, and decremented by each close(). The underlying
    // channel is released only once it reaches zero, mirroring the reference counting in
    // AbstractFilterInputStreamCache (used by BinaryValueFromInputStream). Without this, xmldb:store
    // closing the resource it was lent would close the caller's value -- see XMLDBStore.
    private int sharedReferences = 1;

    protected BinaryValueFromFile(final BinaryValueManager manager, final BinaryValueType binaryValueType, final Path file, final Optional<BiConsumer<Boolean, Path>> closeListener) throws XPathException {
        this(null, manager, binaryValueType, file, closeListener);
    }

    protected BinaryValueFromFile(final Expression expression, final BinaryValueManager manager, final BinaryValueType binaryValueType, final Path file, final Optional<BiConsumer<Boolean, Path>> closeListener) throws XPathException {
        super(expression, manager, binaryValueType);
        try {
            this.file = file;
            this.fileHandle = new RandomAccessFile(file.toFile(), "r");
            this.channel = fileHandle.getChannel();
            this.size = channel.size();
            this.closeListener = closeListener;
        } catch (final IOException ioe) {
            throw new XPathException(getExpression(), ioe);
        }
    }

    public static BinaryValueFromFile getInstance(final BinaryValueManager manager, final BinaryValueType binaryValueType, final Path file) throws XPathException {
        return getInstance(manager, binaryValueType, file, (Expression) null);
    }

    public static BinaryValueFromFile getInstance(final BinaryValueManager manager, final BinaryValueType binaryValueType, final Path file, final Expression expression) throws XPathException {
        final BinaryValueFromFile binaryFile = new BinaryValueFromFile(expression, manager, binaryValueType, file, Optional.empty());
        manager.registerBinaryValueInstance(binaryFile);
        return binaryFile;
    }

    public static BinaryValueFromFile getInstance(final BinaryValueManager manager, final BinaryValueType binaryValueType, final Path file, final BiConsumer<Boolean, Path> closeListener) throws XPathException {
        return getInstance(manager, binaryValueType, file, closeListener, null);
    }

    public static BinaryValueFromFile getInstance(final BinaryValueManager manager, final BinaryValueType binaryValueType, final Path file, final BiConsumer<Boolean, Path> closeListener, final Expression expression) throws XPathException {
        final BinaryValueFromFile binaryFile = new BinaryValueFromFile(expression, manager, binaryValueType, file, Optional.of(closeListener));
        manager.registerBinaryValueInstance(binaryFile);
        return binaryFile;
    }

    @Override
    public BinaryValue convertTo(final BinaryValueType binaryValueType) throws XPathException {
        final BinaryValueFromFile binaryFile = new BinaryValueFromFile(getExpression(), getManager(), binaryValueType, file, Optional.empty());
        getManager().registerBinaryValueInstance(binaryFile);
        return binaryFile;
    }

    @Override
    public void streamBinaryTo(final OutputStream os) throws IOException {
        if (!channel.isOpen()) {
            throw new IOException("Underlying channel has been closed");
        }

        final byte[] data = new byte[READ_BUFFER_SIZE];
        long position = 0;
        int read;
        while ((read = read(position, data, 0, data.length)) > 0) {
            os.write(data, 0, read);
            position += read;
        }
        os.flush();
    }

    @Override
    public boolean isClosed() {
        return !channel.isOpen();
    }

    @Override
    public void close() throws IOException {
        sharedReferences--;
        if (sharedReferences > 0 || !channel.isOpen()) {
            // still referenced (e.g. shared out of an enclosed expression), or already released
            return;
        }
        boolean closed = false;
        try {
            channel.close();
            fileHandle.close();
            closed = true;
        } finally {
            final boolean finalClosed = closed;
            closeListener.ifPresent(cl -> cl.accept(finalClosed, file));
        }
    }

    @Override
    public InputStream getInputStream() {
        return new ChannelInputStream();
    }

    /**
     * Reads up to {@code length} bytes of the file, starting at {@code position}, into {@code dst}.
     * Does not move any position: concurrent streams over the same value do not interfere.
     *
     * <p>It reads through the channel and does not map the file: a mapping outlives {@code close()} until the
     * buffer has been collected, and Windows does not delete a mapped file (#7162).</p>
     *
     * @return the number of bytes read, or -1 when {@code position} is at or past the end of the file
     */
    private int read(final long position, final byte[] dst, final int offset, final int length) throws IOException {
        if (position >= size) {
            return -1;
        }
        final ByteBuffer target = ByteBuffer.wrap(dst, offset, (int) Math.min(length, size - position));
        int count = 0;
        while (target.hasRemaining()) {
            final int read = channel.read(target, position + count);
            if (read < 0) {
                break;
            }
            count += read;
        }
        // the file ended before the size it had when it was opened
        if (count == 0 && length > 0) {
            return -1;
        }
        return count;
    }

    @Override
    public Object toJavaObject() throws XPathException {
        return file;
    }

    @Override
    public void incrementSharedReferences() {
        sharedReferences++;
    }

    /**
     * A stream over the whole file, from the start, with its own position. It reads through
     * {@link BinaryValueFromFile#read(long, byte[], int, int)} in chunks, so single-byte reads are cheap
     * however the file is read.
     */
    private final class ChannelInputStream extends InputStream {

        private static final int CHUNK_SIZE = 64 * 1024;

        private long position = 0;
        private long markedPosition = -1;
        private boolean closed = false;

        // the bytes [chunkStart, chunkStart + chunkLength) of the file
        private byte[] chunk;
        private long chunkStart = 0;
        private int chunkLength = 0;

        @Override
        public int available() {
            return closed ? 0 : (int) Math.min(Integer.MAX_VALUE, size - position);
        }

        @Override
        public int read() throws IOException {
            checkNotClosed();
            if (position >= size) {
                return -1;
            }
            if (position < chunkStart || position >= chunkStart + chunkLength) {
                fillChunk();
                if (chunkLength == 0) {
                    // the file became shorter than it was when it was opened
                    return -1;
                }
            }
            return chunk[(int) (position++ - chunkStart)] & 0xFF;
        }

        @Override
        public int read(final byte[] b, final int off, final int len) throws IOException {
            checkNotClosed();
            if (position >= size) {
                return -1;
            }
            final int count = BinaryValueFromFile.this.read(position, b, off, (int) Math.min(len, size - position));
            if (count > 0) {
                position += count;
            }
            return count;
        }

        private void fillChunk() throws IOException {
            if (chunk == null) {
                chunk = new byte[CHUNK_SIZE];
            }
            chunkStart = position;
            chunkLength = Math.max(0, BinaryValueFromFile.this.read(position, chunk, 0, CHUNK_SIZE));
        }

        @Override
        public boolean markSupported() {
            return true;
        }

        @Override
        public synchronized void mark(final int readLimit) {
            markedPosition = position;
        }

        @Override
        public synchronized void reset() {
            if (markedPosition < 0) {
                throw new InvalidMarkException();
            }
            position = markedPosition;
        }

        @Override
        public long skip(final long n) throws IOException {
            if (n <= 0) {
                // InputStream#skip: nothing is skipped for a count that is not positive
                return 0;
            }
            final long skipped = Math.min(n, size - position);
            position += skipped;
            return skipped;
        }

        @Override
        public void close() throws IOException {
            checkNotClosed();
            closed = true;
            chunk = null;
        }

        private void checkNotClosed() throws IOException {
            if (closed) {
                throw new IOException("The stream was previously closed");
            }
        }
    }
}
