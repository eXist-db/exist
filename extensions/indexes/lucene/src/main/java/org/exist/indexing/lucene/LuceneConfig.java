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

import java.net.URI;
import java.net.URISyntaxException;
import java.util.*;
import java.util.function.Consumer;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.facet.FacetsConfig;
import org.apache.lucene.queryparser.classic.QueryParserBase;
import org.exist.EXistException;
import org.exist.dom.QName;
import org.exist.indexing.IndexConfigurationProblem;
import org.exist.indexing.ReportsConfigurationProblems;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.indexing.lucene.analyzers.NoDiacriticsStandardAnalyzer;
import org.exist.storage.NodePath;
import org.exist.storage.NodePath2;
import org.exist.util.Configuration;
import org.exist.util.DatabaseConfigurationException;
import org.exist.xmldb.XmldbURI;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import org.jspecify.annotations.Nullable;

public class LuceneConfig implements ReportsConfigurationProblems {

    public final static LuceneConfig DEFAULT_CONFIG = new LuceneConfig();

	private final static Logger LOG = LogManager.getLogger(LuceneConfig.class);
	
    private final static String CONFIG_ROOT = "lucene";
    private final static String INDEX_ELEMENT = "text";
    private final static String ANALYZER_ELEMENT = "analyzer";
    private final static String PARSER_ELEMENT = "parser";
    protected final static String FIELD_TYPE_ELEMENT = "fieldType";
    private static final String INLINE_ELEMENT = "inline";
    private static final String IGNORE_ELEMENT = "ignore";
    private final static String BOOST_ATTRIB = "boost";
    private static final String DIACRITICS = "diacritics";
    private static final String VECTOR_STORE = "vector-store";
    private static final String VECTOR_STORE_LUCENE = "lucene";
    private static final String VECTOR_STORE_DB = "db";
    private static final String MODULE_ELEMENT = "module";
    private static final String ATTR_MODULE_URI = "uri";
    private static final String ATTR_MODULE_PREFIX = "prefix";
    private static final String ATTR_MODULE_AT = "at";

    private Map<QName, LuceneIndexConfig> paths = new TreeMap<>();
    private List<LuceneIndexConfig> wildcardPaths = new ArrayList<>();
    private Map<String, LuceneIndexConfig> namedIndexes = new TreeMap<>();
    
    private Map<String, FieldType> fieldTypes = new HashMap<>();

    /** The dimension of each vector field name of this configuration, see {@link #checkVectorDimensions}. */
    private Map<String, Integer> vectorDimensions = new HashMap<>();
    
    private Set<QName> inlineNodes = null;
    private Set<QName> ignoreNodes = null;

    private final PathIterator iterator = new PathIterator();
    
    private float boost = -1;

    /** "lucene" = Lucene only (US-I6); "db" = Lucene + vector.dbx (default). */
    private String vectorStore = VECTOR_STORE_DB;

    private AnalyzerConfig analyzers = new AnalyzerConfig();

    private String queryParser = null;

    private List<ModuleImport> imports = null;

    /** The index named in the problems this configuration reports. */
    static final String PROBLEM_INDEX = "lucene";

    private final List<IndexConfigurationProblem> problems = new ArrayList<>();

    /** The pool whose brokers compile the expressions for a report, or null: the expressions are then not checked. */
    private BrokerPool pool = null;

    protected FacetsConfig facetsConfig = new FacetsConfig();

    public LuceneConfig() {
    }

    public LuceneConfig(NodeList configNodes, Map<String, String> namespaces) throws DatabaseConfigurationException {
        parseConfig(configNodes, namespaces);
        checkQueryTime();
    }

    /**
     * Copy constructor. LuceneConfig is only configured once by database instance,
     * so to avoid concurrency issues when using e.g. iterator, we create a copy.
     * 
     * @param other the other LuceneConfig
     */
    public LuceneConfig(LuceneConfig other) {
    	this.paths = other.paths;
    	this.wildcardPaths = other.wildcardPaths;
    	this.namedIndexes = other.namedIndexes;
    	this.fieldTypes = other.fieldTypes;
    	this.vectorDimensions = other.vectorDimensions;
    	this.inlineNodes = other.inlineNodes;
    	this.ignoreNodes = other.ignoreNodes;
    	this.boost = other.boost;
    	this.vectorStore = other.vectorStore;
    	this.analyzers = other.analyzers;
    	this.facetsConfig = other.facetsConfig;
    	this.imports = other.imports;
    	this.queryParser = other.queryParser;
    	this.problems.addAll(other.problems);
    	this.pool = other.pool;
    }

