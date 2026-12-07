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
import org.apache.lucene.document.LongField;
import org.apache.lucene.document.TextField;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.NumericUtils;
import org.exist.xquery.XPathException;
import org.exist.xquery.value.AtomicValue;
import org.exist.xquery.value.DateTimeValue;
import org.exist.xquery.value.DateValue;
import org.exist.xquery.value.NumericValue;
import org.exist.xquery.value.StringValue;
import org.exist.xquery.value.TimeValue;
import org.exist.xquery.value.Type;

import org.jspecify.annotations.Nullable;
import java.time.DateTimeException;
import java.time.LocalDate;

/**
 * How the range index compares values. The {@code type} of a configuration selects a domain, and the domain alone says
 * how a text is stored, how a key is asked for and how the stored keys are listed.
 *
 * <p>An index never changes an answer, so a domain is a way in which XPath compares the untyped text of a node. All
 * numbers are one way, xs:double, whatever numeric type a configuration names.</p>
 *
 * <p>Text is held as terms. Numbers, dates and times are held as Lucene points and sorted numeric doc values, which
 * have no terms.</p>
 */
enum KeyDomain {

    /** xs:string and the types derived from it, and any type that has no domain of its own. */
    TEXT,

    /** Held as the terms "false" and "true", which sort as the booleans do, however the text writes them. */
    BOOLEAN,

    /** xs:integer and the types derived from it: numbers, of which a listing gives the whole ones as integers. */
    INTEGER,

    /** xs:decimal, xs:float and xs:double. */
    NUMBER,

    /** Held as a number made of year, month and day in UTC. */
    DATE,

    /** Held as milliseconds; the keys are not listed. */
    TIME,

    /** Held as terms that sort as the values do. */
    DATE_TIME;

    /**
     * @param type a constant of {@link Type}: the type of a configuration or of a key
     * @return the domain of values of the type
     */
    static KeyDomain of(final int type) {
        if (Type.subTypeOf(type, Type.INTEGER)) {
            return INTEGER;
        }
        return switch (type) {
            case Type.DECIMAL, Type.FLOAT, Type.DOUBLE -> NUMBER;
            case Type.BOOLEAN -> BOOLEAN;
            case Type.DATE -> DATE;
            case Type.TIME -> TIME;
            case Type.DATE_TIME -> DATE_TIME;
            default -> TEXT;
        };
    }

    /**
     * The type that a key is cast to before the index is asked, and that decides which comparisons the index answers.
     * A value or a key outside a derived type compares as it does without an index, so every numeric type gives
     * xs:double and a type derived from xs:string gives xs:string.
     *
     * <p>A converter is given the text of a key, which a double writes in its own way (1000000 as 1.0E6), so with a
     * converter a numeric key keeps the type of the configuration: xs:integer for the types derived from it.</p>
     *
     * @param declared the type of the configuration
     * @param converted whether the configuration has a converter
     * @return the type of the keys
     */
    int keyType(final int declared, final boolean converted) {
        if (!converted && (this == INTEGER || this == NUMBER)) {
            return Type.DOUBLE;
        }
        if (this == INTEGER) {
            return Type.INTEGER;
        }
        if (Type.subTypeOf(declared, Type.STRING)) {
            return Type.STRING;
        }
        return declared == Type.FLOAT ? Type.DOUBLE : declared;
    }

    /**
     * The Lucene field that holds the text of a node, read as XPath casts it.
     *
     * @param name the name of the field
     * @param content the text
     * @return the field
     * @throws XPathException if the text cannot be cast, so that the index holds nothing for it
     */
    Field field(final String name, final String content) throws XPathException {
        return switch (this) {
            case TEXT -> new TextField(name, content, Field.Store.NO);
            case BOOLEAN -> new TextField(name, cast(content, Type.BOOLEAN).getStringValue(), Field.Store.NO);
            case INTEGER, NUMBER -> new DoubleField(name, number(content), Field.Store.NO);
            case DATE -> new LongField(name, RangeIndexConfigElement.dateToLong(new DateValue(content)), Field.Store.NO);
            case TIME -> new LongField(name, RangeIndexConfigElement.timeToLong(new TimeValue(content)), Field.Store.NO);
            case DATE_TIME -> new TextField(name,
                    RangeIndexConfigElement.dateTimeToString(new DateTimeValue(content)), Field.Store.NO);
        };
    }

