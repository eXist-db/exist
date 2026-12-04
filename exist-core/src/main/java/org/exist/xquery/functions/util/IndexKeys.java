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
package org.exist.xquery.functions.util;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.dom.persistent.DocumentSet;
import org.exist.dom.persistent.NodeSet;
import org.exist.dom.QName;
import org.exist.indexing.IndexWorker;
import org.exist.indexing.OrderedValuesIndex;
import org.exist.indexing.QNamedKeysIndex;
import org.exist.storage.DBBroker;
import org.exist.storage.IndexSpec;
import org.exist.storage.Indexable;
import org.exist.util.Occurrences;
import org.exist.util.ValueOccurrences;
import org.exist.xquery.*;
import org.exist.xquery.value.*;

import java.time.LocalDate;
import java.util.*;

/**
 * @author wolf
 * 
 */
public class IndexKeys extends BasicFunction {
	
	protected static final Logger logger = LogManager.getLogger(IndexKeys.class);

    /** The name the range index module has in {@code conf.xml}; the one the five argument form takes. */
    private static final String RANGE_INDEX = "range-index";

    public final static FunctionSignature[] signatures = {
    	new FunctionSignature(
                new QName("index-keys", UtilModule.NAMESPACE_URI, UtilModule.PREFIX),
                "Can be used to query existing range indexes defined on a set of nodes. " +
                "All index keys defined for the given node set are reported to a callback function. " +
                "The function will check for indexes defined on path as well as indexes defined by QName. ",
                new SequenceType[] {
                    new FunctionParameterSequenceType("node-set", Type.NODE, Cardinality.ZERO_OR_MORE, "The node set"),
                    new FunctionParameterSequenceType("start-value", Type.ANY_ATOMIC_TYPE, Cardinality.ZERO_OR_ONE, "Only index keys of the same type but being greater than $start-value will be reported for non-string types. For string types, only keys starting with the given prefix are reported."),
                    new FunctionParameterSequenceType("function-reference", Type.FUNCTION, Cardinality.EXACTLY_ONE, "The function reference as created by the util:function function. " +
                "It can be an arbitrary user-defined function, but it should take exactly 2 arguments: " +
                "1) the current index key as found in the range index as an atomic value, 2) a sequence " +
                "containing three int values: a) the overall frequency of the key within the node set, " +
                "b) the number of distinct documents in the node set the key occurs in, " +
                "c) the current position of the key in the whole list of keys returned."),
                    new FunctionParameterSequenceType("max-number-returned", Type.INTEGER, Cardinality.ZERO_OR_ONE, "The maximum number of returned keys")
                 },
            new FunctionReturnSequenceType(Type.ITEM, Cardinality.ZERO_OR_MORE, "the results of the eval of the $function-reference")),
    	new FunctionSignature(
                new QName("index-keys", UtilModule.NAMESPACE_URI, UtilModule.PREFIX),
                "Can be used to query existing range indexes defined on a set of nodes. " +
                "All index keys defined for the given node set are reported to a callback function. " +
                "The function will check for indexes defined on path as well as indexes defined by QName. ",
                new SequenceType[] {
                    new FunctionParameterSequenceType("node-set", Type.NODE, Cardinality.ZERO_OR_MORE, "The node set"),
                    new FunctionParameterSequenceType("start-value", Type.ANY_ATOMIC_TYPE, Cardinality.ZERO_OR_ONE, "Only index keys of the same type but being greater than $start-value will be reported for non-string types. For string types, only keys starting with the given prefix are reported."),
                    new FunctionParameterSequenceType("function-reference", Type.FUNCTION, Cardinality.EXACTLY_ONE, "The function reference as created by the util:function function. " +
                "It can be an arbitrary user-defined function, but it should take exactly 2 arguments: " +
                "1) the current index key as found in the range index as an atomic value, 2) a sequence " +
                "containing three int values: a) the overall frequency of the key within the node set, " +
                "b) the number of distinct documents in the node set the key occurs in, " +
                "c) the current position of the key in the whole list of keys returned."),
                    new FunctionParameterSequenceType("max-number-returned", Type.INTEGER, Cardinality.ZERO_OR_ONE , "The maximum number of returned keys"),
                    new FunctionParameterSequenceType("index", Type.STRING, Cardinality.EXACTLY_ONE, "The index in which the search is made")
                },
            new FunctionReturnSequenceType(Type.ITEM, Cardinality.ZERO_OR_MORE, "the results of the eval of the $function-reference")),
        new FunctionSignature(
                new QName("index-keys-by-qname", UtilModule.NAMESPACE_URI, UtilModule.PREFIX),
                "Can be used to query existing range indexes defined on a set of nodes. " +
                "All index keys defined for the given node set are reported to a callback function. " +
                "The function will check for indexes defined on path as well as indexes defined by QName. ",
                new SequenceType[] {
                    new FunctionParameterSequenceType("qname", Type.QNAME, Cardinality.ZERO_OR_MORE, "The node set"),
                    new FunctionParameterSequenceType("start-value", Type.ANY_ATOMIC_TYPE, Cardinality.ZERO_OR_ONE, "Only index keys of the same type but being greater than $start-value will be reported for non-string types. For string types, only keys starting with the given prefix are reported."),
                    new FunctionParameterSequenceType("function-reference", Type.FUNCTION, Cardinality.EXACTLY_ONE, "The function reference as created by the util:function function. " +
                "It can be an arbitrary user-defined function, but it should take exactly 2 arguments: " +
                "1) the current index key as found in the range index as an atomic value, 2) a sequence " +
                "containing three int values: a) the overall frequency of the key within the node set, " +
                "b) the number of distinct documents in the node set the key occurs in, " +
                "c) the current position of the key in the whole list of keys returned."),
                    new FunctionParameterSequenceType("max-number-returned", Type.INTEGER, Cardinality.ZERO_OR_ONE, "The maximum number of returned keys"),
                    new FunctionParameterSequenceType("index", Type.STRING, Cardinality.EXACTLY_ONE, "The index in which the search is made")
                 },
            new FunctionReturnSequenceType(Type.ITEM, Cardinality.ZERO_OR_MORE, "the results of the eval of the $function-reference")),
    };

