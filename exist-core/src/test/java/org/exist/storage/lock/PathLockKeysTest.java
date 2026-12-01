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
package org.exist.storage.lock;

import org.exist.xmldb.XmldbURI;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

/**
 * A path locks the same keys whether they are taken from its canonical form or parsed from its segments.
 */
class PathLockKeysTest {

    /**
     * The keys as they were made before: from the parsed segments, each appended to the previous key.
     */
    private static String[] parsedKeys(final XmldbURI path) {
        final List<String> keys = new ArrayList<>();
        String key = "";
        for (final XmldbURI segment : path.getPathSegments()) {
            key += '/' + segment.toString();
            keys.add(key);
        }
        return keys.toArray(new String[0]);
    }

    @Test
    void sameKeysAsParsedSegments() {
        final String[] paths = {
                "/db", "/db/apps/frus-tei/data/frus1934v05/body/comp7/ch13", "db/apps/x", "/", "",
                "/db/caf%C3%A9/sub", "/db/caf%c3%a9/sub", "/db/My%20Coll/sub", "/db//x", "//db", "/db/a.b/c-d_e~f"
        };
        for (final String path : paths) {
            final XmldbURI uri = XmldbURI.create(path);
            assertArrayEquals(parsedKeys(uri), LockManager.pathLockKeys(uri), path);
        }
    }

    @Test
    void sameKeysForInternalPaths() {
        for (final String path : new String[] {"/db/apps/x", "/db/raw name/sub", "/db/caf%c3%a9"}) {
            final XmldbURI uri = XmldbURI.createInternal(path);
            assertArrayEquals(parsedKeys(uri), LockManager.pathLockKeys(uri), path);
        }
    }
}