    /**
     * A key of this domain as the index is asked for it.
     *
     * @param content the key, a value of this domain
     * @param analyzed the term that the index's analyzer made of a string key, or null
     * @return the point or the term
     * @throws XPathException if the value of the key cannot be read
     */
    IndexedKey key(final AtomicValue content, @Nullable final BytesRef analyzed) throws XPathException {
        return switch (this) {
            case TEXT, BOOLEAN -> new IndexedKey.TermKey(analyzed != null ? analyzed : new BytesRef(content.getStringValue()));
            case DATE_TIME -> new IndexedKey.TermKey(
                    new BytesRef(RangeIndexConfigElement.dateTimeToString((DateTimeValue) content)));
            case INTEGER, NUMBER -> IndexedKey.point(NumericKey.of(((NumericValue) content).getDouble()));
            case DATE -> IndexedKey.point(NumericKey.of(RangeIndexConfigElement.dateToLong((DateValue) content)));
            case TIME -> IndexedKey.point(NumericKey.of(RangeIndexConfigElement.timeToLong((TimeValue) content)));
        };
    }

    /**
     * @return whether the keys are listed from the doc values; the keys of text are listed from the terms
     */
    boolean listsDocValues() {
        return this == INTEGER || this == NUMBER || this == DATE;
    }

    /**
     * The key that a doc value stands for in a listing.
     *
     * @param value the doc value
     * @return a {@link Long}, {@link Double} or {@link LocalDate}, or null if the value stands for none
     */
    @SuppressWarnings("rawtypes")
    @Nullable Comparable listed(final long value) {
        return switch (this) {
            case INTEGER -> integral(NumericUtils.sortableLongToDouble(value));
            case NUMBER -> NumericUtils.sortableLongToDouble(value);
            case DATE -> date(value);
            case TEXT, BOOLEAN, TIME, DATE_TIME -> null;
        };
    }

    /**
     * Reads the start value of a listing of doc values: keys below it are not listed.
     *
     * @param start the start value as text, or null or empty for none
     * @return the lower bound, or null if there is none
     * @throws XPathException if the start value cannot be cast to a value of the domain
     */
    @SuppressWarnings("rawtypes")
    @Nullable Comparable lowerBound(@Nullable final String start) throws XPathException {
        if (start == null || start.isEmpty()) {
            return null;
        }
        if (this == DATE) {
            return date(RangeIndexConfigElement.dateToLong(new DateValue(start.trim())));
        }
        return number(start);
    }

    private static AtomicValue cast(final String content, final int type) throws XPathException {
        return new StringValue(content).convertTo(type);
    }

    /** As XPath casts, which reads INF and -INF. */
    private static double number(final String content) throws XPathException {
        return ((NumericValue) cast(content, Type.DOUBLE)).getDouble();
    }

    /** A whole number that a long holds as that, so that 5 is listed as an integer; 5.5 and INF stay doubles. */
    @SuppressWarnings("rawtypes")
    private static Comparable integral(final double value) {
        if (value == Math.rint(value) && value >= Long.MIN_VALUE && value < Long.MAX_VALUE) {
            return (long) value;
        }
        return value;
    }

    private static @Nullable LocalDate date(final long value) {
        try {
            return LocalDate.of((int) (value >> 16), (int) ((value >> 8) & 0xFF), (int) (value & 0xFF));
        } catch (final DateTimeException e) {
            return null;
        }
    }
}
