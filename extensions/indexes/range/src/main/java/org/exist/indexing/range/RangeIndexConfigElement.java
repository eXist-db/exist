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

import com.ibm.icu.text.Collator;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.document.*;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.BytesRefBuilder;
import org.apache.lucene.util.NumericUtils;
import org.exist.dom.QName;
import org.exist.indexing.lucene.LuceneIndexConfig;
import org.exist.indexing.range.conversion.TypeConverter;
import org.exist.storage.NodePath;
import org.exist.util.Configuration;
import org.exist.util.DatabaseConfigurationException;
import org.exist.util.XMLString;
import org.exist.xquery.XPathException;
import org.exist.xquery.value.*;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import org.jspecify.annotations.Nullable;
import javax.xml.datatype.XMLGregorianCalendar;
import java.io.IOException;
import java.lang.reflect.InvocationTargetException;
import java.util.Map;

import static org.exist.indexing.lucene.LuceneIndexConfig.MATCH_ATTR;
import static org.exist.indexing.lucene.LuceneIndexConfig.QNAME_ATTR;
import static org.exist.indexing.lucene.LuceneIndexConfig.TYPE_ATTR;

public class RangeIndexConfigElement {

    protected final static String FILTER_ELEMENT = "filter";

    protected NodePath path = null;
    // added to a negative year of an xs:dateTime, so that its digits sort as the years do
    private static final int YEAR_OFFSET = 1_000_000_000;
    private static final int LONG_YEAR_DIGITS = 10;

    private int type = Type.STRING;
    private RangeIndexConfigElement nextConfig = null;
    protected boolean isQNameIndex = false;
    protected RangeIndexAnalyzer analyzer = new RangeIndexAnalyzer();
    protected boolean includeNested = false;
    protected boolean caseSensitive = true;
    protected boolean usesCollation = false;
    @Nullable protected String collation = null;
    protected int wsTreatment = XMLString.SUPPRESS_NONE;
    private TypeConverter typeConverter = null;

    public RangeIndexConfigElement(Element node, Map<String, String> namespaces) throws DatabaseConfigurationException {
        String match = node.getAttribute(MATCH_ATTR);
        if (!match.isEmpty()) {
            try {
                path = new NodePath(namespaces, match);
                if (path.length() == 0)
                    throw new DatabaseConfigurationException("Range index module: Invalid match path in collection config: " + match);
            } catch (IllegalArgumentException e) {
                throw new DatabaseConfigurationException("Range index module: invalid qname in configuration: " + e.getMessage());
            }
        } else if (node.hasAttribute(QNAME_ATTR)) {
            QName qname = LuceneIndexConfig.parseQName(node, namespaces);
            path = new NodePath(NodePath.SKIP);
            path.addComponent(qname);
            isQNameIndex = true;
        }
        String typeStr = node.getAttribute(TYPE_ATTR);
        if (!typeStr.isEmpty()) {
            try {
                this.type = indexType(Type.getType(typeStr));
            } catch (XPathException e) {
                throw new DatabaseConfigurationException("Invalid type declared for range index on " + match + ": " + typeStr);
            }
        }

        parseChildren(node);

        String collation = node.getAttribute("collation");
        if (!collation.isEmpty()) {
            analyzer.addCollation(collation);
            usesCollation = true;
            this.collation = collation;
        }
        includeNested = Configuration.parseBooleanAttribute(node, "nested", true);

        // normalize whitespace if whitespace="normalize"
        String whitespace = node.getAttribute("whitespace");
        if (!whitespace.isEmpty()) {
            if ("trim".equalsIgnoreCase(whitespace)) {
                wsTreatment = XMLString.SUPPRESS_BOTH;
            } else if ("normalize".equalsIgnoreCase(whitespace)) {
                wsTreatment = XMLString.NORMALIZE;
            }
        }

        caseSensitive = Configuration.parseBooleanAttribute(node, "case", true);
        final String custom = node.getAttribute("converter");
        if (!custom.isEmpty()) {
            try {
                final Class<?> customClass = Class.forName(custom);
                typeConverter = (TypeConverter) customClass.getDeclaredConstructor().newInstance();
            } catch (ClassNotFoundException e) {
                RangeIndex.LOG.warn("Class for custom-type not found: {}", custom);
            } catch (InstantiationException | IllegalAccessException | InvocationTargetException | NoSuchMethodException e) {
                RangeIndex.LOG.warn("Failed to initialize custom-type: {}", custom, e);
            }
        }
    }

