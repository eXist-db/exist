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

import org.apache.lucene.document.DoubleField;
import org.apache.lucene.document.Field;
import org.apache.lucene.document.FloatField;
import org.apache.lucene.document.IntField;
import org.apache.lucene.document.LongField;
import org.apache.lucene.search.MatchNoDocsQuery;
import org.apache.lucene.search.Query;
import org.apache.lucene.util.NumericUtils;
import org.exist.xquery.XPathException;
import org.exist.xquery.value.AtomicValue;
import org.exist.xquery.value.DateValue;
import org.exist.xquery.value.NumericValue;
import org.exist.xquery.value.TimeValue;
import org.exist.xquery.value.Type;

import org.jspecify.annotations.Nullable;
import java.util.List;

/**
 * A key as the range index holds a number, a date or a time: a Lucene point of one of four kinds, whatever the XQuery
 * type of the value was. The kind decides which queries ask for it, so the queries are written once for the four kinds
 * and not once for each XQuery type.
 *
 * @param value the number as the point holds it: a Long, Integer, Double or Float
 */
record NumericKey(Number value) implements Comparable<NumericKey> {

    // the ends of the four kinds: nothing is below the smallest or above the largest
    private static final List<Number> SMALLEST =
            List.of(Long.MIN_VALUE, Integer.MIN_VALUE, Double.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY);
    private static final List<Number> LARGEST =
            List.of(Long.MAX_VALUE, Integer.MAX_VALUE, Double.POSITIVE_INFINITY, Float.POSITIVE_INFINITY);

    /**
     * The point that the index holds for an XQuery value.
     *
     * @param content the key
     * @return the point, or null if the index holds values of this type in another form
     * @throws XPathException if the value cannot be read as a number
     */
    static @Nullable NumericKey of(final AtomicValue content) throws XPathException {
        // an integer index holds doubles, so a key of any size has its place among them
        if (Type.subTypeOf(content.getType(), Type.INTEGER)) {
            return new NumericKey(((NumericValue) content).getDouble());
        }
        return switch (content.getType()) {
            // a float key is compared as the double it widens to
            case Type.DECIMAL, Type.FLOAT, Type.DOUBLE -> new NumericKey(((NumericValue) content).getDouble());
            case Type.DATE -> new NumericKey(RangeIndexConfigElement.dateToLong((DateValue) content));
            case Type.TIME -> new NumericKey(RangeIndexConfigElement.timeToLong((TimeValue) content));
            default -> null;
        };
    }

    /**
     * The point that a converter made of a key: the value of the Lucene field it returned. A float or a double field
     * gives its value as the number that it sorts by, so the field says which kind it is.
     *
     * @param converted the field
     * @return the point, or null if the field holds no number
     */
    static @Nullable NumericKey of(final Field converted) {
        final Number number = converted.numericValue();
        if (number == null) {
            return null;
        }
        return switch (converted) {
            case final FloatField ignored -> new NumericKey(NumericUtils.sortableIntToFloat(number.intValue()));
            case final DoubleField ignored -> new NumericKey(NumericUtils.sortableLongToDouble(number.longValue()));
            default -> of(number);
        };
    }

    /**
     * The point of a number as a field or point of Lucene holds it.
     *
     * @param numericValue the value of the field, one of the four kinds
     * @return the point, or null if the field holds no number
     */
    static @Nullable NumericKey of(@Nullable final Number numericValue) {
        return switch (numericValue) {
            case final Long l -> new NumericKey(l);
            case final Integer i -> new NumericKey(i);
            case final Double d -> new NumericKey(d);
            case final Float f -> new NumericKey(f);
            case null, default -> null;
        };
    }

    /**
     * The query for the nodes that hold exactly this value.
     *
     * @param field the Lucene field
     * @return the query
     */
    Query exact(final String field) {
        if (isNaN()) {
            return new MatchNoDocsQuery();
        }
        return switch (value) {
            case final Long l -> LongField.newExactQuery(field, l);
            case final Integer i -> IntField.newExactQuery(field, i);
            case final Double d -> DoubleField.newExactQuery(field, d);
            case final Float f -> FloatField.newExactQuery(field, f);
            default -> throw new IllegalStateException("not a point: " + value.getClass());
        };
    }

    /**
     * The query for the nodes that hold one of the values: one set query, however many there are.
     *
     * @param field the Lucene field
     * @param keys the values, at least one, all of one kind ({@link #sameKind})
     * @return the query
     */
    static Query exactAny(final String field, final List<NumericKey> keys) {
        // NaN equals no value
        final List<NumericKey> numbers = keys.stream().filter(k -> !k.isNaN()).toList();
        if (numbers.size() <= 1) {
            return numbers.isEmpty() ? new MatchNoDocsQuery() : numbers.getFirst().exact(field);
        }
        final NumericKey first = numbers.getFirst();
        return switch (first.value) {
            case final Long ignored -> LongField.newSetQuery(field, numbers.stream().mapToLong(k -> k.value.longValue()).toArray());
            case final Integer ignored -> IntField.newSetQuery(field, numbers.stream().mapToInt(k -> k.value.intValue()).toArray());
            case final Double ignored -> DoubleField.newSetQuery(field, numbers.stream().mapToDouble(k -> k.value.doubleValue()).toArray());
            case final Float ignored -> FloatField.newSetQuery(field, floats(numbers));
            default -> throw new IllegalStateException("not a point: " + first.value.getClass());
        };
    }

