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
package org.exist.xquery.modules.lucene;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.index.IndexableField;
import org.apache.lucene.util.BytesRef;
import org.exist.Namespaces;
import org.exist.dom.memtree.InMemoryNodeSet;
import org.exist.dom.memtree.MemTreeBuilder;
import org.exist.dom.persistent.Match;
import org.exist.dom.persistent.NodeProxy;
import org.exist.indexing.lucene.*;
import org.exist.security.PermissionDeniedException;
import org.exist.storage.NodePath;
import org.exist.xquery.*;
import org.exist.xquery.value.*;

import org.jspecify.annotations.Nullable;
import javax.xml.datatype.XMLGregorianCalendar;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.Date;
import java.util.GregorianCalendar;
import java.util.Iterator;
import java.util.List;
import java.util.Set;

import static org.exist.xquery.FunctionDSL.*;
import static org.exist.xquery.modules.lucene.LuceneModule.functionSignature;
import static org.exist.xquery.modules.lucene.LuceneModule.functionSignatures;

public class Field extends BasicFunction {

    private static final Logger LOG = LogManager.getLogger(Field.class);

    private static final FunctionParameterSequenceType FS_PARAM_NODE = param("node", Type.NODE, "the context node to check for attached fields");
    private static final FunctionParameterSequenceType FS_PARAM_NODES_OPT = optManyParam("nodes", Type.NODE, "zero or more context nodes (empty returns empty)");
    private static final FunctionParameterSequenceType FS_PARAM_FIELD = param("field", Type.STRING, "name of the field");
    private static final FunctionParameterSequenceType TYPE_PARAMETER = optParam("type", Type.STRING, "intended target type to cast the field value to. Empty sequence returns raw (untyped) values as the 2-arg form. Casting may fail with a dynamic error.");

    private static final String FS_FIELD_NAME = "field";
    static final FunctionSignature[] FS_FIELD = functionSignatures(
            FS_FIELD_NAME,
            "Returns the value of a field attached to a particular node obtained via a full text search." +
            "The $type parameter allows you to name the target type into which the field " +
            "value should be cast. This is mainly relevant for fields having a different type than xs:string. " +
            "As lucene does not record type information, numbers or dates would be returned as strings by default.",
            returnsOptMany(Type.ITEM, "Sequence corresponding to the values of the field attached, cast to the desired target type"),
            arities(
                    arity(
                            FS_PARAM_NODE,
                            FS_PARAM_FIELD
                    ),
                    arity(
                            FS_PARAM_NODE,
                            FS_PARAM_FIELD,
                            TYPE_PARAMETER
                    )
            )
    );

    private static final String FS_BINARY_FIELD_NAME = "binary-field";
    static final FunctionSignature FS_BINARY_FIELD = functionSignature(
            FS_BINARY_FIELD_NAME,
            "Returns the value of a binary field attached to a particular node obtained via a full text search." +
            "Accepts an additional parameter to name the target type into which the field " +
            "value should be cast. This is mainly relevant for fields having a different type than xs:string. " +
            "As lucene does not record type information, numbers or dates would be returned as strings by default.",
            returnsOptMany(Type.ITEM, "Sequence corresponding to the values of the field attached, cast to the desired target type"),
            FS_PARAM_NODE,
            FS_PARAM_FIELD,
            TYPE_PARAMETER
    );

    private static final String FS_HIGHLIGHT_FIELD_MATCHES_NAME = "highlight-field-matches";
    static final FunctionSignature FS_HIGHLIGHT_FIELD_MATCHES = functionSignature(
            FS_HIGHLIGHT_FIELD_MATCHES_NAME,
            "Highlights matches for the last executed lucene query within the value of a field " +
            "attached to a particular node obtained via a full text search. Only fields listed in the 'fields' option of ft:query will be " +
            "available to highlighting. Accepts zero or more nodes; empty input returns empty.",
            returnsOptMany(Type.ELEMENT, "exist:field elements with matches enclosed in exist:match"),
            FS_PARAM_NODES_OPT,
            FS_PARAM_FIELD
    );

    public Field(final XQueryContext context, final FunctionSignature signature) {
        super(context, signature);
    }

    @Override
    public Sequence eval(final Sequence[] args, final Sequence contextSequence) throws XPathException {
        final String called = getSignature().getName().getLocalPart();

        if (FS_HIGHLIGHT_FIELD_MATCHES_NAME.equals(called)) {
            return evalHighlightFieldMatches(args);
        }

        return evalFieldLookup(args, called);
    }