    /**
     * @param pool the pool whose brokers compile field and facet expressions when the problems are asked for
     */
    void setBrokerPool(final BrokerPool pool) {
        this.pool = pool;
    }

    @Override
    public List<IndexConfigurationProblem> getConfigurationProblems() {
        final List<IndexConfigurationProblem> all = new ArrayList<>(problems);
        if (pool != null) {
            try (final DBBroker broker = pool.getBroker()) {
                forEachIndexConfig(idxConf -> {
                    for (final AbstractFieldConfig fieldConfig : idxConf.getFacetsAndFields()) {
                        all.addAll(fieldConfig.compileProblems(broker, describeField(fieldConfig)));
                    }
                });
            } catch (final EXistException e) {
                LOG.warn("The expressions of the lucene index could not be checked: {}", e.getMessage());
            }
        }
        return all;
    }

    private void forEachIndexConfig(final Consumer<LuceneIndexConfig> action) {
        final List<LuceneIndexConfig> all = new ArrayList<>(wildcardPaths);
        paths.values().forEach(all::add);
        for (final LuceneIndexConfig first : all) {
            for (LuceneIndexConfig idxConf = first; idxConf != null; idxConf = idxConf.getNext()) {
                action.accept(idxConf);
            }
        }
    }

    private static String describeField(final AbstractFieldConfig fieldConfig) {
        if (fieldConfig instanceof LuceneFieldConfig field) {
            return "field name=\"" + field.getName() + '"';
        }
        if (fieldConfig instanceof LuceneFacetConfig facet) {
            return "facet dimension=\"" + facet.getDimension() + '"';
        }
        return "vector-field";
    }

    private void report(final IndexConfigurationProblem.Severity severity, final String definition, final String effect) {
        problems.add(new IndexConfigurationProblem(severity, PROBLEM_INDEX, definition, null, effect));
    }

    /** Names what an element is, as a reader of the configuration finds it, such as {@code text qname="a"}. */
    private static String describe(final Element element) {
        final String name = element.getLocalName();
        return switch (name == null ? "" : name) {
            case INDEX_ELEMENT -> element.hasAttribute(LuceneIndexConfig.QNAME_ATTR)
                    ? "text qname=\"" + element.getAttribute(LuceneIndexConfig.QNAME_ATTR) + '"'
                    : "text match=\"" + element.getAttribute(LuceneIndexConfig.MATCH_ATTR) + '"';
            case CONFIG_ROOT -> {
                final String boostValue = element.getAttribute(BOOST_ATTRIB);
                yield element.hasAttribute(BOOST_ATTRIB) && !isFloat(boostValue)
                        ? "lucene boost=\"" + boostValue + '"'
                        : "lucene vector-store=\"" + element.getAttribute(VECTOR_STORE) + '"';
            }
            case ANALYZER_ELEMENT -> element.hasAttribute("id")
                    ? "analyzer id=\"" + element.getAttribute("id") + '"'
                    : "analyzer class=\"" + element.getAttribute("class") + '"';
            case PARSER_ELEMENT -> "parser class=\"" + element.getAttribute("class") + '"';
            case MODULE_ELEMENT -> "module prefix=\"" + element.getAttribute(ATTR_MODULE_PREFIX) + '"';
            case FIELD_TYPE_ELEMENT -> "fieldType id=\"" + element.getAttribute("id") + '"';
            default -> name + " qname=\"" + element.getAttribute(LuceneIndexConfig.QNAME_ATTR) + '"';
        };
    }

    private static boolean isFloat(final String value) {
        try {
            Float.parseFloat(value);
            return true;
        } catch (final NumberFormatException e) {
            return false;
        }
    }

