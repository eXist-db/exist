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
import org.exist.indexing.lucene.LuceneFieldNames;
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
import java.util.List;

/**
 * How the range index compares values. The {@code type} of a configuration selects a domain, and the domain alone says
 * how a text is stored, how a key is asked for and how the stored keys are listed.
 *
 * <p>An index never changes an answer, so a domain is a way in which XPath compares the untyped text of a node. All
 * numbers are one way, xs:double, whatever numeric type a configuration names.</p>
 *
 * <p>A converter writes the field itself and is given the text of a key, so a numeric type with a converter has a domain
 * of its own: its keys keep the configured type, whose text a double would write differently (1000000 as 1.0E6), and
 * its listing reads what such a converter writes.</p>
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
    DATE_TIME,

    /** xs:integer with a converter, which writes a long or an int field. */
    CONVERTED_INTEGER,

    /** xs:float with a converter, which writes a float field. */
    CONVERTED_FLOAT,

    /** xs:decimal or xs:double with a converter, which writes a double field. */
    CONVERTED_NUMBER;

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
     * @param declared the type of a configuration
     * @param converted whether the configuration has a converter
     * @return the domain of the configuration
     */
    static KeyDomain of(final int declared, final boolean converted) {
        final KeyDomain domain = of(declared);
        if (!converted) {
            return domain;
        }
        return switch (domain) {
            case INTEGER -> CONVERTED_INTEGER;
            case NUMBER -> declared == Type.FLOAT ? CONVERTED_FLOAT : CONVERTED_NUMBER;
            default -> domain;
        };
    }

    /**
     * The type that a key is cast to before the index is asked, and that decides which comparisons the index answers.
     * A value or a key outside a derived type compares as it does without an index, so every numeric type gives
     * xs:double and a type derived from xs:string gives xs:string. With a converter a numeric type is kept, as
     * xs:integer for the types derived from it.
     *
     * @param declared the type of the configuration
     * @return the type of the keys
     */
    int keyType(final int declared) {
        return switch (this) {
            case INTEGER, NUMBER -> Type.DOUBLE;
            case CONVERTED_INTEGER -> Type.INTEGER;
            case CONVERTED_FLOAT, CONVERTED_NUMBER -> declared;
            case TEXT, BOOLEAN, DATE, TIME, DATE_TIME -> Type.subTypeOf(declared, Type.STRING) ? Type.STRING : declared;
        };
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
            case INTEGER, NUMBER, CONVERTED_INTEGER, CONVERTED_FLOAT, CONVERTED_NUMBER ->
                    new DoubleField(name, number(content), Field.Store.NO);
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
            case INTEGER, NUMBER, CONVERTED_INTEGER, CONVERTED_FLOAT, CONVERTED_NUMBER ->
                    IndexedKey.point(NumericKey.of(positiveZero(((NumericValue) content).getDouble())));
            case DATE -> IndexedKey.point(NumericKey.of(RangeIndexConfigElement.dateToLong((DateValue) content)));
            case TIME -> IndexedKey.point(NumericKey.of(RangeIndexConfigElement.timeToLong((TimeValue) content)));
        };
    }

    /**
     * @return whether the keys are listed from the doc values; the keys of text are listed from the terms
     */
    boolean listsDocValues() {
        return switch (this) {
            case INTEGER, NUMBER, DATE, CONVERTED_INTEGER, CONVERTED_FLOAT, CONVERTED_NUMBER -> true;
            case TEXT, BOOLEAN, TIME, DATE_TIME -> false;
        };
    }

    /**
     * @param name the configured or encoded name
     * @return the Lucene fields that hold the doc values a listing of this domain reads
     */
    List<String> listedFields(final String name) {
        return switch (this) {
            case INTEGER, NUMBER, CONVERTED_NUMBER -> List.of(LuceneFieldNames.pointField(name, 0.0));
            case DATE -> List.of(LuceneFieldNames.pointField(name, 0L));
            case CONVERTED_INTEGER -> List.of(LuceneFieldNames.pointField(name, 0L), LuceneFieldNames.pointField(name, 0));
            case CONVERTED_FLOAT -> List.of(LuceneFieldNames.pointField(name, 0.0f));
            case TEXT, BOOLEAN, TIME, DATE_TIME -> List.of();
        };
    }

    /**
     * The key that a doc value stands for in a listing.
     *
     * @param value the doc value
     * @return a {@link Long}, {@link Double}, {@link Float} or {@link LocalDate}, or null if the value stands for none
     */
    @SuppressWarnings("rawtypes")
    @Nullable Comparable listed(final long value) {
        return switch (this) {
            case INTEGER -> integral(NumericUtils.sortableLongToDouble(value));
            case NUMBER, CONVERTED_NUMBER -> NumericUtils.sortableLongToDouble(value);
            case CONVERTED_INTEGER -> value;
            case CONVERTED_FLOAT -> NumericUtils.sortableIntToFloat((int) value);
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
        return positiveZero(((NumericValue) cast(content, Type.DOUBLE)).getDouble());
    }

    /** XPath finds -0 equal to 0, Lucene orders it below: the index holds and asks for 0. */
    private static double positiveZero(final double value) {
        return value + 0.0;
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
