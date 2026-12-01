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

import org.apache.lucene.util.BytesRefBuilder;
import org.exist.dom.persistent.ElementImpl;
import org.exist.dom.persistent.NodeSet;
import org.exist.dom.persistent.NewArrayNodeSet;
import org.exist.dom.persistent.NodeHandle;
import org.exist.dom.persistent.DocumentImpl;
import org.exist.dom.persistent.IStoredNode;
import org.exist.dom.persistent.AttrImpl;
import org.exist.dom.persistent.DocumentSet;
import org.exist.dom.QName;
import org.exist.dom.persistent.AbstractCharacterData;
import org.exist.dom.persistent.NodeProxy;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.TokenStream;
import org.apache.lucene.analysis.tokenattributes.TermToBytesRefAttribute;
import org.apache.lucene.document.*;
import org.apache.lucene.index.*;
import org.apache.lucene.search.*;
import org.apache.lucene.util.Bits;
import org.apache.lucene.util.BytesRef;
import org.apache.lucene.util.automaton.TooComplexToDeterminizeException;
import org.exist.collections.Collection;
import org.exist.indexing.*;
import org.exist.indexing.StreamListener.ReindexMode;
import org.exist.indexing.lucene.BinaryTokenStream;
import org.exist.indexing.lucene.LuceneFieldNames;
import org.exist.indexing.lucene.LuceneIndexWorker;
import org.exist.indexing.lucene.LuceneUtil;
import org.exist.numbering.NodeId;
import org.exist.security.PermissionDeniedException;
import org.exist.storage.DBBroker;
import org.exist.storage.ElementValue;
import org.exist.storage.IndexSpec;
import org.exist.storage.NodePath;
import org.exist.storage.NodePath2;
import org.exist.storage.btree.DBException;
import org.exist.storage.txn.Txn;
import org.exist.util.ByteConversion;
import org.exist.util.DatabaseConfigurationException;
import org.exist.util.LockException;
import org.exist.util.Occurrences;
import org.exist.xquery.*;
import org.exist.xquery.modules.range.RangeQueryRewriter;
import org.exist.xquery.value.*;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.io.IOException;
import java.io.StringReader;
import java.util.*;

import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_ADDRESS;
import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_DOC_ID;
import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_ID;
import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_NODE_ID;

/**
 * The main worker class for the range index.
 *
 * @author Wolfgang Meier
 */
public class RangeIndexWorker implements OrderedValuesIndex, QNamedKeysIndex {

    /**
     * The axis that asks {@link #query} for the hits on the context nodes themselves: a hit counts only when its own
     * node is one of the context nodes. {@link NodeSet#ANCESTOR} also returns a context node through a match below it.
     */
    public static final int SELF = -1;

    private static final Logger LOG = LogManager.getLogger(RangeIndexWorker.class);

    private static Set<String> LOAD_FIELDS = new TreeSet<>();
    static {
        LOAD_FIELDS.add(FIELD_DOC_ID);
        LOAD_FIELDS.add(FIELD_NODE_ID);
    }

    /**
     * Safely convert a BytesRef to a display string. ICU collation sort keys are binary, not UTF-8,
     * so utf8ToString() throws AssertionError. Use this for logging/debug output.
     */
    private static String safeBytesRefToDisplay(BytesRef ref) {
        if (ref == null) return "null";
        try {
            return ref.utf8ToString();
        } catch (AssertionError e) {
            return "[collation key, " + ref.length + " bytes]";
        }
    }

    private final RangeIndex index;
    private final DBBroker broker;
    private DocumentImpl currentDoc;
    private ReindexMode mode = ReindexMode.STORE;
    private List<RangeIndexDoc> nodesToWrite;
    private Set<NodeId> nodesToRemove = null;
    private RangeIndexConfig config = null;
    private RangeIndexListener listener = new RangeIndexListener();
    private Deque<TextCollector> contentStack = null;
    private int cachedNodesSize = 0;

    private int maxCachedNodesSize = 4096 * 1024;

    public RangeIndexWorker(RangeIndex index, DBBroker broker) {
        this.index = index;
        this.broker = broker;
    }

    public Query toQuery(String field, QName qname, AtomicValue content, RangeIndex.Operator operator, DocumentSet docs) throws XPathException {
        return toQuery(field, qname, content, operator, docs, 0, false);
    }