    public IndexKeys(XQueryContext context, FunctionSignature signature) {
        super(context, signature);
    }

    /*
     * (non-Javadoc)
     * 
     * @see org.exist.xquery.BasicFunction#eval(org.exist.xquery.value.Sequence[],
     *      org.exist.xquery.value.Sequence)
     */
    public Sequence eval(Sequence[] args, Sequence contextSequence)
            throws XPathException {
        if (args[0].isEmpty())
            {return Sequence.EMPTY_SEQUENCE;}
        NodeSet nodes = null;
        DocumentSet docs = null;
        Sequence qnames = null;
        if (isCalledAs("index-keys-by-qname")) {
            qnames = args[0];
            docs = contextSequence == null ? context.getStaticallyKnownDocuments() : contextSequence.getDocumentSet();
        } else {
            nodes = args[0].toNodeSet();
            docs = nodes.getDocumentSet();
        }
        final Sequence result = new ValueSequence();
        try (final FunctionReference ref = (FunctionReference) args[2].itemAt(0)) {
            int max = -1;
            if (args[3].hasOne()) {
                max = ((IntegerValue) args[3].itemAt(0)).getInt();
            }
            // if we have 5 arguments, query the user-specified index
            if (this.getArgumentCount() == 5) {
                final IndexWorker indexWorker = context.getBroker().getIndexController().getWorkerByIndexName(args[4].itemAt(0).getStringValue());
                //Alternate design
                //IndexWorker indexWorker = context.getBroker().getBrokerPool().getIndexManager().getIndexByName(args[4].itemAt(0).getStringValue()).getWorker();
                if (indexWorker == null) {
                    throw new XPathException(this, "Unknown index: " + args[4].itemAt(0).getStringValue());
                }
                reportWorkerKeys(ref, indexWorker, args[1].getStringValue(), nodes, docs, qnames, max, result);
                // no index specified: use the legacy index, then a range index
            } else {
                reportKeysWithoutIndexName(ref, args[1], nodes, docs, qnames, max, result);
            }
        }
        logger.debug("Returning: {}", result.getItemCount());
        return result;
    }

