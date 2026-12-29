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

import it.unimi.dsi.fastutil.objects.ObjectArraySet;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.document.Document;
import org.apache.lucene.document.*;
import org.apache.lucene.facet.DrillDownQuery;
import org.apache.lucene.facet.Facets;
import org.apache.lucene.facet.FacetsCollector;
import org.apache.lucene.facet.FacetsConfig;
import org.apache.lucene.facet.taxonomy.FastTaxonomyFacetCounts;
import org.apache.lucene.facet.taxonomy.SearcherTaxonomyManager;
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyReader;
import org.apache.lucene.index.*;
import org.apache.lucene.queries.function.FunctionScoreQuery;
import org.apache.lucene.queryparser.classic.ParseException;
import org.apache.lucene.search.*;
import org.apache.lucene.util.Bits;
import org.apache.lucene.util.BytesRef;
import org.exist.collections.Collection;
import org.exist.dom.QName;
import org.exist.dom.memtree.MemTreeBuilder;
import org.exist.dom.memtree.NodeImpl;
import org.exist.dom.persistent.*;
import org.exist.indexing.*;
import org.exist.indexing.StreamListener.ReindexMode;
import org.exist.indexing.lucene.PlainTextHighlighter.Offset;
import org.exist.indexing.lucene.PlainTextIndexConfig.PlainTextField;
import org.exist.indexing.lucene.analyzers.IndexQueryAnalyzer;
import org.exist.numbering.NodeId;
import org.exist.security.PermissionDeniedException;
import org.exist.storage.*;
import org.exist.storage.btree.DBException;
import org.exist.storage.vector.VectorStore;
import org.exist.storage.lock.Lock.LockMode;
import org.exist.storage.txn.Txn;
import org.exist.util.*;
import org.exist.util.pool.NodePool;
import org.exist.xmldb.XmldbURI;
import org.exist.xquery.Expression;
import org.exist.xquery.QueryRewriter;
import org.exist.xquery.XPathException;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.modules.lucene.LuceneModule;
import org.exist.xquery.modules.lucene.QueryOptions;
import org.exist.xquery.value.IntegerValue;
import org.exist.xquery.value.NodeValue;
import org.w3c.dom.*;
import org.xml.sax.helpers.AttributesImpl;

//import org.apache.lucene.search.FieldValueQuery;

import org.jspecify.annotations.Nullable;
import javax.xml.XMLConstants;
import java.io.IOException;
import java.lang.ref.Cleaner;
import java.util.*;
import java.util.function.IntPredicate;
import java.util.stream.IntStream;

import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_DOC_ID;
import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_DOC_ID_KEYWORD;
import static org.exist.indexing.lucene.LuceneFieldNames.FIELD_DOC_URI;


/**
 * Class for handling all Lucene operations.
 *
 * @author <a href="mailto:wolfgang@exist-db.org">Wolfgang Meier</a>
 * @author <a href="mailto:dannes@exist-db.org">Dannes Wessels</a>
 * @author <a href="mailto:ljo@exist-db.org">Leif-Jöran Olsson</a>
 */
public class LuceneIndexWorker implements OrderedValuesIndex, QNamedKeysIndex {
    /**
     * Tunable upper bound for docId clauses per delete batch during reindex.
     * Can be overridden via -Dexist.lucene.reindex.delete.batchClauses=N.
     */
    private static final String REINDEX_DELETE_BATCH_PROPERTY = "exist.lucene.reindex.delete.batchClauses";
    private static final int DEFAULT_REINDEX_DELETE_DOCID_BATCH_SIZE = 256;

    public static final org.apache.lucene.document.FieldType TYPE_NODE_ID = new org.apache.lucene.document.FieldType();
    static {
        TYPE_NODE_ID.setTokenized(true);
        TYPE_NODE_ID.setStored(false);
        TYPE_NODE_ID.setOmitNorms(true);
        TYPE_NODE_ID.setStoreTermVectors(false);
        TYPE_NODE_ID.setIndexOptions(IndexOptions.DOCS_AND_FREQS_AND_POSITIONS);
    }

    static final Logger LOG = LogManager.getLogger(LuceneIndexWorker.class);

    /** releases the hold on a taxonomy reader when the facets that need it are unreachable, see {@link LuceneFacets} */
    private static final Cleaner TAXONOMY_READER_RELEASER = Cleaner.create();
    
    protected LuceneIndex index;
    
    private LuceneMatchListener matchListener = null;

    private XMLToQuery queryTranslator;

    private DBBroker broker;

    private DocumentImpl currentDoc = null;
    private ReindexMode mode = ReindexMode.STORE;
    
    private LuceneConfig config;
    private Deque<TextExtractor> contentStack = null;
    private Set<NodeId> nodesToRemove = null;
    private List<PendingDoc> nodesToWrite = null;
    private Document pendingDoc = null;
    private boolean canFlush = false;

    private int cachedNodesSize = 0;

    private int maxCachedNodesSize = 4096 * 1024;
    

    /** The fewest candidates a vector query considers by default, see {@link #vectorCandidates}. */
    static final int MIN_VECTOR_CANDIDATES = 100;
    /** The most candidates a vector query considers: the largest {@code candidates} option allowed. */
    public static final int MAX_VECTOR_CANDIDATES = 10_000;

    /**
     * The axis that asks {@link #query} for the hits on the context nodes themselves: a hit counts only when its own
     * node is one of the context nodes, or for its document if that is one. This is {@code ft:query}'s filter, the nodes
     * it is given whose own index entry matches; a document has no entry, and is a scope for the entries in it.
     * {@link NodeSet#ANCESTOR} also returns any other context node through a match below it.
     */
    public static final int SELF = -1;

    private final StreamListener listener = new LuceneStreamListener();

    public LuceneIndexWorker(LuceneIndex parent, DBBroker broker) {
        this.index = parent;
        this.broker = broker;
        this.queryTranslator = new XMLToQuery(index);
    }

    @Override
    public int getChainPriority() {
        return IndexWorker.CHAIN_PRIORITY_LUCENE;
    }

    public String getIndexId() {
        return LuceneIndex.ID;
    }

    public String getIndexName() {
        return index.getIndexName();
    }

    public QueryRewriter getQueryRewriter(XQueryContext context) {
        return null;
    }

    public Object configure(IndexController controller, NodeList configNodes, Map<String, String> namespaces) throws DatabaseConfigurationException {
        LOG.debug("Configuring lucene index...");
        config = new LuceneConfig(configNodes, namespaces);
        config.setBrokerPool(broker.getBrokerPool());
        return config;
    }


    public void flush() {
        switch (mode) {
            case STORE:
                flushStoreMode();
                break;
            case REMOVE_ALL_NODES:
                flushRemoveAllNodesMode();
                break;
            case REMOVE_SOME_NODES:
                flushRemoveSomeNodesMode();
                break;
            case REMOVE_BINARY:
                flushRemoveBinaryMode();
                break;
            case UNKNOWN:
            case REPLACE_DOCUMENT:
                // No-op here: these lifecycle modes are handled by subsequent explicit phases.
                break;
            default:
                LOG.warn("Unhandled ReindexMode in LuceneIndexWorker.flush(): {}", mode);
        }
    }

    @Override
    public void setDocument(DocumentImpl document) {
        setDocument(document, ReindexMode.UNKNOWN);
    }

    @Override
    public void setDocument(DocumentImpl document, ReindexMode newMode) {
        currentDoc = document;
        //config = null;
        contentStack = null;
        IndexSpec indexConf = document.getCollection().getIndexConfiguration(broker);
        if (indexConf != null) {
            config = (LuceneConfig) indexConf.getCustomIndexSpec(LuceneIndex.ID);
            if (config != null)
            	// Create a copy of the original LuceneConfig (there's only one per db instance), 
            	// so we can safely work with it.
            	config = new LuceneConfig(config);
        } else {
            config = LuceneConfig.DEFAULT_CONFIG;
        }
        mode = newMode;
    }

    @Override
    public void setMode(ReindexMode mode) {
        this.mode = mode;
        switch (mode) {
            case STORE:
                prepareStoreMode();
                break;
            case REMOVE_SOME_NODES:
                prepareRemoveSomeNodesMode();
                break;
            case UNKNOWN:
            case REPLACE_DOCUMENT:
            case REMOVE_ALL_NODES:
            case REMOVE_BINARY:
                // No mode-local buffers to initialize.
                break;
            default:
                LOG.warn("Unhandled ReindexMode in LuceneIndexWorker.setMode(): {}", mode);
        }
    }

    private void flushStoreMode() {
        write();
    }

    private void flushRemoveAllNodesMode() {
        removeDocument(currentDoc.getDocId());
    }

    private void flushRemoveSomeNodesMode() {
        removeNodes();
    }

    private void flushRemoveBinaryMode() {
        removePlainTextIndexes();
    }

    private void prepareStoreMode() {
        if (nodesToWrite == null) {
            nodesToWrite = new ArrayList<>();
        } else {
            nodesToWrite.clear();
        }
        cachedNodesSize = 0;
    }

    private void prepareRemoveSomeNodesMode() {
        nodesToRemove = new TreeSet<>();
    }

    @Override
    public DocumentImpl getDocument() {
        return currentDoc;
    }

    @Override
    public ReindexMode getMode() {
        return this.mode;
    }