    /**
     * @param xpathSyntax for {@link RangeIndex.Operator#MATCH}: whether the pattern is an fn:matches pattern, in
     *     XPath's regular-expression syntax, rewritten to the index; otherwise it is a range:matches pattern, in
     *     Lucene's syntax
     */
    public Query toQuery(String field, QName qname, AtomicValue content, RangeIndex.Operator operator, DocumentSet docs, int matchFlags,
            boolean xpathSyntax) throws XPathException {
        final int type = content.getType();
        BytesRefBuilder bytes;
        BytesRef key = null;
        if (Type.subTypeOf(type, Type.STRING)) {
            if (operator != RangeIndex.Operator.MATCH) {
                key = analyzeContent(field, qname, content.getStringValue(), docs);
            }
            if (LOG.isDebugEnabled()) {
                LOG.debug("QUERY field={} qname={} input={} key={} operator={}",
                        field, qname, content.getStringValue(), safeBytesRefToDisplay(key), operator);
            }
            WildcardQuery query;
            switch (operator) {
                case EQ -> {
                    return new TermQuery(new Term(field, key));
                }
                case NE -> {
                    final BooleanQuery.Builder builder = new BooleanQuery.Builder();
                    query = new WildcardQuery(new Term(field, new BytesRef("*")));
                    builder.add(query, BooleanClause.Occur.MUST);
                    builder.add(new TermQuery(new Term(field, key)), BooleanClause.Occur.MUST_NOT);
                    return builder.build();
                }
                case STARTS_WITH -> {
                    return new PrefixQuery(new Term(field, key));
                }
                case ENDS_WITH -> {
                    bytes = new BytesRefBuilder();
                    bytes.append((byte)'*');
                    bytes.append(key);
                    return new WildcardQuery(new Term(field, bytes.toBytesRef()));
                }
                case CONTAINS -> {
                    bytes = new BytesRefBuilder();
                    bytes.append((byte)'*');
                    bytes.append(key);
                    bytes.append((byte)'*');
                    return new WildcardQuery(new Term(field, bytes.toBytesRef()));
                }
                case MATCH -> {
                    final String pattern = content.getStringValue();
                    try {
                        // for fn:matches, Lookup checks isServable first and falls back to fn:matches, so this is
                        // the last line of defense rather than the expected path
                        return xpathSyntax
                                ? XPathToLuceneRegexTranslator.toQuery(field, pattern, matchFlags)
                                : XPathToLuceneRegexTranslator.toLuceneSyntaxQuery(field, pattern, matchFlags);
                    } catch (final IllegalArgumentException | TooComplexToDeterminizeException e) {
                        throw new XPathException(ErrorCodes.FORX0002,
                                "Invalid regular expression '" + pattern + "': " + e.getMessage());
                    }
                }
                default -> {
                }
            }
        }
        // EQ/NE for numeric/date types: use Point queries (LongField.newExactQuery etc.), not TermQuery
        // (LongField/IntField index as Points; TermQuery searches terms and never matches)
        if (operator == RangeIndex.Operator.EQ) {
            return switch (type) {
                case Type.INTEGER, Type.LONG, Type.UNSIGNED_LONG ->
                    LongField.newExactQuery(field, ((NumericValue) content).getLong());
                case Type.INT, Type.UNSIGNED_INT, Type.SHORT, Type.UNSIGNED_SHORT ->
                    IntField.newExactQuery(field, ((NumericValue) content).getInt());
                case Type.DECIMAL, Type.DOUBLE ->
                    DoubleField.newExactQuery(field, ((NumericValue) content).getDouble());
                case Type.FLOAT ->
                    FloatField.newExactQuery(field, (float) ((NumericValue) content).getDouble());
                case Type.DATE ->
                    LongField.newExactQuery(field, RangeIndexConfigElement.dateToLong((DateValue) content));
                case Type.TIME ->
                    LongField.newExactQuery(field, RangeIndexConfigElement.timeToLong((TimeValue) content));
                case Type.DATE_TIME ->
                    new TermQuery(new Term(field, RangeIndexConfigElement.convertToBytes(content)));
                default ->
                    new TermQuery(new Term(field, RangeIndexConfigElement.convertToBytes(content)));
            };
        }
        if (operator == RangeIndex.Operator.NE) {
            Query eqQuery = switch (type) {
                case Type.INTEGER, Type.LONG, Type.UNSIGNED_LONG ->
                        LongField.newExactQuery(field, ((NumericValue) content).getLong());
                case Type.INT, Type.UNSIGNED_INT, Type.SHORT, Type.UNSIGNED_SHORT ->
                        IntField.newExactQuery(field, ((NumericValue) content).getInt());
                case Type.DECIMAL, Type.DOUBLE ->
                        DoubleField.newExactQuery(field, ((NumericValue) content).getDouble());
                case Type.FLOAT ->
                        FloatField.newExactQuery(field, (float) ((NumericValue) content).getDouble());
                case Type.DATE ->
                        LongField.newExactQuery(field, RangeIndexConfigElement.dateToLong((DateValue) content));
                case Type.TIME ->
                        LongField.newExactQuery(field, RangeIndexConfigElement.timeToLong((TimeValue) content));
                default -> new TermQuery(new Term(field, RangeIndexConfigElement.convertToBytes(content)));
            };
            final BooleanQuery.Builder nqb = new BooleanQuery.Builder();
            nqb.add(new MatchAllDocsQuery(), BooleanClause.Occur.MUST);
            nqb.add(eqQuery, BooleanClause.Occur.MUST_NOT);
            return nqb.build();
        }
        final boolean includeUpper = operator == RangeIndex.Operator.LE;
        final boolean includeLower = operator == RangeIndex.Operator.GE;
        // LongField.newRangeQuery ranges are inclusive; for LT/GT use exclusive bounds per Lucene 10 docs
        switch (type) {
            case Type.INTEGER:
            case Type.LONG:
            case Type.UNSIGNED_LONG:
                long lval = ((NumericValue) content).getLong();
                if (operator == RangeIndex.Operator.LT) {
                    return LongField.newRangeQuery(field, Long.MIN_VALUE, Math.addExact(lval, -1));
                } else if (operator == RangeIndex.Operator.LE) {
                    return LongField.newRangeQuery(field, Long.MIN_VALUE, lval);
                } else if (operator == RangeIndex.Operator.GT) {
                    return LongField.newRangeQuery(field, Math.addExact(lval, 1), Long.MAX_VALUE);
                } else {
                    return LongField.newRangeQuery(field, lval, Long.MAX_VALUE);
                }
            case Type.INT:
            case Type.UNSIGNED_INT:
            case Type.SHORT:
            case Type.UNSIGNED_SHORT:
                int ival = ((NumericValue) content).getInt();
                if (operator == RangeIndex.Operator.LT) {
                    return IntField.newRangeQuery(field, Integer.MIN_VALUE, Math.addExact(ival, -1));
                } else if (operator == RangeIndex.Operator.LE) {
                    return IntField.newRangeQuery(field, Integer.MIN_VALUE, ival);
                } else if (operator == RangeIndex.Operator.GT) {
                    return IntField.newRangeQuery(field, Math.addExact(ival, 1), Integer.MAX_VALUE);
                } else {
                    return IntField.newRangeQuery(field, ival, Integer.MAX_VALUE);
                }
            case Type.DECIMAL:
            case Type.DOUBLE:
                double dval = ((NumericValue) content).getDouble();
                if (operator == RangeIndex.Operator.LT) {
                    return DoubleField.newRangeQuery(field, Double.NEGATIVE_INFINITY, Math.nextDown(dval));
                } else if (operator == RangeIndex.Operator.LE) {
                    return DoubleField.newRangeQuery(field, Double.NEGATIVE_INFINITY, dval);
                } else if (operator == RangeIndex.Operator.GT) {
                    return DoubleField.newRangeQuery(field, Math.nextUp(dval), Double.POSITIVE_INFINITY);
                } else {
                    return DoubleField.newRangeQuery(field, dval, Double.POSITIVE_INFINITY);
                }
            case Type.FLOAT:
                float fval = (float) ((NumericValue) content).getDouble();
                if (operator == RangeIndex.Operator.LT) {
                    return FloatField.newRangeQuery(field, Float.NEGATIVE_INFINITY, Math.nextDown(fval));
                } else if (operator == RangeIndex.Operator.LE) {
                    return FloatField.newRangeQuery(field, Float.NEGATIVE_INFINITY, fval);
                } else if (operator == RangeIndex.Operator.GT) {
                    return FloatField.newRangeQuery(field, Math.nextUp(fval), Float.POSITIVE_INFINITY);
                } else {
                    return FloatField.newRangeQuery(field, fval, Float.POSITIVE_INFINITY);
                }
            case Type.DATE:
                long dl = RangeIndexConfigElement.dateToLong((DateValue) content);
                if (operator == RangeIndex.Operator.LT) {
                    return LongField.newRangeQuery(field, Long.MIN_VALUE, Math.addExact(dl, -1));
                } else if (operator == RangeIndex.Operator.LE) {
                    return LongField.newRangeQuery(field, Long.MIN_VALUE, dl);
                } else if (operator == RangeIndex.Operator.GT) {
                    return LongField.newRangeQuery(field, Math.addExact(dl, 1), Long.MAX_VALUE);
                } else {
                    return LongField.newRangeQuery(field, dl, Long.MAX_VALUE);
                }
            case Type.TIME:
                long tl = RangeIndexConfigElement.timeToLong((TimeValue) content);
                if (operator == RangeIndex.Operator.LT) {
                    return LongField.newRangeQuery(field, Long.MIN_VALUE, Math.addExact(tl, -1));
                } else if (operator == RangeIndex.Operator.LE) {
                    return LongField.newRangeQuery(field, Long.MIN_VALUE, tl);
                } else if (operator == RangeIndex.Operator.GT) {
                    return LongField.newRangeQuery(field, Math.addExact(tl, 1), Long.MAX_VALUE);
                } else {
                    return LongField.newRangeQuery(field, tl, Long.MAX_VALUE);
                }
            case Type.DATE_TIME:
            default:
                if (type == Type.DATE_TIME) {
                    key = RangeIndexConfigElement.convertToBytes(content);
                }
                if (operator == RangeIndex.Operator.LT || operator == RangeIndex.Operator.LE) {
                    return new TermRangeQuery(field, null, key, includeLower, includeUpper);
                } else {
                    return new TermRangeQuery(field, key, null, includeLower, includeUpper);
                }
        }
    }

