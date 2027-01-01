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

import org.apache.lucene.index.SegmentInfos;
import org.apache.lucene.store.Directory;
import org.apache.lucene.store.FSDirectory;
import org.exist.collections.Collection;
import org.exist.storage.BrokerPool;
import org.exist.storage.BrokerPoolConstants;
import org.exist.storage.DBBroker;
import org.exist.storage.sync.Sync;
import org.exist.storage.txn.Txn;
import org.exist.test.ExistEmbeddedServer;
import org.exist.util.MimeType;
import org.exist.util.StringInputSource;
import org.exist.xmldb.XmldbURI;
import org.exist.xquery.XQuery;
import org.exist.xquery.XQueryContext;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Properties;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;

/**
 * A search finds what was stored before it without committing the index: a commit waits for the disk, and the searches
 * beside it wait too. The commit is left to the sync. See https://github.com/eXist-db/exist/issues/4805 for why a
 * search must see every earlier write.
 */
class SearchWithoutCommitTest {

    private static final XmldbURI COLLECTION = XmldbURI.create("/db/test-search-without-commit");

    private static final String CONFIG = """
            <collection xmlns="http://exist-db.org/collection-config/1.0">
                <index>
                    <range><create qname="swc" type="xs:string"/></range>
                    <lucene><text qname="swc"><facet dimension="kind" expression="@kind"/></text></lucene>
                </index>
            </collection>""";

    /** The directories a commit writes to. */
    private static final List<String> INDEXES = List.of("range", "lucene", "lucene/taxonomy");

    @RegisterExtension
    final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(withoutPeriodicSync(), true, true);

    @BeforeEach
    void storeAndSync() throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = systemBroker();
                final Txn txn = pool.getTransactionManager().beginTransaction()) {
            final Collection collection = broker.getOrCreateCollection(txn, COLLECTION);
            broker.saveCollection(txn, collection);
            pool.getConfigurationManager().addConfiguration(txn, broker, collection, CONFIG);
            txn.commit();
        }
        store("old");
        sync();
    }

    @Test
    void fullText() throws Exception {
        assertFoundWithoutCommit("1", "count(collection('" + COLLECTION + "')//swc[ft:query(., 'new')])");
    }

    @Test
    void facets() throws Exception {
        assertFoundWithoutCommit("1",
                "ft:facets(collection('" + COLLECTION + "')//swc[ft:query(., ())], 'kind')?new");
    }

    @Test
    void range() throws Exception {
        assertFoundWithoutCommit("1", "count(collection('" + COLLECTION + "')//swc[range:eq(., 'new')])");
    }

    @Test
    void keysOfTheFullTextIndex() throws Exception {
        assertFoundWithoutCommit("new old", indexKeys("lucene-index"));
    }

    @Test
    void keysOfTheRangeIndex() throws Exception {
        assertFoundWithoutCommit("new old", indexKeys("range-index"));
    }

    private static String indexKeys(final String index) {
        return "string-join(sort(util:index-keys(collection('" + COLLECTION
                + "')//swc, '', function($key, $count) { $key }, -1, '" + index + "')), ' ')";
    }

    /** Stores a document, then expects the query to see it, and only the next sync to commit it. */
    private void assertFoundWithoutCommit(final String expected, final String query) throws Exception {
        final List<Long> before = lastCommits();
        store("new");

        assertEquals(expected, evaluate(query));
        assertEquals(before, lastCommits(), "the search committed one of " + INDEXES);

        sync();
        final List<Long> after = lastCommits();
        for (int i = 0; i < INDEXES.size(); i++) {
            assertNotEquals(before.get(i), after.get(i), "the sync did not commit " + INDEXES.get(i));
        }
    }

    private void store(final String value) throws Exception {
        try (final DBBroker broker = systemBroker();
                final Txn txn = existEmbeddedServer.getBrokerPool().getTransactionManager().beginTransaction()) {
            broker.storeDocument(txn, XmldbURI.create(value + ".xml"),
                    new StringInputSource("<swc kind='" + value + "'>" + value + "</swc>"),
                    MimeType.XML_TYPE, broker.getCollection(COLLECTION));
            txn.commit();
        }
    }

    private void sync() throws Exception {
        try (final DBBroker broker = systemBroker()) {
            existEmbeddedServer.getBrokerPool().sync(broker, Sync.MAJOR);
        }
    }

    private String evaluate(final String query) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = systemBroker()) {
            final XQuery xquery = pool.getXQueryService();
            return xquery.execute(broker, xquery.compile(new XQueryContext(pool),
                    "import module namespace range='http://exist-db.org/xquery/range'; " + query), null)
                    .getStringValue();
        }
    }

    private DBBroker systemBroker() throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        return pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()));
    }

    /** The generation of the last commit on disk of each of {@link #INDEXES}. */
    private List<Long> lastCommits() throws IOException {
        final Path dataDir = existEmbeddedServer.getTemporaryStorage().orElseThrow();
        final List<Long> generations = new ArrayList<>();
        for (final String index : INDEXES) {
            try (final Directory directory = FSDirectory.open(dataDir.resolve(index))) {
                generations.add(SegmentInfos.getLastCommitGeneration(directory));
            }
        }
        return generations;
    }

    /** A sync in the background would commit too. */
    private static Properties withoutPeriodicSync() {
        final Properties properties = new Properties();
        properties.put(BrokerPoolConstants.PROPERTY_SYNC_PERIOD, 0L);
        return properties;
    }
}
