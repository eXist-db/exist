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
package org.exist.indexing.lucene;

import org.apache.lucene.document.BinaryDocValuesField;
import org.apache.lucene.document.DoubleField;
import org.apache.lucene.document.FloatField;
import org.apache.lucene.document.IntField;
import org.apache.lucene.document.LongField;
import org.apache.lucene.index.IndexableField;
import org.exist.dom.QName;
import org.exist.dom.persistent.SymbolTable;
import org.exist.storage.ElementValue;
import org.exist.util.DatabaseConfigurationException;
import org.exist.util.XMLNames;

import org.jspecify.annotations.Nullable;
import java.util.List;
import javax.xml.XMLConstants;

/**
 * The Lucene field names of the full-text and range indexes. A field a collection configuration names is an
 * {@code xs:NCName}, which has no colon; every name the indexes add themselves has one, in the form
 * {@code kind:payload}. So a configured field can never take the name of one of the index's own fields, and the
 * names of elements and attributes can be told from configured fields by their prefix alone.
 */
public final class LuceneFieldNames {

    private static final String INTERNAL_PREFIX = "exist:";

    public static final String FIELD_NODE_ID = INTERNAL_PREFIX + "nodeId";
    /** DocValues-only field for nodeId; avoids conflict with indexed Field of same name (LUCENE-6019). */
    public static final String FIELD_NODE_ID_DV = INTERNAL_PREFIX + "nodeIdValues";
    public static final String FIELD_DOC_ID = INTERNAL_PREFIX + "docId";
    public static final String FIELD_DOC_ID_KEYWORD = INTERNAL_PREFIX + "docIdKeyword";
    public static final String FIELD_DOC_URI = INTERNAL_PREFIX + "docUri";
    /** Per-document boost for attribute/config-based scoring (Lucene 10: index-time boost via FloatDocValues) */
    public static final String FIELD_BOOST = INTERNAL_PREFIX + "boost";
    /** Identifies which index config created the Lucene doc; used to filter when multiple indexes share a collection. */
    public static final String FIELD_INDEX_TYPE = INTERNAL_PREFIX + "indexType";
    /** The range index's storage address of a node. */
    public static final String FIELD_ADDRESS = INTERNAL_PREFIX + "address";
    /** The range index's id of a node, document id and node id, by which its entries are removed. */
    public static final String FIELD_ID = INTERNAL_PREFIX + "id";

    private static final String QNAME_PREFIX = "qn:";

    private static final String VECTOR_PREFIX = "vec:";

    // fields other than text, by the kind of their content, see fieldName
    private static final String LONG_PREFIX = "long:";
    private static final String INT_PREFIX = "int:";
    private static final String DOUBLE_PREFIX = "double:";
    private static final String FLOAT_PREFIX = "float:";
    private static final String BINARY_PREFIX = "bin:";
    private static final List<String> KIND_PREFIXES =
            List.of(LONG_PREFIX, INT_PREFIX, DOUBLE_PREFIX, FLOAT_PREFIX, BINARY_PREFIX);

    private LuceneFieldNames() {
    }

    /**
     * Whether a name can be a field a collection configuration names, as opposed to one of the index's own.
     *
     * @param name the field name
     * @return true if the name is an NCName
     */
    public static boolean isConfiguredName(final String name) {
        return XMLNames.isNCName(name);
    }

    /**
     * Whether a field is one of the index's own, such as {@link #FIELD_DOC_ID}, rather than a configured field or the
     * entries of an element or attribute.
     *
     * @param name the field name
     * @return true for the index's own fields
     */
    public static boolean isInternal(final String name) {
        return name.startsWith(INTERNAL_PREFIX);
    }

    /**
     * Checks the name a collection configuration gives a field.
     *
     * @param name the name
     * @param element the configuration element, for the error message
     * @throws DatabaseConfigurationException if the name is not an NCName
     */
    public static void checkConfiguredName(final String name, final String element) throws DatabaseConfigurationException {
        if (!isConfiguredName(name)) {
            throw new DatabaseConfigurationException("Invalid config: the name of " + element + " must be an NCName, without a colon: '" + name + "'");
        }
    }

    /**
     * A Lucene field holds one kind of content in the whole index, and two collections may give one name two types. A
     * field of text is named as configured, as a query by name asks for it; any other kind is named after its kind too,
     * which no query by name can ask for. The name follows from the field built, so no reader or writer needs the
     * configuration of a collection.
     *
     * @param name the configured or encoded name
     * @param field a field of the content, whatever it is called
     * @return the name of the Lucene field for such content
     */
    public static String fieldName(final String name, final IndexableField field) {
        return switch (field) {
            case final LongField ignored -> LONG_PREFIX + name;
            case final IntField ignored -> INT_PREFIX + name;
            case final DoubleField ignored -> DOUBLE_PREFIX + name;
            case final FloatField ignored -> FLOAT_PREFIX + name;
            case final BinaryDocValuesField ignored -> binaryField(name);
            default -> name;
        };
    }