    @Override
    public String getIndexId() {
        return index.getIndexId();
    }

    @Override
    public String getIndexName() {
        return index.getIndexName();
    }

    @Override
    public Object configure(IndexController controller, NodeList configNodes, Map<String, String> namespaces) throws DatabaseConfigurationException {
        LOG.debug("Configuring lucene index...");
        return new RangeIndexConfig(configNodes, namespaces);
    }

    @Override
    public void setDocument(DocumentImpl document) {
        setDocument(document, ReindexMode.UNKNOWN);
    }

    @Override
    public void setDocument(DocumentImpl document, ReindexMode mode) {
        this.currentDoc = document;
        IndexSpec indexConf = document.getCollection().getIndexConfiguration(broker);
        if (indexConf != null) {
            config = (RangeIndexConfig) indexConf.getCustomIndexSpec(RangeIndex.ID);
            if (config != null)
                // Create a copy of the original RangeIndexConfig (there's only one per db instance),
                // so we can safely work with it.
                config = new RangeIndexConfig(config);
        } else {
            config = RangeIndexConfig.DEFAULT_CONFIG;
        }
        this.mode = mode;
    }

    @Override
    public void setMode(ReindexMode mode) {
        this.mode = mode;
        switch (mode) {
            case STORE -> {
                if (nodesToWrite == null) {
                    nodesToWrite = new ArrayList<>();
                } else {
                    nodesToWrite.clear();
                }
                cachedNodesSize = 0;
            }
            case REMOVE_SOME_NODES -> {
                nodesToRemove = new TreeSet<>();
            }
            default -> {
            }
        }
    }

    @Override
    public DocumentImpl getDocument() {
        return currentDoc;
    }

    @Override
    public ReindexMode getMode() {
        return mode;
    }

    @Override
    public <T extends IStoredNode> IStoredNode getReindexRoot(IStoredNode<T> node, NodePath path, boolean insert, boolean includeSelf) {
//        if (node.getNodeType() == Node.ATTRIBUTE_NODE)
//            return null;
        if (config == null)
            return null;
        NodePath2 p = new NodePath2((NodePath2)path);
        boolean reindexRequired = false;
        if (node.getNodeType() == Node.ELEMENT_NODE && !includeSelf) {
            p.removeLastNode();
        }
        while (p.length() > 0) {
            if (config.matches(p)) {
                reindexRequired = true;
                break;
            }
            p.removeLastNode();
        }
        if (reindexRequired) {
            p = new NodePath2((NodePath2)path);
            IStoredNode topMost = null;
            IStoredNode currentNode = node;
            if (currentNode.getNodeType() != Node.ELEMENT_NODE)
                currentNode = currentNode.getParentStoredNode();
            while (currentNode != null) {
                if (config.matches(p))
                    topMost = currentNode;
                currentNode = currentNode.getParentStoredNode();
                p.removeLastNode();
            }
            return topMost;
        }
        return null;
    }

    @Override
    public QueryRewriter getQueryRewriter(XQueryContext context) {
        return new RangeQueryRewriter(context);
    }

    @Override
    public StreamListener getListener() {
        return listener;
    }

    @Override
    public MatchListener getMatchListener(DBBroker broker, NodeProxy proxy) {
        // range index does not support matches
        return null;
    }

    @Override
    public void flush() {
        switch (mode) {
            case STORE -> {
                write();
            }
            case REMOVE_SOME_NODES -> {
                removeNodes();
            }
            case REMOVE_ALL_NODES -> {
                removeDocument(currentDoc.getDocId());
            }
            default -> {
            }
        }
    }