    /**
     * The form without an index name: the keys of the legacy index, or, when it lists nothing for the nodes,
     * those of the range index.
     *
     * @param ref the callback function
     * @param start the start value, which may be empty
     * @param nodes the nodes to restrict the scan to, or null
     * @param docs the documents to scan
     * @param qnames the names to restrict the scan to, or null
     * @param max the maximum number of keys, or -1
     * @param result receives what the callback returns
     * @throws XPathException if the callback fails
     */
    private void reportKeysWithoutIndexName(final FunctionReference ref, final Sequence start, final NodeSet nodes,
            final DocumentSet docs, final Sequence qnames, final int max, final Sequence result) throws XPathException {
        final ValueOccurrences[] occur = scanLegacyIndex(docs, nodes, start);
        if (occur.length == 0) {
            // the legacy index holds nothing for these nodes: a range index configured for them answers instead
            final IndexWorker rangeWorker = context.getBroker().getIndexController().getWorkerByIndexName(RANGE_INDEX);
            if (rangeWorker != null) {
                reportWorkerKeys(ref, rangeWorker, start.getStringValue(), nodes, docs, qnames, max, result);
                return;
            }
        }
        final int len = (max != -1 && occur.length > max ? max : occur.length);
        final Sequence[] params = new Sequence[2];
        final ValueSequence data = new ValueSequence();
        for (int j = 0; j < len; j++) {
            params[0] = occur[j].getValue();
            data.add(new IntegerValue(this, occur[j].getOccurrences(),
                    Type.UNSIGNED_INT));
            data.add(new IntegerValue(this, occur[j].getDocuments(),
                    Type.UNSIGNED_INT));
            data.add(new IntegerValue(this, j + 1, Type.UNSIGNED_INT));
            params[1] = data;

            result.addAll(ref.evalFunction(Sequence.EMPTY_SEQUENCE, null, params));
            data.clear();
        }
    }

    /**
     * Scans the legacy index for the keys of the indexes defined by name and by path. The legacy index types its keys
     * by the start value: without one it has nothing to scan.
     *
     * @param docs the documents to scan
     * @param nodes the nodes to restrict the scan to, or null
     * @param start the start value, which may be empty
     * @return the keys found, empty when there are none
     * @throws XPathException if the start value is not an indexable value
     */
    private ValueOccurrences[] scanLegacyIndex(final DocumentSet docs, final NodeSet nodes, final Sequence start) throws XPathException {
        if (start.isEmpty()) {
            return new ValueOccurrences[0];
        }
        final Indexable indexable = (Indexable) start.itemAt(0);
        ValueOccurrences[] occur = null;
        // First check for indexes defined on qname
        final QName[] allQNames = getDefinedIndexes(context.getBroker(), docs);
        if (allQNames.length > 0) {
            occur = context.getBroker().getValueIndex().scanIndexKeys(docs, nodes, allQNames, indexable);
        }
        // Also check if there's an index defined by path
        final ValueOccurrences[] occur2 = context.getBroker().getValueIndex().scanIndexKeys(docs, nodes, indexable);
        // Merge the two results
        if (occur == null || occur.length == 0) {
            return occur2;
        }
        final ValueOccurrences[] t = new ValueOccurrences[occur.length + occur2.length];
        System.arraycopy(occur, 0, t, 0, occur.length);
        System.arraycopy(occur2, 0, t, occur.length, occur2.length);
        return t;
    }

