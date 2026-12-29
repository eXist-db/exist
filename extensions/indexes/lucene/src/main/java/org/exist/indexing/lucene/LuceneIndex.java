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

import com.evolvedbinary.j8fu.function.Function2E;
import com.evolvedbinary.j8fu.function.FunctionE;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.lucene.analysis.Analyzer;
import org.exist.indexing.lucene.analyzers.FieldAnalyzerWrapper;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.apache.lucene.facet.taxonomy.SearcherTaxonomyManager;
import org.apache.lucene.facet.taxonomy.TaxonomyWriter;
import org.apache.lucene.facet.taxonomy.directory.DirectoryTaxonomyWriter;
import org.apache.lucene.index.*;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.exist.backup.RawDataBackup;
import org.exist.indexing.AbstractIndex;
import org.exist.indexing.IndexWorker;
import org.exist.indexing.RawBackupSupport;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.storage.btree.DBException;
import org.exist.util.DatabaseConfigurationException;
import org.exist.util.FileUtils;
import org.exist.xquery.XPathException;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.Stream;

public class LuceneIndex extends AbstractIndex implements RawBackupSupport {

    private static final Logger LOG = LogManager.getLogger(LuceneIndexWorker.class);

    public final static String ID = LuceneIndex.class.getName();

	private static final String DIR_NAME = "lucene";
	private static final String TAXONOMY_DIR_NAME = "taxonomy";

    protected Directory directory;
    protected Directory taxoDirectory;

    protected Analyzer defaultAnalyzer;
    protected FieldAnalyzerWrapper fieldAnalyzerWrapper;

    protected double bufferSize = IndexWriterConfig.DEFAULT_RAM_BUFFER_SIZE_MB;

    protected IndexWriter cachedWriter = null;

    /** The key of the index format in the user data of an index's commits. */
    public static final String FORMAT_KEY = "exist.index-format";

    /**
     * The format of the index on disk. An index with entries whose last commit carries another format, or none, is
     * rebuilt from the documents at startup. Change it with any change to what the index writes that this version
     * cannot read.
     * <ol start="2">
     * <li>The index's own field names have a colon, see {@link LuceneFieldNames}.</li>
     * <li>A vector field's vectors are in the field {@link LuceneFieldNames#vectorField}, by name and dimension.</li>
     * <li>A typed range index reads values as XPath casts them, holds integers and floats as double points and the
     * types derived from {@code xs:string} as strings, and marks the years of an {@code xs:dateTime} outside 0000
     * to 9999.</li>
     * <li>A field that holds other than text is named after the kind of its content too, see
     * {@link LuceneFieldNames#fieldName} (#7124).</li>
     * <li>Every range field that matches a node gets its value, and a field its whole text (#6992).</li>
     * </ol>
     */
    public static final String FORMAT = "6";

    /**
     * The key in the user data of a commit that marks an index emptied because it was too old to open: it is rebuilt at
     * every startup until a rebuild has run, although it has no entries.
     */
    static final String REBUILD_PENDING_KEY = "exist.rebuild-pending";

    /** Whether the index on disk has entries in another format, see {@link #isRebuildRequired()}. */
    private boolean rebuildRequired = false;

    /** The time between two reports of how many vectors a reindex of the database has embedded again. */
    private static final long VECTOR_PROGRESS_INTERVAL = TimeUnit.MINUTES.toNanos(1);

    /**
     * The vectors embedded again by the reindex of the database that runs from {@link #remove()} to
     * {@link #markRebuilt()}, such as the rebuild of an index in another format at startup; null outside it.
     */
    private volatile RecomputedVectors recomputedVectors = null;
    protected DirectoryTaxonomyWriter cachedTaxonomyWriter = null;

    protected SearcherTaxonomyManager searcherManager = null;
    protected ReaderManager readerManager = null;

    protected volatile boolean needsCommit = false;

    /** Incremented whenever a writer is released, i.e. whenever the index may have changed. */
    private final AtomicLong modificationCount = new AtomicLong();

    public String getDirName() {
        return DIR_NAME;
    }

