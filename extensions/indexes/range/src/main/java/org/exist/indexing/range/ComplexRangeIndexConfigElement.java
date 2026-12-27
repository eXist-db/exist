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
import org.exist.indexing.IndexConfigurationProblem;
import org.exist.dom.QName;
import org.exist.storage.NodePath;
import org.exist.util.DatabaseConfigurationException;
import org.exist.xquery.Predicate;
import org.exist.xquery.value.Type;
import org.jspecify.annotations.Nullable;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import java.util.*;

public class ComplexRangeIndexConfigElement extends RangeIndexConfigElement {

    public static final Comparator<ComplexRangeIndexConfigElement> NUM_CONDITIONS_COMPARATOR =
            Comparator.comparingInt(ComplexRangeIndexConfigElement::getNumberOfConditions).reversed();


    public final static String FIELD_ELEMENT = "field";
    public final static String CONDITION_ELEMENT = "condition";

    private static final Logger LOG = LogManager.getLogger(ComplexRangeIndexConfigElement.class);

    // in the order of the configuration, which decides between fields that match the same node
    private Map<String, RangeIndexConfigField> fields = new LinkedHashMap<>();
    // how each field is named in a problem
    private final Map<String, String> definitions = new HashMap<>();
    private final List<IndexConfigurationProblem> problems = new ArrayList<>();


    protected ArrayList<RangeIndexConfigCondition> conditions = new ArrayList<>();
    public ArrayList<RangeIndexConfigCondition> getConditions() {
        return conditions;
    }
    public int getNumberOfConditions() { return conditions.size(); }


    public ComplexRangeIndexConfigElement(final Element node, final NodeList children, final Map<String, String> namespaces)
            throws DatabaseConfigurationException {
        super(node, namespaces);

        for (int i = 0; i < children.getLength(); i++) {
            Node child = children.item(i);
            if (child.getNodeType() == Node.ELEMENT_NODE) {
                switch (child.getLocalName()) {
                    case FIELD_ELEMENT -> {
                        addField(new RangeIndexConfigField(path, (Element) child, namespaces), (Element) child);
                    }
                    case CONDITION_ELEMENT ->
                            conditions.add(new RangeIndexConfigAttributeCondition((Element) child, path, namespaces));
                    case FILTER_ELEMENT -> analyzer.addFilter((Element) child);
                    case null, default ->
                            LOG.warn("Invalid element encountered for range index configuration: {}", child.getLocalName());
                }
            }
        }
    }

    /** Keeps the first definition of a name, and reports a later one, or a field that repeats another. */
    private void addField(final RangeIndexConfigField field, final Element element) {
        final String definition = describe(element);
        final RangeIndexConfigField sameName = fields.get(field.getName());
        if (sameName != null) {
            problems.add(new IndexConfigurationProblem(IndexConfigurationProblem.Severity.ERROR, RangeIndex.PROBLEM_INDEX,
                    definition, definitions.get(sameName.getName()), "ignored: the first definition of the name applies"));
            return;
        }
        fields.values().stream()
                .filter(field::repeats)
                .findFirst()
                .ifPresent(other -> problems.add(new IndexConfigurationProblem(
                        IndexConfigurationProblem.Severity.WARNING, RangeIndex.PROBLEM_INDEX,
                        definition, definitions.get(other.getName()), "both fields hold the same values")));
        fields.put(field.getName(), field);
        definitions.put(field.getName(), definition);
        if (field.getMissingConverter() != null) {
            problems.add(RangeIndexConfig.missingConverter(definition, field.getMissingConverter()));
        }
    }

    private static String describe(final Element field) {
        return "field \"" + field.getAttribute("name") + "\" match=\"" + field.getAttribute("match") + '"';
    }

    List<IndexConfigurationProblem> getConfigurationProblems() {
        return problems;
    }

    @Override
    public boolean isComplex() {
        return true;
    }

    @Override
    public boolean isCaseSensitive(String fieldName) {
        for (RangeIndexConfigField field: fields.values()) {
            if(fieldName != null && fieldName.equals(field.getName())) {
                return field.isCaseSensitive();
            }
        }
        return caseSensitive;
    }

    @Override
    public boolean match(NodePath other) {
        if (isQNameIndex) {
            final QName qn1 = path.getLastComponent();
            final QName qn2 = other.getLastComponent();
            return qn1.getNameType() == qn2.getNameType() && qn2.equals(qn1);
        }
        return path.match(other);
    }

    @Override
    public boolean find(NodePath other) {
        return (getField(other) != null);
    }

    @Override
    public TextCollector getCollector(NodePath path) {
        return new ComplexTextCollector(this, path);
    }

    @Override
    public Analyzer getAnalyzer(String fieldName) {
        // Return analyzer for all fields. Path-based (encoded qname) fieldName is not in
        // fields map; previously returned null causing 0 hits. Use default analyzer so
        // index-time tokenization matches query-time analyzeContent.
        return analyzer;
    }

    public RangeIndexConfigField getField(NodePath path) {
        for (RangeIndexConfigField field: fields.values()) {
            if (field.match(path))
                return field;
        }
        return null;
    }

    /**
     * @param path the path of a node
     * @return the fields of that node, whose values are its text, in the order of the configuration
     */
    public List<RangeIndexConfigField> getFields(final NodePath path) {
        return fields.values().stream().filter(field -> field.isOf(path)).toList();
    }

    /**
     * @param parentPath the path of the node that the configuration indexes
     * @param path the path of a node at or below it
     * @return the fields that index the node, in the order of the configuration
     */
    public List<RangeIndexConfigField> getFields(final NodePath parentPath, final NodePath path) {
        return fields.values().stream().filter(field -> field.match(parentPath, path)).toList();
    }

    @Override
    public int getType(String fieldName) {
        RangeIndexConfigField field = fields.get(fieldName);
        if (field != null) {
            return field.getType();
        }
        return Type.ITEM;
    }

    @Override
    @Nullable KeyDomain getDomain(final String fieldName) {
        final RangeIndexConfigField field = fields.get(fieldName);
        return field == null ? null : field.getDomain();
    }

    @Override
    public org.exist.indexing.range.conversion.TypeConverter getTypeConverter(String fieldName) {
        RangeIndexConfigField field = fields.get(fieldName);
        if (field != null) {
            return field.getTypeConverter();
        }
        return null;
    }

    public boolean matchConditions(Node node) {
        for (RangeIndexConfigCondition condition : conditions) {
            if (!condition.matches(node))
                return false;
        }

        return true;
    }

    public boolean findCondition(Predicate predicate) {
        for (RangeIndexConfigCondition condition : conditions) {
            if (condition.find(predicate))
                return true;
        }

        return false;
    }

}