    @Override
    public void removeCollection(Collection collection, DBBroker broker, boolean reindex) throws PermissionDeniedException {
        if (LOG.isDebugEnabled())
            LOG.debug("Removing collection {}", collection.getURI());
        IndexWriter writer = null;
        try {
            writer = index.getWriter();
            for (Iterator<DocumentImpl> i = collection.iterator(broker); i.hasNext(); ) {
                DocumentImpl doc = i.next();
                writer.deleteDocuments(IntField.newExactQuery(FIELD_DOC_ID, doc.getDocId()));
            }
        } catch (IOException | PermissionDeniedException | LockException e) {
            LOG.error("Error while removing lucene index: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
            if (reindex) {
                try {
                    index.sync();
                } catch (DBException e) {
                    LOG.warn("Exception during reindex: {}", e.getMessage(), e);
                }
            }
            mode = ReindexMode.STORE;
        }
        if (LOG.isDebugEnabled())
            LOG.debug("Collection removed.");
    }

    protected void removeDocument(int docId) {
        IndexWriter writer = null;
        try {
            writer = index.getWriter();
            writer.deleteDocuments(IntField.newExactQuery(FIELD_DOC_ID, docId));
        } catch (IOException e) {
            LOG.warn("Error while removing lucene index: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
            mode = ReindexMode.STORE;
        }
    }

    /**
     * Remove specific nodes from the index. This method is used for node updates
     * and called from flush() if the worker is in {@link ReindexMode#REMOVE_SOME_NODES}
     * mode.
     */
    protected void removeNodes() {
        if (nodesToRemove == null)
            return;
        IndexWriter writer = null;
        try {
            writer = index.getWriter();

            for (NodeId nodeId : nodesToRemove) {
                // build id from nodeId and docId (must match write() encoding: ByteConversion.intToByteH)
                int nodeIdLen = nodeId.size();
                byte[] data = new byte[nodeIdLen + 4];
                ByteConversion.intToByteH(currentDoc.getDocId(), data, 0);
                nodeId.serialize(data, 4);

                Term it = new Term(FIELD_ID, new BytesRef(data));
                TermQuery iq = new TermQuery(it);
                writer.deleteDocuments(iq);
            }
        } catch (IOException e) {
            LOG.warn("Error while deleting lucene index entries: {}", e.getMessage(), e);
        } finally {
            nodesToRemove = null;
            index.releaseWriter(writer);
        }
    }

    @Override
    public boolean checkIndex(DBBroker broker) {
        return false;  //To change body of implemented methods use File | Settings | File Templates.
    }

    protected void indexText(NodeHandle nodeHandle, QName qname, NodePath path, RangeIndexConfigElement config, TextCollector collector) {
        RangeIndexDoc pending = new RangeIndexDoc(nodeHandle.getNodeId(), qname, path, collector, config);
        pending.setAddress(nodeHandle.getInternalAddress());
        nodesToWrite.add(pending);
        cachedNodesSize += collector.length();
        if (cachedNodesSize > maxCachedNodesSize)
            write();
    }

    private void write() {
        if (nodesToWrite == null || nodesToWrite.isEmpty())
            return;
        IndexWriter writer = null;
        try {
            writer = index.getWriter();

            // docId and nodeId are stored as doc value (match LuceneIndex pattern for docId retrieval)
            BinaryDocValuesField fNodeId = new BinaryDocValuesField(FIELD_NODE_ID, new BytesRef(8));
            BinaryDocValuesField fAddress = new BinaryDocValuesField(FIELD_ADDRESS, new BytesRef(8));
            // docId: IntField for indexing, SortedNumericDocValuesField + StoredField for retrieval (LuceneIndexWorker pattern)
            IntField fDocIdIdx = new IntField(FIELD_DOC_ID, 0, Field.Store.NO);
            for (RangeIndexDoc pending : nodesToWrite) {
                Document doc = new Document();
                final Map<String, Analyzer> documentAnalyzers = new HashMap<>();

                // store the node id
                int nodeIdLen = pending.getNodeId().size();
                byte[] data = new byte[nodeIdLen + 2];
                ByteConversion.shortToByteH((short) pending.getNodeId().units(), data, 0);
                pending.getNodeId().serialize(data, 2);
                fNodeId.setBytesValue(data);
                doc.add(fNodeId);

                if (pending.getCollector().hasFields() && pending.getAddress() != -1) {
                    fAddress.setBytesValue(ByteConversion.longToByte(pending.getAddress()));
                    doc.add(fAddress);
                }

                // add separate index for node id
                byte[] idData = new byte[nodeIdLen + 4];
                ByteConversion.intToByteH(currentDoc.getDocId(), idData, 0);
                pending.getNodeId().serialize(idData, 4);
                BinaryTokenStream bts = new BinaryTokenStream(new BytesRef(idData));
                Field fNodeIdIdx = new Field(FIELD_ID, bts, LuceneIndexWorker.TYPE_NODE_ID);
                doc.add(fNodeIdIdx);

                for (TextCollector.Field field : pending.getCollector().getFields()) {
                    String contentField;
                    if (field.isNamed())
                        contentField = field.getName();
                    else
                        contentField = LuceneFieldNames.encodeQName(pending.getQName(), index.getBrokerPool().getSymbols());
                    Field fld = pending.getConfig().convertToField(contentField, field.getContent().toString());
                    if (fld != null) {
                        // Register field analyzer so TextField tokenization at index time matches query-time analyzeContent.
                        Analyzer fieldAnalyzer = pending.getConfig().getAnalyzer(contentField);
                        if (fieldAnalyzer != null) {
                            index.addFieldAnalyzer(contentField, fieldAnalyzer);
                            documentAnalyzers.put(contentField, fieldAnalyzer);
                        }
                        if (LOG.isDebugEnabled()) {
                            LOG.debug("INDEX field={} content={} analyzer={}",
                                    contentField, field.getContent().toString(), fieldAnalyzer != null ? fieldAnalyzer.getClass().getSimpleName() : "null");
                        }
                        doc.add(fld);
                    }
                }
                fDocIdIdx.setIntValue(currentDoc.getDocId());
                doc.add(fDocIdIdx);
                doc.add(new SortedNumericDocValuesField(FIELD_DOC_ID, currentDoc.getDocId()));
                doc.add(new StoredField(FIELD_DOC_ID, currentDoc.getDocId()));

                Analyzer analyzer = pending.getConfig().getAnalyzer();
                if (analyzer == null) {
                    analyzer = config.getDefaultAnalyzer();
                }
                index.addDocument(writer, doc, documentAnalyzers);
            }
        } catch (IOException e) {
            LOG.warn("An exception was caught while indexing document: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
            nodesToWrite = new ArrayList<>();
            cachedNodesSize = 0;
        }
    }

    public NodeSet query(int contextId, DocumentSet docs, NodeSet contextSet, List<QName> qnames, AtomicValue[] keys, RangeIndex.Operator operator, int axis) throws IOException, XPathException {
        return query(contextId, docs, contextSet, qnames, keys, operator, axis, 0, false);
    }

    /**
     * @param xpathSyntax see {@link #toQuery(String, QName, AtomicValue, RangeIndex.Operator, DocumentSet, int, boolean)}
     */
    public NodeSet query(int contextId, DocumentSet docs, NodeSet contextSet, List<QName> qnames, AtomicValue[] keys, RangeIndex.Operator operator, int axis,
            int matchFlags, boolean xpathSyntax) throws IOException, XPathException {
        return index.withSearcher(searcher -> {
            List<QName> definedIndexes = getDefinedIndexes(qnames);
            NodeSet resultSet = new NewArrayNodeSet();
            for (QName qname : definedIndexes) {
                Query query;
                String field = LuceneFieldNames.encodeQName(qname, index.getBrokerPool().getSymbols());
                if (keys.length > 1) {
                    BooleanQuery.Builder builder = new BooleanQuery.Builder();
                    for (AtomicValue key : keys) {
                        builder.add(toQuery(field, qname, key, operator, docs, matchFlags, xpathSyntax), BooleanClause.Occur.SHOULD);
                    }
                    query = builder.build();
                } else {
                    query = toQuery(field, qname, keys[0], operator, docs, matchFlags, xpathSyntax);
                }
                final short nodeType = qname.getNameType() == ElementValue.ATTRIBUTE ? Node.ATTRIBUTE_NODE : Node
                        .ELEMENT_NODE;

                resultSet.addAll(doQuery(contextId, docs, contextSet, axis, searcher.searcher(), nodeType, query));
            }
            return resultSet;
        });
    }

    public NodeSet queryField(int contextId, DocumentSet docs, NodeSet contextSet, Sequence fields, Sequence[] keys, RangeIndex.Operator[] operators, int axis) throws IOException, XPathException {
        return index.withSearcher(searcher -> {
            BooleanQuery.Builder queryBuilder = new BooleanQuery.Builder();
            int j = 0;
            for (SequenceIterator i = fields.iterate(); i.hasNext(); j++) {
                String field = i.nextItem().getStringValue();
                if (keys[j].getItemCount() > 1) {
                    BooleanQuery.Builder boolBuilder = new BooleanQuery.Builder();
                    boolBuilder.setMinimumNumberShouldMatch(1);
                    for (SequenceIterator ki = keys[j].iterate(); ki.hasNext(); ) {
                        Item key = ki.nextItem();
                        Query q = toQuery(field, null, key.atomize(), operators[j], docs);
                        boolBuilder.add(q, BooleanClause.Occur.SHOULD);
                    }
                    queryBuilder.add(boolBuilder.build(), BooleanClause.Occur.MUST);
                } else {
                    Query q = toQuery(field, null, keys[j].itemAt(0).atomize(), operators[j], docs);
                    queryBuilder.add(q, BooleanClause.Occur.MUST);
                }
            }
            BooleanQuery query = queryBuilder.build();
            Query qu = query;
            if (query.clauses().size() == 1) {
                qu = query.clauses().getFirst().query();
            }
            final NodeSet resultSet = new NewArrayNodeSet();
            resultSet.addAll(doQuery(contextId, docs, contextSet, axis, searcher.searcher(), Node.ELEMENT_NODE, qu));
            return resultSet;
        });
    }

//    private OpenBitSet getDocs(DocumentSet docs, IndexSearcher searcher) throws IOException {
//        OpenBitSet bits = new OpenBitSet(searcher.getIndexReader().maxDoc());
//        for (Iterator i = docs.getDocumentIterator(); i.hasNext(); ) {
//            DocumentImpl nextDoc = (DocumentImpl) i.next();
//            Term dt = new Term(FIELD_DOC_ID, NumericUtils.intToPrefixCoded(nextDoc.getDocId()));
//            TermDocs td = searcher.getIndexReader().termDocs(dt);
//            while (td.next()) {
//                bits.set(td.doc());
//            }
//            td.close();
//        }
//        return bits;
//    }

    private NodeSet doQuery(final int contextId, final DocumentSet docs, final NodeSet contextSet, final int axis,
                            IndexSearcher searcher, final short nodeType, Query query) throws IOException {
        if (System.getProperty("exist.range.diagnose") != null) {
            diagnoseQuery(searcher, query);
        }
        SearchCollector collector = new SearchCollector(docs, contextSet, nodeType, axis, contextId);
        searcher.search(query, collector);
        if (System.getProperty("exist.range.diagnose") != null) {
            System.err.println("[RIW] SEARCH count=" + collector.getResultSet().getLength());
        }
        return collector.getResultSet();
    }

    /**
     * Diagnostic helper: dumps terms for the query's field and search term to stderr.
     * Only runs when {@code -Dexist.range.diagnose} is enabled, to avoid overhead on normal queries.
     */
    private void diagnoseQuery(IndexSearcher searcher, Query query) {
        String field = null;
        String searchTerm = null;
        switch (query) {
            case TermQuery tq -> {
                Term t = tq.getTerm();
                field = t.field();
                searchTerm = t.text();
            }
            case PrefixQuery pq -> {
                Term t = pq.getPrefix();
                field = t.field();
                searchTerm = t.text();
            }
            case WildcardQuery wq -> {
                Term t = wq.getTerm();
                field = t.field();
                searchTerm = t.text();
            }
            case null, default -> {}
        }
        if (field == null || LuceneFieldNames.isInternal(field)) {
            return;
        }
        try {
            IndexReader reader = searcher.getIndexReader();
            System.err.println("[RIW] DIAG field=" + field + " searchTerm=" + searchTerm + " reader.maxDoc=" + reader.maxDoc() + " numDocs=" + reader.numDocs());
            int totalTerms = 0;
            for (LeafReaderContext ctx : reader.leaves()) {
                Terms terms = ctx.reader().terms(field);
                if (terms == null) {
                    System.err.println("[RIW] DIAG segment has null Terms for field=" + field);
                    continue;
                }
                TermsEnum te = terms.iterator();
                BytesRef ref;
                int n = 0;
                while ((ref = te.next()) != null && n < 15) {
                    System.err.println("[RIW] TERM " + field + "=" + safeBytesRefToDisplay(ref));
                    n++;
                    totalTerms++;
                }
                if (n == 0) {
                    System.err.println("[RIW] DIAG segment has 0 terms for field=" + field);
                } else {
                    totalTerms += countRemaining(te);
                }
            }
            System.err.println("[RIW] DIAG total terms for " + field + " (approx)=" + totalTerms);
        } catch (IOException e) {
            System.err.println("[RIW] DIAG error: " + e.getMessage());
        }
    }

    private int countRemaining(TermsEnum te) throws IOException {
        int c = 0;
        while (te.next() != null) c++;
        return c;
    }

    private class SearchCollector implements Collector {
        private final NodeSet resultSet;
        private final NodeSet contextSet;
        private final short nodeType;
        private final int axis;
        private final int contextId;
        private final DocumentSet docs;

        public SearchCollector(DocumentSet docs, NodeSet contextSet, short nodeType, int axis, int contextId) {
            this.resultSet = new NewArrayNodeSet();
            this.docs = docs;
            this.contextSet = contextSet;
            this.nodeType = nodeType;
            this.axis = axis;
            this.contextId = contextId;
        }

        public NodeSet getResultSet() {
            return resultSet;
        }

        @Override
        public LeafCollector getLeafCollector(LeafReaderContext context) throws IOException {
            return new SearchLeafCollector(context);
        }

        @Override
        public ScoreMode scoreMode() {
            return ScoreMode.COMPLETE_NO_SCORES;
        }

        private class SearchLeafCollector implements LeafCollector {
            private final LeafReader reader;
            private final SortedNumericDocValues sortedDocIdValues;
            private final NumericDocValues numericDocIdValues;
            private final BinaryDocValues nodeIdValues;
            private final BinaryDocValues addressValues;

            public SearchLeafCollector(LeafReaderContext context) throws IOException {
                this.reader = context.reader();
                this.sortedDocIdValues = reader.getSortedNumericDocValues(FIELD_DOC_ID);
                this.numericDocIdValues = reader.getNumericDocValues(FIELD_DOC_ID);
                this.nodeIdValues = reader.getBinaryDocValues(FIELD_NODE_ID);
                this.addressValues = reader.getBinaryDocValues(FIELD_ADDRESS);
            }

            @Override
            public void setScorer(Scorable scorer) throws IOException {
                // ignore
            }

            @Override
            public void collect(int doc) throws IOException {
                int docId;
                if (sortedDocIdValues != null && sortedDocIdValues.advanceExact(doc)) {
                    docId = (int) sortedDocIdValues.nextValue();
                } else if (numericDocIdValues != null && numericDocIdValues.advanceExact(doc)) {
                    docId = (int) numericDocIdValues.longValue();
                } else {
                    docId = reader.storedFields().document(doc).getField(FIELD_DOC_ID).numericValue().intValue();
                }
                DocumentImpl storedDocument = docs.getDoc(docId);
                if (storedDocument == null) {
                    return;
                }

                if (nodeIdValues == null || !nodeIdValues.advanceExact(doc)) {
                    return;
                }
                final BytesRef ref = nodeIdValues.binaryValue();

                final int units = ByteConversion.byteToShortH(ref.bytes, ref.offset);
                final NodeId nodeId = index.getBrokerPool().getNodeFactory().createFromData(units, ref.bytes, ref.offset + 2);

                // if a context set is specified, we can directly check if the
                // matching node is a descendant of one of the nodes
                // in the context set.
                if (contextSet != null) {
                    int sizeHint = contextSet.getSizeHint(storedDocument);
                    // for SELF, a match below a context node is not that node's
                    NodeProxy parentNode = (axis == SELF) ? contextSet.get(storedDocument, nodeId)
                            : contextSet.parentWithChild(storedDocument, nodeId, false, true);
                    if (parentNode != null) {
                        NodeProxy storedNode = new NodeProxy(parentNode.getExpression(), storedDocument, nodeId);
                        storedNode.setNodeType(nodeType);
                        getAddress(doc, storedNode);
                        if (axis == NodeSet.ANCESTOR || axis == SELF) {
                            resultSet.add(parentNode, sizeHint);
                            NodeProxy.propagatePredicateContextFrom(parentNode, storedNode, contextId);
                        } else {
                            resultSet.add(storedNode, sizeHint);
                        }
                    }
                } else {
                    NodeProxy storedNode = new NodeProxy(null, storedDocument, nodeId);
                    storedNode.setNodeType(nodeType);
                    getAddress(doc, storedNode);
                    resultSet.add(storedNode);
                }
            }

            private void getAddress(int doc, NodeHandle storedNode) throws IOException {
                if (addressValues != null && addressValues.advanceExact(doc)) {
                    final BytesRef ref = addressValues.binaryValue();
                    if (ref.offset < ref.bytes.length) {
                        final long address = ByteConversion.byteToLong(ref.bytes, ref.offset);
                        storedNode.setInternalAddress(address);
                    }
                }
            }
        }
    }

    /**
     * Check index configurations for all collection in the given DocumentSet and return
     * a list of QNames, which have indexes defined on them.
     *
     * @return List of QName objects on which indexes are defined
     */
    private List<QName> getDefinedIndexes(List<QName> qnames) throws IOException {
        List<QName> indexes = new ArrayList<>(20);
        if (qnames != null && !qnames.isEmpty()) {
            for (QName qname : qnames) {
                if (qname.getLocalPart() == null || qname.getNamespaceURI() == null)
                    getDefinedIndexesFor(qname, indexes);
                else
                    indexes.add(qname);
            }
            return indexes;
        }
        return getDefinedIndexesFor(null, indexes);
    }

    private List<QName> getDefinedIndexesFor(QName qname, final List<QName> indexes) throws IOException {
        return index.withReader(reader -> {
            for (LeafReaderContext context : reader.leaves()) {
                for (FieldInfo info : context.reader().getFieldInfos()) {
                    QName name = LuceneFieldNames.decodeQName(info.name, index.getBrokerPool().getSymbols());
                    if (name != null && (qname == null || matchQName(qname, name)) && !indexes.contains(name)) {
                        indexes.add(name);
                    }
                }
            }
            return indexes;
        });
    }

    protected BytesRef analyzeContent(String field, QName qname, String data, DocumentSet docs) throws XPathException {
        final Analyzer analyzer = getAnalyzer(qname, field, docs);
        final String content = !isCaseSensitive(qname, field, docs) ? data.toLowerCase(Locale.ROOT) : data;
        if (LOG.isDebugEnabled()) {
            LOG.debug("ANALYZE field={} qname={} input={} analyzer={} caseSensitive={}",
                    field, qname, content, analyzer != null ? analyzer.getClass().getSimpleName() : "null", isCaseSensitive(qname, field, docs));
        }
        if (analyzer == null) {
            return new BytesRef(content);
        }
        try (TokenStream stream = analyzer.tokenStream(field, new StringReader(content))) {
            TermToBytesRefAttribute termAttr = stream.addAttribute(TermToBytesRefAttribute.class);
            BytesRef token = null;
            stream.reset();
            if (stream.incrementToken()) {
                token = BytesRef.deepCopyOf(termAttr.getBytesRef());
            }
            stream.end();
            if (LOG.isDebugEnabled()) {
                LOG.debug("ANALYZE result token={}", safeBytesRefToDisplay(token));
            }
            return token;
        } catch (IOException e) {
            throw new XPathException((Expression) null, "Error analyzing the query string: " + e.getMessage(), e);
        }
    }

    /**
     * Return the analyzer to be used for the given field or qname. Either field
     * or qname should be specified.
     */
    private Analyzer getAnalyzer(QName qname, String fieldName, DocumentSet docs) {
        for (Iterator<Collection> i = docs.getCollectionIterator(); i.hasNext(); ) {
            Collection collection = i.next();
            IndexSpec idxConf = collection.getIndexConfiguration(broker);
            if (idxConf != null) {
                RangeIndexConfig config = (RangeIndexConfig) idxConf.getCustomIndexSpec(RangeIndex.ID);
                if (config != null) {
                    Analyzer analyzer = config.getAnalyzer(qname, fieldName);
                    if (analyzer != null)
                        return analyzer;
                }
            }
        }
        return null;
    }

    /**
     * Return the analyzer to be used for the given field or qname. Either field
     * or qname should be specified.
     */
    private boolean isCaseSensitive(QName qname, String fieldName, DocumentSet docs) {
        for (Iterator<Collection> i = docs.getCollectionIterator(); i.hasNext(); ) {
            Collection collection = i.next();
            IndexSpec idxConf = collection.getIndexConfiguration(broker);
            if (idxConf != null) {
                RangeIndexConfig config = (RangeIndexConfig) idxConf.getCustomIndexSpec(RangeIndex.ID);
                if (config != null && !config.isCaseSensitive(qname, fieldName)) {
                    return false;
                }
            }
        }
        return true;
    }

    private static boolean matchQName(QName qname, QName candidate) {
        boolean match = true;
        if (qname.getLocalPart() != null)
            match = qname.getLocalPart().equals(candidate.getLocalPart());
        if (match && qname.getNamespaceURI() != null && !qname.getNamespaceURI().isEmpty())
            match = qname.getNamespaceURI().equals(candidate.getNamespaceURI());
        return match;
    }

    private class RangeIndexListener extends AbstractStreamListener {

        @Override
        public void startElement(Txn transaction, ElementImpl element, NodePath path) {
            if (mode == ReindexMode.STORE && config != null) {
                if (contentStack != null) {
                    for (final TextCollector extractor : contentStack) {
                        extractor.startElement(element.getQName(), path);
                    }
                }
                Iterator<RangeIndexConfigElement> configIter = config.getConfig(path);
                if (configIter != null) {
                    if (contentStack == null) {
                        contentStack = new ArrayDeque<>();
                    }
                    while (configIter.hasNext()) {
                        RangeIndexConfigElement configuration = configIter.next();
                        if (configuration.match(path)) {
                            TextCollector collector = configuration.getCollector(path);
                            collector.startElement(element.getQName(), path);
                            contentStack.push(collector);
                        }
                    }
                }
            }
            super.startElement(transaction, element, path);
        }

        @Override
        public void attribute(Txn transaction, AttrImpl attrib, NodePath path) {
            path.addComponent(attrib.getQName());
            if (contentStack != null) {
                for (final TextCollector collector : contentStack) {
                    collector.attribute(attrib, path);
                }
            }
            Iterator<RangeIndexConfigElement> configIter = null;
            if (config != null)
                configIter = config.getConfig(path);
            if (mode != ReindexMode.REMOVE_ALL_NODES && configIter != null) {
                if (mode == ReindexMode.REMOVE_SOME_NODES) {
                    nodesToRemove.add(attrib.getNodeId());
                } else {
                    while (configIter.hasNext()) {
                        RangeIndexConfigElement configuration = configIter.next();
                        if (configuration.match(path)) {
                            // null fieldName: simple attribute index has no fields
                            SimpleTextCollector collector = new SimpleTextCollector(
                                attrib.getValue(),
                                configuration.getWsTreatment(),
                                configuration.isCaseSensitive(null));
                            indexText(attrib, attrib.getQName(), path, configuration, collector);
                        }
                    }
                }
            }
            path.removeLastComponent();
            super.attribute(transaction, attrib, path);
        }

        @Override
        public void endElement(Txn transaction, ElementImpl element, NodePath path) {
            if (config != null) {
                if (mode == ReindexMode.STORE && contentStack != null) {
                    for (final TextCollector extractor : contentStack) {
                        extractor.endElement(element.getQName(), path);
                    }
                }
                Iterator<RangeIndexConfigElement> configIter = config.getConfig(path);
                if (mode != ReindexMode.REMOVE_ALL_NODES && configIter != null) {
                    if (mode == ReindexMode.REMOVE_SOME_NODES) {
                        nodesToRemove.add(element.getNodeId());
                    } else {
                        while (configIter.hasNext()) {
                            RangeIndexConfigElement configuration = configIter.next();
                            boolean match = configuration.match(path);
                            if (match) {
                                final TextCollector collector = contentStack.pop();
                                match = collector instanceof ComplexTextCollector ctc
                                        ? match && ctc.getConfig().matchConditions(element)
                                        : match;
                                if (match) indexText(element, element.getQName(), path, configuration, collector);
                            }
                        }
                    }
                }
            }
            super.endElement(transaction, element, path);
        }

        @Override
        public void characters(Txn transaction, AbstractCharacterData text, NodePath path) {
            if (contentStack != null) {
                for (final TextCollector collector : contentStack) {
                    collector.characters(text, path);
                }
            }
            super.characters(transaction, text, path);
        }

        @Override
        public IndexWorker getWorker() {
            return RangeIndexWorker.this;
        }
    }

    /**
     * Optimize the Lucene index by merging all segments into a single one. This
     * may take a while and write operations will be blocked during the optimize.
     *
     * @see org.apache.lucene.index.IndexWriter#forceMerge(int)
     */
    public void optimize() {
        IndexWriter writer = null;
        try {
            writer = index.getWriter(true);
            writer.forceMerge(1, true);
            writer.commit();
        } catch (IOException e) {
            LOG.warn("An exception was caught while optimizing the lucene index: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
        }
    }

//    public static class DocIdSelector implements FieldSelector {
//
//        private static final long serialVersionUID = -4899170629980829109L;
//
//        public FieldSelectorResult accept(String fieldName) {
//            if (FIELD_DOC_ID.equals(fieldName)) {
//                return FieldSelectorResult.LOAD;
//            } else if (FIELD_NODE_ID.equals(fieldName)) {
//                return FieldSelectorResult.LATENT;
//            }
//            return FieldSelectorResult.NO_LOAD;
//        }
//    }

    @Override
    public Occurrences[] scanIndex(XQueryContext context, DocumentSet docs, NodeSet nodes, Map hints) {
        try {
            List<QName> qnames = hints == null ? null : (List<QName>)hints.get(QNAMES_KEY);
            qnames = getDefinedIndexes(qnames);
            // Hints (if present) may restrict the scan by start/end value and maximum number of terms.
            String start = null;
            String end = null;
            long max = Long.MAX_VALUE;
            if (hints != null) {
                Object vstart = hints.get(START_VALUE);
                Object vend = hints.get(END_VALUE);
                start = vstart == null ? null : vstart.toString();
                end = vend == null ? null : vend.toString();
                IntegerValue vmax = (IntegerValue) hints.get(VALUE_COUNT);
                max = vmax == null ? Long.MAX_VALUE : vmax.getValue();
            }
            return scanIndexByQName(qnames, docs, nodes, start, end, max);
        } catch (IOException e) {
            LOG.warn("Failed to scan index: {}", e.getMessage(), e);
            return new Occurrences[0];
        }
    }

    public Occurrences[] scanIndexByField(String field, DocumentSet docs, String start, long max) {
        try {
            return index.withReader(reader -> {
                TreeMap<String, Occurrences> map = new TreeMap<>();
                scan(docs, null, start, null, max, map, reader, field);

                Occurrences[] occur = new Occurrences[map.size()];
                return map.values().toArray(occur);
            });
        } catch (IOException e) {
            LOG.warn("Failed to scan index: {}", e.getMessage(), e);
            return new Occurrences[0];
        }
    }

    private Occurrences[] scanIndexByQName(List<QName> qnames, DocumentSet docs, NodeSet nodes, String start, String end, long max) throws IOException {
        return index.withReader(reader -> {
            TreeMap<String, Occurrences> map = new TreeMap<>();
            final TreeMap<Comparable, Occurrences> numericKeys = new TreeMap<>();
            for (QName qname : qnames) {
                String field = LuceneFieldNames.encodeQName(qname, index.getBrokerPool().getSymbols());
                final int type = getIndexType(qname, docs);
                if (NumericKeys.isNumeric(type)) {
                    scanNumericKeys(reader, field, type, docs, nodes, start, max, numericKeys);
                } else {
                    scan(docs, nodes, start, end, max, map, reader, field);
                }
            }
            final List<Occurrences> occur = new ArrayList<>(map.values());
            occur.addAll(numericKeys.values());
            return occur.toArray(new Occurrences[0]);
        });
    }

    /**
     * Lists the keys of an integer, decimal, double, float or date index, which has no terms to walk. A start value
     * that is not of the index type lists nothing.
     */
    private void scanNumericKeys(final IndexReader reader, final String field, final int type, final DocumentSet docs,
            final NodeSet nodes, final String start, final long max, final TreeMap<Comparable, Occurrences> keys) throws IOException {
        try {
            NumericKeys.scan(index.getBrokerPool(), reader, field, type, docs, nodes, NumericKeys.lowerBound(type, start), keys);
        } catch (final NumberFormatException | XPathException e) {
            return;
        }
        while (keys.size() > max) {
            keys.pollLastEntry();
        }
    }

    /**
     * The type of the index that the collections of the documents define for the name.
     */
    private int getIndexType(final QName qname, final DocumentSet docs) {
        for (final Iterator<Collection> i = docs.getCollectionIterator(); i.hasNext(); ) {
            final IndexSpec idxConf = i.next().getIndexConfiguration(broker);
            if (idxConf != null) {
                final RangeIndexConfig config = (RangeIndexConfig) idxConf.getCustomIndexSpec(RangeIndex.ID);
                if (config != null && config.getType(qname) != Type.ITEM) {
                    return config.getType(qname);
                }
            }
        }
        return Type.ITEM;
    }

    private void scan(DocumentSet docs, NodeSet nodes, String start, String end, long max, TreeMap<String, Occurrences> map, IndexReader reader, String field) throws IOException {
        List<LeafReaderContext> leaves = reader.leaves();
        for (LeafReaderContext context : leaves) {
            LeafReader leafReader = context.reader();
            SortedNumericDocValues sortedDocIdValues = leafReader.getSortedNumericDocValues(FIELD_DOC_ID);
            NumericDocValues numericDocIdValues = leafReader.getNumericDocValues(FIELD_DOC_ID);
            BinaryDocValues nodeIdValues = leafReader.getBinaryDocValues(FIELD_NODE_ID);
            Bits liveDocs = leafReader.getLiveDocs();
            Terms terms = leafReader.terms(field);
            if (terms == null)
                continue;
            TermsEnum termsIter = terms.iterator();
            if (termsIter.next() == null) {
                continue;
            }
            do {
                BytesRef ref = termsIter.term();
                String term;
                try {
                    term = ref.utf8ToString();
                } catch (AssertionError e) {
                    continue;
                }
                boolean include = true;
                if (end != null) {
                    if (term.compareTo(end) > 0)
                        include = false;
                } else if (start != null && !term.startsWith(start))
                    include = false;
                if (include && (map.size() < max || map.containsKey(term))) {
                    /* Only skip when we've hit max and this would be a new term (#4805:
                       must aggregate existing terms across all segments before limiting). */
                    PostingsEnum postings = termsIter.postings(null, PostingsEnum.NONE);
                    while (postings.nextDoc() != PostingsEnum.NO_MORE_DOCS) {
                        if (liveDocs != null && !liveDocs.get(postings.docID())) {
                            continue;
                        }
                        int docId;
                        if (sortedDocIdValues != null && sortedDocIdValues.advanceExact(postings.docID())) {
                            docId = (int) sortedDocIdValues.nextValue();
                        } else if (numericDocIdValues != null && numericDocIdValues.advanceExact(postings.docID())) {
                            docId = (int) numericDocIdValues.longValue();
                        } else {
                            docId = leafReader.storedFields().document(postings.docID()).getField(FIELD_DOC_ID).numericValue().intValue();
                        }
                        DocumentImpl storedDocument = docs.getDoc(docId);
                        if (storedDocument == null)
                            continue;
                        NodeId nodeId = null;
                        if (nodes != null && nodeIdValues != null && nodeIdValues.advanceExact(postings.docID())) {
                            final BytesRef nodeIdRef = nodeIdValues.binaryValue();
                            final int units = ByteConversion.byteToShortH(nodeIdRef.bytes, nodeIdRef.offset);
                            nodeId = index.getBrokerPool().getNodeFactory().createFromData(units, nodeIdRef.bytes, nodeIdRef.offset + 2);
                        }
                        if (nodeId == null || nodes.get(storedDocument, nodeId) != null) {
                            Occurrences oc = map.get(term);
                            if (oc == null) {
                                oc = new Occurrences(term);
                                map.put(term, oc);
                            }
                            oc.addDocument(storedDocument);
                            oc.addOccurrences(postings.freq());
                        }
                    }
                } else if (include && map.size() >= max && !map.containsKey(term) && !map.isEmpty()
                        && term.compareTo(map.lastKey()) > 0) {
                    /* No remaining term in this leaf can be in map; terms are sorted. */
                    break;
                }
            } while(termsIter.next() != null);
        }
    }
}
