/*
 * Copyright (c) 2012, Adam Retter
 * All rights reserved.
 *
 * Redistribution and use in source and binary forms, with or without
 * modification, are permitted provided that the following conditions are met:
 *     * Redistributions of source code must retain the above copyright
 *       notice, this list of conditions and the following disclaimer.
 *     * Redistributions in binary form must reproduce the above copyright
 *       notice, this list of conditions and the following disclaimer in the
 *       documentation and/or other materials provided with the distribution.
 *     * Neither the name of Adam Retter Consulting nor the
 *       names of its contributors may be used to endorse or promote products
 *       derived from this software without specific prior written permission.
 *
 * THIS SOFTWARE IS PROVIDED BY THE COPYRIGHT HOLDERS AND CONTRIBUTORS "AS IS" AND
 * ANY EXPRESS OR IMPLIED WARRANTIES, INCLUDING, BUT NOT LIMITED TO, THE IMPLIED
 * WARRANTIES OF MERCHANTABILITY AND FITNESS FOR A PARTICULAR PURPOSE ARE
 * DISCLAIMED. IN NO EVENT SHALL Adam Retter BE LIABLE FOR ANY
 * DIRECT, INDIRECT, INCIDENTAL, SPECIAL, EXEMPLARY, OR CONSEQUENTIAL DAMAGES
 * (INCLUDING, BUT NOT LIMITED TO, PROCUREMENT OF SUBSTITUTE GOODS OR SERVICES;
 * LOSS OF USE, DATA, OR PROFITS; OR BUSINESS INTERRUPTION) HOWEVER CAUSED AND
 * ON ANY THEORY OF LIABILITY, WHETHER IN CONTRACT, STRICT LIABILITY, OR TORT
 * (INCLUDING NEGLIGENCE OR OTHERWISE) ARISING IN ANY WAY OUT OF THE USE OF THIS
 * SOFTWARE, EVEN IF ADVISED OF THE POSSIBILITY OF SUCH DAMAGE.
 */
package org.exist.util.io;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Path;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Cache implementation for CachingFilterInputStream that used to be backed by a Memory Mapped File.
 *
 * <p>It is now the same as {@link FileFilterInputStreamCache}. A mapping outlives
 * {@link #invalidate()} until the garbage collector has reclaimed the buffer, and Windows does not delete a
 * mapped file, so the temporary file of every instance stayed behind, at least 64 MB each (#7163). The class
 * stays so that a configuration that names it keeps working.</p>
 *
 * @version 1.2
 *
 * @author <a href="mailto:adam.retter@googlemail.com">Adam Retter</a>
 * @author <a href="tobi.krebsATgmail.com">Tobi Krebs</a>
 *
 * @deprecated use {@link FileFilterInputStreamCache}, which is what this is
 */
@Deprecated(since = "7.0.0")
public class MemoryMappedFileFilterInputStreamCache extends FileFilterInputStreamCache {

    private static final Logger LOG = LogManager.getLogger(MemoryMappedFileFilterInputStreamCache.class);
    private static final AtomicBoolean WARNED = new AtomicBoolean(false);

    public MemoryMappedFileFilterInputStreamCache(final InputStream src) throws IOException {
        this(src, null);
    }

    public MemoryMappedFileFilterInputStreamCache(final InputStream src, final Path f) throws IOException {
        super(src, f);
        if (WARNED.compareAndSet(false, true)) {
            LOG.warn("MemoryMappedFileFilterInputStreamCache is deprecated and no longer maps the file, it behaves as"
                    + " FileFilterInputStreamCache; use FileFilterInputStreamCache in the binary-manager of conf.xml");
        }
    }
}