    @Override
    public void configure(BrokerPool pool, Path dataDir, Element config) throws DatabaseConfigurationException {
        super.configure(pool, dataDir, config);
        if (LOG.isDebugEnabled())
            LOG.debug("Configuring Lucene index");

        if (config != null) {
            String bufferSizeParam = config.getAttribute("buffer");
            if (!bufferSizeParam.isEmpty())
                try {
                    bufferSize = Double.parseDouble(bufferSizeParam);
                } catch (NumberFormatException e) {
                    LOG.warn("Invalid buffer size setting for Lucene index: {}", bufferSizeParam, e);
                }

            if (LOG.isDebugEnabled())
                LOG.debug("Using buffer size: {}", bufferSize);

            NodeList nl = config.getElementsByTagName("analyzer");
            if (nl.getLength() > 0) {
                Element node = (Element) nl.item(0);
                defaultAnalyzer = AnalyzerConfig.configureAnalyzer(node);
            }
        }

        if (defaultAnalyzer == null)
            defaultAnalyzer = new StandardAnalyzer();
        if (LOG.isDebugEnabled())
            LOG.debug("Using default analyzer: {}", defaultAnalyzer.getClass().getName());
    }

    public static final class Factory implements org.exist.indexing.IndexFactory {
        @Override public String getDefaultId() { return "lucene-index"; }
        @Override public Class<? extends AbstractIndex> getIndexClass() { return LuceneIndex.class; }
    }

    @Override
    public void open() throws DatabaseConfigurationException {
        Path dir = getDataDir().resolve(getDirName());
        Path taxoDir = dir.resolve(TAXONOMY_DIR_NAME);
        if (LOG.isDebugEnabled())
            LOG.debug("Opening Lucene index directory: {}", dir.toAbsolutePath().toString());

        IndexWriter writer = null;
        try {
            if (Files.exists(dir)) {
                if (!Files.isDirectory(dir))
                    throw new DatabaseConfigurationException("Lucene index location is not a directory: " +
                            dir.toAbsolutePath());
            } else {
                Files.createDirectories(taxoDir);
            }

            directory = FSDirectory.open(dir);
            boolean tooOld = false;
            try {
                rebuildRequired = isRebuildRequired(directory);
            } catch (final IndexFormatTooOldException e) {
                // written by an older Lucene, such as an index of eXist-db 6: its content is derived from the documents
                LOG.warn("The index in {} was written by an older Lucene version, which this version cannot open; it is emptied and rebuilt from the documents at startup: {}",
                        dir.toAbsolutePath(), e.getMessage());
                directory.close();
                try (final Stream<Path> files = Files.list(dir)) {
                    files.forEach(FileUtils::deleteQuietly);
                }
                Files.createDirectories(taxoDir);
                directory = FSDirectory.open(dir);
                tooOld = true;
                rebuildRequired = true;
            }
            if (rebuildRequired && !tooOld) {
                LOG.warn("The index in {} was written in another format; it is rebuilt from the documents at startup", dir.toAbsolutePath());
            }
            taxoDirectory = FSDirectory.open(taxoDir);

            fieldAnalyzerWrapper = new FieldAnalyzerWrapper(defaultAnalyzer);
            final IndexWriterConfig idxWriterConfig = new IndexWriterConfig(fieldAnalyzerWrapper);
            idxWriterConfig.setRAMBufferSizeMB(bufferSize);
            cachedWriter = new IndexWriter(directory, idxWriterConfig);
            if (tooOld) {
                // the emptied index has no entries to show it needs a rebuild: record it until one has run
                cachedWriter.setLiveCommitData(Map.of(REBUILD_PENDING_KEY, "true").entrySet());
                cachedWriter.commit();
            } else if (!rebuildRequired) {
                // not on an index in another format: a commit would mark it as this format without rebuilding it
                cachedWriter.setLiveCommitData(Map.of(FORMAT_KEY, FORMAT).entrySet());
            }
            cachedTaxonomyWriter = new DirectoryTaxonomyWriter(taxoDirectory);

            searcherManager = new SearcherTaxonomyManager(cachedWriter, true, null, cachedTaxonomyWriter);
            readerManager = new ReaderManager(cachedWriter);
        } catch (IOException e) {
            throw new DatabaseConfigurationException("Exception while reading Lucene index directory: " +
                e.getMessage(), e);
        } finally {
            releaseWriter(writer);
        }
    }

