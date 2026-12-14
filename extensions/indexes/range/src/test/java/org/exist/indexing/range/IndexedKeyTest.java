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

import org.apache.lucene.index.Term;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.RegexpQuery;
import org.apache.lucene.search.TermQuery;
import org.exist.xquery.value.IntegerValue;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The query for many keys stays within Lucene's limit of clauses (#7111): = in a set query, and what is still too
 * large in parts that each are within the limit and together hold every key.
 */
class IndexedKeyTest {

    private static final String FIELD = "f";

    private static List<IndexedKey> integers(final int count) throws Exception {
        final List<IndexedKey> keys = new ArrayList<>(count);
        for (int i = 1; i <= count; i++) {
            keys.add(new IndexedKey.Point(NumericKey.of(new IntegerValue(i))));
        }
        return keys;
    }

    @Test
    void manyIntegersAreOneSetQuery() throws Exception {
        final List<Query> parts = IndexedKey.anyOfInParts(FIELD, integers(5000), RangeIndex.Operator.EQ);
        assertEquals(1, parts.size());
        assertTrue(IndexedKey.clauses(parts.getFirst()) <= 2, parts.getFirst().toString());
    }

    @Test
    void queriesThatCannotBeJoinedAreAskedForInPartsWithinTheLimit() throws Exception {
        // a number with starts-with is a range per key, three clauses each: 30 clauses, at most 8 per part
        final List<Query> parts = IndexedKey.anyOfInParts(FIELD, integers(10), RangeIndex.Operator.STARTS_WITH, 8);
        assertTrue(parts.size() >= 4, parts.toString());
        int total = 0;
        for (final Query part : parts) {
            final int clauses = IndexedKey.clauses(part);
            assertTrue(clauses <= 8, part.toString());
            total += clauses;
        }
        assertEquals(30, total);
    }

    @Test
    void moreClausesThanLuceneBuildsAreAskedForInParts() {
        final List<IndexedKey> keys = new ArrayList<>();
        for (int i = 0; i < 3000; i++) {
            keys.add(new IndexedKey.Pattern(new TermQuery(new Term(FIELD, "k" + i))));
        }
        final List<Query> parts = IndexedKey.anyOfInParts(FIELD, keys, RangeIndex.Operator.CONTAINS);
        assertTrue(parts.size() >= 3, String.valueOf(parts.size()));
        int total = 0;
        for (final Query part : parts) {
            final int clauses = IndexedKey.clauses(part);
            assertTrue(clauses <= 1024, String.valueOf(clauses));
            total += clauses;
        }
        assertEquals(3000, total);
    }

    @Test
    void patternsTooComplexToJoinStayWithinTheLimit() {
        // each pattern is small, their union is not: it stays one query per pattern, in parts
        final List<IndexedKey> keys = new ArrayList<>();
        for (int n = 1; n <= 12; n++) {
            keys.add(new IndexedKey.Pattern(new RegexpQuery(new Term(FIELD, "(a|b)*a(a|b){" + n + "}c" + n))));
        }
        final List<Query> parts = IndexedKey.anyOfInParts(FIELD, keys, RangeIndex.Operator.MATCH, 4);
        for (final Query part : parts) {
            assertTrue(IndexedKey.clauses(part) <= 4, part.toString());
        }
    }
}
