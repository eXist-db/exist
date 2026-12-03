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
import org.apache.lucene.search.BooleanClause;
import org.apache.lucene.search.BooleanQuery;
import org.apache.lucene.search.FieldExistsQuery;
import org.apache.lucene.search.MatchNoDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.TermInSetQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TermRangeQuery;
import org.apache.lucene.search.WildcardQuery;
import org.apache.lucene.util.BytesRef;

import javax.annotation.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * A key of a comparison as the range index holds it: a point, a term, a text that the index holds nothing for, or a
 * query that a pattern made. A comparison with many keys is true for a node if it is true for one key, so the keys of
 * one operator are asked for in one small query (see {@link #anyOf}) instead of one clause per key, which Lucene limits
 * to 1,024.
 */
sealed interface IndexedKey {

    /**
     * The query for the nodes that the key matches with the operator.
     *
     * @param field the Lucene field
     * @param operator the operator
     * @return the query
     */
    Query query(String field, RangeIndex.Operator operator);

    /**
     * A number, a date or a time, held as a Lucene point.
     *
     * @param point the point
     */
    record Point(NumericKey point) implements IndexedKey {
        @Override
        public Query query(final String field, final RangeIndex.Operator operator) {
            return switch (operator) {
                case EQ -> point.exact(field);
                case NE -> not(new FieldExistsQuery(field), point.exact(field));
                default -> point.range(field, operator);
            };
        }
    }

    /**
     * A key held as a term: a string as the index analyzed it, or the bytes of another type.
     *
     * @param bytes the term; null for a comparison of order whose key has no bound, which every term matches
     */
    record TermKey(@Nullable BytesRef bytes) implements IndexedKey {
        @Override
        public Query query(final String field, final RangeIndex.Operator operator) {
            return switch (operator) {
                case EQ -> new TermQuery(new Term(field, bytes));
                case NE -> not(anyTermOf(field), new TermQuery(new Term(field, bytes)));
                case LT, LE -> new TermRangeQuery(field, null, bytes, false, operator == RangeIndex.Operator.LE);
                default -> new TermRangeQuery(field, bytes, null, operator == RangeIndex.Operator.GE, false);
            };
        }
    }

    /**
     * A text that a converter indexes nothing for: it is equal to no indexed text, so only != finds anything, every
     * node of the field.
     */
    record Absent() implements IndexedKey {
        @Override
        public Query query(final String field, final RangeIndex.Operator operator) {
            return operator == RangeIndex.Operator.NE
                    ? new FieldExistsQuery(field)
                    : new MatchNoDocsQuery();
        }
    }

    /**
     * A query that a pattern made: starts-with, ends-with, contains and matches.
     *
     * @param built the query
     */
    record Pattern(Query built) implements IndexedKey {
        @Override
        public Query query(final String field, final RangeIndex.Operator operator) {
            return built;
        }
    }

    /**
     * The query for the nodes that one of the keys matches with the operator. {@code =} asks for all keys of a kind
     * in one set query; {@code !=} with two different keys matches every node that has a value; {@code <} and
     * {@code <=} need only the largest key, {@code >} and {@code >=} the smallest. Only the patterns stay one clause
     * per key.
     *
     * @param field the Lucene field
     * @param keys the keys, at least one
     * @param operator the operator
     * @return the query
     */
    static Query anyOf(final String field, final List<IndexedKey> keys, final RangeIndex.Operator operator) {
        if (keys.size() == 1) {
            return keys.getFirst().query(field, operator);
        }
        return switch (operator) {
            case EQ -> equalToAny(field, keys);
            case NE -> notEqualToAny(field, keys);
            case LT, LE -> bound(field, keys, operator, true);
            case GT, GE -> bound(field, keys, operator, false);
            default -> or(keys.stream().map(key -> key.query(field, operator)).toList());
        };
    }

    private static Query equalToAny(final String field, final List<IndexedKey> keys) {
        final List<List<NumericKey>> pointsByKind = new ArrayList<>();
        final Set<BytesRef> terms = new LinkedHashSet<>();
        final List<Query> queries = new ArrayList<>();
        for (final IndexedKey key : keys) {
            switch (key) {
                case final Point p -> addByKind(pointsByKind, p.point());
                case final TermKey t -> terms.add(t.bytes());
                case final Absent ignored -> { /* equal to nothing */ }
                case final Pattern p -> queries.add(p.built());
            }
        }
        for (final List<NumericKey> points : pointsByKind) {
            queries.add(NumericKey.exactAny(field, points));
        }
        if (terms.size() == 1) {
            queries.add(new TermQuery(new Term(field, terms.iterator().next())));
        } else if (!terms.isEmpty()) {
            queries.add(new TermInSetQuery(field, terms));
        }
        return or(queries);
    }

    private static void addByKind(final List<List<NumericKey>> pointsByKind, final NumericKey point) {
        for (final List<NumericKey> points : pointsByKind) {
            if (points.getFirst().sameKind(point)) {
                points.add(point);
                return;
            }
        }
        final List<NumericKey> points = new ArrayList<>();
        points.add(point);
        pointsByKind.add(points);
    }

    /**
     * A node's value differs from one of two different keys, so two different keys match every node with a value; one
     * key, however often it is given, is asked for as it is.
     */
    private static Query notEqualToAny(final String field, final List<IndexedKey> keys) {
        final IndexedKey first = keys.getFirst();
        if (keys.stream().allMatch(key -> sameValue(first, key))) {
            return first.query(field, RangeIndex.Operator.NE);
        }
        return first instanceof TermKey ? anyTermOf(field) : new FieldExistsQuery(field);
    }

    private static boolean sameValue(final IndexedKey a, final IndexedKey b) {
        return switch (a) {
            case final Point p -> b instanceof final Point q && p.point().sameValue(q.point());
            case final TermKey t -> b instanceof final TermKey u && Objects.equals(t.bytes(), u.bytes());
            case final Absent ignored -> b instanceof Absent;
            case final Pattern p -> b instanceof final Pattern q && p.built().equals(q.built());
        };
    }

    /**
     * A node's value is below one of the keys if it is below the largest, and above one if it is above the smallest:
     * the comparison asks for that key only, one per kind. NaN is neither, and a text the converter indexes nothing
     * for matches nothing.
     */
    private static Query bound(final String field, final List<IndexedKey> keys, final RangeIndex.Operator operator,
            final boolean largest) {
        final List<NumericKey> extremes = new ArrayList<>();
        TermKey termBound = null;
        final List<Query> queries = new ArrayList<>();
        for (final IndexedKey key : keys) {
            switch (key) {
                case final Point p when !p.point().isNaN() -> keepExtreme(extremes, p.point(), largest);
                case final TermKey t -> termBound = termBound == null
                        ? t
                        : extremeTerm(termBound, t, largest);
                case final Pattern p -> queries.add(p.built());
                default -> { /* NaN and absent texts match nothing */ }
            }
        }
        for (final NumericKey point : extremes) {
            queries.add(new Point(point).query(field, operator));
        }
        if (termBound != null) {
            queries.add(termBound.query(field, operator));
        }
        return or(queries);
    }

    private static void keepExtreme(final List<NumericKey> extremes, final NumericKey point, final boolean largest) {
        for (int i = 0; i < extremes.size(); i++) {
            final NumericKey kept = extremes.get(i);
            if (kept.sameKind(point)) {
                final int order = point.compareTo(kept);
                if (largest ? order > 0 : order < 0) {
                    extremes.set(i, point);
                }
                return;
            }
        }
        extremes.add(point);
    }

    /** A key without a bound is the extreme: every term is below or above it. */
    private static TermKey extremeTerm(final TermKey kept, final TermKey key, final boolean largest) {
        if (kept.bytes() == null || key.bytes() == null) {
            return new TermKey(null);
        }
        final int order = key.bytes().compareTo(kept.bytes());
        return (largest ? order > 0 : order < 0) ? key : kept;
    }

    private static Query or(final List<Query> queries) {
        if (queries.isEmpty()) {
            return new MatchNoDocsQuery();
        }
        if (queries.size() == 1) {
            return queries.getFirst();
        }
        final BooleanQuery.Builder builder = new BooleanQuery.Builder();
        for (final Query query : queries) {
            builder.add(query, BooleanClause.Occur.SHOULD);
        }
        return builder.build();
    }

    /**
     * The nodes of one field that the query does not match. The nodes of the other indexed names are not among them:
     * every indexed node is a Lucene document of its own, and a query over all documents would match them too.
     *
     * @param exists the nodes that have a value in the field
     * @param query the nodes to leave out
     * @return the query
     */
    static Query not(final Query exists, final Query query) {
        final BooleanQuery.Builder builder = new BooleanQuery.Builder();
        builder.add(exists, BooleanClause.Occur.MUST);
        builder.add(query, BooleanClause.Occur.MUST_NOT);
        return builder.build();
    }

    /**
     * The nodes that have a term in the field, for a field that is indexed as terms and may have no norms or doc values.
     *
     * @param field the field
     * @return the query
     */
    static Query anyTermOf(final String field) {
        return new WildcardQuery(new Term(field, new BytesRef("*")));
    }
}