    @Override
    public synchronized void close() throws DBException {
        try {
            if (searcherManager != null) {
                searcherManager.close();
                searcherManager = null;
            }
            if (readerManager != null) {
                readerManager.close();
                readerManager = null;
            }
            if (cachedWriter != null) {
            	commit();
            	cachedTaxonomyWriter.close();
                cachedWriter.close();
                cachedTaxonomyWriter = null;
                cachedWriter = null;
            }

            taxoDirectory.close();
            directory.close();
        } catch (IOException e) {
            throw new DBException("Caught exception while closing Lucene indexes: " + e.getMessage());
        }
    }

    @Override
    public synchronized void sync() throws DBException {
        // Lucene uses IndexWriter#commit() via commit() method
        commit();
    }

    @Override
    public void remove() throws DBException {
        recomputedVectors = new RecomputedVectors(System::nanoTime, VECTOR_PROGRESS_INTERVAL);
        close();
        Path dir = getDataDir().resolve(getDirName());
        try (Stream<Path> stream = Files.list(dir)) {
            stream.forEach(FileUtils::deleteQuietly);
        } catch (Exception e) {
            // never abort at this point, so recovery can continue
            LOG.warn(e.getMessage(), e);
        }
    }

    @Override
    public IndexWorker getWorker(DBBroker broker) {
        return new LuceneIndexWorker(this, broker);
    }

    /**
     * Whether the index must be rebuilt: it has entries and its last commit does not carry {@link #FORMAT}, so this
     * version may neither find nor remove them, or it was emptied with a rebuild pending.
     *
     * @throws IndexFormatTooOldException if the index was written by a Lucene version this one cannot read
     */
    private static boolean isRebuildRequired(final Directory directory) throws IOException {
        if (!DirectoryReader.indexExists(directory)) {
            return false;
        }
        final SegmentInfos commit = SegmentInfos.readLatestCommit(directory);
        final Map<String, String> userData = commit.getUserData();
        return userData.containsKey(REBUILD_PENDING_KEY)
                || (commit.totalMaxDoc() > 0 && !FORMAT.equals(userData.get(FORMAT_KEY)));
    }

    @Override
    public boolean isRebuildRequired() {
        return rebuildRequired;
    }

    @Override
    public synchronized void markRebuilt() throws DBException {
        final RecomputedVectors recomputed = recomputedVectors;
        recomputedVectors = null;
        if (recomputed != null && recomputed.total() > 0) {
            LOG.info("Reindex: embedded the vectors of {} nodes again in {} ({})",
                    recomputed.total(), recomputed.elapsed(), recomputed.byField());
        }
        if (cachedWriter == null) {
            return;
        }
        // replaces a pending rebuild too
        cachedWriter.setLiveCommitData(Map.of(FORMAT_KEY, FORMAT).entrySet());
        try {
            cachedTaxonomyWriter.commit();
            cachedWriter.commit();
        } catch (final IOException e) {
            throw new DBException("Failed to record the format of the Lucene index: " + e.getMessage());
        }
        rebuildRequired = false;
    }

    /**
     * Counts a node whose vector field embedding="local" or "http" a reindex of the database has embedded again, and
     * logs the first node of each field and, every minute, the progress: embedding every node again can take hours.
     *
     * @param field the vector field
     * @param model the embedding model of the field
     */
    void vectorRecomputed(final String field, final String model) {
        final RecomputedVectors recomputed = recomputedVectors;
        if (recomputed == null) {
            return;
        }
        if (recomputed.add(field)) {
            LOG.info("Reindex: embedding the vectors of field '{}' again with model {}, node by node", field, model);
        }
        if (recomputed.isProgressDue()) {
            LOG.info("Reindex: embedded the vectors of {} nodes again in {} ({})",
                    recomputed.total(), recomputed.elapsed(), recomputed.byField());
        }
    }

    @Override
    public boolean checkIndex(DBBroker broker) {
        return false;  //To change body of implemented methods use File | Settings | File Templates.
    }

    protected Analyzer getDefaultAnalyzer() {
        return defaultAnalyzer;
    }

