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
import org.exist.dom.persistent.DocumentImpl;
import org.exist.dom.persistent.DocumentSet;
import org.exist.dom.persistent.NodeSet;
import org.exist.numbering.NodeId;
import org.exist.storage.BrokerPool;
import org.exist.util.ByteConversion;
import org.exist.util.Occurrences;

import java.io.IOException;
import java.util.Comparator;
import java.util.Map;

import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_DOC_ID;
import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_NODE_ID;

/**
 * Lists the keys of a range index that are held as points: they have no terms to walk, so they are read from the doc
 * values, as {@link KeyDomain#listed} gives them.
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
     * Adds the keys of a numeric field, with the documents they occur in and how often, to the map.
     *
     * @param pool the broker pool, which makes the node ids
     * @param reader the reader of the index
     * @param field the name of the field
     * @param domain the domain of the index
     * @param docs the documents to list the keys of
     * @param nodes the nodes to restrict the listing to, or null
     * @param lower the lowest key to list, or null
     * @param map receives the keys, ordered by {@link #ORDER}
     * @throws IOException if the index cannot be read
     */
    @SuppressWarnings({"rawtypes", "unchecked"})
    static void scan(final BrokerPool pool, final IndexReader reader, final String field, final KeyDomain domain, final DocumentSet docs,
            final NodeSet nodes, final Comparable lower, final Map<Comparable, Occurrences> map) throws IOException {
        for (final String luceneField : domain.listedFields(field)) {
            scanField(pool, reader, luceneField, domain, docs, nodes, lower, map);
        }
    }

    @SuppressWarnings({"rawtypes", "unchecked"})
    private static void scanField(final BrokerPool pool, final IndexReader reader, final String field, final KeyDomain domain,
            final DocumentSet docs, final NodeSet nodes, final Comparable lower, final Map<Comparable, Occurrences> map) throws IOException {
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
                    final Comparable key = domain.listed(values.nextValue());
                    if (key != null && (lower == null || atLeast(key, lower))) {
                        final Occurrences occurrences = map.computeIfAbsent(key, Occurrences::new);
                        occurrences.addDocument(doc);
                        occurrences.addOccurrences(1);
                    }
                }
            }
        }
    }

    /** Whether a key is listed from a start value; NaN is not at least any value. */
    @SuppressWarnings("rawtypes")
    private static boolean atLeast(final Comparable key, final Comparable lower) {
        if (key instanceof final Number number && Double.isNaN(number.doubleValue())) {
            return false;
        }
        return ORDER.compare(key, lower) >= 0;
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
