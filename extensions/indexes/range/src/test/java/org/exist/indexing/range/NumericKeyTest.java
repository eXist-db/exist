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
package org.exist.indexing.range;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The order of the points of the range index, which agrees with their equality. */
class NumericKeyTest {

    private static NumericKey key(final Number value) {
        return NumericKey.of(value);
    }

    @Test
    void keysOfOneKindAreOrderedByValue() {
        assertTrue(key(1L).compareTo(key(2L)) < 0);
        assertTrue(key(2.5).compareTo(key(1.5)) > 0);
        assertEquals(0, key(7).compareTo(key(7)));
        assertEquals(key(7), key(7));
    }

    @Test
    void keysOfDifferentKindsAreNeverEqual() {
        assertNotEquals(key(1L), key(1));
        assertNotEquals(0, key(1L).compareTo(key(1)));
        assertNotEquals(0, key(1.5).compareTo(key(1.5f)));
        assertEquals(-Integer.signum(key(1).compareTo(key(1L))), Integer.signum(key(1L).compareTo(key(1))));
    }
}