    /**
     * Register a field-specific analyzer for indexing. Used when indexing documents
     * with custom analyzers (e.g. WhitespaceAnalyzer) per config.
     */
    public void addFieldAnalyzer(String field, Analyzer analyzer) {
        if (fieldAnalyzerWrapper != null && field != null && analyzer != null) {
            fieldAnalyzerWrapper.addAnalyzer(field, analyzer);
        }
    }

    /**
     * Adds a document with the given analyzers for its fields, which are used for this document only and
     * whatever other threads register for the same field names in the meantime.
     *
     * @param writer the index writer
     * @param document the document to add
     * @param analyzers the analyzer of each field of the document that has one of its own
     *
     * @throws IOException if the document cannot be added
     */
    public void addDocument(final IndexWriter writer, final Iterable<? extends IndexableField> document, final Map<String, Analyzer> analyzers) throws IOException {
        fieldAnalyzerWrapper.withAnalyzers(analyzers, () -> writer.addDocument(document));
    }

    public IndexWriter getWriter() throws IOException {
        return getWriter(false);
    }

    public IndexWriter getWriter(boolean exclusive) throws IOException {
        return cachedWriter;
    }

    public TaxonomyWriter getTaxonomyWriter() {
        return cachedTaxonomyWriter;
    }

    public synchronized void releaseWriter(IndexWriter writer) {
        if (writer == null)
            return;
        needsCommit = true;
        modificationCount.incrementAndGet();
    }

    /**
     * A count that changes whenever the index may have changed, without locking: anything derived
     * from the index's content, such as a rewritten query, stays valid while the count does. A
     * reader acquired through {@link #withReader} after the count was read shows at least the
     * changes it counts.
     *
     * @return the modification count
     */
    public long getModificationCount() {
        return modificationCount.get();
    }

    protected void commit() {
    	if (!needsCommit) {
            return;
        }
        // read before the commit starts: a write released from now on is not necessarily part of this commit
        final long committedModificationCount = modificationCount.get();
        try {
            if(LOG.isDebugEnabled()) {
                LOG.debug("Committing Lucene index");
            }
        	if (cachedWriter != null) {
                cachedTaxonomyWriter.commit();
                cachedWriter.commit();
            }
            // Compare and clear under the monitor releaseWriter() holds while it sets the flag and bumps the
            // count: without it a release could land between the compare and the clear, and its flag would be lost.
            synchronized (this) {
                if (modificationCount.get() == committedModificationCount) {
                    needsCommit = false;
                }
            }
        } catch(CorruptIndexException cie) {
            LOG.error("Detected corrupt Lucene index on writer release and commit: {}", cie.getMessage(), cie);
        } catch(IOException ioe) {
            LOG.error("Detected Lucene index issue on writer release and commit: {}", ioe.getMessage(), ioe);
        }
    }

    public <R> R withReader(FunctionE<IndexReader, R, IOException> fn) throws IOException {
        /* Commit any pending writes so readers see up-to-date data for Lucene-backed
           features (full-text, facets, util:index-keys, etc.). See #4805. */
        commit();
        readerManager.maybeRefreshBlocking();
        final DirectoryReader reader = readerManager.acquire();
        try {
            return fn.apply(reader);
        } finally {
            readerManager.release(reader);
        }
    }

    public <R> R withSearcher(final Function2E<SearcherTaxonomyManager.SearcherAndTaxonomy, R, IOException, XPathException> consumer) throws IOException, XPathException {
        /* Commit any pending writes so searchers see up-to-date data for Lucene-backed
           features (full-text, facets, util:index-keys, etc.). See #4805. */
        commit();
        searcherManager.maybeRefreshBlocking();
        final SearcherTaxonomyManager.SearcherAndTaxonomy searcher = searcherManager.acquire();
        try {
            return consumer.apply(searcher);
        } finally {
            searcherManager.release(searcher);
        }
    }

	@Override
	public void backupToArchive(final RawDataBackup backup) throws IOException {
		for (final String name : directory.listAll()) {
			final String path = getDirName() + "/" + name;

            // do not use try-with-resources here, closing the OutputStream will close the entire backup
//            try(final OutputStream os = backup.newEntry(path)) {
            try {
                final OutputStream os = backup.newEntry(path);
                Files.copy(getDataDir().resolve(path), os);
            } finally {
                backup.closeEntry();
            }
		}
	}
}