    private Sequence evalFieldLookup(final Sequence[] args, final String called) throws XPathException {
        if (args[0].isEmpty()) {
            return Sequence.EMPTY_SEQUENCE;
        }
        final NodeValue nodeValue = (NodeValue) args[0].itemAt(0);
        if (nodeValue.getImplementationType() != NodeValue.PERSISTENT_NODE) {
            return Sequence.EMPTY_SEQUENCE;
        }

        final String fieldName = args[1].itemAt(0).getStringValue();
        final int type = resolveFieldType(args);

        final NodeProxy proxy = (NodeProxy) nodeValue;
        final LuceneMatch match = getMatch(proxy);
        if (match == null) {
            return Sequence.EMPTY_SEQUENCE;
        }
        final org.exist.dom.persistent.DocumentImpl ownerDoc = proxy.getOwnerDocument();
        if (ownerDoc == null) {
            return Sequence.EMPTY_SEQUENCE;
        }

        final LuceneIndexWorker index = (LuceneIndexWorker) context.getBroker().getIndexController().getWorkerByIndexId(LuceneIndex.ID);
        try {
            return switch (called) {
                case FS_FIELD_NAME -> getFieldValues(fieldName, type, ownerDoc.getDocId(), proxy.getNodeId(), index);
                case FS_BINARY_FIELD_NAME -> getBinaryFieldValue(fieldName, type, ownerDoc.getDocId(), proxy.getNodeId(), index);
                default -> throw new XPathException(this, ErrorCodes.FOER0000, "Unknown function: " + getName());
            };
        } catch (final IOException e) {
            throw new XPathException(this, LuceneModule.EXXQDYFT0002, "Error retrieving field: " + e.getMessage());
        }
    }

    private int resolveFieldType(final Sequence[] args) throws XPathException {
        if (getArgumentCount() == 3 && !args[2].isEmpty()) {
            return Type.getType(args[2].itemAt(0).getStringValue());
        }
        return Type.STRING;
    }

    private Sequence evalHighlightFieldMatches(final Sequence[] args) throws XPathException {
        if (args[0].isEmpty()) {
            return Sequence.EMPTY_SEQUENCE;
        }
        final String fieldName = args[1].itemAt(0).getStringValue();
        final LuceneIndexWorker index = (LuceneIndexWorker) context.getBroker().getIndexController().getWorkerByIndexId(LuceneIndex.ID);
        final ValueSequence result = new ValueSequence();
        try {
            for (final SequenceIterator i = args[0].iterate(); i.hasNext(); ) {
                final NodeValue nodeValue = (NodeValue) i.nextItem();
                if (nodeValue.getImplementationType() != NodeValue.PERSISTENT_NODE) {
                    continue;
                }
                final NodeProxy proxy = (NodeProxy) nodeValue;
                final LuceneMatch match = getMatch(proxy);
                if (match == null) {
                    continue;
                }
                final org.exist.dom.persistent.DocumentImpl ownerDoc = proxy.getOwnerDocument();
                if (ownerDoc == null) {
                    continue;
                }
                final LuceneConfig configured = LuceneConfigs.configured(context.getBroker(), ownerDoc.getCollection());
                final LuceneConfig config = configured != null ? configured : LuceneConfig.DEFAULT_CONFIG;
                final ValueSequence fieldValues = new ValueSequence();
                try {
                    for (final String value : FieldText.values(index, context.getBroker(), config, proxy, fieldName)) {
                        fieldValues.add(new StringValue(this, value));
                    }
                } catch (final XPathException e) {
                    // as when indexing, a field whose condition or expression fails for a node has no value there:
                    // that is about the node's content, whereas a permission problem, below, is about the caller
                    LOG.warn("Could not compute field '{}' of node {}: {}", fieldName, proxy.getNodeId(), e.getMessage());
                    continue;
                }
                final Sequence highlighted = highlightMatches(context, fieldName, proxy, match, fieldValues);
                for (final SequenceIterator hi = highlighted.iterate(); hi.hasNext(); ) {
                    result.add(hi.nextItem());
                }
            }
            return result;
        } catch (final IOException | PermissionDeniedException e) {
            throw new XPathException(this, LuceneModule.EXXQDYFT0002, "Error retrieving field: " + e.getMessage());
        }
    }

    private Sequence getBinaryFieldValue(final String fieldName, final int type, final int existDocId, final org.exist.numbering.NodeId nodeId, final LuceneIndexWorker index) throws IOException, XPathException {
        final BytesRef fieldValue = index.getBinaryFieldByExistDocId(existDocId, nodeId, fieldName);
        if (fieldValue == null) {
            return Sequence.EMPTY_SEQUENCE;
        }
        return bytesToAtomic(fieldValue, type);
    }