    private static float[] floats(final List<NumericKey> keys) {
        final float[] values = new float[keys.size()];
        for (int i = 0; i < values.length; i++) {
            values[i] = keys.get(i).value.floatValue();
        }
        return values;
    }

    /**
     * @param other another key
     * @return whether both are points of one kind, which one query asks for
     */
    boolean sameKind(final NumericKey other) {
        return value.getClass() == other.value.getClass();
    }

    /**
     * Whether the index finds the same nodes for both keys: -0.0 and 0.0 are one value, and NaN equals no value, not
     * even itself.
     *
     * @param other another key
     * @return whether the two keys are one value of one kind
     */
    boolean sameValue(final NumericKey other) {
        if (!sameKind(other)) {
            return false;
        }
        return switch (value) {
            case final Long l -> l == other.value.longValue();
            case final Integer i -> i == other.value.intValue();
            default -> value.doubleValue() == other.value.doubleValue();
        };
    }

    /**
     * @return whether the key is NaN, which no value is below or above
     */
    boolean isNaN() {
        return value instanceof final Double d && d.isNaN() || value instanceof final Float f && f.isNaN();
    }

    /**
     * Orders keys of one kind by value, as their equality tells them apart (-0.0 below 0.0, NaN last), and keys of
     * different kinds by kind.
     *
     * @param other another key
     * @return a negative number, zero or a positive number as this key is below, equal to or above the other
     */
    @Override
    public int compareTo(final NumericKey other) {
        if (!sameKind(other)) {
            return value.getClass().getName().compareTo(other.value.getClass().getName());
        }
        return switch (value) {
            case final Long l -> Long.compare(l, other.value.longValue());
            case final Integer i -> Integer.compare(i, other.value.intValue());
            default -> Double.compare(value.doubleValue(), other.value.doubleValue());
        };
    }

    /**
     * The query for the nodes that hold a value below, above or from this one. An operator that is none of the four
     * comparisons asks as {@code ge} does.
     *
     * @param field the Lucene field
     * @param operator the operator
     * @return the query
     */
    Query range(final String field, final RangeIndex.Operator operator) {
        if (isNaN() || isPastTheEnd(operator)) {
            return new MatchNoDocsQuery();
        }
        return switch (value) {
            case final Long l -> switch (operator) {
                case LT -> LongField.newRangeQuery(field, Long.MIN_VALUE, Math.addExact(l, -1));
                case LE -> LongField.newRangeQuery(field, Long.MIN_VALUE, l);
                case GT -> LongField.newRangeQuery(field, Math.addExact(l, 1), Long.MAX_VALUE);
                default -> LongField.newRangeQuery(field, l, Long.MAX_VALUE);
            };
            case final Integer i -> switch (operator) {
                case LT -> IntField.newRangeQuery(field, Integer.MIN_VALUE, Math.addExact(i, -1));
                case LE -> IntField.newRangeQuery(field, Integer.MIN_VALUE, i);
                case GT -> IntField.newRangeQuery(field, Math.addExact(i, 1), Integer.MAX_VALUE);
                default -> IntField.newRangeQuery(field, i, Integer.MAX_VALUE);
            };
            case final Double d -> switch (operator) {
                case LT -> DoubleField.newRangeQuery(field, Double.NEGATIVE_INFINITY, Math.nextDown(d));
                case LE -> DoubleField.newRangeQuery(field, Double.NEGATIVE_INFINITY, d);
                case GT -> DoubleField.newRangeQuery(field, Math.nextUp(d), Double.POSITIVE_INFINITY);
                default -> DoubleField.newRangeQuery(field, d, Double.POSITIVE_INFINITY);
            };
            case final Float f -> switch (operator) {
                case LT -> FloatField.newRangeQuery(field, Float.NEGATIVE_INFINITY, Math.nextDown(f));
                case LE -> FloatField.newRangeQuery(field, Float.NEGATIVE_INFINITY, f);
                case GT -> FloatField.newRangeQuery(field, Math.nextUp(f), Float.POSITIVE_INFINITY);
                default -> FloatField.newRangeQuery(field, f, Float.POSITIVE_INFINITY);
            };
            default -> throw new IllegalStateException("not a point: " + value.getClass());
        };
    }

    /** Whether the operator asks for what is above the largest or below the smallest value of the kind. */
    private boolean isPastTheEnd(final RangeIndex.Operator operator) {
        return switch (operator) {
            case LT -> SMALLEST.contains(value);
            case GT -> LARGEST.contains(value);
            default -> false;
        };
    }
}
