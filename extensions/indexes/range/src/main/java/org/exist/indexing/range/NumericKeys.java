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

import org.apache.lucene.index.BinaryDocValues;
import org.apache.lucene.index.IndexReader;
import org.apache.lucene.index.LeafReader;
import org.apache.lucene.index.LeafReaderContext;
import org.apache.lucene.index.NumericDocValues;
import org.apache.lucene.index.SortedNumericDocValues;
import org.apache.lucene.search.DocIdSetIterator;
import org.apache.lucene.util.Bits;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.NumericUtils;
import org.exist.dom.persistent.DocumentImpl;
import org.exist.dom.persistent.DocumentSet;
import org.exist.dom.persistent.NodeSet;
import org.exist.numbering.NodeId;
import org.exist.storage.BrokerPool;
import org.exist.util.ByteConversion;
import org.exist.util.Occurrences;
import org.exist.xquery.XPathException;
import org.exist.xquery.value.DateValue;
import org.exist.xquery.value.NumericValue;
import org.exist.xquery.value.StringValue;
import org.exist.xquery.value.Type;

import java.io.IOException;
import java.time.DateTimeException;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.Map;

import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_DOC_ID;
import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_NODE_ID;

/**
 * Lists the keys of a range index on integer, decimal, double or date values.
 *
 * Such a value is written as a Lucene numeric field: points and sorted numeric doc values, and no terms. The listing of
 * the keys of a string index walks the terms of a field and finds nothing here, so the keys are read from the doc
 * values and decoded to the Java type that stands for the index type: {@link Double} and
 * {@link LocalDate}. An integer index holds doubles; it lists a whole number as a {@link Long} and any other value,
 * such as 5.5 or INF, as a {@link Double}.
 */
final class NumericKeys {

    /** The order of the keys: numbers by value, whatever their Java type, everything else by its own order. */
    @SuppressWarnings({"rawtypes", "unchecked"})
    static final Comparator<Comparable> ORDER = (a, b) ->
            a instanceof final Number x && b instanceof final Number y
                    ? Double.compare(x.doubleValue(), y.doubleValue())
                    : a.compareTo(b);

    private NumericKeys() {
    }

    /**
     * Whether an index of this type writes numeric fields that {@link #scan} lists.
     *
     * @param type the type of the index, a constant of {@link Type}
     * @return true for the integer, decimal, double and date types
     */
    static boolean isNumeric(final int type) {
        return isIntegral(type) || type == Type.DOUBLE || type == Type.DECIMAL || type == Type.DATE;
    }

    private static boolean isIntegral(final int type) {
        return Type.subTypeOf(type, Type.INTEGER);
    }

    /**
     * Decodes a doc value to the key it stands for, the inverse of
     * {@link RangeIndexConfigElement#convertToField(String, String)}.
     *
     * @param type the type of the index
     * @param value the doc value
     * @return the key, or null if the value stands for none
     */
    @SuppressWarnings("rawtypes")
    static Comparable decode(final int type, final long value) {
        if (isIntegral(type)) {
            return integral(NumericUtils.sortableLongToDouble(value));
        }
        return switch (type) {
            case Type.DOUBLE, Type.DECIMAL -> NumericUtils.sortableLongToDouble(value);
            case Type.DATE -> decodeDate(value);
            default -> null;
        };
    }

    @SuppressWarnings("rawtypes")
    private static Comparable integral(final double value) {
        if (value == Math.rint(value) && value >= Long.MIN_VALUE && value < Long.MAX_VALUE) {
            return (long) value;
        }
        return value;
    }

    private static LocalDate decodeDate(final long value) {
        try {
            return LocalDate.of((int) (value >> 16), (int) ((value >> 8) & 0xFF), (int) (value & 0xFF));
        } catch (final DateTimeException e) {
            return null;
        }
    }

