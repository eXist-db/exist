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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.core.KeywordAnalyzer;
import org.exist.indexing.IndexConfigurationProblem;
import org.exist.indexing.ReportsConfigurationProblems;
import org.exist.dom.NodeListImpl;
import org.exist.indexing.range.conversion.TypeConverter;
import org.exist.dom.QName;
import org.exist.storage.NodePath;
import org.exist.util.DatabaseConfigurationException;
import org.exist.xquery.value.Type;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import org.jspecify.annotations.Nullable;
import java.util.*;

public class RangeIndexConfig implements ReportsConfigurationProblems {

    public final static RangeIndexConfig DEFAULT_CONFIG = new RangeIndexConfig();
    
    static final String CONFIG_ROOT = "range";
    static final String CREATE_ELEM = "create";
    private static final String FIELD_ELEM = "field";
    private final static String CONDITION_ELEM = "condition";

    private static final Logger LOG = LogManager.getLogger(RangeIndexConfig.class);

    private Map<QName, RangeIndexConfigElement> paths = new TreeMap<>();

    private final List<IndexConfigurationProblem> problems = new ArrayList<>();

    private Analyzer analyzer;

    private PathIterator iterator = new PathIterator();

    public RangeIndexConfig() {
        // default analyzer
        analyzer = new KeywordAnalyzer();
    }

    public RangeIndexConfig(NodeList configNodes, Map<String, String> namespaces) {
        parse(configNodes, namespaces);
    }

    public RangeIndexConfig(RangeIndexConfig other) {
        this.paths = other.paths;
        this.analyzer = other.analyzer;
        this.problems.addAll(other.problems);
    }

    /* find one simple configuration for path */
    public RangeIndexConfigElement find(NodePath path) {
        for (RangeIndexConfigElement rice : paths.values()) {
            do {
                if (rice.find(path) && !rice.isComplex()) {
                    return rice;
                }
                rice = rice.getNext();
            } while (rice != null);
        }
        return null;
    }

    /* find all complex configurations for path (that might have different conditions) */
    public List<ComplexRangeIndexConfigElement> findAll(NodePath path) {
        ArrayList<ComplexRangeIndexConfigElement> rices = new ArrayList<>();

        for (RangeIndexConfigElement rice : paths.values()) {
            do {
                if (rice.find(path) && rice.isComplex()) {
                    rices.add((ComplexRangeIndexConfigElement)rice);
                }

                rice = rice.getNext();
            } while (rice != null);
        }
        return rices;
    }