    /** What an element that cannot be read takes with it: a lucene element leaves out everything inside it. */
    private static String omission(final Element element, final String reason) {
        final StringBuilder effect = new StringBuilder("not indexed: ");
        if (CONFIG_ROOT.equals(element.getLocalName())) {
            effect.append("the whole lucene element is ignored, with");
            final List<String> inside = new ArrayList<>();
            for (Node child = element.getFirstChild(); child != null; child = child.getNextSibling()) {
                if (child.getNodeType() == Node.ELEMENT_NODE) {
                    inside.add(describe((Element) child));
                }
            }
            effect.append(inside.isEmpty() ? " nothing inside it" : " " + String.join(", ", inside));
            effect.append(": ");
        }
        return effect.append(reason).toString();
    }

    /** What the queries do when a lookup they make does not find what is configured: the entries are written anyway. */
    private void checkQueryTime() {
        if (queryParser != null && !queryParser.isEmpty()) {
            try {
                Class.forName(queryParser);
            } catch (final ClassNotFoundException e) {
                report(IndexConfigurationProblem.Severity.WARNING, "parser class=\"" + queryParser + '"',
                        "indexed, but queries use the default parser: the class is not found");
            }
        }
        final String indexSuffix = ":index";
        for (final LuceneIndexConfig idxConf : namedIndexes.values()) {
            final String id = idxConf.getAnalyzerId();
            if (id != null && id.endsWith(indexSuffix)
                    && analyzers.getAnalyzerById(id.substring(0, id.length() - indexSuffix.length()) + ":query") == null) {
                report(IndexConfigurationProblem.Severity.WARNING, idxConf.describe(),
                        "indexed, but queries use the analyzer " + id + ": there is no "
                                + id.substring(0, id.length() - indexSuffix.length()) + ":query");
            }
        }
    }

    /**
     * Returns vector-store mode: "lucene" (Lucene only, reindex recomputes) or "db" (Lucene + vector.dbx, default).
     * <p>
     * When {@code xmldb:reindex($col, "fulltext")} is used: with {@code vector-store="db"}, vectors are read from
     * vector.dbx (no recomputation). With {@code vector-store="lucene"}, fulltext-only is not supported and the
     * reindex behaves as "all" (recomputes vectors from source text).
     * </p>
     */
    public String getVectorStore() {
        return vectorStore;
    }

    /**
     * Determines probabilistically if there might be a configured index
     * for the QName. False positive matches are possible,
     * but false negatives are not.
     *
     * @param qname the element/attribute to look for an index configuration for.
     *
     * @return true indicates that there might be a config, false indicates
     *     that there definitely is not a config.
     */
    public boolean hasConfig(final QName qname) {
        if (paths.containsKey(qname)) {
            return true;
        } else {
            final NodePath2 path = new NodePath2();
            path.addComponent(qname);
            for (final LuceneIndexConfig config : wildcardPaths) {
                if (config.match(path)) {
                    return true;
                }
            }
        }
        return false;
    }
    
    public boolean matches(final NodePath path) {
        LuceneIndexConfig idxConf = paths.get(path.getLastComponent());
        while (idxConf != null) {
            if (idxConf.match(path)) {
                return true;
            }
            idxConf = idxConf.getNext();
        }
        for (final LuceneIndexConfig config : wildcardPaths) {
            if (config.match(path)) {
                return true;
            }
        }
        return false;
    }

    public Iterator<LuceneIndexConfig> getConfig(NodePath path) {
        iterator.reset(path);
        return iterator;
    }

    protected LuceneIndexConfig getWildcardConfig(NodePath path) {
        LuceneIndexConfig config;
        for (LuceneIndexConfig wildcardPath : wildcardPaths) {
            config = wildcardPath;
            if (config.match(path))
                return config;
        }
        return null;
    }