    /**
     * The values stored for a field on a node, converted to {@code type}. Shared with
     * ft:search-scope, so the two read field values the same way.
     */
    static Sequence getFieldValues(final String fieldName, final int type, final int existDocId, final org.exist.numbering.NodeId nodeId, final LuceneIndexWorker index) throws IOException, XPathException {
        final IndexableField[] fields = index.getFieldByExistDocId(existDocId, nodeId, fieldName);
        final Sequence result = new ValueSequence(fields.length);
        for (final IndexableField field : fields) {
            if (field.numericValue() != null) {
                result.add(numberToAtomic(type, field.numericValue()));
            } else {
                result.add(stringToAtomic(type, field.stringValue()));
            }
        }
        return result;
    }

    @Nullable
    private static LuceneIndexConfig indexDefining(final Iterator<LuceneIndexConfig> configs, final String fieldName) {
        LuceneIndexConfig first = null;
        while (configs.hasNext()) {
            for (LuceneIndexConfig ic = configs.next(); ic != null; ic = ic.getNext()) {
                if (first == null) {
                    first = ic;
                }
                if (fieldOf(ic, fieldName) != null) {
                    return ic;
                }
            }
        }
        return first;
    }

    @Nullable
    private static LuceneFieldConfig fieldOf(final LuceneIndexConfig ic, final String fieldName) {
        for (final AbstractFieldConfig fc : ic.getFacetsAndFields()) {
            if (fc instanceof LuceneFieldConfig field && fieldName.equals(field.getName())) {
                return field;
            }
        }
        return null;
    }

    /**
     * @param config a collection's Lucene configuration
     * @param fieldName a field name
     * @return the first configuration of a field of that name, or null
     */
    static @Nullable LuceneFieldConfig fieldConfig(final LuceneConfig config, final String fieldName) {
        for (final LuceneIndexConfig head : config.getAllIndexConfigurations()) {
            for (LuceneIndexConfig ic = head; ic != null; ic = ic.getNext()) {
                final LuceneFieldConfig field = fieldOf(ic, fieldName);
                if (field != null) {
                    return field;
                }
            }
        }
        return null;
    }

    /**
     * Highlight matches in field content using the analyzer defined for the field.
     *
     * @param context the query context (for the broker and the in-memory result builder)
     * @param fieldName the name of the field
     * @param proxy node on which the field is defined
     * @param match the lucene match attached to the node
     * @param text the content of the field
     * @return a sequence of exist:field elements containing the field content with matches enclosed in exist:match
     * @throws XPathException in case of error
     * @throws IOException in case of a lucene error
     */
    static Sequence highlightMatches(final XQueryContext context, final String fieldName, final NodeProxy proxy, final LuceneMatch match, final Sequence text) throws XPathException, IOException {
        final LuceneIndexWorker index = (LuceneIndexWorker) context.getBroker().getIndexController().getWorkerByIndexId(LuceneIndex.ID);
        final NodePath path = LuceneMatchListener.getPath(proxy);
        // one node: its own collection's configuration
        final LuceneConfig configured = LuceneConfigs.configured(context.getBroker(), proxy.getOwnerDocument().getCollection());
        final LuceneConfig config = configured != null ? configured : LuceneConfig.DEFAULT_CONFIG;
        // the index of the node's path that defines the field, or the first one: several can be chained for a qname
        final LuceneIndexConfig idxConf = indexDefining(config.getConfig(path), fieldName);
        if (idxConf == null) {
            // no lucene index: no fields to highlight
            return Sequence.EMPTY_SEQUENCE;
        }

        final Analyzer analyzer = idxConf.getAnalyzer();
        // the field's matches of the query, as Lucene matches them in the field's text
        final MatchLocator locator = new MatchLocator(List.of(match.getQuery()));
        // a query that doesn't name the field marks what it searches, as without fields
        final Set<String> fields = locator.fields().contains(fieldName) ? Set.of(fieldName) : locator.fields();

        context.pushDocumentContext();
        try {
            final MemTreeBuilder builder = context.getDocumentBuilder();
            builder.startDocument();

            final InMemoryNodeSet result =  new InMemoryNodeSet(text.getItemCount());
            for (final SequenceIterator si = text.iterate(); si.hasNext(); ) {
                final int nodeNr = builder.startElement(Namespaces.EXIST_NS, "field", "exist:field", null);
                final String content = si.nextItem().getStringValue();
                int currentPos = 0;
                for (final MatchLocator.Span span : locator.locate(fields, content, analyzer)) {
                    if (currentPos < span.start()) {
                        builder.characters(content.substring(currentPos, span.start()));
                    }
                    builder.startElement(Namespaces.EXIST_NS, "match", "exist:match", null);
                    builder.characters(content.substring(span.start(), span.end()));
                    builder.endElement();
                    currentPos = span.end();
                }
                if (currentPos < content.length()) {
                    builder.characters(content.substring(currentPos));
                }
                builder.endElement();
                result.add(builder.getDocument().getNode(nodeNr));
            }
            return result;
        } finally {
            context.popDocumentContext();
        }
    }