    private void parseChildren(final Node root) throws DatabaseConfigurationException {
        Node child = root.getFirstChild();
        while (child != null) {
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                if (FILTER_ELEMENT.equals(child.getLocalName())) {
                    analyzer.addFilter((Element) child);
                }
            }
            child = child.getNextSibling();
        }
    }

    public Field convertToField(String fieldName, String content) throws IOException {
        // check if a converter is defined for this index to handle on-the-fly conversions
        final TypeConverter custom = getTypeConverter(fieldName);
        if (custom != null) {
            return custom.toField(fieldName, content);
        }
        // no converter: handle default types
        try {
            return typedField(fieldName, getType(fieldName), content);
        } catch (NumberFormatException | XPathException e) {
            // wrong type: ignore
        }
        return null;
    }

    /**
     * The type that the index holds the values of a declared type as: the types derived from {@code xs:integer} are held
     * as {@code xs:integer} and those derived from {@code xs:string} as {@code xs:string}, so that a value or a key
     * outside the derived type compares as it does without an index. {@code xs:float} is held as {@code xs:double},
     * which is how an untyped value compares with a number, even with a float.
     *
     * @param declared the type of the configuration
     * @return the type of the index
     */
    static int indexType(final int declared) {
        if (Type.subTypeOf(declared, Type.INTEGER)) {
            return Type.INTEGER;
        }
        if (Type.subTypeOf(declared, Type.STRING)) {
            return Type.STRING;
        }
        return declared == Type.FLOAT ? Type.DOUBLE : declared;
    }

    /**
     * The Lucene field of a value, read from the text as XPath casts it.
     */
    private static Field typedField(final String fieldName, final int fieldType, final String content) throws XPathException {
        return switch (fieldType) {
            // integers and decimals are held as doubles, which is how an untyped value compares with a number: "5.0" is
            // found by 5, and "5.5" is above it
            case Type.INTEGER, Type.DECIMAL, Type.DOUBLE ->
                    new DoubleField(fieldName, ((DoubleValue) cast(content, Type.DOUBLE)).getDouble(), Field.Store.NO);
            // "1" and "0" are held as "true" and "false", which sort as the booleans do
            case Type.BOOLEAN -> new TextField(fieldName, cast(content, Type.BOOLEAN).getStringValue(), Field.Store.NO);
            case Type.DATE -> new LongField(fieldName, dateToLong(new DateValue(content)), Field.Store.NO);
            case Type.TIME -> new LongField(fieldName, timeToLong(new TimeValue(content)), Field.Store.NO);
            case Type.DATE_TIME -> new TextField(fieldName, dateTimeToString(new DateTimeValue(content)), Field.Store.NO);
            default -> new TextField(fieldName, content, Field.Store.NO);
        };
    }

    private static AtomicValue cast(final String content, final int type) throws XPathException {
        return new StringValue(content).convertTo(type);
    }

    public static BytesRef convertToBytes(final AtomicValue content) throws XPathException {
        final BytesRefBuilder bytes = new BytesRefBuilder();
        final byte[] data;
        switch(content.getType()) {
            case Type.INTEGER:
            case Type.LONG:
            case Type.UNSIGNED_LONG:
                data = new byte[Long.BYTES];
                NumericUtils.longToSortableBytes(((IntegerValue)content).getLong(), data, 0);
                bytes.append(data, 0, data.length);
                break;

            case Type.SHORT:
            case Type.UNSIGNED_SHORT:
            case Type.INT:
            case Type.UNSIGNED_INT:
                data = new byte[Integer.BYTES];
                NumericUtils.intToSortableBytes(((IntegerValue)content).getInt(), data, 0);
                bytes.append(data, 0, data.length);
                break;

            case Type.DECIMAL:
                data = new byte[Long.BYTES];
                NumericUtils.longToSortableBytes(NumericUtils.doubleToSortableLong(((DecimalValue)content).getDouble()), data, 0);
                bytes.append(data, 0, data.length);
                break;

            case Type.DOUBLE:
                data = new byte[Long.BYTES];
                NumericUtils.longToSortableBytes(NumericUtils.doubleToSortableLong(((DoubleValue)content).getDouble()), data, 0);
                bytes.append(data, 0, data.length);
                break;

            case Type.FLOAT:
                data = new byte[Integer.BYTES];
                NumericUtils.intToSortableBytes(NumericUtils.floatToSortableInt(((FloatValue)content).getValue()), data, 0);
                bytes.append(data, 0, data.length);
                break;

            case Type.DATE:
                data = new byte[Long.BYTES];
                NumericUtils.longToSortableBytes(dateToLong((DateValue)content), data, 0);
                bytes.append(data, 0, data.length);
                break;

            case Type.TIME:
                data = new byte[Long.BYTES];
                NumericUtils.longToSortableBytes(timeToLong((TimeValue) content), data, 0);
                bytes.append(data, 0, data.length);
                break;

            case Type.DATE_TIME:
                final String dt = dateTimeToString((DateTimeValue) content);
                bytes.copyChars(dt);
                break;

            default:
                bytes.copyChars(content.getStringValue());
        }
        return bytes.toBytesRef();
    }

    public static long dateToLong(DateValue date) {
        final XMLGregorianCalendar utccal = date.calendar.normalize();
        return ((long)utccal.getYear() << 16) + ((long)utccal.getMonth() << 8) + ((long)utccal.getDay());
    }

    public static long timeToLong(TimeValue time) {
        return time.getTimeInMillis();
    }

    public static String dateTimeToString(DateTimeValue dtv) {
        final XMLGregorianCalendar utccal = dtv.calendar.normalize();
        final StringBuilder sb = new StringBuilder();
        formatNumber(utccal.getMillisecond(), 3, sb);
        formatNumber(utccal.getSecond(), 2, sb);
        formatNumber(utccal.getMinute(), 2, sb);
        formatNumber(utccal.getHour(), 2, sb);
        formatNumber(utccal.getDay(), 2, sb);
        formatNumber(utccal.getMonth(), 2, sb);
        formatYear(utccal.getYear(), sb);
        return sb.toString();
    }

    /**
     * Puts the year before the rest of a dateTime term, so that the terms sort as the years do. The years 0000 to 9999
     * take four digits. Any other year takes a mark that sorts before or after the digits, and ten digits.
     */
    private static void formatYear(final int year, final StringBuilder sb) {
        if (year < 0) {
            formatNumber(year + YEAR_OFFSET, LONG_YEAR_DIGITS, sb);
            sb.insert(0, '-');
        } else if (year > 9999) {
            formatNumber(year, LONG_YEAR_DIGITS, sb);
            sb.insert(0, 'A');
        } else {
            formatNumber(year, 4, sb);
        }
    }

    public static void formatNumber(int number, int digits, StringBuilder sb) {
        int count = 0;
        long n = number;
        while (n > 0) {
            final int digit = '0' + (int)n % 10;
            sb.insert(0, (char)digit);
            count++;
            if (count == digits) {
                break;
            }
            n = n / 10;
        }
        if (count < digits) {
            for (int i = count; i < digits; i++) {
                sb.insert(0, '0');
            }
        }
    }

    public TextCollector getCollector(NodePath path) {
        return new SimpleTextCollector(this, includeNested, wsTreatment, caseSensitive);
    }

    public Analyzer getAnalyzer() {
        return analyzer;
    }

    public Analyzer getAnalyzer(String field) {
        return analyzer;
    }

    public boolean isCaseSensitive(String fieldName) {
        return caseSensitive;
    }

    /**
     * Returns the whitespace treatment for this index
     * (e.g. {@link XMLString#SUPPRESS_NONE}, {@link XMLString#SUPPRESS_BOTH}, {@link XMLString#NORMALIZE}).
     */
    public int getWsTreatment() {
        return wsTreatment;
    }

    public boolean usesCollation() {
        return usesCollation;
    }

    /**
     * The collation the index compares with, as configured.
     *
     * @return the collation URI, or null if the index compares by codepoint (or case-insensitively, with
     *     {@code case="no"})
     */
    public @Nullable String getCollation() {
        return collation;
    }

    /**
     * The collator the index compares with.
     *
     * @return the collator, built from {@link #getCollation()} and frozen, or null if the index compares by codepoint
     *     (or case-insensitively, with {@code case="no"})
     */
    public @Nullable Collator getCollator() {
        return analyzer.getCollator();
    }

    /**
     * Whether the index runs its keys through filters ({@code <filter>}), so that it does not compare the strings as
     * they are.
     *
     * @return true if the configuration has at least one filter
     */
    public boolean hasFilters() {
        return analyzer.hasFilters();
    }

    public boolean isComplex() {
        return false;
    }

    public int getType(String fieldName) {
        // no fields: return type
        return type;
    }

    public int getType() {
        return type;
    }

    public TypeConverter getTypeConverter(String fieldName) {
        return typeConverter;
    }

    public NodePath getNodePath() {
        return path;
    }

    public void add(RangeIndexConfigElement config) {
        if (nextConfig == null)
            nextConfig = config;
        else
            nextConfig.add(config);
    }

    public RangeIndexConfigElement getNext() {
        return nextConfig;
    }

    public boolean match(NodePath other) {
        if (isQNameIndex) {
            final QName qn1 = path.getLastComponent();
            final QName qn2 = other.getLastComponent();
            return qn1.getNameType() == qn2.getNameType() && qn2.equals(qn1);
        }
        return other.match(path);
    }

    public boolean find(NodePath other) {
        return match(other);
    }
}