    protected boolean hasFieldsOrFacets() {
        for (LuceneIndexConfig config : paths.values()) {
            if (config.hasFieldsOrFacets()) {
                return true;
            }
        }
        for (LuceneIndexConfig config: wildcardPaths) {
            if (config.hasFieldsOrFacets()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Returns the set of configured field and facet dimension names.
     * Terms from these fields should not produce highlights in util:expand,
     * since they match metadata rather than main content.
     * @see <a href="https://github.com/eXist-db/exist/pull/3467">PR #3467</a>
     */
    public Set<String> getConfiguredFieldNames() {
        final Set<String> excluded = new HashSet<>();
        for (LuceneIndexConfig c : paths.values()) {
            collectFieldNames(c, excluded);
        }
        for (LuceneIndexConfig c : wildcardPaths) {
            collectFieldNames(c, excluded);
        }
        for (LuceneIndexConfig c : namedIndexes.values()) {
            collectFieldNames(c, excluded);
        }
        return excluded;
    }

    private static void collectFieldNames(LuceneIndexConfig config, Set<String> excluded) {
        LuceneIndexConfig c = config;
        while (c != null) {
            for (AbstractFieldConfig fc : c.getFacetsAndFields()) {
                if (fc instanceof LuceneFieldConfig lfc) {
                    excluded.add(lfc.getName());
                } else if (fc instanceof LuceneFacetConfig lfacet) {
                    excluded.add(lfacet.getDimension());
                }
            }
            c = c.getNext();
        }
    }

    /**
     * @return true if any index config uses boosts (match-attribute, has-attribute, or boost attr)
     */
    public boolean hasBoostConfig() {
        for (LuceneIndexConfig config : paths.values()) {
            if (config.usesBoost()) {
                return true;
            }
        }
        for (LuceneIndexConfig config : wildcardPaths) {
            if (config.usesBoost()) {
                return true;
            }
        }
        return false;
    }

    /**
     * Get the LuceneIndexConfig that matches the given QName.
     *
     * @param qname the QName to match
     * @return the matching config, or null if none
     */
    public LuceneIndexConfig getIndexConfigForQName(QName qname) {
        LuceneIndexConfig idxConf = paths.get(qname);
        if (idxConf == null && qname != null) {
            idxConf = findByFallback(qname);
            if (idxConf != null) {
                return idxConf;
            }
        }
        while (idxConf != null) {
            if (!idxConf.isNamed() && idxConf.getNodePathPattern().match(qname)) {
                break;
            }
            idxConf = idxConf.getNext();
        }
        return idxConf;
    }

    @Nullable
    private LuceneIndexConfig findByFallback(final QName qname) {
        final String local = qname.getLocalPart();
        final String ns = qname.getNamespaceURI();
        if (local == null || local.equals(QName.WILDCARD)) {
            return null;
        }
        for (LuceneIndexConfig config : paths.values()) {
            LuceneIndexConfig c = config;
            while (c != null) {
                if (!c.isNamed()) {
                    QName pathQName = c.getNodePathPattern().getLastComponent();
                    if (pathQName != null
                            && local.equals(pathQName.getLocalPart())
                            && namespaceMatches(ns, pathQName.getNamespaceURI())) {
                        return c;
                    }
                }
                c = c.getNext();
            }
        }
        return null;
    }

    private static boolean namespaceMatches(@Nullable final String ns, @Nullable final String pathNs) {
        if (ns == null || ns.isEmpty()) {
            return pathNs == null || pathNs.isEmpty();
        }
        return ns.equals(pathNs);
    }

    /**
     * Returns all index configurations (for iterating searchable fields etc.).
     *
     * @return collection of index configs
     */
    public Collection<LuceneIndexConfig> getIndexConfigurations() {
        return paths.values();
    }

    /**
     * Returns every configured index head — qname paths, wildcard paths, and named indexes — for
     * full introspection of the configured fields and facets (e.g. ft:fields). Each head may chain
     * further configs via {@link LuceneIndexConfig#getNext()}.
     *
     * @return all configured index heads
     */
    public Collection<LuceneIndexConfig> getAllIndexConfigurations() {
        // a named index is registered by its path too, so the paths hold every configuration once
        final List<LuceneIndexConfig> all = new ArrayList<>(paths.size() + wildcardPaths.size());
        all.addAll(paths.values());
        all.addAll(wildcardPaths);
        return all;
    }

    public Analyzer getAnalyzer(QName qname) {
        if (qname == null) {
            return analyzers.getDefaultAnalyzer();
        }
        LuceneIndexConfig idxConf = getIndexConfigForQName(qname);
        if (idxConf != null) {
            final Analyzer analyzer = idxConf.getAnalyzer();
            if (analyzer != null) {
                return analyzer;
            }
        }
        return analyzers.getDefaultAnalyzer();
    }

    public Analyzer getAnalyzer(NodePath nodePath) {
        if (nodePath.length() == 0) {
            throw new IllegalArgumentException("NodePath must not be empty");
        }
        LuceneIndexConfig idxConf = paths.get(nodePath.getLastComponent());
        while (idxConf != null) {
            if (!idxConf.isNamed() && idxConf.match(nodePath))
                break;
            idxConf = idxConf.getNext();
        }
        if (idxConf == null) {
            for (LuceneIndexConfig config : wildcardPaths) {
                if (config.match(nodePath))
                    return config.getAnalyzer();
            }
        }
        if (idxConf != null) {
            String id = idxConf.getAnalyzerId();
            if (id != null)
                return analyzers.getAnalyzerById(idxConf.getAnalyzerId());
        }
        return analyzers.getDefaultAnalyzer();
    }


    public Analyzer getAnalyzer(String field) {
        LuceneIndexConfig config = namedIndexes.get(field);
        if (config != null) {
            String id = config.getAnalyzerId();
            if (id != null) {
                final String indexSuffix = ":index";
                if (id.endsWith(indexSuffix)) {
                    // Substitute <analyzer-id>:index with <analyzer-id>:query
                    String qid = id.substring(0, id.length() - indexSuffix.length()) + ":query";
                    Analyzer queryAnalyzer = analyzers.getAnalyzerById(qid);
                    if (queryAnalyzer != null)
                        return queryAnalyzer;

                    LOG.warn("Failed to substitute %s with %s analyzer".formatted(id, qid));
                }
                return analyzers.getAnalyzerById(id);
            }
        }
        // Look up field analyzer from nested <field name="..."> configs
        Analyzer fieldAnalyzer = getFieldAnalyzer(field);
        return fieldAnalyzer != null ? fieldAnalyzer : analyzers.getDefaultAnalyzer();
    }

    /**
     * Find analyzer for a named field from nested &lt;field name="..."&gt; configs.
     * When a field has no explicit analyzer, inherits from the parent index.
     *
     * @param field the field name
     * @return the analyzer or null if not found
     */
    protected Analyzer getFieldAnalyzer(String field) {
        for (LuceneIndexConfig idxConf : paths.values()) {
            LuceneIndexConfig config = idxConf;
            while (config != null) {
                Analyzer a = getFieldAnalyzerFromConfig(config, field);
                if (a != null) return a;
                config = config.getNext();
            }
        }
        for (LuceneIndexConfig config : wildcardPaths) {
            Analyzer a = getFieldAnalyzerFromConfig(config, field);
            if (a != null) return a;
        }
        return null;
    }

    private Analyzer getFieldAnalyzerFromConfig(LuceneIndexConfig config, String field) {
        for (AbstractFieldConfig fc : config.getFacetsAndFields()) {
            if (fc instanceof LuceneFieldConfig lfc && field.equals(lfc.getName())) {
                if (lfc.getAnalyzer() != null) return lfc.getAnalyzer();
                // Field exists but has no analyzer: inherit from parent index
                String id = config.getAnalyzerId();
                return id != null ? analyzers.getAnalyzerById(id) : null;
            }
        }
        return null;
    }

    /**
     * Gets the Analyzer (defined in this LuceneConfig) with the specified id.
     *
     * @param analyzerId the id of the analyzer
     *
     * @return the analyzer, or null if no match was found.
     */
    public Analyzer getAnalyzerById(String analyzerId) {
        return analyzers.getAnalyzerById(analyzerId);
    }

    /**
     * Try to instantiate the configured Lucene query parser. Lucene's parsers
     * do not all have a common base class, so we need to wrap around the implementation
     * details.
     *
     * @param field the default field to query
     * @param analyzer analyzer to use for query parsing
     * @return a query wrapper
     */
    public QueryParserWrapper getQueryParser(String field, Analyzer analyzer) {
        QueryParserWrapper parser = null;
        if (queryParser != null) {
            try {
                Class<?> clazz = Class.forName(queryParser);
                if (QueryParserBase.class.isAssignableFrom(clazz)) {
                    parser = new ClassicQueryParserWrapper(queryParser, field, analyzer);
                } else {
                    parser = QueryParserWrapper.create(queryParser, field, analyzer);
                }
            } catch (ClassNotFoundException e) {
                LOG.warn("Failed to instantiate lucene query parser class: {}", queryParser, e);
            }
        }
        if (parser == null) {
            // use default parser
            parser = new ClassicQueryParserWrapper(field, analyzer);
        }
        return parser;
    }

    public boolean isInlineNode(QName qname) {
        return inlineNodes != null && inlineNodes.contains(qname);
    }

    public boolean isIgnoredNode(QName qname) {
        return ignoreNodes != null && ignoreNodes.contains(qname);
    }

    public float getBoost() {
        return boost;
    }
    
    public FieldType getFieldType(String name){
        return fieldTypes.get(name);
    }

    protected Optional<List<ModuleImport>> getImports() {
        return Optional.ofNullable(imports);
    }

    /**
     * Parse a configuration entry. The main configuration entries for this index
     * are the &lt;text&gt; elements. They may be enclosed by a &lt;lucene&gt; element.
     *
     * @param configNodes the configuration
     * @param namespaces the namespaces
     *
     * @throws DatabaseConfigurationException if the configuration can't be parsed
     */
    protected void parseConfig(final NodeList configNodes, final Map<String, String> namespaces) throws DatabaseConfigurationException {
        Node node;
        for(int i = 0; i < configNodes.getLength(); i++) {
            node = configNodes.item(i);
            if(node.getNodeType() == Node.ELEMENT_NODE) {
                try {
                    final String localName = node.getLocalName();
                    if (null != localName) {
                        switch (localName) {
                            case CONFIG_ROOT: {
                                Element elem = (Element) node;
                                if (elem.hasAttribute(BOOST_ATTRIB)) {
                                    String value = elem.getAttribute(BOOST_ATTRIB);
                                    try {
                                        boost = Float.parseFloat(value);
                                    } catch (NumberFormatException e) {
                                        throw new DatabaseConfigurationException("Invalid value for 'boost' attribute in "
                                                + "lucene index config: float expected, got " + value);
                                    }
                                }
                                if (!Configuration.parseBooleanAttribute(elem, DIACRITICS, true)) {
                                    analyzers.setDefaultAnalyzer(new NoDiacriticsStandardAnalyzer());
                                }
                                final String vs = elem.getAttribute(VECTOR_STORE).trim();
                                if (!vs.isEmpty()) {
                                    if (VECTOR_STORE_LUCENE.equalsIgnoreCase(vs) || VECTOR_STORE_DB.equalsIgnoreCase(vs)) {
                                        vectorStore = vs.toLowerCase(Locale.ROOT);
                                    } else {
                                        throw new DatabaseConfigurationException("lucene vector-store must be 'lucene' or 'db', got: " + vs);
                                    }
                                }
                                parseConfig(node.getChildNodes(), namespaces);
                                break;
                            }
                            case ANALYZER_ELEMENT:
                                final Element analyzerElement = (Element) node;
                                analyzers.addAnalyzer(analyzerElement, (severity, reason) -> report(severity, describe(analyzerElement),
                                        severity == IndexConfigurationProblem.Severity.ERROR
                                                ? "not indexed: not registered, " + reason
                                                : "indexed, but " + reason));
                                break;
                            case PARSER_ELEMENT:
                                queryParser = ((Element) node).getAttribute("class");
                                break;
                            case MODULE_ELEMENT:
                                if (imports == null) {
                                    imports = new ArrayList<>(3);
                                }
                                imports.add(new ModuleImport((Element)node));
                                break;
                            case FIELD_TYPE_ELEMENT:
                                FieldType type = new FieldType((Element) node, analyzers);
                                fieldTypes.put(type.getId(), type);
                                break;
                            case INDEX_ELEMENT: {
                                // found an index definition
                                Element elem = (Element) node;
                                LuceneIndexConfig config = new LuceneIndexConfig(this, elem, namespaces, analyzers, fieldTypes);
                                checkVectorDimensions(config);
                                // if it is a named index, add it to the namedIndexes map
                                if (config.getName() != null) {
                                    namedIndexes.put(config.getName(), config);
                                }       // register index either by QName or path
                                if (config.getNodePathPattern().hasWildcard()) {
                                    wildcardPaths.add(config);
                                } else {
                                    LuceneIndexConfig idxConf = paths.get(config.getNodePathPattern().getLastComponent());
                                    if (idxConf == null) {
                                        paths.put(config.getNodePathPattern().getLastComponent(), config);
                                    } else {
                                        idxConf.add(config);
                                    }
                                }
                                break;
                            }
                            case INLINE_ELEMENT: {
                                Element elem = (Element) node;
                                QName qname = LuceneIndexConfig.parseQName(elem, namespaces);
                                if (inlineNodes == null) {
                                    inlineNodes = new HashSet<>(8);
                                }
                                inlineNodes.add(qname);
                                break;
                            }
                            case IGNORE_ELEMENT: {
                                Element elem = (Element) node;
                                QName qname = LuceneIndexConfig.parseQName(elem, namespaces);
                                if (ignoreNodes == null) {
                                    ignoreNodes = new HashSet<>(8);
                                }
                                ignoreNodes.add(qname);
                                break;
                            }
                            default:
                                break;
                        }
                    }
                    
                } catch (DatabaseConfigurationException e) {
                    LOG.warn("Invalid lucene configuration element: {}", e.getMessage());
                    report(IndexConfigurationProblem.Severity.ERROR, describe((Element) node), omission((Element) node, e.getMessage()));
				}
            }
        }
    }

    /**
     * A vector field name has one dimension in a collection's configuration. The same name at different dimensions
     * in different collections is allowed, the query vector's dimension picks the space, but within one collection
     * a second dimension would be a space no query vector reaches by mistake (385 for 384).
     *
     * @param config the index configuration just parsed
     * @throws DatabaseConfigurationException if a vector field name is configured with two dimensions
     */
    private void checkVectorDimensions(final LuceneIndexConfig config) throws DatabaseConfigurationException {
        final Map<String, Integer> found = new HashMap<>(vectorDimensions);
        for (LuceneIndexConfig c = config; c != null; c = c.getNext()) {
            for (final AbstractFieldConfig fc : c.getFacetsAndFields()) {
                if (fc instanceof LuceneVectorFieldConfig vfc) {
                    final Integer known = found.putIfAbsent(vfc.getName(), vfc.getDimension());
                    if (known != null && known != vfc.getDimension()) {
                        throw new DatabaseConfigurationException("vector-field '" + vfc.getName()
                                + "' is configured with dimension " + known + " and with dimension " + vfc.getDimension()
                                + " in one collection");
                    }
                }
            }
        }
        vectorDimensions.putAll(found);
    }

    private class PathIterator implements Iterator<LuceneIndexConfig> {

        private LuceneIndexConfig nextConfig;
        private NodePath path;
        private boolean atLast = false;

        protected void reset(NodePath path) {
            this.atLast = false;
            this.path = path;
            nextConfig = paths.get(path.getLastComponent());
            if (nextConfig == null) {
                nextConfig = getWildcardConfig(path);
                atLast = true;
            }
        }

        @Override
        public boolean hasNext() {
            return (nextConfig != null);
        }

        @Override
        public LuceneIndexConfig next() {
            if (nextConfig == null)
                return null;

            LuceneIndexConfig currentConfig = nextConfig;
            nextConfig = nextConfig.getNext();
            if (nextConfig == null && !atLast) {
                nextConfig = getWildcardConfig(path);
                atLast = true;
            }
            return currentConfig;
        }

        @Override
        public void remove() {
            //Nothing to do
        }

    }

    static class ModuleImport {

        protected String uri;
        protected String prefix;
        protected String at;

        ModuleImport(Element config) throws DatabaseConfigurationException {
            this.uri = config.getAttribute(ATTR_MODULE_URI);
            if (this.uri.isEmpty()) {
                throw new DatabaseConfigurationException("Attribute uri for <module> required");
            }

            this.prefix = config.getAttribute(ATTR_MODULE_PREFIX);
            if (this.prefix.isEmpty()) {
                throw new DatabaseConfigurationException("Attribute prefix for <module> required");
            }

            final String rawAt = config.getAttribute(ATTR_MODULE_AT);
            if (rawAt.isEmpty()) {
                throw new DatabaseConfigurationException("Attribute at for <module> required");
            }
            this.at = AbstractFieldConfig.resolveModuleImportAt(config, rawAt);
            try {
                if (!new URI(rawAt).isAbsolute() && !this.at.startsWith(XmldbURI.XMLDB_URI_PREFIX)) {
                    throw new DatabaseConfigurationException(
                            "Could not resolve relative module at=\"" + rawAt + "\" for Lucene index (no config collection context)");
                }
            } catch (final URISyntaxException e) {
                throw new DatabaseConfigurationException("Invalid module at value: " + rawAt, e);
            }
        }
    }
}