    /**
     * Get the lucene match object attached to the given node
     *
     * @param proxy node to check for matches
     * @return the LuceneMatch object attached to the node or null
     */
    static @Nullable LuceneMatch getMatch(NodeProxy proxy) {
        Match match = proxy.getMatches();
        while (match != null) {
            if (match.getIndexId().equals(LuceneIndex.ID)) {
                return (LuceneMatch) match;
            }
            match = match.getNextMatch();
        }
        return null;
    }

    static AtomicValue bytesToAtomic(final BytesRef field, final int type) throws XPathException {
        return switch (type) {
            case Type.BOOLEAN -> FieldValueParser.parseBoolean(field.utf8ToString());
            case Type.TIME -> TimeValue.deserialize(ByteBuffer.wrap(field.bytes));
            case Type.DATE_TIME -> DateTimeValue.deserialize(ByteBuffer.wrap(field.bytes));
            case Type.DATE -> DateValue.deserialize(ByteBuffer.wrap(field.bytes));
            case Type.INTEGER, Type.LONG, Type.UNSIGNED_LONG, Type.INT, Type.UNSIGNED_INT, Type.SHORT, Type.UNSIGNED_SHORT ->
                    IntegerValue.deserialize(ByteBuffer.wrap(field.bytes));
            case Type.DOUBLE -> DoubleValue.deserialize(ByteBuffer.wrap(field.bytes));
            case Type.FLOAT -> FloatValue.deserialize(ByteBuffer.wrap(field.bytes));
            case Type.DECIMAL -> DecimalValue.deserialize(ByteBuffer.wrap(field.bytes));
            default -> new StringValue(field.utf8ToString());
        };
    }

    static AtomicValue stringToAtomic(final int type, final String value) throws XPathException {
        return switch (type) {
            case Type.BOOLEAN -> FieldValueParser.parseBoolean(value);
            case Type.TIME -> new TimeValue(value);
            case Type.DATE_TIME -> new DateTimeValue(value);
            case Type.DATE -> new DateValue(value);
            case Type.INTEGER, Type.LONG, Type.UNSIGNED_LONG, Type.INT, Type.UNSIGNED_INT, Type.SHORT, Type.UNSIGNED_SHORT ->
                    new IntegerValue(value);
            case Type.DOUBLE -> new DoubleValue(value);
            case Type.FLOAT -> new FloatValue(value);
            case Type.DECIMAL -> new DecimalValue(value);
            default -> new StringValue(value);
        };
    }

    static AtomicValue numberToAtomic(final int type, final Number value) throws XPathException {
        switch(type) {
            case Type.TIME:
                final Date time = new Date(value.longValue());
                final GregorianCalendar gregorianCalendar = new GregorianCalendar();
                gregorianCalendar.setTime(time);
                final XMLGregorianCalendar calendar = TimeUtils.getInstance().newXMLGregorianCalendar(gregorianCalendar);
                return new TimeValue(calendar);
            case Type.DATE_TIME:
                throw new XPathException(LuceneModule.EXXQDYFT0004, "Cannot convert numeric field to xs:dateTime");
            case Type.DATE:
                final long dl = value.longValue();
                final int year = (int)(dl >> 16) & 0xFFFF;
                final int month = (int)(dl >> 8) & 0xFF;
                final int day = (int)(dl & 0xFF);
                final DateValue date = new DateValue();
                date.calendar.setYear(year);
                date.calendar.setMonth(month);
                date.calendar.setDay(day);
                return date;
            case Type.INTEGER:
            case Type.LONG:
            case Type.UNSIGNED_LONG:
            case Type.INT:
            case Type.UNSIGNED_INT:
            case Type.SHORT:
            case Type.UNSIGNED_SHORT:
                return new IntegerValue(value.longValue());
            case Type.DOUBLE:
                return new DoubleValue(value.doubleValue());
            case Type.FLOAT:
                return new FloatValue(value.floatValue());
            case Type.DECIMAL:
                return new DecimalValue(value.doubleValue());
            default:
                return new StringValue(value.toString());
        }
    }
}