    private void parse(NodeList configNodes, Map<String, String> namespaces) {
        // default analyzer
        analyzer = new KeywordAnalyzer();
        for(int i = 0; i < configNodes.getLength(); i++) {
            Node node = configNodes.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE && CONFIG_ROOT.equals(node.getLocalName())) {
                parseChildren(node.getChildNodes(), namespaces);
            }
        }
    }

    private void parseChildren(NodeList configNodes, Map<String, String> namespaces) {
        Node node;
        for(int i = 0; i < configNodes.getLength(); i++) {
            node = configNodes.item(i);
            if(node.getNodeType() == Node.ELEMENT_NODE && CREATE_ELEM.equals(node.getLocalName())) {
                try {
                    NodeList fields = getFieldsAndConditions((Element) node);
                    RangeIndexConfigElement newConfig;
                    if (fields.getLength() > 0) {
                        newConfig = new ComplexRangeIndexConfigElement((Element) node, fields, namespaces);
                    } else {
                        newConfig = new RangeIndexConfigElement((Element) node, namespaces);
                    }
                    add(newConfig, (Element) node);
                } catch (final DatabaseConfigurationException e) {
                    String uri = null;
                    final Document doc = node.getOwnerDocument();
                    if(doc != null) {
                        uri = doc.getDocumentURI();
                    }

                    if(uri != null) {
                        LOG.error("Invalid range index configuration (" + uri + "): " + e.getMessage());
                    } else {
                        LOG.error("Invalid range index configuration: " + e.getMessage());
                    }
                    // logged above, with the document
                    problems.add(new IndexConfigurationProblem(IndexConfigurationProblem.Severity.ERROR,
                            RangeIndex.PROBLEM_INDEX, describe((Element) node), null, "ignored: " + e.getMessage()));
                }
            }
        }
    }

    /** Adds a configuration after those of the same name, unless it only repeats one of them. */
    private void add(final RangeIndexConfigElement newConfig, final Element create) {
        final RangeIndexConfigElement first = paths.get(newConfig.getNodePath().getLastComponent());
        for (RangeIndexConfigElement other = first; other != null; other = other.getNext()) {
            if (newConfig.repeats(other)) {
                report(new IndexConfigurationProblem(IndexConfigurationProblem.Severity.WARNING, RangeIndex.PROBLEM_INDEX,
                        describe(create), describe(create), "defined twice, indexed once"));
                return;
            }
        }
        if (newConfig instanceof ComplexRangeIndexConfigElement complex) {
            complex.getConfigurationProblems().forEach(this::report);
        }
        if (newConfig.getMissingConverter() != null) {
            report(missingConverter(describe(create), newConfig.getMissingConverter()));
        }
        if (first == null) {
            paths.put(newConfig.getNodePath().getLastComponent(), newConfig);
        } else {
            first.add(newConfig);
        }
    }

    static IndexConfigurationProblem missingConverter(final String definition, final String converter) {
        return new IndexConfigurationProblem(IndexConfigurationProblem.Severity.ERROR, RangeIndex.PROBLEM_INDEX,
                definition, null, "the converter " + converter + " cannot be created: values are indexed as they are");
    }

    private void report(final IndexConfigurationProblem problem) {
        problems.add(problem);
        LOG.warn("Range index configuration: {}: {}", problem.definition(), problem.effect());
    }

    private static String describe(final Element create) {
        final String qname = create.getAttribute("qname");
        return qname.isEmpty() ? "create match=\"" + create.getAttribute("match") + '"' : "create qname=\"" + qname + '"';
    }

    @Override
    public List<IndexConfigurationProblem> getConfigurationProblems() {
        return List.copyOf(problems);
    }

    public Analyzer getDefaultAnalyzer() {
        return analyzer;
    }

    public Analyzer getAnalyzer(QName qname, String fieldName) {
        Analyzer analyzer = null;
        if (qname != null) {
            RangeIndexConfigElement idxConf = paths.get(qname);
            if (idxConf != null) {
                analyzer = idxConf.getAnalyzer(null);
            }
        } else {
            for (RangeIndexConfigElement idxConf: paths.values()) {
                if (idxConf.isComplex()) {
                    analyzer = idxConf.getAnalyzer(fieldName);
                    if (analyzer != null) {
                        break;
                    }
                }
            }
        }
        return analyzer;
    }

    /**
     * The converter that turns the stored text of an element or field into what is indexed. Either the name or the
     * field name is given, as for {@link #getAnalyzer}.
     *
     * @param qname the name of the indexed element, or null
     * @param fieldName the name of the field, or null
     * @return the converter, or null if there is none
     */
    public @Nullable TypeConverter getTypeConverter(@Nullable final QName qname, @Nullable final String fieldName) {
        TypeConverter converter = null;
        if (qname != null) {
            final RangeIndexConfigElement idxConf = paths.get(qname);
            if (idxConf != null) {
                converter = idxConf.getTypeConverter(null);
            }
        } else {
            for (RangeIndexConfigElement idxConf: paths.values()) {
                if (idxConf.isComplex()) {
                    converter = idxConf.getTypeConverter(fieldName);
                    if (converter != null) {
                        break;
                    }
                }
            }
        }
        return converter;
    }

    /**
     * The type of the index defined for the name.
     *
     * @param qname the name of the indexed element or attribute
     * @return the type, or {@link Type#ITEM} if there is no index for the name
     */
    public int getType(final QName qname) {
        final RangeIndexConfigElement idxConf = paths.get(qname);
        return idxConf == null ? Type.ITEM : idxConf.getType();
    }

    @Nullable KeyDomain getDomain(final QName qname) {
        final RangeIndexConfigElement idxConf = paths.get(qname);
        return idxConf == null ? null : idxConf.getDomain();
    }

    @Nullable KeyDomain getDomain(final String field) {
        for (final RangeIndexConfigElement conf : paths.values()) {
            if (conf.isComplex()) {
                final KeyDomain domain = conf.getDomain(field);
                if (domain != null) {
                    return domain;
                }
            }
        }
        return null;
    }

    public boolean isCaseSensitive(QName qname, String fieldName) {
        boolean caseSensitive = true;
        if (qname != null) {
            RangeIndexConfigElement idxConf = paths.get(qname);
            if (idxConf != null) {
                caseSensitive = idxConf.isCaseSensitive(fieldName);
            }
        } else {
            for (RangeIndexConfigElement idxConf: paths.values()) {
                if (idxConf.isComplex()) {
                    caseSensitive = idxConf.isCaseSensitive(fieldName);
                    if (!caseSensitive) {
                        break;
                    }
                }
            }
        }
        return caseSensitive;
    }

    public Iterator<RangeIndexConfigElement> getConfig(NodePath path) {
        iterator.reset(path);
        return iterator;
    }

    private NodeList getFieldsAndConditions(Element root) {
        NodeListImpl fields = new NodeListImpl();
        NodeList children = root.getChildNodes();
        for (int i = 0; i < children.getLength(); i++) {
            Node node = children.item(i);
            if (node.getNodeType() == Node.ELEMENT_NODE && (FIELD_ELEM.equals(node.getLocalName()) || CONDITION_ELEM.equals(node.getLocalName()))) {
                fields.add(node);
            }
        }
        return fields;
    }

    public boolean matches(NodePath path) {
        RangeIndexConfigElement idxConf = paths.get(path.getLastComponent());
        while (idxConf != null) {
            if (idxConf.match(path))
                return true;
            idxConf = idxConf.getNext();
        }
        return false;
    }

    public int getType(String field) {
        for (RangeIndexConfigElement conf : paths.values()) {
            if (conf.isComplex()) {
                int type = conf.getType(field);
                if (type != Type.ITEM) {
                    return type;
                }
            }
        }
        return Type.ITEM;
    }

    private class PathIterator implements Iterator<RangeIndexConfigElement> {

        private RangeIndexConfigElement nextConfig;
        private boolean atLast = false;

        protected void reset(NodePath path) {
            this.atLast = false;
            nextConfig = paths.get(path.getLastComponent());
            if (nextConfig == null) {
                atLast = true;
            }
        }

        @Override
        public boolean hasNext() {
            return (nextConfig != null);
        }

        @Override
        public RangeIndexConfigElement next() {
            if (nextConfig == null)
                return null;

            RangeIndexConfigElement currentConfig = nextConfig;
            nextConfig = nextConfig.getNext();
            if (nextConfig == null && !atLast) {
                atLast = true;
            }
            return currentConfig;
        }

        @Override
        public void remove() {
            //Nothing to do
        }

    }
}