    /**
     * The key a worker lists as a value of its type: a number or a date for the keys of a numeric index, a string for
     * the others.
     *
     * @param term the key as the worker lists it
     * @return the key
     * @throws XPathException if the key cannot be made a value
     */
    private AtomicValue toKey(final Comparable<?> term) throws XPathException {
        if (term instanceof Long number) {
            return new IntegerValue(this, number);
        }
        if (term instanceof Double number) {
            return new DoubleValue(this, number);
        }
        if (term instanceof Float number) {
            return new FloatValue(this, number);
        }
        if (term instanceof LocalDate date) {
            // the index keeps a date in UTC
            return new DateValue(this, date + "Z");
        }
        return new StringValue(this, term.toString());
    }

    /**
     * Reports the keys an index worker holds for the given nodes or documents to the callback function.
     *
     * @param ref the callback function
     * @param indexWorker the worker to scan
     * @param startValue the value to start from, ignored by workers that cannot seek
     * @param nodes the nodes to restrict the scan to, or null
     * @param docs the documents to scan
     * @param qnames the names to restrict the scan to, or null
     * @param max the maximum number of keys, or -1
     * @param result receives what the callback returns
     * @throws XPathException if the callback fails
     */
    private void reportWorkerKeys(final FunctionReference ref, final IndexWorker indexWorker, final String startValue,
            final NodeSet nodes, final DocumentSet docs, final Sequence qnames, final int max, final Sequence result)
            throws XPathException {
        final Map<String, Object> hints = new HashMap<>();
        if (max != -1) {
            hints.put(IndexWorker.VALUE_COUNT, new IntegerValue(this, max));
        }
        if (indexWorker instanceof OrderedValuesIndex) {
            hints.put(OrderedValuesIndex.START_VALUE, startValue);
        } else {
            logger.warn("{} isn't an instance of org.exist.indexing.OrderedValuesIndex. Start value '{}' ignored.", indexWorker.getClass().getName(), startValue);
        }
        if (qnames != null) {
            final List<QName> qnameList = new ArrayList<>(qnames.getItemCount());
            for (final SequenceIterator i = qnames.iterate(); i.hasNext(); ) {
                final QNameValue qv = (QNameValue) i.nextItem();
                qnameList.add(qv.getQName());
            }
            hints.put(QNamedKeysIndex.QNAMES_KEY, qnameList);
        }
        final Occurrences[] occur = indexWorker.scanIndex(context, docs, nodes, hints);
        //TODO : add an extra argument to pass the END_VALUE ?
        final int len = (max != -1 && occur.length > max ? max : occur.length);
        final Sequence[] params = new Sequence[2];
        ValueSequence data = new ValueSequence();
        for (int j = 0; j < len; j++) {
            params[0] = toKey(occur[j].getTerm());
            data.add(new IntegerValue(this, occur[j].getOccurrences(),
                    Type.UNSIGNED_INT));
            data.add(new IntegerValue(this, occur[j].getDocuments(),
                    Type.UNSIGNED_INT));
            data.add(new IntegerValue(this, j + 1, Type.UNSIGNED_INT));
            params[1] = data;

            result.addAll(ref.evalFunction(Sequence.EMPTY_SEQUENCE, null, params));
            data.clear();
        }
    }
    
    @Override
	public int getDependencies() {
    	if (isCalledAs("index-keys-by-qname")) {
            return Dependency.CONTEXT_SET;
        } else {
            return getArgument(0).getDependencies();
        }
	}

	/**
     * Check index configurations for all collection in the given DocumentSet and return
     * a list of QNames, which have indexes defined on them.
     *
     * @param broker
     * @param docs
     */
    private QName[] getDefinedIndexes(DBBroker broker, DocumentSet docs) {
        final Set<QName> indexes = new HashSet<>();
        for (final Iterator<org.exist.collections.Collection> i = docs.getCollectionIterator(); i.hasNext(); ) {
            final org.exist.collections.Collection collection = i.next();
            final IndexSpec idxConf = collection.getIndexConfiguration(broker);
            if (idxConf != null) {
                final List<QName> qnames = idxConf.getIndexedQNames();
                for (QName qname : qnames) {
                    final QName qName = (QName) qname;
                    indexes.add(qName);
                }
            }
        }
        final QName[] qnames = new QName[indexes.size()];
        return indexes.toArray(qnames);
    }
}