    @Override
    public <T extends IStoredNode> IStoredNode getReindexRoot(IStoredNode<T> node, NodePath path, boolean insert, boolean includeSelf) {
        if (config == null) {
            return null;
	}
        if (node.getNodeType() == Node.ATTRIBUTE_NODE) {
            // check if sibling attributes or parent element need reindexing
            IStoredNode parentStoredNode = node.getParentStoredNode();

            Iterator<LuceneIndexConfig> configIt = config.getConfig(parentStoredNode.getPath());
            while (configIt.hasNext()) {
                LuceneIndexConfig idxConfig = configIt.next();
                if (idxConfig.shouldReindexOnAttributeChange() && idxConfig.match(path)) {
                    // reindex from attribute parent
                    return parentStoredNode;
                }
            }
            NamedNodeMap attributes = parentStoredNode.getAttributes();
            for (int i = 0; i < attributes.getLength(); ++i) {
                IStoredNode<?> attr = (IStoredNode<?>) attributes.item(i);
                if (attr.getPrefix() != null && XMLConstants.XMLNS_ATTRIBUTE.equals(attr.getPrefix())) {
                    continue;
                }
                configIt = config.getConfig(attr.getPath());
                while (configIt.hasNext()) {
                    LuceneIndexConfig idxConfig = configIt.next();
                    if (idxConfig.shouldReindexOnAttributeChange() && idxConfig.match(path)) {
                        // reindex from attribute parent
                        return parentStoredNode;
                    }
                }
            }
	    // found no reason to reindex
            return null;
        }

        NodePath2 p = new NodePath2((NodePath2)path);
        boolean reindexRequired = false;

        if (node.getNodeType() == Node.ELEMENT_NODE && !includeSelf)
            p.removeLastNode();
        for (int i = 0; i < p.length(); i++) {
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
    public StreamListener getListener() {
        return listener;
    }

    @Override
    public MatchListener getMatchListener(DBBroker broker, NodeProxy proxy) {
        boolean needToFilter = false;
        Match nextMatch = proxy.getMatches();
        while (nextMatch != null) {
            if (nextMatch.getIndexId().equals(LuceneIndex.ID)) {
                needToFilter = true;
                break;
            }
            nextMatch = nextMatch.getNextMatch();
        }
        if (!needToFilter)
            return null;
        if (matchListener == null)
            matchListener = new LuceneMatchListener(index, broker, proxy);
        else
            matchListener.reset(broker, proxy);
        return matchListener;
    }

    protected void removeDocument(int docId) {
        if (!keepsStoredVectors()) {
            removeVectorStoreForDocument(currentDoc.getURI().toString());
        }
    	IndexWriter writer = null;
        try {
            writer = index.getWriter();
            final Query docIdQuery = IntField.newExactQuery(FIELD_DOC_ID, docId);
            if (broker.getIndexController().isReindexing()) {
                // During reindex, remove only node-based Lucene entries and keep
                // non-node entries created via ft:index for this document.
                writer.deleteDocuments(nodeScopedDeleteQuery(docIdQuery));
            } else {
                writer.deleteDocuments(docIdQuery);
            }
        } catch (IOException e) {
            LOG.warn("Error while removing lucene index: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
            mode = ReindexMode.STORE;
        }
    }

    /**
     * Whether the vectors in vector.dbx stay while the index of a node or document is removed: they do in a
     * "fulltext" reindex, which restores them. Any other removal, an update of the nodes, or a reindex that computes
     * the vectors again ("all" and "vector"), removes them. The scope is set while a document is reindexed.
     */
    private boolean keepsStoredVectors() {
        return broker.getIndexController().getReindexScope() == ReindexScope.FULLTEXT;
    }

    private void removeVectorStoreForDocument(String docPath) {
        final VectorStore vectorStore = broker.getBrokerPool().getVectorStore();
        if (vectorStore == null) {
            return;
        }
        final Txn txn = broker.getCurrentTransaction();
        if (txn == null) {
            return;
        }
        try {
            vectorStore.removeByDocument(txn, docPath);
        } catch (IOException e) {
            LOG.debug("Failed to remove vectors for document {}: {}", docPath, e.getMessage());
        }
    }

    private void removeVectorStoreForNodes(String docPath, Set<NodeId> nodeIds) {
        final VectorStore vectorStore = broker.getBrokerPool().getVectorStore();
        if (vectorStore == null || nodeIds == null || nodeIds.isEmpty()) {
            return;
        }
        final Txn txn = broker.getCurrentTransaction();
        if (txn == null) {
            return;
        }
        try {
            for (NodeId nodeId : nodeIds) {
                vectorStore.remove(txn, docPath, nodeId);
            }
        } catch (IOException e) {
            LOG.debug("Failed to remove vectors for nodes: {}", e.getMessage());
        }
    }

    protected void removePlainTextIndexes() {
        if (broker.getIndexController().isReindexing()) {
            // Collection/document reindex should rebuild XML/node index entries but must
            // preserve named-field entries created via ft:index for existing documents.
            mode = ReindexMode.STORE;
            return;
        }
    	IndexWriter writer = null;
        try {
            writer = index.getWriter();
            String uri = currentDoc.getURI().toString();
            Term dt = new Term(FIELD_DOC_URI, uri);
            writer.deleteDocuments(dt);
        } catch (IOException e) {
            LOG.warn("Error while removing lucene index: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
            mode = ReindexMode.STORE;
        }
    }

    @Override
    public void removeCollection(Collection collection, DBBroker broker, boolean reindex) {
        if (LOG.isDebugEnabled())
            LOG.debug("Removing collection {}", collection.getURI());
        final VectorStore vectorStore = broker.getBrokerPool().getVectorStore();
        final Txn txn = broker.getCurrentTransaction();
        // the drop of a collection's index comes before its documents are reindexed, so before the reindex's scope is
        // known: a reindex keeps the vectors here, and removes those that are not restored per document, see
        // keepsStoredVectors
        if (vectorStore != null && txn != null && !reindex) {
            try {
                for (Iterator<DocumentImpl> i = collection.iterator(broker); i.hasNext(); ) {
                    DocumentImpl doc = i.next();
                    vectorStore.removeByDocument(txn, doc.getURI().toString());
                }
            } catch (IOException | PermissionDeniedException | LockException e) {
                LOG.debug("Failed to remove vectors for collection: {}", e.getMessage());
            }
        }
        IndexWriter writer = null;
        try {
            writer = index.getWriter();
            final boolean preserveNamedFieldEntries = reindex || broker.getIndexController().isReindexing();
            final int maxBatchClauses = resolveReindexDeleteBatchClauses();
            final long reindexDeleteStartNanos = preserveNamedFieldEntries ? System.nanoTime() : 0L;
            // Reused across batches to keep transient allocations down on large collections.
            final List<BytesRef> batchedDocIdTerms = preserveNamedFieldEntries ? new ArrayList<>(maxBatchClauses) : null;
            int reindexDeleteBatchCount = 0;
            int reindexDeleteDocCount = 0;
            for (Iterator<DocumentImpl> i = collection.iterator(broker); i.hasNext(); ) {
                DocumentImpl doc = i.next();
                if (preserveNamedFieldEntries) {
                    batchedDocIdTerms.add(new BytesRef(Integer.toString(doc.getDocId())));
                    reindexDeleteDocCount++;
                    if (batchedDocIdTerms.size() >= maxBatchClauses) {
                        writer.deleteDocuments(reindexNodeDeleteQueryForDocIds(batchedDocIdTerms));
                        reindexDeleteBatchCount++;
                        batchedDocIdTerms.clear();
                    }
                } else {
                    writer.deleteDocuments(IntField.newExactQuery(FIELD_DOC_ID, doc.getDocId()));
                }
            }
            final int trailingBatchSize = preserveNamedFieldEntries ? batchedDocIdTerms.size() : 0;
            if (preserveNamedFieldEntries && trailingBatchSize > 0) {
                writer.deleteDocuments(reindexNodeDeleteQueryForDocIds(batchedDocIdTerms));
                reindexDeleteBatchCount++;
            }
            if (preserveNamedFieldEntries && LOG.isDebugEnabled()) {
                final long elapsedMillis = (System.nanoTime() - reindexDeleteStartNanos) / 1_000_000L;
                LOG.debug(
                        "Reindex node-delete phase=removeCollection collection={} docsSeen={} batchDeletes={} effectiveBatchSize={} trailingBatchSize={} elapsedMs={}",
                        collection.getURI(),
                        reindexDeleteDocCount,
                        reindexDeleteBatchCount,
                        maxBatchClauses,
                        trailingBatchSize,
                        elapsedMillis
                );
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

    /**
     * Restricts deletion to node-backed Lucene records for the supplied doc-id query.
     * Named-field records created via ft:index do not carry FIELD_NODE_ID_DV and are
     * preserved during xmldb:reindex operations.
     */
    private static Query nodeScopedDeleteQuery(final Query docIdQuery) {
        return new BooleanQuery.Builder()
                .add(docIdQuery, BooleanClause.Occur.MUST)
                .add(new FieldExistsQuery(LuceneFieldNames.FIELD_NODE_ID_DV), BooleanClause.Occur.MUST)
                .build();
    }

    private static Query docIdKeywordBatchQuery(final List<BytesRef> docIdTerms) {
        return new TermInSetQuery(FIELD_DOC_ID_KEYWORD, docIdTerms);
    }

    /**
     * Builds the reindex-aware delete query: keyword docId batch ANDed with the
     * node-scope guard so named-field records survive xmldb:reindex. Package-private
     * so the canary unit test can pin the query shape.
     */
    static Query reindexNodeDeleteQueryForDocIds(final List<BytesRef> docIdTerms) {
        return nodeScopedDeleteQuery(docIdKeywordBatchQuery(docIdTerms));
    }

    private static int resolveReindexDeleteBatchClauses() {
        final int maxClauses = IndexSearcher.getMaxClauseCount();
        final int configured = Integer.getInteger(REINDEX_DELETE_BATCH_PROPERTY, DEFAULT_REINDEX_DELETE_DOCID_BATCH_SIZE);
        final int effective = clampReindexDeleteBatchClauses(configured, maxClauses);
        if (effective != configured && LOG.isDebugEnabled()) {
            LOG.debug(
                    "Clamped {} from {} to {} (allowed range: 1..{})",
                    REINDEX_DELETE_BATCH_PROPERTY,
                    configured,
                    effective,
                    maxClauses
            );
        }
        return effective;
    }

    static int clampReindexDeleteBatchClauses(final int configured, final int maxClauses) {
        return Math.max(1, Math.min(configured, maxClauses));
    }

    /**
     * Remove specific nodes from the index. This method is used for node updates
     * and called from flush() if the worker is in {@link ReindexMode#REMOVE_SOME_NODES}
     * mode.
     */
    protected void removeNodes() {
    	if (nodesToRemove == null)
            return;
        if (!keepsStoredVectors()) {
            removeVectorStoreForNodes(currentDoc.getURI().toString(), nodesToRemove);
        }
        IndexWriter writer = null;
        try {
            writer = index.getWriter();

            final Query docIdQuery = IntField.newExactQuery(FIELD_DOC_ID, currentDoc.getDocId());
            for (NodeId nodeId : nodesToRemove) {
                // store the node id
                int nodeIdLen = nodeId.size();
                byte[] data = new byte[nodeIdLen + 2];
                ByteConversion.shortToByteH((short) nodeId.units(), data, 0);
                nodeId.serialize(data, 2);

                Term it = new Term(LuceneFieldNames.FIELD_NODE_ID, new BytesRef(data));

                TermQuery iq = new TermQuery(it);
                BooleanQuery q = new BooleanQuery.Builder()
                    .add(docIdQuery, BooleanClause.Occur.MUST)
                    .add(iq, BooleanClause.Occur.MUST)
                    .build();
                writer.deleteDocuments(q);
            }
        } catch (IOException e) {
            LOG.warn("Error while deleting lucene index entries: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
            nodesToRemove = null;
        }
    }

    /**
     * Query the index. Returns a node set containing all matching nodes. Each node
     * in the node set has a {@link LuceneMatch}
     * element attached, which stores the score and a link to the query which generated it.
     *
     * @param contextId current context id, identify to track the position inside nested XPath predicates
     * @param docs query will be restricted to documents in this set
     * @param contextSet if specified, returned nodes will be descendants of the nodes in this set
     * @param qnames query will be restricted to nodes with the qualified names given here
     * @param queryStr a lucene query string
     * @param axis which node is returned: the node in which a match was found or the corresponding ancestor
     *  from the contextSet
     * @param options the query options
     *
     * @return node set containing all matching nodes
     * 
     * @throws IOException if an I/O error occurs
     * @throws ParseException if the query cannot be parsed
     * @throws XPathException if an error occurs executing the query
     */
    public NodeSet query(final int contextId, final DocumentSet docs, @Nullable final NodeSet contextSet,
                         final List<QName> qnames, final String queryStr, final int axis, final QueryOptions options)
            throws IOException, ParseException, XPathException {
        return index.withSearcher(searcher -> {
            final List<QName> definedIndexes = getDefinedIndexes(qnames);
            final NodeSet resultSet = new NewArrayNodeSet();
            final LuceneConfigs configs = LuceneConfigs.of(broker, docs);
            for (final QName qname : definedIndexes) {
                final String field = LuceneFieldNames.encodeQName(qname, index.getBrokerPool().getSymbols());
                final Query query = perConfig(configs, (config, configDocs) -> {
                    final Analyzer analyzer = getQueryAnalyzer(configs, config, null, qname, options);
                    Query configQuery;
                    if (queryStr == null) {
                        configQuery = new MatchAllDocsQuery();
                    } else {
                        final QueryParserWrapper parser = getQueryParser(field, analyzer, configDocs, qname, config, queryStr);
                        options.configureParser(parser.getConfiguration());
                        configQuery = options.applyPhraseAsNear(parser.parse(queryStr));
                    }
                    return withConfig(filterByIndexType(configQuery, field), config, options);
                });
                searchAndProcess(contextId, qname, docs, contextSet, resultSet,
                        axis, searcher, query, configs.facetDimensions());
            }
            return resultSet;
        });
    }

    /**
     * Query the index. Returns a node set containing all matching nodes. Each node
     * in the node set has a {@link LuceneMatch}
     * element attached, which stores the score and a link to the query which generated it.
     *
     * @param contextId current context id, identify to track the position inside nested XPath predicates
     * @param docs query will be restricted to documents in this set
     * @param contextSet if specified, returned nodes will be descendants of the nodes in this set
     * @param qnames query will be restricted to nodes with the qualified names given here
     * @param queryRoot an XML representation of the query, see {@link XMLToQuery}.
     * @param axis which node is returned: the node in which a match was found or the corresponding ancestor
     *  from the contextSet
     * @param options the query options
     *
     * @return node set containing all matching nodes
     *
     * @throws IOException if an I/O error occurs
     * @throws ParseException if the query cannot be parsed
     * @throws XPathException if an error occurs executing the query
     */
    public NodeSet query(int contextId, DocumentSet docs, NodeSet contextSet,
                         List<QName> qnames, Element queryRoot, int axis, QueryOptions options)
            throws IOException, ParseException, XPathException {
        return index.withSearcher(searcher -> {
            final List<QName> definedIndexes = getDefinedIndexes(qnames);
            final NodeSet resultSet = new NewArrayNodeSet();
            final LuceneConfigs configs = LuceneConfigs.of(broker, docs);
            for (QName qname : definedIndexes) {
                final String field = LuceneFieldNames.encodeQName(qname, index.getBrokerPool().getSymbols());
                final Query query = perConfig(configs, (config, configDocs) -> {
                    final Analyzer analyzer = getQueryAnalyzer(configs, config, null, qname, options);
                    final Query configQuery = queryRoot == null ? new MatchAllDocsQuery() : queryTranslator.parse(field, queryRoot, analyzer, options);
                    return configQuery == null ? null : withConfig(filterByIndexType(configQuery, field), config, options);
                });
                if (query != null) {
                    searchAndProcess(contextId, qname, docs, contextSet, resultSet,
                            axis, searcher, query, configs.facetDimensions());
                }
            }
            return resultSet;
        });
    }

    public NodeSet queryField(int contextId, DocumentSet docs, NodeSet contextSet,
                              String field, Element queryRoot, int axis, QueryOptions options)
            throws IOException, XPathException {
        return index.withSearcher(searcher -> {
            final NodeSet resultSet = new NewArrayNodeSet();
            final LuceneConfigs configs = LuceneConfigs.of(broker, docs);
            final Query query = perConfig(configs, (config, configDocs) -> {
                final Analyzer analyzer = getQueryAnalyzer(configs, config, field, null, options);
                final Query configQuery = queryTranslator.parse(field, queryRoot, analyzer, options);
                return configQuery == null ? null : withBoost(configQuery, config);
            });
            if (query != null) {
                searchAndProcess(contextId, null, docs, contextSet, resultSet,
                        axis, searcher, query, configs.facetDimensions());
            }
            return resultSet;
        });
    }

    /**
     * Builds a query with one configuration and the documents it applies to.
     */
    @FunctionalInterface
    private interface ConfigQuery {
        @Nullable
        Query build(LuceneConfig config, DocumentSet docs) throws IOException, XPathException;
    }

    /**
     * Builds a query with each of the documents' Lucene configurations, so that each collection's documents are
     * searched as its own configuration indexed them: with one configuration, the query built with it; with several,
     * any of the queries built with one, each restricted to the documents it applies to.
     */
    @Nullable
    private Query perConfig(final LuceneConfigs configs, final ConfigQuery build) throws IOException, XPathException {
        if (configs.isUniform()) {
            final LuceneConfigs.Group group = configs.groups().get(0);
            return build.build(group.config(), group.docs());
        }
        final BooleanQuery.Builder any = new BooleanQuery.Builder();
        final Map<Integer, Query> byDocument = new HashMap<>();
        for (final LuceneConfigs.Group group : configs.groups()) {
            final Query query = build.build(group.config(), group.docs());
            final Query inDocs = configs.docsFilter(group, this::buildDocsFilterQuery);
            if (query != null && inDocs != null) {
                any.add(new BooleanQuery.Builder()
                        .add(query, BooleanClause.Occur.MUST)
                        .add(inDocs, BooleanClause.Occur.FILTER)
                        .build(), BooleanClause.Occur.SHOULD);
                for (final Iterator<DocumentImpl> i = group.docs().getDocumentIterator(); i.hasNext(); ) {
                    byDocument.put(i.next().getDocId(), query);
                }
            }
        }
        return byDocument.isEmpty() ? null : new PerConfigQuery(any.build(), byDocument);
    }

    /**
     * A query with what a configuration adds to it: the facets to drill down into, and boosting.
     */
    private Query withConfig(final Query query, final LuceneConfig config, final QueryOptions options) {
        final Optional<Map<String, QueryOptions.FacetQuery>> facets = options.getFacets();
        return withBoost(facets.isPresent() ? drilldown(facets.get(), query, config) : query, config);
    }

    private static Query withBoost(final Query query, final LuceneConfig config) {
        return config.hasBoostConfig()
                ? FunctionScoreQuery.boostByValue(query, DoubleValuesSource.fromFloatField(LuceneFieldNames.FIELD_BOOST))
                : query;
    }

    private Query drilldown(Map<String, QueryOptions.FacetQuery> facets, Query baseQuery, LuceneConfig config) {
        final DrillDownQuery drillDownQuery = new DrillDownQuery(config.facetsConfig, baseQuery);
        for (final Map.Entry<String, QueryOptions.FacetQuery> facet : facets.entrySet()) {
            final FacetsConfig.DimConfig dimConfig = config.facetsConfig.getDimConfig(facet.getKey());
            facet.getValue().toQuery(facet.getKey(), drillDownQuery, dimConfig.hierarchical);
        }
        return drillDownQuery;
    }

    /**
     * Wraps the query in a BooleanQuery that filters by {@link LuceneUtil#FIELD_INDEX_TYPE}
     * when querying by qname, so we only match Lucene docs from that index config.
     * Required when multiple indexes (e.g. document vs abstract) share a collection.
     */
    private Query filterByIndexType(Query query, String indexField) {
        return new BooleanQuery.Builder()
                .add(query, BooleanClause.Occur.MUST)
                .add(new TermQuery(new Term(LuceneFieldNames.FIELD_INDEX_TYPE, indexField)), BooleanClause.Occur.FILTER)
                .build();
    }

    /**
     * A vector query's filter, restricted to the nodes the search looks among, if they are narrower than the
     * documents, so that the search finds the k nearest of those nodes, as in {@code $articles[ft:query-vector(., $v, 5)]}
     * for some of a collection's articles, or {@code $sections//article[ft:query-vector(., $v, 5)]}.
     */
    @Nullable
    private Query inContext(@Nullable final Query filter, final String field, final DocumentSet docs,
            @Nullable final NodeSet within) {
        if (within == null || onlyDocuments(within)) {
            return filter;
        }
        final BooleanQuery.Builder builder = new BooleanQuery.Builder()
                .add(new InContextQuery(field, docs, within, index.getBrokerPool().getNodeFactory()), BooleanClause.Occur.FILTER);
        if (filter != null) {
            builder.add(filter, BooleanClause.Occur.FILTER);
        }
        return builder.build();
    }

    /** Whether the nodes are all document nodes: then the documents are what the search looks among anyway. */
    public static boolean onlyDocuments(final NodeSet nodes) {
        for (final NodeProxy node : nodes) {
            if (node.getNodeId() != NodeId.DOCUMENT_NODE) {
                return false;
            }
        }
        return true;
    }

    /**
     * A vector query's filter, restricted to the Lucene documents of one index configuration.
     */
    private static Query withIndexType(@Nullable final Query filter, final String indexField) {
        final BooleanQuery.Builder builder = new BooleanQuery.Builder()
                .add(new TermQuery(new Term(LuceneFieldNames.FIELD_INDEX_TYPE, indexField)), BooleanClause.Occur.FILTER);
        if (filter != null) {
            builder.add(filter, BooleanClause.Occur.FILTER);
        }
        return builder.build();
    }

    /**
     * The candidates a vector query considers: its vector index's search explores only as many neighbors as it is
     * asked for, so a search for a small k alone misses better matches. The query looks for this many and keeps the
     * best k.
     *
     * @param k the number of results
     * @param options the query's options, whose {@code candidates} option overrides the default
     * @return the {@code candidates} option, from 1 to {@value #MAX_VECTOR_CANDIDATES}, or by default
     *     {@value #MIN_VECTOR_CANDIDATES}; and at least k
     */
    static int vectorCandidates(final int k, @Nullable final QueryOptions options) {
        final int requested = options != null && options.getCandidates() > 0 ? options.getCandidates() : MIN_VECTOR_CANDIDATES;
        return Math.max(k, requested);
    }

    /**
     * Puts the k best candidates of an exact search into the result, each with the entry that gives it its score as its
     * match, and counts those entries in the facets.
     *
     * @param query stands for the search in the matches
     */
    private void returnBest(final int contextId, final List<VectorExactSearch.Owner> best, final Query query,
            final SearcherTaxonomyManager.SearcherAndTaxonomy searcher, final LuceneConfigs.FacetDimensions dimensions,
            final NodeSet candidates, final NodeSet resultSet) throws IOException {
        final LuceneFacets facets = new LuceneFacets();
        final FacetsCollector facetsCollector = new FacetsCollector();
        for (final VectorExactSearch.Owner owner : best) {
            final VectorExactSearch.Entry entry = owner.entry();
            final LuceneMatch match = new LuceneMatch(contextId, entry.luceneDoc(), entry.node(), query, facets);
            match.setScore(entry.score());
            match.setVector();
            // the candidate is the caller's: the hit is a copy of it, with the match, whose context in the predicate
            // is the candidate, so that the predicate keeps it
            final NodeProxy candidate = owner.node();
            final NodeProxy hit = contextId == Expression.NO_CONTEXT_ID ? candidate : candidate.withContextNode(contextId, candidate);
            resultSet.add(hit.withMatch(match), candidates.getSizeHint(candidate.getOwnerDocument()));
        }
        // the entries that gave the scores, one leaf at a time in index order, as a search would collect them
        final int[] docs = best.stream().mapToInt(owner -> owner.entry().luceneDoc()).sorted().toArray();
        final List<LeafReaderContext> leaves = searcher.searcher().getIndexReader().leaves();
        final FixedScore score = new FixedScore();
        LeafCollector leafCollector = null;
        LeafReaderContext leaf = null;
        for (final int doc : docs) {
            if (leaf == null || doc >= leaf.docBase + leaf.reader().maxDoc()) {
                if (leafCollector != null) {
                    leafCollector.finish();
                }
                leaf = leaves.get(ReaderUtil.subIndex(doc, leaves));
                try {
                    leafCollector = facetsCollector.getLeafCollector(leaf);
                    leafCollector.setScorer(score);
                } catch (final AssertionError e) {
                    // a segment without facet data may make FacetsCollector throw here, as in the hit collector
                    leafCollector = null;
                }
            }
            if (leafCollector != null) {
                leafCollector.collect(doc - leaf.docBase);
            }
        }
        if (leafCollector != null) {
            leafCollector.finish();
        }
        if (searcher.taxonomyReader() != null) {
            facets.compute(searcher.taxonomyReader(), dimensions, facetsCollector);
        }
    }

    /**
     * Runs a vector query for its candidates, and processes the best k of them as {@link #searchAndProcess} does.
     */
    private void searchVectorAndProcess(final int contextId, @Nullable final QName qname, final DocumentSet docs,
            @Nullable final NodeSet contextSet, final NodeSet resultSet,
            final SearcherTaxonomyManager.SearcherAndTaxonomy searcher, final KnnFloatVectorQuery query,
            final LuceneConfigs.FacetDimensions dimensions, final int k) throws IOException {
        // all the candidates the query found, best first, of which the best k are kept
        final ScoreDoc[] found = searcher.searcher().search(query, query.getK()).scoreDocs;
        final TopDocs best = new TopDocs(new TotalHits(found.length, TotalHits.Relation.EQUAL_TO),
                Arrays.copyOf(found, Math.min(k, found.length)));
        final LuceneFacets facets = new LuceneFacets();
        final FacetsCollector facetsCollector = new FacetsCollector();
        // a vector query returns the context's nodes the nearest vectors are in, or below
        final LuceneHitCollector collector = new LuceneHitCollector(qname, query, docs, contextSet, resultSet, true, contextId, facets, facetsCollector);
        collector.vector = true;

        // feed the best hits to the collector in index order, one leaf at a time, as a search would
        final ScoreDoc[] hits = best.scoreDocs.clone();
        Arrays.sort(hits, Comparator.comparingInt(hit -> hit.doc));
        final List<LeafReaderContext> leaves = searcher.searcher().getIndexReader().leaves();
        final FixedScore score = new FixedScore();
        LeafCollector leafCollector = null;
        LeafReaderContext leaf = null;
        for (final ScoreDoc hit : hits) {
            if (leaf == null || hit.doc >= leaf.docBase + leaf.reader().maxDoc()) {
                if (leafCollector != null) {
                    leafCollector.finish();
                }
                leaf = leaves.get(ReaderUtil.subIndex(hit.doc, leaves));
                leafCollector = collector.getLeafCollector(leaf);
                leafCollector.setScorer(score);
            }
            score.score = hit.score;
            leafCollector.collect(hit.doc - leaf.docBase);
        }
        if (leafCollector != null) {
            leafCollector.finish();
        }

        if (searcher.taxonomyReader() != null) {
            facets.compute(searcher.taxonomyReader(), dimensions, facetsCollector);
        }
    }

    /** The score of a hit fed to a collector by {@link #searchVectorAndProcess}. */
    private static final class FixedScore extends Scorable {
        private float score;

        @Override
        public float score() {
            return score;
        }
    }

    /**
     * @param axis which node a hit gives: {@link NodeSet#ANCESTOR} for its context ancestor, {@link #SELF} for its own
     *  node only when that is one of the context nodes, as {@code ft:query}'s filter needs; otherwise its own node
     */
    private void searchAndProcess(final int contextId, final QName qname, final DocumentSet docs,
                                  @Nullable final NodeSet contextSet, final NodeSet resultSet, final int axis,
                                  final SearcherTaxonomyManager.SearcherAndTaxonomy searcher, final Query query,
                                  final LuceneConfigs.FacetDimensions dimensions) throws IOException {
        final LuceneFacets facets = new LuceneFacets();
        final FacetsCollector facetsCollector = new FacetsCollector();
        final LuceneHitCollector collector = new LuceneHitCollector(qname, query, docs, contextSet, resultSet, axis == NodeSet.ANCESTOR, contextId, facets, facetsCollector);
        collector.selfOnly = axis == SELF;
        collector.ancestorsOfItsName = axis == NodeSet.ANCESTOR;
        searcher.searcher().search(query, collector);

        if (searcher.taxonomyReader() != null) {
            facets.compute(searcher.taxonomyReader(), dimensions, facetsCollector);
        }
    }

    /**
     * Wrapper around Lucene {@link Facets}, which are computed after the search has finished.
     */
    protected static class LuceneFacets {

        private @Nullable Facets facets;
        private Set<String> conflicting = Set.of();

        /**
         * @param dimension the dimension to read
         * @return the facets of the search, or null if it has no taxonomy
         *
         * @throws XPathException if the collections searched define the dimension differently
         */
        @Nullable Facets read(final String dimension) throws XPathException {
            if (conflicting.contains(dimension)) {
                throw new XPathException((Expression) null, LuceneModule.EXXQDYFT0005,
                        "Facet dimension '" + dimension + "' is configured differently in the collections queried together");
            }
            return facets;
        }

        /**
         * Compute facets based on the given {@link FacetsCollector}.
         *
         * @param reader the taxonomy reader
         * @param dimensions the facet dimensions of the query
         * @param collector the facets collector
         *
         * @throws IOException if an I/O error occurs
         */
        void compute(final DirectoryTaxonomyReader reader, final LuceneConfigs.FacetDimensions dimensions,
                final FacetsCollector collector) throws IOException {
            final Facets counts = new FastTaxonomyFacetCounts(reader, dimensions.config(), collector);
            // The reader is lent by the searcher manager only for the duration of the query, but the facets are
            // read later (ft:facets), and a refresh caused by another thread closes a reader nobody holds.
            // So hold the reader for as long as the facets can be read.
            reader.incRef();
            TAXONOMY_READER_RELEASER.register(counts, new TaxonomyReaderRelease(reader));
            this.facets = counts;
            this.conflicting = dimensions.conflicting();
        }
    }

    /**
     * Releases the hold on a taxonomy reader once the facets that need it are unreachable. It must not refer to the
     * facets, or they would never become unreachable.
     */
    private record TaxonomyReaderRelease(DirectoryTaxonomyReader reader) implements Runnable {
        @Override
        public void run() {
            try {
                reader.decRef();
            } catch (final IOException e) {
                LOG.warn("Could not release a taxonomy reader: {}", e.getMessage(), e);
            }
        }
    }

    public NodeSet queryField(XQueryContext context, int contextId, DocumentSet docs, NodeSet contextSet,
            String field, String queryString, int axis, QueryOptions options)
            throws IOException, XPathException {
        return index.withSearcher(searcher -> {
            NodeSet resultSet = new NewArrayNodeSet();
            final LuceneConfigs configs = LuceneConfigs.of(context.getBroker(), docs);
            final Query query = perConfig(configs, (config, configDocs) -> {
                final Analyzer analyzer = getQueryAnalyzer(configs, config, field, null, options);
                LOG.debug("Using analyzer {} for {}", analyzer, queryString);
                final QueryParserWrapper parser = getQueryParser(field, analyzer, configDocs);
                options.configureParser(parser.getConfiguration());
                return options.applyPhraseAsNear(parser.parse(queryString));
            });
            searchAndProcess(contextId, null, docs, contextSet, resultSet,
                    axis, searcher, query, configs.facetDimensions());
            return resultSet;
        });
    }

    /**
     * Vector (KNN) search by field name. Returns k nearest nodes.
     *
     * @param contextId current context id
     * @param docs documents to search
     * @param contextSet optional context set for ancestor resolution
     * @param field vector field name (from vector-field config)
     * @param vector query vector
     * @param k number of nearest neighbors
     * @param options filter options (filter-query, filter, filter-facets)
     * @return node set of k nearest matches
     */
    public NodeSet searchVector(final int contextId, final DocumentSet docs, @Nullable final NodeSet contextSet,
            final String field, final float[] vector, final int k, final QueryOptions options)
            throws IOException, XPathException {
        return searchVector(contextId, docs, contextSet, contextSet, field, vector, k, options);
    }

    /**
     * Vector (KNN) search by field name, among some nodes.
     *
     * @param contextSet the context the hits are returned in, as their ancestors in it, or null to return the hits
     * @param within the nodes the search looks among, the hits being in them or below them, or null for the documents
     * @see #searchVector(int, DocumentSet, NodeSet, String, float[], int, QueryOptions)
     */
    public NodeSet searchVector(final int contextId, final DocumentSet docs, @Nullable final NodeSet contextSet,
            @Nullable final NodeSet within, final String field, final float[] vector, final int k, final QueryOptions options)
            throws IOException, XPathException {
        return index.withSearcher(searcher -> {
            final NodeSet resultSet = new NewArrayNodeSet();
            // the configurations that define the field, whose fields a filter query may refer to
            final LuceneConfigs configs = LuceneConfigs.of(broker, docs);
            // the query vector's dimension picks the space: the field of this name and dimension
            final List<LuceneConfigs.Group> defining = getVectorFieldGroups(configs, field, vector.length);
            final String luceneField = LuceneFieldNames.vectorField(field, vector.length);
            final Map<String, List<LuceneConfigs.Group>> spaces = getVectorFieldSpaces(configs, field);
            if (defining.isEmpty()) {
                if (!spaces.isEmpty()) {
                    throw new XPathException((Expression) null, LuceneModule.EXXQDYFT0006,
                            "The query vector has " + vector.length + " dimensions, field '" + field + "' has "
                                    + dimensionsOf(spaces.keySet()));
                }
                // no configuration defines the field: nothing to find, as ft:query-field finds nothing in an unknown field
                return resultSet;
            }
            final List<LuceneVectorFieldConfig> searchedFields = new ArrayList<>();
            for (final LuceneConfigs.Group group : defining) {
                for (final LuceneIndexConfig idxConf : group.config().getIndexConfigurations()) {
                    final LuceneVectorFieldConfig vecConf = findVectorField(idxConf, field);
                    if (vecConf != null && vecConf.getDimension() == vector.length) {
                        searchedFields.add(vecConf);
                    }
                }
            }
            checkOneModel(field, searchedFields);
            logSkippedSpaces(spaces, Set.of(luceneField), vector.length);
            final Query typedFilter = buildVectorFilterQuery(options, defining);
            final Query filterQuery = inContext(typedFilter, luceneField, docs, within);
            final int candidates = vectorCandidates(k, options);
            final KnnFloatVectorQuery baseQuery = filterQuery != null
                    ? new KnnFloatVectorQuery(luceneField, vector, candidates, filterQuery)
                    : new KnnFloatVectorQuery(luceneField, vector, candidates);
            if (contextSet != null) {
                // the candidates are known: rank them, by what they own
                final List<VectorExactSearch.Owner> best = new VectorExactSearch(index.getBrokerPool().getNodeFactory(),
                        searcher.searcher(), vector, k, List.of(new VectorExactSearch.Probe(luceneField, typedFilter)))
                        .select(contextSet);
                returnBest(contextId, best, baseQuery, searcher, configs.facetDimensions(), contextSet, resultSet);
                return resultSet;
            }
            searchVectorAndProcess(contextId, null, docs, contextSet, resultSet,
                    searcher, baseQuery, configs.facetDimensions(), k);
            return resultSet;
        });
    }

    /**
     * Vector (KNN) search by qnames. Resolves vector field from index config.
     *
     * @param contextId current context id
     * @param docs documents to search
     * @param contextSet optional context set for ancestor resolution
     * @param qnames index qnames (e.g. article)
     * @param vector query vector
     * @param k number of nearest neighbors
     * @param options filter options
     * @return node set of k nearest matches
     */
    public NodeSet searchVector(final int contextId, final DocumentSet docs, @Nullable final NodeSet contextSet,
            final List<QName> qnames, final float[] vector, final int k, final QueryOptions options)
            throws IOException, XPathException {
        return searchVector(contextId, docs, contextSet, contextSet, qnames, vector, k, options);
    }

    /**
     * Vector (KNN) search by qnames, among some nodes.
     *
     * @param contextSet the context the hits are returned in, as their ancestors in it, or null to return the hits
     * @param within the nodes the search looks among, the hits being in them or below them, or null for the documents
     * @see #searchVector(int, DocumentSet, NodeSet, List, float[], int, QueryOptions)
     */
    public NodeSet searchVector(final int contextId, final DocumentSet docs, @Nullable final NodeSet contextSet,
            @Nullable final NodeSet within, final List<QName> qnames, final float[] vector, final int k, final QueryOptions options)
            throws IOException, XPathException {
        return index.withSearcher(searcher -> {
            final List<QName> definedIndexes = getDefinedIndexes(qnames);
            final NodeSet resultSet = new NewArrayNodeSet();
            // the documents' collections may configure different vector fields, or put them on different elements
            final LuceneConfigs configs = LuceneConfigs.of(broker, docs);
            // the query vector's dimension picks the space, among the vector fields of the elements searched
            final Map<QName, Map<String, List<LuceneConfigs.Group>>> searched = new LinkedHashMap<>();
            final Map<String, List<LuceneConfigs.Group>> others = new LinkedHashMap<>();
            for (final QName qname : definedIndexes) {
                searched.put(qname, getVectorFields(configs, qname, dimension -> dimension == vector.length));
                getVectorFields(configs, qname, dimension -> dimension != vector.length)
                        .forEach((name, groups) -> others.computeIfAbsent(name, n -> new ArrayList<>(1)).addAll(groups));
            }
            final Set<String> spaces = new TreeSet<>();
            searched.values().forEach(fields -> spaces.addAll(fields.keySet()));
            if (spaces.size() > 1) {
                throw new XPathException((Expression) null, LuceneModule.EXXQDYFT0007,
                        "The query vector of " + vector.length + " dimensions matches the vector fields "
                                + namesOf(spaces) + ", use ft:query-field-vector to name one");
            }
            if (spaces.isEmpty() && !others.isEmpty()) {
                throw new XPathException((Expression) null, LuceneModule.EXXQDYFT0006,
                        "The query vector has " + vector.length + " dimensions, the vector fields of the elements searched are "
                                + namesOf(others.keySet()) + " with " + dimensionsOf(others.keySet()) + " dimensions");
            }
            checkOneModelAcrossElements(searched, spaces, vector.length);
            logSkippedSpaces(others, spaces, vector.length);
            // with known candidates, one ranking over all of them, whatever the names of the elements that hold the entries
            final List<VectorExactSearch.Probe> probes = new ArrayList<>();
            KnnFloatVectorQuery lastQuery = null;
            for (final QName qname : definedIndexes) {
                for (final Map.Entry<String, List<LuceneConfigs.Group>> vectorField : searched.get(qname).entrySet()) {
                    final String field = vectorField.getKey();
                    final String indexField = LuceneFieldNames.encodeQName(qname, index.getBrokerPool().getSymbols());
                    // the index type is part of the filter, so that the candidates are all of this qname's index
                    final Query typedFilter = withIndexType(buildVectorFilterQuery(options, vectorField.getValue()), indexField);
                    final Query filterQuery = inContext(typedFilter, field, docs, within);
                    final int candidates = vectorCandidates(k, options);
                    final KnnFloatVectorQuery vectorQuery = new KnnFloatVectorQuery(field, vector, candidates, filterQuery);
                    if (contextSet != null) {
                        probes.add(new VectorExactSearch.Probe(field, typedFilter));
                        lastQuery = vectorQuery;
                    } else {
                        searchVectorAndProcess(contextId, qname, docs, contextSet, resultSet,
                                searcher, vectorQuery, configs.facetDimensions(), k);
                    }
                }
            }
            if (contextSet != null && lastQuery != null) {
                final List<VectorExactSearch.Owner> best = new VectorExactSearch(index.getBrokerPool().getNodeFactory(),
                        searcher.searcher(), vector, k, probes).select(contextSet);
                returnBest(contextId, best, lastQuery, searcher, configs.facetDimensions(), contextSet, resultSet);
            }
            return resultSet;
        });
    }

    /**
     * @return the configurations that define a vector field of the given name and dimension, with their documents
     */
    private static List<LuceneConfigs.Group> getVectorFieldGroups(final LuceneConfigs configs, final String fieldName,
            final int dimension) {
        final List<LuceneConfigs.Group> defining = new ArrayList<>(1);
        for (final LuceneConfigs.Group group : configs.groups()) {
            for (final LuceneIndexConfig idxConf : group.config().getIndexConfigurations()) {
                final LuceneVectorFieldConfig vecConf = findVectorField(idxConf, fieldName);
                if (vecConf != null && vecConf.getDimension() == dimension) {
                    defining.add(group);
                    break;
                }
            }
        }
        return defining;
    }

    /**
     * The vector fields configured for a qname, each with the configurations that define it. A field of the same
     * name and dimension in several configurations is one Lucene field, searched once over all the documents.
     *
     * @param configs the Lucene configurations of the documents' collections
     * @param qname the indexed qname
     * @param dimensions the dimensions of the vector fields to return
     * @return the Lucene fields of the vector fields, in the order of the configurations, with the groups defining each
     */
    private static Map<String, List<LuceneConfigs.Group>> getVectorFields(final LuceneConfigs configs, final QName qname,
            final IntPredicate dimensions) {
        final Map<String, List<LuceneConfigs.Group>> fields = new LinkedHashMap<>();
        for (final LuceneConfigs.Group group : configs.groups()) {
            for (final LuceneVectorFieldConfig vecConf : getVectorFieldConfigs(group.config().getIndexConfigForQName(qname), dimensions)) {
                fields.computeIfAbsent(vecConf.getLuceneField(), name -> new ArrayList<>(1)).add(group);
            }
        }
        return fields;
    }

    /**
     * @return the vector fields of an element's configuration with a dimension the predicate accepts
     */
    private static List<LuceneVectorFieldConfig> getVectorFieldConfigs(@Nullable final LuceneIndexConfig idxConf,
            final IntPredicate dimensions) {
        final List<LuceneVectorFieldConfig> found = new ArrayList<>(1);
        if (idxConf != null) {
            for (final AbstractFieldConfig fc : idxConf.getFacetsAndFields()) {
                if (fc instanceof LuceneVectorFieldConfig vfc && dimensions.test(vfc.getDimension())) {
                    found.add(vfc);
                }
            }
        }
        return found;
    }

    /**
     * @return the Lucene fields of the vector fields of the given name, one for each dimension it is configured with,
     *     each with the configurations that define it
     */
    private static Map<String, List<LuceneConfigs.Group>> getVectorFieldSpaces(final LuceneConfigs configs,
            final String fieldName) {
        final Map<String, List<LuceneConfigs.Group>> spaces = new TreeMap<>();
        for (final LuceneConfigs.Group group : configs.groups()) {
            for (final LuceneIndexConfig idxConf : group.config().getIndexConfigurations()) {
                final LuceneVectorFieldConfig vecConf = findVectorField(idxConf, fieldName);
                if (vecConf != null) {
                    spaces.computeIfAbsent(vecConf.getLuceneField(), name -> new ArrayList<>(1)).add(group);
                }
            }
        }
        return spaces;
    }

    /**
     * The documents searched may have the vectors of one field name and dimension configured from different models,
     * by different collections or by different elements of one, and those vectors are not comparable. The query
     * vector carries no model, so the call is refused. Fields without a model, whose vectors are stored as they are,
     * are not checked: nothing says which model made them.
     *
     * @param field the configured name of the vector field
     * @param searched the configurations of the field with the query vector's dimension that are searched
     * @throws XPathException EXXQDYFT0008 if the configurations name more than one model
     */
    private static void checkOneModel(final String field, final List<LuceneVectorFieldConfig> searched)
            throws XPathException {
        final Set<String> models = new TreeSet<>();
        for (final LuceneVectorFieldConfig vecConf : searched) {
            if (vecConf.getModelId() != null) {
                models.add("'" + vecConf.getModelId() + "'");
            }
        }
        if (models.size() > 1) {
            throw new XPathException((Expression) null, LuceneModule.EXXQDYFT0008,
                    "The vector field '" + field + "' is configured with the models " + models
                            + " among the documents searched, and their vectors cannot be compared: search the elements"
                            + " or collections of one model at a time");
        }
    }

    /**
     * {@link #checkOneModel} over all the elements searched, whose hits are ranked together.
     *
     * @param spaces the Lucene field searched, if any: more than one has been refused already
     */
    private static void checkOneModelAcrossElements(final Map<QName, Map<String, List<LuceneConfigs.Group>>> searched,
            final Set<String> spaces, final int dimension) throws XPathException {
        final List<LuceneVectorFieldConfig> searchedFields = new ArrayList<>();
        searched.forEach((qname, fields) -> fields.values().forEach(groups -> groups.forEach(group -> searchedFields
                .addAll(getVectorFieldConfigs(group.config().getIndexConfigForQName(qname), d -> d == dimension)))));
        for (final String space : spaces) {
            checkOneModel(LuceneFieldNames.vectorFieldName(space), searchedFields);
        }
    }

    /** The dimensions of the vector fields, sorted, for an error message. */
    private static Set<Integer> dimensionsOf(final Set<String> luceneFields) {
        final Set<Integer> dimensions = new TreeSet<>();
        luceneFields.forEach(field -> dimensions.add(LuceneFieldNames.vectorFieldDimension(field)));
        return dimensions;
    }

    /** The configured names of the vector fields, sorted and without duplicates, for an error message. */
    private static Set<String> namesOf(final Set<String> luceneFields) {
        final Set<String> names = new TreeSet<>();
        luceneFields.forEach(field -> names.add("'" + LuceneFieldNames.vectorFieldName(field) + "'"));
        return names;
    }

    /**
     * Logs the vector fields a search leaves out because their dimension is not the query vector's, with the
     * collections that configure them, so that a missing result can be explained.
     */
    private static void logSkippedSpaces(final Map<String, List<LuceneConfigs.Group>> spaces, final Set<String> searched,
            final int dimension) {
        if (!LOG.isDebugEnabled()) {
            return;
        }
        for (final Map.Entry<String, List<LuceneConfigs.Group>> space : spaces.entrySet()) {
            if (searched.contains(space.getKey())) {
                continue;
            }
            final Set<String> collections = new TreeSet<>();
            for (final LuceneConfigs.Group group : space.getValue()) {
                for (final Iterator<DocumentImpl> it = group.docs().getDocumentIterator(); it.hasNext(); ) {
                    collections.add(it.next().getURI().removeLastSegment().toString());
                }
            }
            LOG.debug("The query vector has {} dimensions: vector field '{}' with {} dimensions is not searched in {}",
                    dimension, LuceneFieldNames.vectorFieldName(space.getKey()),
                    LuceneFieldNames.vectorFieldDimension(space.getKey()), collections);
        }
    }

    /**
     * Returns true when the Lucene configuration for {@code docs} declares a
     * {@code vector-field} with the given name.
     */
    public boolean hasVectorIndexForField(final DocumentSet docs, final String fieldName) {
        if (fieldName == null || fieldName.isEmpty()) {
            return false;
        }
        for (final LuceneConfigs.Group group : LuceneConfigs.of(broker, docs).groups()) {
            for (final LuceneIndexConfig idxConf : group.config().getIndexConfigurations()) {
                if (findVectorField(idxConf, fieldName) != null) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Returns true when at least one resolved index qname has a {@code vector-field}
     * in the Lucene configuration for {@code docs}.
     */
    public boolean hasVectorIndexForQNames(final DocumentSet docs, @Nullable final List<QName> qnames)
            throws IOException {
        final LuceneConfigs configs = LuceneConfigs.of(broker, docs);
        final List<QName> definedIndexes = getDefinedIndexes(qnames);
        for (final QName qname : definedIndexes) {
            if (!getVectorFields(configs, qname, dimension -> true).isEmpty()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Whether the vector field of this name is configured only on elements of the given name, and gives each of them one
     * entry of its own (see {@link LuceneVectorFieldConfig#hasOneEntryPerNode()}): then the entries of the field are the
     * nodes a step on that name selects, and a search among the documents finds them.
     */
    public boolean entriesAreTheNodes(final DocumentSet docs, final String fieldName, final QName name) {
        return entriesAreTheNodes(docs, name, fieldName);
    }

    /**
     * Whether every vector field configured on elements of the given name gives each of them one entry of its own, see
     * {@link #entriesAreTheNodes(DocumentSet, String, QName)}; false if there is none.
     */
    public boolean entriesAreTheNodes(final DocumentSet docs, final QName name) {
        return entriesAreTheNodes(docs, name, null);
    }

    /**
     * @param fieldName the vector field, which must be configured on no other element name; or null for every vector
     *     field of the element name
     */
    private boolean entriesAreTheNodes(final DocumentSet docs, final QName name, @Nullable final String fieldName) {
        boolean found = false;
        for (final LuceneConfigs.Group group : LuceneConfigs.of(broker, docs).groups()) {
            for (final LuceneIndexConfig first : group.config().getIndexConfigurations()) {
                for (LuceneIndexConfig idxConf = first; idxConf != null; idxConf = idxConf.getNext()) {
                    final QName configured = idxConf.getQName();
                    final boolean onName = configured != null && name.equals(configured)
                            && configured.getNameType() == name.getNameType();
                    for (final AbstractFieldConfig fieldConfig : idxConf.getFacetsAndFields()) {
                        if (fieldConfig instanceof LuceneVectorFieldConfig vectorField
                                && (fieldName == null ? onName : fieldName.equals(vectorField.getName()))) {
                            if (!onName || !vectorField.hasOneEntryPerNode()) {
                                return false;
                            }
                            found = true;
                        }
                    }
                }
            }
        }
        return found;
    }

    @Nullable
    private static LuceneVectorFieldConfig findVectorField(@Nullable final LuceneIndexConfig idxConf,
            final String fieldName) {
        if (idxConf == null) {
            return null;
        }
        for (final AbstractFieldConfig fc : idxConf.getFacetsAndFields()) {
            if (fc instanceof LuceneVectorFieldConfig vfc && fieldName.equals(vfc.getName())) {
                return vfc;
            }
        }
        return null;
    }

    /**
     * Build filter to restrict KNN to docs in the document set (index is shared across collections).
     *
     * <p>Uses {@link IntField#newSetQuery(String, int...)} rather than a {@code BooleanQuery} of
     * per-document {@code SHOULD} clauses: each {@code IntField} exact-match clause expands to
     * several boolean clauses internally, so a one-clause-per-document {@code BooleanQuery} hits
     * Lucene's 1024 clause cap (and throws {@code TooManyClauses}) at only ~341 documents. A set
     * query has no such limit. See https://github.com/eXist-db/exist/issues/6738</p>
     */
    @Nullable
    private Query buildDocsFilterQuery(final DocumentSet docs) {
        if (docs == null || docs.getDocumentCount() == 0) {
            return null;
        }
        // Grown from the iterator itself, not sized from getDocumentCount(): the two aren't
        // guaranteed consistent for every DocumentSet implementation, and a short iterator
        // against a pre-sized array would silently leave trailing 0 (a real docId) in docIds.
        final IntStream.Builder docIds = IntStream.builder();
        for (final Iterator<DocumentImpl> it = docs.getDocumentIterator(); it.hasNext(); ) {
            docIds.add(it.next().getDocId());
        }
        return IntField.newSetQuery(FIELD_DOC_ID, docIds.build().toArray());
    }

    /**
     * The filter of a vector query: with several configurations defining the field, each parses the filter query
     * with its own fields and analyzer, for its own documents.
     */
    @Nullable
    private Query buildVectorFilterQuery(final QueryOptions options, final List<LuceneConfigs.Group> defining)
            throws XPathException {
        if (defining.size() == 1) {
            return buildVectorFilterQuery(options, defining.getFirst().config(), defining.getFirst().docs());
        }
        final BooleanQuery.Builder any = new BooleanQuery.Builder();
        for (final LuceneConfigs.Group group : defining) {
            final Query filter = buildVectorFilterQuery(options, group.config(), group.docs());
            if (filter != null) {
                any.add(filter, BooleanClause.Occur.SHOULD);
            }
        }
        final BooleanQuery filters = any.build();
        return filters.clauses().isEmpty() ? null : filters;
    }

    @Nullable
    private Query buildVectorFilterQuery(final QueryOptions options, final LuceneConfig config,
            final DocumentSet docs) throws XPathException {
        final List<Query> filters = new ArrayList<>(4);
        addIfNotNull(filters, buildDocsFilterQuery(docs));
        addIfNotNull(filters, buildKeywordFilter(options, config, docs));
        addIfNotNull(filters, buildRangeFilter(options));
        addIfNotNull(filters, buildFacetFilter(options, config));
        return combineFilters(filters);
    }

    private static void addIfNotNull(final List<Query> list, @Nullable final Query q) {
        if (q != null) {
            list.add(q);
        }
    }

    @Nullable
    private Query buildKeywordFilter(final QueryOptions options, @Nullable final LuceneConfig config,
            final DocumentSet docs) {
        if (options == null) {
            return null;
        }
        final String filterStr = options.getFilterQuery();
        if (filterStr == null || filterStr.isEmpty()) {
            return null;
        }
        final QueryParserWrapper parser = resolveFilterQueryParser(config, docs);
        if (parser == null) {
            return null;
        }
        try {
            return parser.parse(filterStr);
        } catch (XPathException e) {
            LOG.warn("Failed to parse filter-query '{}': {}", filterStr, e.getMessage());
            return null;
        }
    }

    @Nullable
    private QueryParserWrapper resolveFilterQueryParser(final LuceneConfig cfg, final DocumentSet docs) {
        final String[] fields = getSearchableFieldsForFilter(cfg, docs);
        if (fields.length == 0) {
            return null;
        }
        // a filter query is a query: parsed with the query chain, as the main query is
        final Analyzer a = IndexQueryAnalyzer.forQuery(cfg.getAnalyzer((QName) null));
        if (a == null) {
            return null;
        }
        return fields.length == 1
                ? new ClassicQueryParserWrapper(fields[0], a)
                : new MultiFieldQueryParserWrapper(fields, a);
    }

    @Nullable
    private static Query buildRangeFilter(final QueryOptions options) {
        if (options == null) {
            return null;
        }
        final String field = options.getFilterField();
        final Object val = options.getFilterValue();
        if (field == null || val == null) {
            return null;
        }
        return val instanceof Number n
                ? wholeNumberQuery(field, n.longValue())
                : new TermQuery(new Term(field, val.toString()));
    }

    /** A field of a whole number holds longs or ints, by the type of its collection. */
    private static Query wholeNumberQuery(final String field, final long value) {
        final BooleanQuery.Builder any = new BooleanQuery.Builder()
                .add(LongField.newExactQuery(LuceneFieldNames.pointField(field, value), value), BooleanClause.Occur.SHOULD);
        if (value >= Integer.MIN_VALUE && value <= Integer.MAX_VALUE) {
            any.add(IntField.newExactQuery(LuceneFieldNames.pointField(field, (int) value), (int) value),
                    BooleanClause.Occur.SHOULD);
        }
        return any.build();
    }

    @Nullable
    private Query buildFacetFilter(final QueryOptions options, @Nullable final LuceneConfig config) {
        if (options == null || config == null || config.facetsConfig == null) {
            return null;
        }
        final Optional<Map<String, QueryOptions.FacetQuery>> facets = options.getFacets();
        if (facets.isEmpty()) {
            return null;
        }
        return drilldown(facets.get(), new MatchAllDocsQuery(), config);
    }

    @Nullable
    private static Query combineFilters(final List<Query> filters) {
        if (filters.isEmpty()) {
            return null;
        }
        if (filters.size() == 1) {
            return filters.getFirst();
        }
        final BooleanQuery.Builder b = new BooleanQuery.Builder();
        for (final Query q : filters) {
            b.add(q, BooleanClause.Occur.MUST);
        }
        return b.build();
    }

    private String[] getSearchableFieldsForFilter(@Nullable final LuceneConfig config, final DocumentSet docs) {
        if (config == null || docs == null) {
            return new String[0];
        }
        for (final Iterator<Collection> i = docs.getCollectionIterator(); i.hasNext(); ) {
            final Collection col = i.next();
            final IndexSpec idxSpec = col.getIndexConfiguration(broker);
            if (idxSpec != null) {
                final LuceneConfig lc = (LuceneConfig) idxSpec.getCustomIndexSpec(LuceneIndex.ID);
                if (lc != null) {
                    for (final LuceneIndexConfig idx : lc.getIndexConfigurations()) {
                        final String[] names = idx.getSearchableFieldNames();
                        if (names.length > 0) {
                            return names;
                        }
                    }
                }
            }
        }
        return new String[0];
    }

    /**
     * Add SOLR formatted data to lucene index.
     * 
     * <pre>
     * {@code
     * <doc>
     *   <field name="name1" boost="value1">data1</field>
     *  <field name="name2">data2</field>
     * </doc>
     * }
     * </pre>
     * 
     * @param descriptor SOLR styled data 
     */
    public void indexNonXML(NodeValue descriptor) throws DatabaseConfigurationException {
        // Verify input
        if (!descriptor.getNode().getLocalName().contentEquals("doc")) {
            // throw exception
            LOG.error("Expected <doc> got <{}>", descriptor.getNode().getLocalName());
            return;
        }

        // Setup parser for SOLR syntax and parse
        PlainTextIndexConfig solrconfParser = new PlainTextIndexConfig();
        solrconfParser.parse(descriptor);
        
        if (pendingDoc == null) {
            // create Lucene document
            pendingDoc = new Document();

            // Set DocId. IntField (Points) for querying; SortedNumericDocValuesField for collectors (Lucene 10 consistency).
            final IntField fDocIdIdx = new IntField(FIELD_DOC_ID, currentDoc.getDocId(), Field.Store.NO);
            pendingDoc.add(fDocIdIdx);
            pendingDoc.add(new StringField(FIELD_DOC_ID_KEYWORD, Integer.toString(currentDoc.getDocId()), Field.Store.NO));
            pendingDoc.add(new SortedNumericDocValuesField(FIELD_DOC_ID, currentDoc.getDocId()));
            pendingDoc.add(new FloatDocValuesField(LuceneFieldNames.FIELD_BOOST, 1.0f));

            // For binary documents the doc path needs to be stored
            final String uri = currentDoc.getURI().toString();

            Field fDocUri = new StringField(FIELD_DOC_URI, uri, Field.Store.YES);
            pendingDoc.add(fDocUri);
        }
        
        // Iterate over all found fields and write the data.
        for (PlainTextField field : solrconfParser.getFields()) {
            
            // Get field type configuration
            FieldType fieldType = config == null ? null : config.getFieldType(field.getName());
            
            Field.Store store = null;
            if (fieldType != null)
            	store = fieldType.getStore();
            if (store == null)
            	store = field.getStore();
            
            // Get name from SOLR field
            String contentFieldName = field.getName();

            // Actual field content ; Store flag can be set in solrField
            Field contentField = new TextField(contentFieldName, field.getData().toString(), store);

            pendingDoc.add(contentField);
        }
    }
    
    public void writeNonXML() {
    	IndexWriter writer = null;
        try {
            writer = index.getWriter();
            
            writer.addDocument(pendingDoc);
        } catch (IOException e) {
            LOG.warn("An exception was caught while indexing document: {}", e.getMessage(), e);

        } finally {
            index.releaseWriter(writer);
            pendingDoc = null;
            cachedNodesSize = 0;
        }
    }

    /**
     * SOLR
     *
     * @param context the xquery context
     * @param toBeMatchedURIs the URIs to match
     * @param queryText the query
     * @param fieldsToGet the fields to get
     * @param options the search options
     *
     * @return search report
     *
     * @throws XPathException if an error occurs executing the query
     * @throws IOException if an I/O error occurs
     */
    public NodeImpl search(final XQueryContext context, final List<String> toBeMatchedURIs, String queryText, String[] fieldsToGet, QueryOptions options) throws XPathException, IOException {

        return index.withSearcher(searcher -> {
            final Analyzer searchAnalyzer = IndexQueryAnalyzer.forQuery(index.getDefaultAnalyzer());

            // Setup query Version, default field, analyzer
            final QueryParserWrapper parser = getQueryParser("", searchAnalyzer, null);
            options.configureParser(parser.getConfiguration());
            Query query = options.applyPhraseAsNear(parser.parse(queryText));

            // extract all used fields from query
            final String[] fields;
            if (fieldsToGet == null) {
                fields = LuceneUtil.extractFields(query, searcher.searcher().getIndexReader());
            } else {
                fields = fieldsToGet;
            }

            final PlainTextHighlighter highlighter = new PlainTextHighlighter(query);

            context.pushDocumentContext();
            try {
                final MemTreeBuilder builder = context.getDocumentBuilder();
                builder.startDocument();

                // start root element
                final int nodeNr = builder.startElement("", "results", "results", null);

                // Perform actual search
                // stored text is highlighted with the analyzer that indexed it, its index chain
                final BinarySearchCollector collector = new BinarySearchCollector(toBeMatchedURIs, builder, fields, index.getDefaultAnalyzer(), highlighter);
                searcher.searcher().search(query, collector);

                // finish root element
                builder.endElement();

                //System.out.println(builder.getDocument().toString());

                // TODO check
                return builder.getDocument().getNode(nodeNr);
            } finally {
                context.popDocumentContext();
            }

        });
    }

    private class BinarySearchCollector implements Collector {
        private final List<String> toBeMatchedURIs;
        private final MemTreeBuilder builder;
        private final String[] fields;
        private final Analyzer searchAnalyzer;
        private final PlainTextHighlighter highlighter;

        public BinarySearchCollector(List<String> toBeMatchedURIs, MemTreeBuilder builder, String[] fields, Analyzer searchAnalyzer, PlainTextHighlighter highlighter) {

            this.toBeMatchedURIs = toBeMatchedURIs;
            this.builder = builder;
            this.fields = fields;
            this.searchAnalyzer = searchAnalyzer;
            this.highlighter = highlighter;
        }

        @Override
        public LeafCollector getLeafCollector(LeafReaderContext context) throws IOException {
            return new BinarySearchLeafCollector(context.reader());
        }

        @Override
        public ScoreMode scoreMode() {
            return ScoreMode.COMPLETE;
        }

        private class BinarySearchLeafCollector implements LeafCollector {
            private final LeafReader reader;
            private Scorable scorer;

            public BinarySearchLeafCollector(LeafReader reader) {
                this.reader = reader;
            }

            @Override
            public void setScorer(Scorable scorer) throws IOException {
                this.scorer = scorer;
            }

            @Override
            public void collect(int docNum) throws IOException {
                Document doc = reader.storedFields().document(docNum);

                // Get URI field of document
                String fDocUri = doc.get(FIELD_DOC_URI);

                // Get score
                float score = scorer.score();

                // Check if document URI has a full match or if a
                // document is in a collection
                if (isDocumentMatch(fDocUri, toBeMatchedURIs)) {

                    try(final LockedDocument lockedStoredDoc = broker.getXMLResource(XmldbURI.createInternal(fDocUri), LockMode.READ_LOCK)) {
                        // try to read document to check if user is allowed to access it
                        if (lockedStoredDoc == null) {
                            return;
                        }

                        // setup attributes
                        AttributesImpl attribs = new AttributesImpl();
                        attribs.addAttribute("", "uri", "uri", "CDATA", fDocUri);
                        attribs.addAttribute("", "score", "score", "CDATA", "" + score);

                        // write element and attributes
                        builder.startElement("", "search", "search", attribs);
                        for (String field : fields) {
                            final String[] fieldContent = LuceneFieldNames.fieldNames(field).stream()
                                    .flatMap(name -> Arrays.stream(doc.getValues(name)))
                                    .toArray(String[]::new);
                            attribs.clear();
                            attribs.addAttribute("", "name", "name", "CDATA", field);
                            for (String content : fieldContent) {
                                List<Offset> offsets = highlighter.getOffsets(field, content, searchAnalyzer);
                                builder.startElement("", "field", "field", attribs);
                                if (offsets != null) {
                                    highlighter.highlight(content, offsets, builder);
                                } else {
                                    builder.characters(content);
                                }
                                builder.endElement();
                            }
                        }
                        builder.endElement();

                        // clean attributes
                        attribs.clear();
                    } catch (PermissionDeniedException e) {
                        // The current user is not allowed to read this matching document.
                        // We must drop it from the result set rather than leak its contents,
                        // but log so partial-result situations are diagnosable.
                        if (LOG.isDebugEnabled()) {
                            LOG.debug("Lucene search hit dropped due to permission denial on document {}: {}",
                                    fDocUri, e.getMessage());
                        }
                    }
                }
            }
        }
    }

    public String getFieldContent(int docId, String field) throws IOException {
        try {
            return index.withSearcher(searcher -> {
                final Query docIdQuery = IntField.newExactQuery(FIELD_DOC_ID, docId);
                final BooleanQuery.Builder anyKind = new BooleanQuery.Builder();
                for (final String name : LuceneFieldNames.fieldNames(field)) {
                    anyKind.add(new FieldExistsQuery(name), BooleanClause.Occur.SHOULD);
                }
                final Query fieldExistsQuery = anyKind.build();
                final Query query = new BooleanQuery.Builder()
                        .add(docIdQuery, BooleanClause.Occur.MUST)
                        .add(fieldExistsQuery, BooleanClause.Occur.MUST)
                        .build();
                final TopDocs topDocs = searcher.searcher().search(query, 1);
                if (topDocs.totalHits.value() == 0) {
                    return null;
                }
                final List<String> names = LuceneFieldNames.fieldNames(field);
                final Document doc = searcher.searcher().storedFields().document(topDocs.scoreDocs[0].doc, Set.copyOf(names));
                return names.stream().map(doc::get).filter(Objects::nonNull).findFirst().orElse(null);
            });
        } catch (XPathException e) {
            throw new IOException("Unexpected XPath error in getFieldContent", e);
        }
    }

    /**
     * Resolve field values by eXist document ID and node ID. Uses query-by-FIELD_DOC_ID
     * and FIELD_NODE_ID so the lookup is valid across reader refreshes (avoids volatile Lucene docID).
     * Multiple indexed nodes per document each have the same docId but different nodeId.
     */
    public IndexableField[] getFieldByExistDocId(final int existDocId, final NodeId nodeId, final String field) throws IOException {
        try {
            return index.withSearcher(searcher -> {
                final Query q = docIdAndNodeIdQuery(existDocId, nodeId);
                final TopDocs topDocs = searcher.searcher().search(q, 1);
                if (topDocs.totalHits.value() == 0) {
                    return new IndexableField[0];
                }
                final int luceneDocId = topDocs.scoreDocs[0].doc;
                // the node's document holds the value under the name for the kind of its collection's type
                final List<String> names = LuceneFieldNames.fieldNames(field);
                final Document doc = searcher.searcher().storedFields().document(luceneDocId, Set.copyOf(names));
                return names.stream().map(doc::getFields).filter(found -> found.length > 0).findFirst()
                        .orElse(new IndexableField[0]);
            });
        } catch (XPathException e) {
            throw new IOException("Unexpected XPath error in getFieldByExistDocId", e);
        }
    }

    /**
     * Resolve binary field by eXist document ID and node ID. Uses query-by-FIELD_DOC_ID
     * and FIELD_NODE_ID so the lookup is valid across reader refreshes (avoids volatile Lucene docID).
     * <p>
     * The Lucene doc id found by the search is only valid in the reader the search ran on, so the value is
     * read from that same reader, never from another one acquired afterwards: the searcher and the plain
     * reader refresh independently, and a commit by another thread in between can renumber the documents.
     */
    public @Nullable BytesRef getBinaryFieldByExistDocId(final int existDocId, final NodeId nodeId, final String field) throws IOException {
        try {
            return index.withSearcher(searcher -> {
                final Query q = docIdAndNodeIdQuery(existDocId, nodeId);
                final TopDocs topDocs = searcher.searcher().search(q, 1);
                if (topDocs.totalHits.value() == 0) {
                    return null;
                }
                final int luceneDocId = topDocs.scoreDocs[0].doc;
                return getBinaryFieldForLuceneDocId(searcher.searcher().getIndexReader(), luceneDocId,
                        LuceneFieldNames.binaryField(field));
            });
        } catch (XPathException e) {
            throw new IOException("Unexpected XPath error in getBinaryFieldByExistDocId", e);
        }
    }

    private static @Nullable BytesRef getBinaryFieldForLuceneDocId(final IndexReader reader, final int luceneDocId, final String field) throws IOException {
        // the leaf that holds the document: the last one that starts at or before it
        final List<LeafReaderContext> leaves = reader.leaves();
        final LeafReaderContext context = leaves.get(ReaderUtil.subIndex(luceneDocId, leaves));
        // ids within a leaf run up to maxDoc(), which is larger than numDocs() once the leaf has deleted documents
        final BinaryDocValues values = context.reader().getBinaryDocValues(field);
        if (values != null && values.advanceExact(luceneDocId - context.docBase)) {
            final BytesRef bytes = values.binaryValue();
            if (bytes != null && bytes.length > 0) {
                return bytes;
            }
        }
        return null;
    }

    private static Query docIdAndNodeIdQuery(final int existDocId, final NodeId nodeId) {
        final int nodeIdLen = nodeId.size();
        final byte[] data = new byte[nodeIdLen + 2];
        ByteConversion.shortToByteH((short) nodeId.units(), data, 0);
        nodeId.serialize(data, 2);
        final Term nodeTerm = new Term(LuceneFieldNames.FIELD_NODE_ID, new BytesRef(data));
        return new BooleanQuery.Builder()
            .add(IntField.newExactQuery(FIELD_DOC_ID, existDocId), BooleanClause.Occur.MUST)
            .add(new TermQuery(nodeTerm), BooleanClause.Occur.MUST)
            .build();
    }

    public boolean hasIndex(int docId) throws IOException {
        try {
            return index.withSearcher(searcher -> {
                final Query docIdQuery = IntField.newExactQuery(FIELD_DOC_ID, docId);
                final TopDocs topDocs = searcher.searcher().search(docIdQuery, 1);
                return topDocs.totalHits.value() > 0;
            });
        } catch (XPathException e) {
            throw new IOException("Unexpected XPath error in hasIndex", e);
        }
    }
    
    /**
     * Check if Lucene found document matches specified documents or collections.
     * Collections should end with "/".
     * 
     * @param docUri The uri of the document found by lucene
     * @param toBeMatchedUris List of document and collection URIs
     *
     * @return true if {@code docUri} is matched or is in collection, false otherwise
     */
    private boolean isDocumentMatch(String docUri, List<String> toBeMatchedUris){
        
        if(docUri==null){
            LOG.error("docUri is null.");
            return false;
        }
        
        if(toBeMatchedUris==null){
            LOG.error("match is null.");
            return false;
        }
        
        for(String doc : toBeMatchedUris){
            if( docUri.startsWith(doc) ){
                return true;
            }       
        }
        return false;
    }

    private class LuceneHitCollector implements Collector {

        private final QName qname;
        private final DocumentSet docs;
        private @Nullable final NodeSet contextSet;
        private final NodeSet resultSet;
        private final boolean returnAncestor;
        // a hit counts only when its own node is one of the context nodes, see SELF
        private boolean selfOnly = false;
        // a hit also gives the context nodes above the nearest that have its name
        private boolean ancestorsOfItsName = false;
        // the hits are those of a vector query, whose matches score by similarity
        private boolean vector = false;
        private final int contextId;
        private final Query query;
        private final LuceneFacets facets;
        private final FacetsCollector chainedCollector;

        private LuceneHitCollector(final QName qname, final Query query, final DocumentSet docs, @Nullable final NodeSet contextSet, final NodeSet resultSet, final boolean returnAncestor, final int contextId, final LuceneFacets facets, final FacetsCollector nextCollector) {
            this.qname = qname;
            this.docs = docs;
            this.contextSet = contextSet;
            this.resultSet = resultSet;
            this.returnAncestor = returnAncestor;
            this.contextId = contextId;
            this.query = query;
            this.facets = facets;
            this.chainedCollector = nextCollector;
        }

        @Override
        public LeafCollector getLeafCollector(LeafReaderContext context) throws IOException {
            final LeafCollector chainedLeafCollector;
            try {
                chainedLeafCollector = chainedCollector.getLeafCollector(context);
            } catch (AssertionError e) {
                // If the segment doesn't contain any facet-relevant data, FacetsCollector.getLeafCollector()
                // might throw an AssertionError (specifically in doSetNextReader).
                // We still want to collect hits for the main query.
                return new LuceneHitLeafCollector(context, null);
            }
            return new LuceneHitLeafCollector(context, chainedLeafCollector);
        }

        @Override
        public ScoreMode scoreMode() {
            return ScoreMode.COMPLETE;
        }

        private class LuceneHitLeafCollector implements LeafCollector {
            private final LeafReader reader;
            private final int docBase;
            private final LeafCollector chainedLeafCollector;
            private Scorable scorer;
            private SortedNumericDocValues docIdValues;
            private BinaryDocValues nodeIdValues;

            public LuceneHitLeafCollector(LeafReaderContext context, LeafCollector chainedLeafCollector) throws IOException {
                this.reader = context.reader();
                this.docBase = context.docBase;
                this.chainedLeafCollector = chainedLeafCollector;
                this.docIdValues = reader.getSortedNumericDocValues(FIELD_DOC_ID);
                this.nodeIdValues = reader.getBinaryDocValues(LuceneFieldNames.FIELD_NODE_ID_DV);
            }

            @Override
            public void setScorer(Scorable scorer) throws IOException {
                this.scorer = scorer;
                if (chainedLeafCollector != null) {
                    chainedLeafCollector.setScorer(scorer);
                }
            }

            @Override
            public void finish() throws IOException {
                if (chainedLeafCollector != null) {
                    chainedLeafCollector.finish();
                }
            }

            @Override
            public void collect(int doc) throws IOException {
                float score = scorer.score();
                int docId;
                if (docIdValues != null && docIdValues.advanceExact(doc)) {
                    docId = (int) docIdValues.nextValue();
                } else {
                    docId = reader.storedFields().document(doc).getField(FIELD_DOC_ID).numericValue().intValue();
                }
                DocumentImpl storedDocument = docs.getDoc(docId);
                if (storedDocument == null) {
                    return;
                }
                if (nodeIdValues != null && nodeIdValues.advanceExact(doc)) {
                    final BytesRef ref = nodeIdValues.binaryValue();
                    int units = ByteConversion.byteToShortH(ref.bytes, ref.offset);
                    NodeId nodeId = index.getBrokerPool().getNodeFactory().createFromData(units, ref.bytes, ref.offset + 2);

                    NodeProxy storedNode = new NodeProxy(null, storedDocument, nodeId);
                    if (qname != null) {
                        storedNode.setNodeType(qname.getNameType() == ElementValue.ATTRIBUTE ? Node.ATTRIBUTE_NODE : Node.ELEMENT_NODE);
                    }
                    LuceneMatch match = createMatch(doc, score, nodeId, docBase, storedDocument.getDocId());
                    processHit(doc, storedDocument, storedNode, match);
                }
            }

            private void processHit(int doc, DocumentImpl storedDocument, NodeProxy storedNode, LuceneMatch match) throws IOException {
                if (contextSet != null) {
                    int sizeHint = contextSet.getSizeHint(storedDocument);
                    if (selfOnly) {
                        processSelfHit(doc, storedNode, match, sizeHint);
                    } else if (ancestorsOfItsName) {
                        processAncestorsOfItsNameHit(doc, storedNode, match, sizeHint);
                    } else if (returnAncestor) {
                        processAncestorHit(doc, storedNode, match, sizeHint);
                    } else {
                        processDirectHit(doc, storedNode, match, sizeHint);
                    }
                } else {
                    storedNode.addMatch(match);
                    resultSet.add(storedNode);
                    chainCollect(doc);
                }
            }

            private void processSelfHit(int doc, NodeProxy storedNode, LuceneMatch match, int sizeHint) throws IOException {
                // the hit is the context node itself, or no hit of the context: a match below a context node is not
                // that node's, unless it is a document, which has no index entry and is a scope for those in it
                final NodeProxy contextNode = contextSet.get(storedNode);
                final NodeProxy document = contextSet.get(storedNode.getOwnerDocument(), NodeId.DOCUMENT_NODE);
                if (contextNode != null) {
                    addSelfHit(contextNode, match, sizeHint);
                }
                if (document != null) {
                    addSelfHit(document, match, sizeHint);
                }
                if (contextNode != null || document != null) {
                    chainCollect(doc);
                }
            }

            private void addSelfHit(final NodeProxy contextNode, final LuceneMatch match, final int sizeHint) {
                // the context node is the caller's: the hit is a copy of it, with the match, whose context in the
                // predicate is the context node, so that the predicate keeps it
                final NodeProxy hit = contextId == Expression.NO_CONTEXT_ID ? contextNode
                        : contextNode.withContextNode(contextId, contextNode);
                resultSet.add(hit.withMatch(match), sizeHint);
            }

            private void processAncestorHit(int doc, NodeProxy storedNode, LuceneMatch match, int sizeHint) throws IOException {
                // the context node the hit is in, at any depth, as when the query is pre-selected
                final NodeProxy contextNode = contextSet.parentWithChild(storedNode, false, true, NodeProxy.UNKNOWN_NODE_LEVEL);
                if (contextNode != null) {
                    // the context node is the caller's: the hit is a copy of it, with the match, whose context in the
                    // predicate is the context node, so that the predicate keeps it
                    final NodeProxy hit = contextId == Expression.NO_CONTEXT_ID ? contextNode
                            : contextNode.withContextNode(contextId, contextNode);
                    resultSet.add(hit.withMatch(match), sizeHint);
                    chainCollect(doc);
                }
            }

            private void processAncestorsOfItsNameHit(int doc, NodeProxy storedNode, LuceneMatch match, int sizeHint) throws IOException {
                // the nearest context node the hit is in, at any depth, and those above it with the hit's name, which
                // are the ones pre-selection finds: a nested element of one name does not hide the one around it
                boolean found = false;
                for (NodeId id = storedNode.getNodeId(); id != null; id = id.getParentId()) {
                    final NodeProxy contextNode = contextSet.get(storedNode.getOwnerDocument(), id);
                    if (contextNode != null && (!found || storedNode.getQName().equals(contextNode.getQName()))) {
                        // the context node is the caller's: the hit is a copy of it, with the match, whose context in
                        // the predicate is the context node, so that the predicate keeps it
                        final NodeProxy hit = contextId == Expression.NO_CONTEXT_ID ? contextNode
                                : contextNode.withContextNode(contextId, contextNode);
                        resultSet.add(hit.withMatch(match), sizeHint);
                        found = true;
                    }
                }
                if (found) {
                    chainCollect(doc);
                }
            }

            private void processDirectHit(int doc, NodeProxy storedNode, LuceneMatch match, int sizeHint) throws IOException {
                storedNode.addMatch(match);
                NodeProxy fromContext = contextSet.get(storedNode);
                if (fromContext == null) {
                    fromContext = contextSet.parentWithChild(storedNode, true, true, NodeProxy.UNKNOWN_NODE_LEVEL);
                }
                if (fromContext != null) {
                    NodeProxy.propagatePredicateContextFrom(storedNode, fromContext, contextId);
                }
                resultSet.add(storedNode, sizeHint);
                chainCollect(doc);
            }

            private void chainCollect(int doc) throws IOException {
                if (chainedLeafCollector != null) {
                    chainedLeafCollector.collect(doc);
                }
            }

            private LuceneMatch createMatch(final int docId, final float score, final NodeId nodeId, final int docBase, final int existDocId) {
                // over collections configured differently, the match keeps the query of its document's configuration
                final Query matchQuery = query instanceof PerConfigQuery perConfig ? perConfig.forDocument(existDocId) : query;
                final LuceneMatch match = new LuceneMatch(contextId, docId + docBase, nodeId, matchQuery, facets);
                match.setScore(score);
                if (vector) {
                    match.setVector();
                }
                return match;
            }
        }
    }

    /**
     * Check index configurations for all collection in the given DocumentSet and return
     * a list of QNames, which have indexes defined on them.
     *
     * @param qnames the qnames to find the findexes for
     *
     * @return List of QName objects on which indexes are defined
     *
     * @throws IOException if an I/O error occurs
     */
    public List<QName> getDefinedIndexes(final List<QName> qnames) throws IOException {
        final List<QName> indexes = new ArrayList<>(20);
        if (qnames != null && !qnames.isEmpty()) {
            for (final QName qname : qnames) {
                if (qname.getLocalPart() == null || qname.getLocalPart().equals(QName.WILDCARD)
                        || qname.getNamespaceURI() == null || qname.getNamespaceURI().equals(QName.WILDCARD)) {
                    getDefinedIndexesFor(qname, indexes);
                } else {
                    indexes.add(qname);
                }
            }
        } else {
            getDefinedIndexesFor(null, indexes);
        }
        return indexes;
    }

    private void getDefinedIndexesFor(final QName qname, final List<QName> indexes) throws IOException {
        index.<Void>withReader(reader -> {
            for (final LeafReaderContext context : reader.leaves()) {
                for (final FieldInfo info : context.reader().getFieldInfos()) {
                    final QName name = LuceneFieldNames.decodeQName(info.name, index.getBrokerPool().getSymbols());
                    if (name != null && (qname == null || matchQName(qname, name)) && !indexes.contains(name)) {
                        indexes.add(name);
                    }
                }
            }
            return null;
        });
    }

    private static boolean matchQName(QName qname, QName candidate) {
        boolean match = true;
        if (qname.getLocalPart() != null && (!qname.getLocalPart().equals(QName.WILDCARD))) {
            match = qname.getLocalPart().equals(candidate.getLocalPart());
        }
        if (match && qname.getNamespaceURI() != null && (!qname.getNamespaceURI().equals(QName.WILDCARD)) && !qname.getNamespaceURI().isEmpty()) {
            match = qname.getNamespaceURI().equals(candidate.getNamespaceURI());
        }
        return match;
    }

    /**
     * Derive unique QNames from a node set. Used when util:index-keys is called
     * with nodes but no QNAMES_KEY hint, so we restrict scanning to the fields
     * corresponding to those nodes (avoids double-counting when multiple indexes
     * share a collection, e.g. path-based and qname-based).
     *
     * @param nodes the node set (elements or attributes)
     * @return list of unique QNames, or empty list if nodes is empty
     */
    private static List<QName> getQNamesFromNodes(NodeSet nodes) {
        final Set<QName> seen = new ObjectArraySet<>();
        for (NodeProxy proxy : nodes) {
            final QName qname = proxy.getQName();
            if (qname != null) {
                seen.add(qname);
            }
        }
        return new ArrayList<>(seen);
    }

    /**
     * The analyzer of a query on one of several configurations: an analyzer id the query names may be defined in
     * another of them.
     */
    @Nullable
    private Analyzer getQueryAnalyzer(final LuceneConfigs configs, final LuceneConfig config, final String field, final QName qname,
            final QueryOptions opts) {
        if (opts.getQueryAnalyzerId() != null && config != null && config.getAnalyzerById(opts.getQueryAnalyzerId()) == null) {
            final Analyzer analyzer = configs.analyzerById(opts.getQueryAnalyzerId());
            if (analyzer != null) {
                return IndexQueryAnalyzer.forQuery(analyzer);
            }
        }
        return getQueryAnalyzer(config, field, qname, opts);
    }

    /**
     * Return the analyzer to be used for the given field or qname. Either field
     * or qname should be specified.
     *
     * @param config the lucene config
     * @param field the analyzer field
     * @param qname the analyzer qname
     * @param opts the query options
     *
     * @return the analyzer or null
     */
    @Nullable protected Analyzer getQueryAnalyzer(LuceneConfig config, String field, QName qname, QueryOptions opts) {
        if (config != null) {
            final Analyzer analyzer;
            if (opts.getQueryAnalyzerId() != null) {
                analyzer = config.getAnalyzerById(opts.getQueryAnalyzerId());
                if (analyzer == null) {
                    String msg = "getAnalyzerById('%s') returned null!".formatted(opts.getQueryAnalyzerId());
                    LOG.error(msg);
                }
            }
            else if (field == null) {
                analyzer = config.getAnalyzer(qname);
            } else {
                analyzer = config.getAnalyzer(field);
            }
            if (analyzer != null) {
                return IndexQueryAnalyzer.forQuery(analyzer);
            }
        }
        return IndexQueryAnalyzer.forQuery(index.getDefaultAnalyzer());
    }

    protected QueryParserWrapper getQueryParser(String field, Analyzer analyzer, DocumentSet docs) {
        return getQueryParser(field, analyzer, docs, null, null, null);
    }

    /**
     * Get a query parser for the given field(s). When the index has nested Lucene
     * fields (e.g. lemma, pos) and the query contains explicit field refs (field:value),
     * uses MultiFieldQueryParser so that regex and other syntax work correctly in all
     * fields. Fixes GitHub #4389. When index="no" and the query has no field refs,
     * keeps single-field parser so unqualified terms match nothing.
     *
     * <p>Heuristic: queryStr.contains(":") detects field refs. A bare colon can appear
     * inside regex ({@code field:/a:b/}) or phrases ({@code field:"x:y"}), which may
     * cause MultiFieldQueryParser to be used even when the user did not intend a
     * field-qualified term; this is conservative and generally acceptable.
     */
    protected QueryParserWrapper getQueryParser(String field, Analyzer analyzer, DocumentSet docs,
            QName qname, LuceneConfig luceneConfig, String queryStr) {
        final String safeField = field != null ? field : "";
        /* Use MultiFieldQueryParser only for index="no" with nested fields. Fixes #4389
         * (regex in multiple fields). For index="yes", keep single-field parser to avoid
         * regressions (e.g. facets query-field-no-expression). */
        if (luceneConfig != null && qname != null && queryStr != null && queryStr.contains(":")) {
            LuceneIndexConfig idxConfig = luceneConfig.getIndexConfigForQName(qname);
            if (idxConfig != null && !idxConfig.doIndex()) {
                String[] searchableFields = idxConfig.getSearchableFieldNames();
                if (searchableFields.length > 0) {
                    if (LOG.isTraceEnabled()) {
                        LOG.trace("Using MultiFieldQueryParser for index=\"no\" qname={} fields={}",
                                qname, java.util.Arrays.toString(searchableFields));
                    }
                    return new MultiFieldQueryParserWrapper(searchableFields, analyzer);
                }
            }
        }
        if (docs != null) {
            for (Iterator<Collection> i = docs.getCollectionIterator(); i.hasNext(); ) {
                Collection collection = i.next();
                IndexSpec idxConf = collection.getIndexConfiguration(broker);
                if (idxConf != null) {
                    LuceneConfig config = (LuceneConfig) idxConf.getCustomIndexSpec(LuceneIndex.ID);
                    if (config != null) {
                        QueryParserWrapper parser = config.getQueryParser(safeField, analyzer);
                        if (parser != null) {
                            return parser;
                        }
                    }
                }
            }
        }
        return new ClassicQueryParserWrapper(safeField, analyzer);
    }

    public boolean checkIndex(DBBroker broker) {
        return false;  //To change body of implemented methods use File | Settings | File Templates.
    }

    public Occurrences[] scanIndex(XQueryContext context, DocumentSet docs, NodeSet nodes, Map<?,?> hints) {
        try {
            List<QName> qnames = hints == null ? null : (List<QName>)hints.get(QNAMES_KEY);
            if (LOG.isDebugEnabled()) {
                LOG.debug("scanIndex: qnamesFromHints={}, nodes={}, docCount={}",
                    qnames, nodes != null ? nodes.getItemCount() : 0, docs != null ? docs.getDocumentCount() : 0);
            }
            if (qnames == null && nodes != null && !nodes.isEmpty()) {
                qnames = getQNamesFromNodes(nodes);
                if (LOG.isDebugEnabled()) {
                    LOG.debug("scanIndex: qnamesFromNodes={}", qnames);
                }
            }
            qnames = getDefinedIndexes(qnames);
            if (LOG.isDebugEnabled()) {
                LOG.debug("scanIndex: qnamesAfterGetDefined={}", qnames);
            }
            //Expects a StringValue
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
            Occurrences[] result = scanIndexByQName(qnames, docs, nodes, start, end, max);
            if (LOG.isDebugEnabled()) {
                LOG.debug("scanIndex: resultCount={}", result != null ? result.length : 0);
            }
            return result;
        } catch (IOException e) {
            LOG.warn("Failed to scan index occurrences: {}", e.getMessage(), e);
            return new Occurrences[0];
        }
    }

    public Occurrences[] scanIndexByField(String field, DocumentSet docs, Map<?,?> hints) {
        try {
            //Expects a StringValue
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
            return scanIndexByField(field, docs, null, start, end, max);
        } catch (IOException e) {
            LOG.warn("Failed to scan index occurrences: {}", e.getMessage(), e);
            return new Occurrences[0];
        }
    }

    private Occurrences[] scanIndexByQName(List<QName> qnames, DocumentSet docs, NodeSet nodes, String start, String end, long max) throws IOException {
        final TreeMap<String, Occurrences> map = new TreeMap<>();
        index.withReader(reader -> {
            for (QName qname : qnames) {
                String field = LuceneFieldNames.encodeQName(qname, index.getBrokerPool().getSymbols());
                if (LOG.isDebugEnabled()) {
                    LOG.debug("scanIndexByQName: qname={} -> field={}", qname, field);
                }
                doScanIndex(docs, nodes, start, end, max, map, reader, field);
            }
            return null;
        });
        Occurrences[] occur = new Occurrences[map.size()];
        return map.values().toArray(occur);
    }

    private Occurrences[] scanIndexByField(String field, DocumentSet docs, NodeSet nodes, String start, String end, long max) throws IOException {
        final TreeMap<String, Occurrences> map = new TreeMap<>();
        index.withReader(reader -> {
            doScanIndex(docs, nodes, start, end, max, map, reader, field);
            return null;
        });
        Occurrences[] occur = new Occurrences[map.size()];
        return map.values().toArray(occur);
    }

    private void doScanIndex(DocumentSet docs, NodeSet nodes, String start, String end, long max, TreeMap<String, Occurrences> map, IndexReader reader, String field) throws IOException {
        List<LeafReaderContext> leaves = reader.leaves();
        for (LeafReaderContext context : leaves) {
            LeafReader leafReader = context.reader();
            Bits liveDocs = leafReader.getLiveDocs();
            Terms terms = leafReader.terms(field);
            if (LOG.isDebugEnabled() && terms == null) {
                LOG.debug("doScanIndex: field={} terms=null (field not in segment)", field);
            }
            if (terms == null) {
                continue;
            }
            TermsEnum termsIter = terms.iterator();

            if (termsIter.next() == null) {
                continue;
            }
            do {
                if (map.size() >= max) {
                    break;
                }
                BytesRef ref = termsIter.term();
                String term = ref.utf8ToString();
                if ((end != null && term.compareTo(end) > 0) || (start != null && !term.toLowerCase(Locale.ROOT).startsWith(start.toLowerCase(Locale.ROOT)))) {
                    continue;
                }
                PostingsEnum postings = termsIter.postings(null, PostingsEnum.NONE);
                // The postings of every term start again at the first document, but a doc values iterator only moves
                // forward (advanceExact needs a target at or above the current one), so each term gets its own.
                // A segment where not every document has the value, which is the case once documents without a
                // node id share it, does not tolerate going back.
                final SortedNumericDocValues docIdValues = leafReader.getSortedNumericDocValues(FIELD_DOC_ID);
                final BinaryDocValues nodeIdValues = leafReader.getBinaryDocValues(LuceneFieldNames.FIELD_NODE_ID_DV);
                while (postings.nextDoc() != PostingsEnum.NO_MORE_DOCS) {
                    if (liveDocs != null && !liveDocs.get(postings.docID())) {
                        continue;
                    }
                    int docId;
                    if (docIdValues != null && docIdValues.advanceExact(postings.docID())) {
                        docId = (int) docIdValues.nextValue();
                    } else {
                        docId = leafReader.storedFields().document(postings.docID()).getField(FIELD_DOC_ID).numericValue().intValue();
                    }
                    DocumentImpl storedDocument = docs.getDoc(docId);
                    if (storedDocument == null) {
                        if (LOG.isDebugEnabled()) {
                            LOG.debug("doScanIndex: docId={} not in docs (getDoc=null)", docId);
                        }
                        continue;
                    }
                    if (nodes == null) {
                        addOccurrence(map, term, postings.freq(), storedDocument);
                    } else {
                        if (nodeIdValues == null || !nodeIdValues.advanceExact(postings.docID())) {
                            if (LOG.isDebugEnabled()) {
                                LOG.debug("doScanIndex: nodeIdValues null={} (skipping term={} doc={})",
                                    nodeIdValues == null, term, postings.docID());
                            }
                            continue;
                        }
                        final BytesRef nodeIdRef = nodeIdValues.binaryValue();
                        int units = ByteConversion.byteToShortH(nodeIdRef.bytes, nodeIdRef.offset);
                        NodeId nodeId = index.getBrokerPool().getNodeFactory().createFromData(units, nodeIdRef.bytes, nodeIdRef.offset + 2);
                        if (nodes.get(storedDocument, nodeId) != null) {
                            addOccurrence(map, term, postings.freq(), storedDocument);
                        } else if (LOG.isDebugEnabled()) {
                            LOG.debug("doScanIndex: term={} docId={} nodeId not in nodes", term, docId);
                        }
                    }
                }

            } while (termsIter.next() != null);
        }
    }

    private void addOccurrence(TreeMap<String, Occurrences> map, String term, int frequency, DocumentImpl storedDocument) throws IOException {
        Occurrences oc = map.get(term);
        if (oc == null) {
            oc = new Occurrences(term);
            map.put(term, oc);
        }
        oc.addDocument(storedDocument);
        oc.addOccurrences(frequency);
    }

    /**
     * Adds the passed character sequence to the lucene index. We
     * create one lucene document per XML node, using 2 fields to identify
     * the node:
     *
     * <ul>
     *  <li>docId: eXist-internal document id of the node, stored as string.</li>
     *  <li>nodeId: the id of the node, stored in binary compressed form.</li>
     * </ul>
     *
     * The text is indexed into a field whose name encodes the qualified name of
     * the node. The qualified name is stored as a hex sequence pointing into the
     * global symbol table.
     *
     * @param nodeId the node if
     * @param address the storage address of the node, or {@link StoredNode#UNKNOWN_NODE_IMPL_ADDRESS} if it is not known
     * @param qname the qname of the node
     * @param path the node path
     * @param config the lucene index config
     * @param content the content of the node
     */
    protected void indexText(final NodeId nodeId, final long address, final QName qname, final NodePath path, final LuceneIndexConfig config, final CharSequence content) {
        final PendingDoc pending = new PendingDoc(nodeId, address, qname, path, content, config.getBoost(), config);
        addPending(pending);
    }

    /**
     * Adds the passed character sequence to the lucene index.
     * This version uses the AttrImpl for node specific attribute match boosting.
     *
     * @param attribs the attributes
     * @param nodeId the node id
     * @param address the storage address of the node, or {@link StoredNode#UNKNOWN_NODE_IMPL_ADDRESS} if it is not known
     * @param qname the qname of the node
     * @param path the path of the node
     * @param config the lucene index config
     * @param content the content of the node
     */
    protected void indexText(final java.util.Collection<AttrImpl> attribs, final NodeId nodeId, final long address, final QName qname, final NodePath path, final LuceneIndexConfig config, final CharSequence content) {
        final PendingDoc pending = new PendingDoc(nodeId, address, qname, path, content, config.getAttrBoost(attribs), config);
        addPending(pending);
    }
    
    private void addPending(final PendingDoc pending) {
        nodesToWrite.add(pending);
        cachedNodesSize += pending.text.length();
        if (cachedNodesSize > maxCachedNodesSize) {
            write();
	    }
    }

    /**
     * A node waiting to be written. The address is kept with the node id so that field expressions can be evaluated
     * against a node that is read directly: without it every lookup walks the document from the nearest ancestor that
     * has an entry in the DOM B-tree, which is quadratic in the number of indexed nodes below {@code index-depth}.
     */
    private record PendingDoc(NodeId nodeId, long address, QName qname, NodePath path, CharSequence text, float boost,
                              LuceneIndexConfig idxConf) {
    }

    private record PendingAttr(AttrImpl attr, NodePath path, LuceneIndexConfig conf) {
    }
    
    private void write() {
        if (nodesToWrite == null || nodesToWrite.isEmpty() || !canFlush) {
            return;
	    }

        if (broker.getIndexController().isReindexing()) {
            // remove old indexed nodes
            nodesToRemove = new TreeSet<>();
            for (PendingDoc p : nodesToWrite) {
                nodesToRemove.add(p.nodeId);
            }
            removeNodes();
        }

        IndexWriter writer = null;
        try {
            writer = index.getWriter();
            // docId and nodeId are stored as doc value
            // docId also needs to be indexed. IntField in Lucene 10+ also provides doc values.
            // Create new field instances per doc to avoid shared mutable state (fixes vector search returning wrong nodeIds).

            for (final PendingDoc pending : nodesToWrite) {
                final Document doc = new Document();

                final short nodeType = pending.qname.getNameType() == ElementValue.ATTRIBUTE
                        ? Node.ATTRIBUTE_NODE : Node.ELEMENT_NODE;
                final NodeProxy contextNode = new NodeProxy(null, currentDoc, pending.nodeId, nodeType, pending.address);
                List<AbstractFieldConfig> facetConfigs = pending.idxConf.getFacetsAndFields();
                // every field, whatever the reindex's scope: the node's Lucene document is written whole, so a field
                // left out would be lost; the scope decides only where the vectors come from
                facetConfigs.forEach(config -> config.build(broker, contextNode, doc, pending.text));
                // register field analyzers so indexing uses the same analyzer as querying
                final Map<String, Analyzer> documentAnalyzers = new HashMap<>();
                final LuceneConfig luceneConfig = pending.idxConf.getParent();
                for (AbstractFieldConfig config : facetConfigs) {
                    if (config instanceof LuceneFieldConfig lfc) {
                        Analyzer a = lfc.getAnalyzer();
                        if (a == null) {
                            a = luceneConfig.getFieldAnalyzer(lfc.getName());
                            if (a == null) {
                                a = pending.idxConf.getAnalyzer();
                            }
                        }
                        if (a != null) {
                            index.addFieldAnalyzer(lfc.getName(), a);
                            documentAnalyzers.put(lfc.getName(), a);
                        }
                    }
                }

                // store the node id (new field per doc to avoid shared mutable state)
                int nodeIdLen = pending.nodeId.size();
                byte[] data = new byte[nodeIdLen + 2];
                ByteConversion.shortToByteH((short) pending.nodeId.units(), data, 0);
                pending.nodeId.serialize(data, 2);
                doc.add(new BinaryDocValuesField(LuceneFieldNames.FIELD_NODE_ID_DV, new BytesRef(data)));

                // add separate index for node id (FIELD_NODE_ID for Term queries)
                BinaryTokenStream bts = new BinaryTokenStream(new BytesRef(data));
                Field fNodeIdIdx = new Field(LuceneFieldNames.FIELD_NODE_ID, bts, TYPE_NODE_ID);
                doc.add(fNodeIdIdx);

                String contentField = null;
                final boolean indexFulltext = pending.idxConf.doIndex();
                if (indexFulltext) {
                    // the text content is indexed in a field using either
                    // the qname of the element or attribute or the field
                    // name defined in the configuration
                    contentField = pending.idxConf.isNamed()
                        ? pending.idxConf.getName()
                        : LuceneFieldNames.encodeQName(pending.qname, index.getBrokerPool().getSymbols());

                    Field fld = new TextField(contentField, pending.text.toString(), Field.Store.NO);

                    doc.add(fld);
                } else {
                    contentField = pending.idxConf.isNamed()
                        ? pending.idxConf.getName()
                        : LuceneFieldNames.encodeQName(pending.qname, index.getBrokerPool().getSymbols());
                }
                doc.add(new StringField(LuceneFieldNames.FIELD_INDEX_TYPE, contentField, Field.Store.NO));

                doc.add(new IntField(FIELD_DOC_ID, currentDoc.getDocId(), Field.Store.NO));
                doc.add(new StringField(FIELD_DOC_ID_KEYWORD, Integer.toString(currentDoc.getDocId()), Field.Store.NO));
                doc.add(new SortedNumericDocValuesField(FIELD_DOC_ID, currentDoc.getDocId()));
                doc.add(new StoredField(FIELD_DOC_ID, currentDoc.getDocId()));

                final float boostVal = pending.boost > 0 ? pending.boost : 1.0f;
                doc.add(new FloatDocValuesField(LuceneFieldNames.FIELD_BOOST, boostVal));

                final Analyzer customAnalyzer = pending.idxConf.getAnalyzer();
                if (customAnalyzer != null && contentField != null) {
                    index.addFieldAnalyzer(contentField, customAnalyzer);
                    documentAnalyzers.put(contentField, customAnalyzer);
                }
                index.addDocument(writer, pending.idxConf.getParent().facetsConfig.build(index.getTaxonomyWriter(), doc), documentAnalyzers);
	        }
        } catch (final IOException e) {
            LOG.warn("An exception was caught while indexing document: {}", e.getMessage(), e);
        } finally {
            index.releaseWriter(writer);
            nodesToWrite = new ArrayList<>();
            cachedNodesSize = 0;
        }
    }

    /**
     * Optimize the Lucene index by merging all segments into a single one. This
     * may take a while and write operations will be blocked during the optimize.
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

    private class LuceneStreamListener extends AbstractStreamListener {
        private ArrayList<PendingAttr> pendingAttrs = new ArrayList<>();
	private ArrayList<AttrImpl> attributes = new ArrayList<>(10);
        private ElementImpl currentElement;

        @Override
        public void startReplaceDocument(Txn transaction) {
            // if config has fields or facets, we cannot flush until the document is completely stored
            canFlush = config == null || !config.hasFieldsOrFacets();
        }

        @Override
        public void endReplaceDocument(Txn transaction) {
            canFlush = true;
        }

        @Override
        public void startIndexDocument(Txn transaction) {
            // if config has fields or facets, we cannot flush until the document is completely stored
            canFlush = config == null || !config.hasFieldsOrFacets();
        }

        @Override
        public void endIndexDocument(Txn transaction) {
            canFlush = true;
        }

        @Override
        public void startElement(Txn transaction, ElementImpl element, NodePath path) {
            if (currentElement != null) {
                indexPendingAttrs();
            }
            currentElement = element;

            if (mode == ReindexMode.STORE && config != null) {
                if (contentStack != null) {
                    for (final TextExtractor extractor : contentStack) {
                        extractor.startElement(element.getQName());
                    }
                }

                Iterator<LuceneIndexConfig> configIter = config.getConfig(path);
                if (configIter != null) {
                    if (contentStack == null) {
                        contentStack = new ArrayDeque<>();
                    }
                    while (configIter.hasNext()) {
                        LuceneIndexConfig configuration = configIter.next();
                        if (configuration.match(path)) {
                            TextExtractor extractor = new DefaultTextExtractor();
                            extractor.configure(config, configuration);
                            contentStack.push(extractor);
                        }
                    }
                }
            }
            super.startElement(transaction, element, path);
        }

        @Override
        public void endElement(Txn transaction, ElementImpl element, NodePath path) {
            if (config != null) {
                if (mode == ReindexMode.STORE && contentStack != null) {
                    for (final TextExtractor extractor : contentStack) {
                        extractor.endElement(element.getQName());
                    }
                }
                Iterator<LuceneIndexConfig> configIter = config.getConfig(path);
                if (mode != ReindexMode.REMOVE_ALL_NODES && configIter != null) {
                    if (mode == ReindexMode.REMOVE_SOME_NODES) {
                        nodesToRemove.add(element.getNodeId());
                    } else {
                        while (configIter.hasNext()) {
                            LuceneIndexConfig configuration = configIter.next();
                            if (configuration.match(path)) {
                                TextExtractor extractor = contentStack.pop();

                                if (configuration.shouldReindexOnAttributeChange()) {
                                    // if we still have the attributes cached
				    // i e this element had no child elements,
				    // use them to save some time
                                    // otherwise we fetch the attributes again
                                    boolean wasEmpty = false;
                                    if (attributes.isEmpty()) {
                                        wasEmpty = true;
                                        NamedNodeMap attributes1 = element.getAttributes();
                                        for (int i = 0; i < attributes1.getLength(); i++) {
                                            attributes.add((AttrImpl) attributes1.item(i));
                                        }
                                    }
                                    indexText(attributes, element.getNodeId(), element.getInternalAddress(), element.getQName(), path, extractor.getIndexConfig(), extractor.getText());
                                    if (wasEmpty) {
                                        attributes.clear();
                                    }
                                } else {
                                    // no attribute matching, index normally
                                    indexText(element.getNodeId(), element.getInternalAddress(), element.getQName(), path, extractor.getIndexConfig(), extractor.getText());
                                }
                            }
                        }
                    }
                }
            }

            indexPendingAttrs();
            currentElement = null;

            super.endElement(transaction, element, path);
        }

        @Override
        public void attribute(Txn transaction, AttrImpl attrib, NodePath path) {
            path.addComponent(attrib.getQName());

            AttrImpl attribCopy = null;
            if (mode == ReindexMode.STORE && currentElement != null) {
                attribCopy = (AttrImpl) NodePool.getInstance().borrowNode(Node.ATTRIBUTE_NODE);
                attribCopy.setValue(attrib.getValue());
                attribCopy.setNodeId(attrib.getNodeId());
                attribCopy.setInternalAddress(attrib.getInternalAddress());
                attribCopy.setQName(attrib.getQName());
                attributes.add(attribCopy);
            }

            Iterator<LuceneIndexConfig> configIter = null;
            if (config != null)
                configIter = config.getConfig(path);
            if (mode != ReindexMode.REMOVE_ALL_NODES && configIter != null) {
                if (mode == ReindexMode.REMOVE_SOME_NODES) {
                    nodesToRemove.add(attrib.getNodeId());
                } else {
                    while (configIter.hasNext()) {
                        LuceneIndexConfig configuration = configIter.next();
                        if (configuration.match(path)) {
			    if (configuration.shouldReindexOnAttributeChange()) {
				appendAttrToBeIndexedLater(attribCopy, new NodePath(path), configuration);
			    } else {
				indexText(attrib.getNodeId(), attrib.getInternalAddress(), attrib.getQName(), path, configuration, attrib.getValue());
			    }
                        }
                    }
                }
            }

            path.removeLastComponent();
            super.attribute(transaction, attrib, path);
        }

        @Override
        public void characters(Txn transaction, AbstractCharacterData text, NodePath path) {
            if (contentStack != null) {
                for (final TextExtractor extractor : contentStack) {
                	extractor.beforeCharacters();
                    extractor.characters(text.getXMLString());
                }
            }
            super.characters(transaction, text, path);
        }

        @Override
        public IndexWorker getWorker() {
            return LuceneIndexWorker.this;
        }

        /**
         * Delay indexing of attributes until we have them all to calculate boost
         *
         * @param attr the attribute to be indexed
         * @param path the node path
         * @param conf the index config
         */
        private void appendAttrToBeIndexedLater(AttrImpl attr, NodePath path, LuceneIndexConfig conf) {
            if (currentElement == null){
                LOG.error("currentElement == null");
            } else {
                pendingAttrs.add(new PendingAttr(attr, path, conf));
	        }
        }

        /**
         * Put pending attribute nodes in indexing cache
         * and then clear pending attributes
         */
        private void indexPendingAttrs() {
                try {
                    if (mode == ReindexMode.STORE && config != null) {
                        for (PendingAttr pending : pendingAttrs) {
                            AttrImpl attr = pending.attr;
                            indexText(attributes, attr.getNodeId(), attr.getInternalAddress(), attr.getQName(), pending.path, pending.conf, attr.getValue());
                        }
                    }
                } finally {
                    pendingAttrs.clear();
                    releaseAttributes();
                }
            }

            private void releaseAttributes() {
                try {
                    for (Attr attr : attributes) {
                        NodePool.getInstance().returnNode((AttrImpl) attr);
                    }
                } finally {
                    attributes.clear();
                }
            }
        }
    }
