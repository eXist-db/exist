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
import org.apache.lucene.search.IndexSearcher;
import org.apache.lucene.search.MatchNoDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.search.QueryVisitor;
import org.apache.lucene.search.TermInSetQuery;
import org.apache.lucene.search.TermQuery;
import org.apache.lucene.search.TermRangeQuery;
import org.apache.lucene.search.WildcardQuery;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.automaton.ByteRunAutomaton;

import org.exist.indexing.lucene.LuceneFieldNames;

import org.jspecify.annotations.Nullable;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.function.Supplier;

/**
 * A key of a comparison as the range index holds it: a point, a term, a text that the index holds nothing for, or a
 * query that a pattern made. A comparison with many keys is true for a node if it is true for one key, so the keys of
 * one operator are asked for in one small query (see {@link #anyOf}) instead of one clause per key, which Lucene limits
 * to 1,024; what is still too large is asked for in parts (see {@link #anyOfInParts}).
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
                case NE -> not(new FieldExistsQuery(point.luceneField(field)), point.exact(field));
                default -> point.range(field, operator);
            };
        }
    }

    /**
     * The key of a number, a date or a time.
     *
     * @param point the point
     * @return the key; for NaN the key that equals nothing
     */
    static IndexedKey point(final NumericKey point) {
        return point.isNaN() ? new Absent() : new Point(point);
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
     * A key that equals no indexed value, NaN or a text that a converter indexes nothing for: only != finds anything,
     * every node of the field.
     */
    record Absent() implements IndexedKey {
        @Override
        public Query query(final String field, final RangeIndex.Operator operator) {
            return operator == RangeIndex.Operator.NE
                    ? anyValueOf(field)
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

    /** Every node with a value of the name, whatever the kind of its content. */
    private static Query anyValueOf(final String name) {
        final BooleanQuery.Builder builder = new BooleanQuery.Builder();
        for (final String field : LuceneFieldNames.fieldNames(name)) {
            builder.add(new FieldExistsQuery(field), BooleanClause.Occur.SHOULD);
        }
        return builder.build();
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

    /**
     * The queries of many keys, each within Lucene's limit of clauses: one query as {@link #anyOf} builds it, or, if
     * that is still larger than the limit, the queries of the two halves of the keys, and so on. A node that one key
     * matches is found by the query of the part that holds the key, so the nodes of all parts together are the answer.
     *
     * @param field the Lucene field
     * @param keys the keys, at least one
     * @param operator the operator
     * @param limit the most clauses one query may have
     * @return the queries, at least one
     */
    static List<Query> anyOfInParts(final String field, final List<IndexedKey> keys, final RangeIndex.Operator operator,
            final int limit) {
        final Query query = anyOfOrNull(field, keys, operator);
        if (keys.size() == 1 || query != null && clauses(query) <= limit) {
            return List.of(query != null ? query : keys.getFirst().query(field, operator));
        }
        final int half = keys.size() / 2;
        final List<Query> parts = new ArrayList<>(anyOfInParts(field, keys.subList(0, half), operator, limit));
        parts.addAll(anyOfInParts(field, keys.subList(half, keys.size()), operator, limit));
        return parts;
    }

    /**
     * The queries of many keys within the limit that Lucene sets for every search.
     *
     * @param field the Lucene field
     * @param keys the keys, at least one
     * @param operator the operator
     * @return the queries, at least one
     */
    static List<Query> anyOfInParts(final String field, final List<IndexedKey> keys, final RangeIndex.Operator operator) {
        return anyOfInParts(field, keys, operator, IndexSearcher.getMaxClauseCount());
    }

    /** {@link #anyOf}, or null if Lucene refused to build a query of that many clauses. */
    private static @Nullable Query anyOfOrNull(final String field, final List<IndexedKey> keys, final RangeIndex.Operator operator) {
        try {
            return anyOf(field, keys, operator);
        } catch (final IndexSearcher.TooManyClauses e) {
            return null;
        }
    }

    /**
     * Counts the clauses of a query as Lucene does before it searches: every leaf query and every set of terms is one.
     *
     * @param query the query
     * @return the number of clauses
     */
    static int clauses(final Query query) {
        final int[] count = {0};
        query.visit(new QueryVisitor() {
            @Override
            public QueryVisitor getSubVisitor(final BooleanClause.Occur occur, final Query parent) {
                return this;
            }

            @Override
            public void visitLeaf(final Query leaf) {
                count[0]++;
            }

            @Override
            public void consumeTerms(final Query leaf, final Term... terms) {
                count[0]++;
            }

            @Override
            public void consumeTermsMatching(final Query leaf, final String field, final Supplier<ByteRunAutomaton> automaton) {
                count[0]++;
            }
        });
        return count[0];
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
        return switch (first) {
            case final TermKey ignored -> anyTermOf(field);
            case final Point p -> new FieldExistsQuery(p.point().luceneField(field));
            default -> anyValueOf(field);
        };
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
     * the comparison asks for that key only, one per kind. A key that equals nothing is neither below nor above.
     */
    private static Query bound(final String field, final List<IndexedKey> keys, final RangeIndex.Operator operator,
            final boolean largest) {
        final List<NumericKey> extremes = new ArrayList<>();
        TermKey termBound = null;
        final List<Query> queries = new ArrayList<>();
        for (final IndexedKey key : keys) {
            switch (key) {
                case final Point p -> keepExtreme(extremes, p.point(), largest);
                case final TermKey t -> termBound = termBound == null
                        ? t
                        : extremeTerm(termBound, t, largest);
                case final Pattern p -> queries.add(p.built());
                case final Absent ignored -> { /* matches nothing */ }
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
