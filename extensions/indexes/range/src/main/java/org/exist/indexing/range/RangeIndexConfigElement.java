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
import org.apache.lucene.document.Field;
import org.exist.dom.QName;
import org.exist.indexing.lucene.LuceneFieldNames;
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
import java.util.Objects;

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
    private KeyDomain domain = KeyDomain.TEXT;
    private RangeIndexConfigElement nextConfig = null;
    protected boolean isQNameIndex = false;
    protected RangeIndexAnalyzer analyzer = new RangeIndexAnalyzer();
    protected boolean includeNested = false;
    protected boolean caseSensitive = true;
    protected boolean usesCollation = false;
    @Nullable protected String collation = null;
    protected int wsTreatment = XMLString.SUPPRESS_NONE;
    // a converter that the configuration names and that could not be created
    @Nullable private String missingConverter = null;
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
                this.type = Type.getType(typeStr);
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
                missingConverter = custom;
            } catch (InstantiationException | IllegalAccessException | InvocationTargetException | NoSuchMethodException e) {
                RangeIndex.LOG.warn("Failed to initialize custom-type: {}", custom, e);
                missingConverter = custom;
            }
        }
        // after the converter, which the type of the keys depends on
        domain = KeyDomain.of(type, typeConverter != null);
        type = domain.keyType(type);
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

    /**
     * @return the converter that the configuration names and that could not be created, or null
     */
    @Nullable String getMissingConverter() {
        return missingConverter;
    }

    /**
     * The text that the index reads of a collected field. A value that is cast to a type is read as written: in lower
     * case, as {@code case="no"} asks for, "INF" or "2020-01-01T00:00:00Z" cannot be read.
     *
     * @param fieldName the field
     * @param collected what was collected of the node
     * @return the text for {@link #convertToField}
     */
    String indexedText(final String fieldName, final TextCollector.Field collected) {
        final boolean cast = getTypeConverter(fieldName) == null && getDomain(fieldName) != KeyDomain.TEXT;
        return cast ? collected.getRawContent() : collected.getContent();
    }

    /**
     * @param other an earlier configuration of the same name
     * @return whether this configuration indexes nothing that the other does not: a configuration with fields or with
     *     filters is never taken to repeat one
     */
    boolean repeats(final RangeIndexConfigElement other) {
        return !isComplex() && !other.isComplex() && !hasFilters() && !other.hasFilters()
                && isQNameIndex == other.isQNameIndex && path.toString().equals(other.path.toString())
                && domain == other.domain && type == other.type && includeNested == other.includeNested
                && wsTreatment == other.wsTreatment && caseSensitive == other.caseSensitive
                && Objects.equals(collation, other.collation)
                && Objects.equals(converterClass(typeConverter), converterClass(other.typeConverter));
    }

    static Class<?> converterClass(@Nullable final TypeConverter converter) {
        return converter == null ? null : converter.getClass();
    }

    public Field convertToField(String fieldName, String content) throws IOException {
        final Field field = build(fieldName, fieldName, content);
        if (field == null) {
            return null;
        }
        // build it again if content of its kind is held under another name
        final String luceneName = LuceneFieldNames.fieldName(fieldName, field);
        return luceneName.equals(fieldName) ? field : build(fieldName, luceneName, content);
    }

    private Field build(final String fieldName, final String luceneName, final String content) throws IOException {
        // check if a converter is defined for this index to handle on-the-fly conversions
        final TypeConverter custom = getTypeConverter(fieldName);
        if (custom != null) {
            return custom.toField(luceneName, content);
        }
        // no converter: handle default types
        try {
            final KeyDomain fieldDomain = getDomain(fieldName);
            return (fieldDomain != null ? fieldDomain : KeyDomain.TEXT).field(luceneName, content);
        } catch (NumberFormatException | XPathException e) {
            // wrong type: ignore
        }
        return null;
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

    /**
     * @param fieldName the field, ignored by a configuration without fields
     * @return the domain of the index, or null if the configuration has no such field
     */
    @Nullable KeyDomain getDomain(final String fieldName) {
        return domain;
    }

    /**
     * @return the domain of the index
     */
    KeyDomain getDomain() {
        return domain;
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

    public boolean match(final NodePath other) {
        if (isQNameIndex) {
            final QName qn1 = path.getLastComponent();
            final QName qn2 = other.getLastComponent();
            return qn1.getNameType() == qn2.getNameType() && qn2.equals(qn1);
        }
        // A simple index covers the whole path to a node. A // can span more than one possible
        // start of the suffix, for example //b in /a/b/c/b. Retry from the last // in that case.
        int pattern = 0;
        int step = 0;
        int suffix = -1;
        int retry = 0;
        while (step < other.length()) {
            final QName expected = pattern < path.length() ? path.getComponent(pattern) : null;
            if (expected == NodePath.SKIP) {
                pattern++;
                suffix = pattern;
                retry = step;
            } else if (expected != null && sameStep(expected, other.getComponent(step))) {
                pattern++;
                step++;
            } else if (suffix >= 0) {
                pattern = suffix;
                retry++;
                step = retry;
            } else {
                return false;
            }
        }
        return pattern == path.length();
    }

    private static boolean sameStep(final QName expected, final QName actual) {
        // A query's // can also stand for no step at all. It cannot satisfy a required *.
        return actual != NodePath.SKIP
                && (expected == NodePath.WILDCARD
                        || (expected.getNameType() == actual.getNameType() && expected.equals(actual)));
    }

    public boolean find(final NodePath other) {
        // At storage time configurations are looked up by the last name. A final * has no such entry.
        return path.getLastComponent() != NodePath.WILDCARD && match(other);
    }
}