    /**
     * Reads the start value of a listing as a key of the index type: keys below it are not listed.
     *
     * @param type the type of the index
     * @param start the start value as text, or null or empty for none
     * @return the lower bound, or null if there is none
     * @throws XPathException if the start value cannot be cast to the type that the index holds
     */
    @SuppressWarnings("rawtypes")
    static Comparable lowerBound(final int type, final String start) throws XPathException {
        if (start == null || start.isEmpty()) {
            return null;
        }
        if (type == Type.DATE) {
            return decode(type, RangeIndexConfigElement.dateToLong(new DateValue(start.trim())));
        }
        // as XPath casts, which reads INF and -INF
        return ((NumericValue) new StringValue(start).convertTo(Type.DOUBLE)).getDouble();
    }

    /**
     * Adds the keys of a numeric field, with the documents they occur in and how often, to the map.
     *
     * @param pool the broker pool, which makes the node ids
     * @param reader the reader of the index
     * @param field the name of the field
     * @param type the type of the index
     * @param docs the documents to list the keys of
     * @param nodes the nodes to restrict the listing to, or null
     * @param lower the lowest key to list, or null
     * @param map receives the keys, ordered by {@link #ORDER}
     * @throws IOException if the index cannot be read
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    static void scan(final BrokerPool pool, final IndexReader reader, final String field, final int type, final DocumentSet docs,
            final NodeSet nodes, final Comparable lower, final Map<Comparable, Occurrences> map) throws IOException {
        for (final LeafReaderContext context : reader.leaves()) {
            final LeafReader leafReader = context.reader();
            final SortedNumericDocValues values = leafReader.getSortedNumericDocValues(field);
            if (values == null) {
                continue;
            }
            final SortedNumericDocValues sortedDocIds = leafReader.getSortedNumericDocValues(FIELD_DOC_ID);
            final NumericDocValues numericDocIds = leafReader.getNumericDocValues(FIELD_DOC_ID);
            final BinaryDocValues nodeIds = leafReader.getBinaryDocValues(FIELD_NODE_ID);
            final Bits liveDocs = leafReader.getLiveDocs();
            while (values.nextDoc() != DocIdSetIterator.NO_MORE_DOCS) {
                final int luceneDoc = values.docID();
                if (liveDocs != null && !liveDocs.get(luceneDoc)) {
                    continue;
                }
                final DocumentImpl doc = docs.getDoc(docId(leafReader, sortedDocIds, numericDocIds, luceneDoc));
                if (doc == null || !inContext(pool, nodes, nodeIds, doc, luceneDoc)) {
                    continue;
                }
                for (int i = 0; i < values.docValueCount(); i++) {
                    final Comparable key = decode(type, values.nextValue());
                    if (key != null && (lower == null || ORDER.compare(key, lower) >= 0)) {
                        final Occurrences occurrences = map.computeIfAbsent(key, Occurrences::new);
                        occurrences.addDocument(doc);
                        occurrences.addOccurrences(1);
                    }
                }
            }
        }
    }

    private static int docId(final LeafReader leafReader, final SortedNumericDocValues sortedDocIds,
            final NumericDocValues numericDocIds, final int luceneDoc) throws IOException {
        if (sortedDocIds != null && sortedDocIds.advanceExact(luceneDoc)) {
            return (int) sortedDocIds.nextValue();
        }
        if (numericDocIds != null && numericDocIds.advanceExact(luceneDoc)) {
            return (int) numericDocIds.longValue();
        }
        return leafReader.storedFields().document(luceneDoc).getField(FIELD_DOC_ID).numericValue().intValue();
    }

    private static boolean inContext(final BrokerPool pool, final NodeSet nodes, final BinaryDocValues nodeIds,
            final DocumentImpl doc, final int luceneDoc) throws IOException {
        if (nodes == null || nodeIds == null || !nodeIds.advanceExact(luceneDoc)) {
            return true;
        }
        final BytesRef ref = nodeIds.binaryValue();
        final int units = ByteConversion.byteToShortH(ref.bytes, ref.offset);
        final NodeId nodeId = pool.getNodeFactory().createFromData(units, ref.bytes, ref.offset + 2);
        return nodes.get(doc, nodeId) != null;
    }
}