    /**
     * @param name the configured or encoded name
     * @param value a number as a point holds it: a Long, Integer, Double or Float
     * @return the name of the Lucene field with the points of that kind
     */
    public static String pointField(final String name, final Number value) {
        return switch (value) {
            case final Long ignored -> LONG_PREFIX + name;
            case final Integer ignored -> INT_PREFIX + name;
            case final Double ignored -> DOUBLE_PREFIX + name;
            case final Float ignored -> FLOAT_PREFIX + name;
            default -> throw new IllegalStateException("not a point: " + value.getClass());
        };
    }

    /**
     * @param name the configured name
     * @return the name of the Lucene field with the binary doc values of that name
     */
    public static String binaryField(final String name) {
        return BINARY_PREFIX + name;
    }

    /**
     * @param name the configured or encoded name
     * @return every name under which a value of that name may be, text first
     */
    public static List<String> fieldNames(final String name) {
        return List.of(name, LONG_PREFIX + name, INT_PREFIX + name, DOUBLE_PREFIX + name, FLOAT_PREFIX + name,
                binaryField(name));
    }

    /**
     * @param field the name of a Lucene field
     * @return the configured or encoded name it stands for
     */
    public static String logicalName(final String field) {
        for (final String prefix : KIND_PREFIXES) {
            if (field.startsWith(prefix)) {
                return field.substring(prefix.length());
            }
        }
        return field;
    }

    /**
     * The field a vector field's vectors are in: its configured name and its dimension, after the prefix
     * {@code vec:}. Lucene allows one dimension per field name, so the dimension is part of the name, and a vector
     * field name can be configured with different dimensions in different collections.
     *
     * @param name the configured name of the vector field
     * @param dimension the dimension of its vectors
     * @return the field name
     */
    public static String vectorField(final String name, final int dimension) {
        return VECTOR_PREFIX + name + ':' + dimension;
    }

    /**
     * Whether a field holds the vectors of a vector field, see {@link #vectorField}.
     *
     * @param name the field name
     * @return true for the field of a vector field's vectors
     */
    public static boolean isVectorField(final String name) {
        return name.startsWith(VECTOR_PREFIX);
    }

    /**
     * The configured name of a vector field, from the field its vectors are in.
     *
     * @param field a field for which {@link #isVectorField} is true
     * @return the name
     */
    public static String vectorFieldName(final String field) {
        return field.substring(VECTOR_PREFIX.length(), field.lastIndexOf(':'));
    }

    /**
     * The dimension of a vector field's vectors, from the field they are in.
     *
     * @param field a field for which {@link #isVectorField} is true
     * @return the dimension
     */
    public static int vectorFieldDimension(final String field) {
        return Integer.parseInt(field.substring(field.lastIndexOf(':') + 1));
    }

    /**
     * The field name of an element's or attribute's entries: its namespace and local name by their ids in the symbol
     * table, as hexadecimal, after the prefix {@code qn:}.
     *
     * @param qname the name
     * @param symbols the symbol table
     * @return the field name
     */
    public static String encodeQName(final QName qname, final SymbolTable symbols) {
        final short namespaceId = symbols.getNSSymbol(qname.getNamespaceURI());
        final short localNameId = symbols.getSymbol(qname.getLocalPart());
        final long nameId = qname.getNameType() | (namespaceId & 0xFFFF) << 16 | (localNameId & 0xFFFFFFFFL) << 32;
        return QNAME_PREFIX + Long.toHexString(nameId);
    }

    /**
     * The element or attribute name a field holds the entries of.
     *
     * @param field the field name
     * @param symbols the symbol table
     * @return the name, or null if the field is not an element's or attribute's
     */
    public static @Nullable QName decodeQName(final String field, final SymbolTable symbols) {
        if (!field.startsWith(QNAME_PREFIX)) {
            return null;
        }
        final long l;
        try {
            // encodeQName writes the long as unsigned
            l = Long.parseUnsignedLong(field, QNAME_PREFIX.length(), field.length(), 16);
        } catch (final NumberFormatException e) {
            return null;
        }
        final byte type = (byte) (l & 0xFFL);
        if (type != ElementValue.ELEMENT && type != ElementValue.ATTRIBUTE) {
            return null;
        }
        final String localName = symbols.getName((short) ((l >>> 32) & 0xFFFFL));
        if (localName == null || localName.isEmpty()) {
            return null;
        }
        final String namespaceURI = symbols.getNamespace((short) ((l >>> 16) & 0xFFFFL));
        return new QName(localName, namespaceURI, XMLConstants.DEFAULT_NS_PREFIX, type);
    }
}
