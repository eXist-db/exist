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
package org.exist.xquery.modules.range;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.collections.Collection;
import org.exist.dom.persistent.DocumentSet;
import org.exist.dom.persistent.NodeProxy;
import org.exist.dom.persistent.NodeSet;
import org.exist.dom.QName;
import org.exist.dom.persistent.VirtualNodeSet;
import org.exist.indexing.range.RangeIndex;
import org.exist.indexing.range.RangeIndexConfig;
import org.exist.indexing.range.XPathToLuceneRegexTranslator;
import org.exist.indexing.range.RangeIndexConfigElement;
import org.exist.indexing.range.RangeIndexWorker;
import org.exist.storage.ElementValue;
import org.exist.storage.IndexSpec;
import org.exist.storage.NodePath;
import org.exist.xmldb.XmldbURI;
import org.exist.xquery.*;
import org.exist.xquery.value.*;

import org.apache.lucene.util.automaton.RegExp;

import org.jspecify.annotations.Nullable;
import java.io.IOException;
import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Optional;

public class Lookup extends Function implements Optimizable, IndexUseReporter {

    /** Whether the step whose predicate holds the call selects at or below its input, see {@link #analyze}. */
    private boolean stepSelectsDownwards = true;

    private static final Logger LOG = LogManager.getLogger(Lookup.class);

    private final static SequenceType[] PARAMETER_TYPE = new SequenceType[] {
            new FunctionParameterSequenceType("nodes", Type.NODE, Cardinality.ZERO_OR_MORE,
                    "The node set to search using a range index which is defined on those nodes"),
            new FunctionParameterSequenceType("key", Type.ANY_ATOMIC_TYPE, Cardinality.ZERO_OR_MORE,
                    "The key to look up.")
    };

    private final static String DESCRIPTION = "Search for nodes matching the given keys in the range " +
        "index. Normally this function will be called by the query optimizer.";

    public final static FunctionSignature[] signatures = {
        new FunctionSignature(
            new QName("eq", RangeIndexModule.NAMESPACE_URI, RangeIndexModule.PREFIX),
                DESCRIPTION,
                PARAMETER_TYPE,
                new FunctionReturnSequenceType(Type.NODE, Cardinality.ZERO_OR_MORE,
                    "all nodes from the input node set whose node value is equal to the key.")
        ),
        new FunctionSignature(
            new QName("gt", RangeIndexModule.NAMESPACE_URI, RangeIndexModule.PREFIX),
                DESCRIPTION,
            PARAMETER_TYPE,
            new FunctionReturnSequenceType(Type.NODE, Cardinality.ZERO_OR_MORE,
                "all nodes from the input node set whose node value is equal to the key.")
        ),
        new FunctionSignature(
            new QName("lt", RangeIndexModule.NAMESPACE_URI, RangeIndexModule.PREFIX),
                DESCRIPTION,
            PARAMETER_TYPE,
            new FunctionReturnSequenceType(Type.NODE, Cardinality.ZERO_OR_MORE,
                    "all nodes from the input node set whose node value is equal to the key.")
        ),
        new FunctionSignature(
            new QName("le", RangeIndexModule.NAMESPACE_URI, RangeIndexModule.PREFIX),
            DESCRIPTION,
            PARAMETER_TYPE,
            new FunctionReturnSequenceType(Type.NODE, Cardinality.ZERO_OR_MORE,
                    "all nodes from the input node set whose node value is equal to the key.")
        ),
        new FunctionSignature(
            new QName("ge", RangeIndexModule.NAMESPACE_URI, RangeIndexModule.PREFIX),
            DESCRIPTION,
            PARAMETER_TYPE,
            new FunctionReturnSequenceType(Type.NODE, Cardinality.ZERO_OR_MORE,
                    "all nodes from the input node set whose node value is equal to the key.")
        ),
        new FunctionSignature(
            new QName("ne", RangeIndexModule.NAMESPACE_URI, RangeIndexModule.PREFIX),
            DESCRIPTION,
            PARAMETER_TYPE,
            new FunctionReturnSequenceType(Type.NODE, Cardinality.ZERO_OR_MORE,
                    "all nodes from the input node set whose node value is not equal to the key.")
        ),
        new FunctionSignature(
            new QName("starts-with", RangeIndexModule.NAMESPACE_URI, RangeIndexModule.PREFIX),
            DESCRIPTION,
            PARAMETER_TYPE,
            new FunctionReturnSequenceType(Type.NODE, Cardinality.ZERO_OR_MORE,
                    "all nodes from the input node set whose node value is equal to the key.")
        ),
        new FunctionSignature(
            new QName("ends-with", RangeIndexModule.NAMESPACE_URI, RangeIndexModule.PREFIX),
            DESCRIPTION,
            PARAMETER_TYPE,
            new FunctionReturnSequenceType(Type.NODE, Cardinality.ZERO_OR_MORE,
                    "all nodes from the input node set whose node value is equal to the key.")
        ),
        new FunctionSignature(
            new QName("contains", RangeIndexModule.NAMESPACE_URI, RangeIndexModule.PREFIX),
            DESCRIPTION,
            PARAMETER_TYPE,
            new FunctionReturnSequenceType(Type.NODE, Cardinality.ZERO_OR_MORE,
                "all nodes from the input node set whose node value is equal to the key.")
        ),
        new FunctionSignature(
            new QName("matches", RangeIndexModule.NAMESPACE_URI, RangeIndexModule.PREFIX),
            DESCRIPTION,
            new SequenceType[] {
                new FunctionParameterSequenceType("nodes", Type.NODE, Cardinality.ZERO_OR_MORE,
                    "The node set to search using a range index which is defined on those nodes"),
                new FunctionParameterSequenceType("regex", Type.STRING, Cardinality.ZERO_OR_MORE,
                    "The regular expression.")
            },
            new FunctionReturnSequenceType(Type.NODE, Cardinality.ZERO_OR_MORE,
                "all nodes from the input node set whose node value matches the regular expression. Regular expression " +
                "syntax is limited to what Lucene supports. See http://lucene.apache.org/core/4_5_1/core/org/apache/lucene/util/automaton/RegExp.html")
        )
    };

    public static @Nullable Lookup create(final XQueryContext context, final RangeIndex.Operator operator, final NodePath contextPath) {
        for (final FunctionSignature sig : signatures) {
            if (sig.getName().getLocalPart().equals(operator.toString())) {
                return new Lookup(context, sig, contextPath);
            }
        }
        return null;
    }

    @Nullable private LocationStep contextStep = null;
    @Nullable private QName contextQName = null;
    private int axis = Constants.UNKNOWN_AXIS;
    @Nullable private NodeSet preselectResult = null;
    private boolean canOptimize = false;
    private boolean optimizeSelf = false;
    private boolean optimizeChild = false;
    private boolean usesCollation = false;
    @Nullable private Expression fallback = null;
    @Nullable private NodePath contextPath;

    /**
     * Constructor called via reflection from {@link Function#createFunction(XQueryContext, XQueryAST, Module, FunctionDef)}.
     *
     * @param context The XQuery Context.
     * @param signature The signature of the Lookup function.
     */
    @SuppressWarnings("unused")
    public Lookup(final XQueryContext context, final FunctionSignature signature) {
        this(context, signature, null);
    }

    /**
     * Constructor called via {@link #create(XQueryContext, RangeIndex.Operator, NodePath)}.
     *
     * @param context The XQuery Context.
     * @param signature The signature of the Lookup function.
     * @param contextPath the node path of the optimization.
     */
    private Lookup(final XQueryContext context, final FunctionSignature signature, @Nullable final NodePath contextPath) {
        super(context, signature);
        this.contextPath = contextPath;
    }

    /**
     * Get the node path of the optimization.
     *
     * @return the node path of the optimization, or null if unknown.
     */
    public @Nullable NodePath getContextPath() {
        return contextPath;
    }

    /**
     * Set the node path of the optimization.
     *
     * @param contextPath the node path of the optimization, or null if unknown.
     */
    public void setContextPath(@Nullable final NodePath contextPath) {
        this.contextPath = contextPath;
    }

    public void setFallback(@Nullable Expression expression, final int optimizeAxis) {
        if (expression instanceof final InternalFunctionCall fcall) {
            expression = fcall.getFunction();
        }
        this.fallback = expression;
        // we need to know the axis at this point. the optimizer will call
        // getOptimizeAxis before analyze
        this.axis = optimizeAxis;
    }

    public @Nullable Expression getFallback() {
        return fallback;
    }

    public void setArguments(List<Expression> arguments) throws XPathException {
        steps.clear();
        Expression path = arguments.getFirst();
        steps.add(path);

        Expression arg = arguments.get(1).simplify();
        arg = new DynamicCardinalityCheck(context, Cardinality.ZERO_OR_MORE, arg,
                new org.exist.xquery.util.Error(org.exist.xquery.util.Error.FUNC_PARAM_CARDINALITY, "2", getSignature()));
        steps.add(arg);
        if (arguments.size() > 2) {
            steps.add(arguments.get(2));
        }
    }

    @Override
    public void analyze(AnalyzeContextInfo contextInfo) throws XPathException {
        super.analyze(new AnalyzeContextInfo(contextInfo));

        stepSelectsDownwards = !(contextInfo.getContextStep() instanceof final LocationStep outerStep
                && isUpwardsOrSideways(outerStep.getAxis()));

        List<LocationStep> steps = BasicExpressionVisitor.findLocationSteps(getArgument(0));
        if (!steps.isEmpty()) {
            final LocationStep firstStep = steps.getFirst();
            final LocationStep lastStep = steps.getLast();
            if (firstStep != null && steps.size() == 1 && firstStep.getAxis() == Constants.SELF_AXIS) {
                final Expression outerExpr = contextInfo.getContextStep();
                if (outerExpr instanceof LocationStep outerStep) {
                    final NodeTest test = outerStep.getTest();
                    if (test.getName() == null) {
                        contextQName = new QName(null, null, null);
                    } else if (test.isWildcardTest()) {
                        contextQName = test.getName();
                    } else {
                        contextQName = new QName(test.getName());
                    }
                    if (outerStep.getAxis() == Constants.ATTRIBUTE_AXIS || outerStep.getAxis() == Constants.DESCENDANT_ATTRIBUTE_AXIS) {
                        contextQName = new QName(contextQName.getLocalPart(), contextQName.getNamespaceURI(), contextQName.getPrefix(), ElementValue.ATTRIBUTE);
                    }
                    contextStep = firstStep;
                    axis = outerStep.getAxis();
                    optimizeSelf = true;
                }
            } else if (lastStep != null && firstStep != null) {
                final NodeTest test = lastStep.getTest();
                if(test.getName() == null) {
                    contextQName = new QName(null, null, null);
                } else if(test.isWildcardTest()) {
                    contextQName = test.getName();
                } else {
                    contextQName = new QName(test.getName());
                }
                if (lastStep.getAxis() == Constants.ATTRIBUTE_AXIS || lastStep.getAxis() == Constants.DESCENDANT_ATTRIBUTE_AXIS) {
                    contextQName = new QName(contextQName.getLocalPart(), contextQName.getNamespaceURI(), contextQName.getPrefix(), ElementValue.ATTRIBUTE);
                }
                axis = firstStep.getAxis();
                optimizeChild = steps.size() == 1 &&
                        (axis == Constants.CHILD_AXIS || axis == Constants.ATTRIBUTE_AXIS);
                contextStep = lastStep;
            }
        }
        if (fallback != null) {
            final AnalyzeContextInfo newContextInfo = new AnalyzeContextInfo(contextInfo);
            newContextInfo.setStaticType(Type.NODE);
            fallback.analyze(newContextInfo);
        }
    }

    @Override
    public NodeSet preSelect(Sequence contextSequence, boolean useContext) throws XPathException {
        if (!canOptimize) {
            return ((Optimizable)fallback).preSelect(contextSequence, useContext);
        }
        if (contextSequence != null && !contextSequence.isPersistentSet())
            // in-memory docs won't have an index
            return NodeSet.EMPTY_SET;

        // throw an exception if substring match operation is applied to collated index
        final RangeIndex.Operator operator = getOperator();
        if (usesCollation && !operator.supportsCollation()) {
            throw new XPathException(this, RangeIndexModule.EXXQDYFT0001, "Index defines a collation which cannot be " +
                    "used with the '" + operator + "' operation.");
        }

        long start = System.currentTimeMillis();

        // the expression can be called multiple times, so we need to clear the previous preselectResult
        preselectResult = null;

        RangeIndexWorker index = (RangeIndexWorker) context.getBroker().getIndexController().getWorkerByIndexId(RangeIndex.ID);

        DocumentSet docs = contextSequence.getDocumentSet();
        AtomicValue[] keys = getKeys(contextSequence);
        if (keys.length == 0) {
            return NodeSet.EMPTY_SET;
        }

        if (requiresFallback(operator, keys, contextSequence)) {
            return ((Optimizable) fallback).preSelect(contextSequence, useContext);
        }

        final int matchFlags = getMatchFlags(contextSequence);

        List<QName> qnames = null;
        if (contextQName != null) {
            qnames = new ArrayList<>(1);
            qnames.add(contextQName);
        }

        try {
            preselectResult = index.query(getExpressionId(), docs, contextSequence.toNodeSet(), qnames, keys, operator, NodeSet.DESCENDANT, matchFlags, isRewrittenMatches());
        } catch (XPathException | IOException e) {
            throw new XPathException(this, "Error while querying full text index: " + e.getMessage(), e);
        }
        //LOG.info("preselect for " + Arrays.toString(keys) + " on " + contextSequence.getItemCount() + "returned " + preselectResult.getItemCount() +
        //        " and took " + (System.currentTimeMillis() - start));
        if( context.getProfiler().traceFunctions() ) {
            context.getProfiler().traceIndexUsage( context, "new-range", this, PerformanceStats.IndexOptimizationLevel.OPTIMIZED, System.currentTimeMillis() - start );
        }
        if (preselectResult == null) {
            preselectResult = NodeSet.EMPTY_SET;
        }
        return preselectResult;
    }

    private RangeIndex.Operator getOperator() {
        final String calledAs = getSignature().getName().getLocalPart();
        return RangeIndexModule.OPERATOR_MAP.get(calledAs);
    }

    private int getMatchFlags(Sequence contextSequence) throws XPathException {
        return getFlags(contextSequence).contains("i") ? RegExp.ASCII_CASE_INSENSITIVE : 0;
    }

    private String getFlags(final Sequence contextSequence) throws XPathException {
        if (getArgumentCount() < 3 || !isCalledAs("matches")) {
            return "";
        }
        return getArgument(2).eval(contextSequence, null).getStringValue();
    }

    /**
     * @return true if this lookup is an fn:matches call the optimizer rewrote, whose pattern is in XPath's syntax and
     *     which falls back to fn:matches; a range:matches call has no fallback, and its pattern is in Lucene's syntax
     */
    private boolean isRewrittenMatches() {
        return fallback != null;
    }

    /**
     * Decide if this lookup should delegate to the non-index fallback expression instead of using the range index.
     * Used for {@link RangeIndex.Operator#MATCH} when the fn:matches pattern cannot be translated to a Lucene regexp.
     */
    private boolean requiresFallback(final RangeIndex.Operator operator, final AtomicValue[] keys, final Sequence contextSequence) throws XPathException {
        if (operator == RangeIndex.Operator.MATCH && fallback != null && keys.length > 0) {
            final String pattern = keys[0].getStringValue();
            // The flags decide it too: under the i flag, XPath's and Lucene's case variants differ, and the index has
            // no equivalent of the s, m, x and q flags
            final String flags = getFlags(contextSequence);
            if (!flags.chars().allMatch(c -> c == 'i')
                    || !XPathToLuceneRegexTranslator.isServable(pattern, getMatchFlags(contextSequence))) {
                if (LOG.isTraceEnabled()) {
                    LOG.trace("fn:matches pattern '{}' not translatable to Lucene; using fallback", pattern);
                }
                return true;
            }
        }
        return false;
    }

    private AtomicValue[] getKeys(Sequence contextSequence) throws XPathException {
        RangeIndexConfigElement config = findConfiguration(contextSequence);
        int targetType = config != null ? config.getType() : Type.ITEM;
        Sequence keySeq = Atomize.atomize(getArgument(1).eval(contextSequence, null));
        AtomicValue[] keys = new AtomicValue[keySeq.getItemCount()];
        for (int i = 0; i < keys.length; i++) {
            if (targetType == Type.ITEM) {
                keys[i] = (AtomicValue) keySeq.itemAt(i);
            } else {
                keys[i] = keySeq.itemAt(i).convertTo(targetType);
            }
        }
        return keys;
    }

    /** Whether there is a pre-selection that the step may be given, see {@link LocationStep#mayTakePreloadedData}. */
    private boolean hasUsablePreselection() {
        return preselectResult != null && LocationStep.mayTakePreloadedData(contextStep);
    }

    @Override
    public Sequence eval(Sequence contextSequence, Item contextItem) throws XPathException {
        if (!canOptimize && fallback != null) {
            return fallback.eval(contextSequence, contextItem);
        }
        final Sequence effectiveContextSequence = contextItem != null ? contextItem.toSequence() : contextSequence;

        if (effectiveContextSequence != null && !effectiveContextSequence.isPersistentSet()) {
            // in-memory docs won't have an index
            if (fallback == null) {
                return Sequence.EMPTY_SEQUENCE;
            } else {
                return fallback.eval(effectiveContextSequence, contextItem);
            }
        }
        NodeSet result;
        if (!hasUsablePreselection()) {
            long start = System.currentTimeMillis();
            Sequence input = getArgument(0).eval(effectiveContextSequence, null);
            if (!(input instanceof VirtualNodeSet) && input.isEmpty())
                result = NodeSet.EMPTY_SET;
            else {
                RangeIndexWorker index = (RangeIndexWorker) context.getBroker().getIndexController().getWorkerByIndexId(RangeIndex.ID);
                AtomicValue[] keys = getKeys(effectiveContextSequence);
                if (keys.length == 0) {
                    return NodeSet.EMPTY_SET;
                }
                final RangeIndex.Operator operator = getOperator();
                if (requiresFallback(operator, keys, effectiveContextSequence)) {
                    return ((Optimizable) fallback).preSelect(input.toNodeSet(), true);
                }
                List<QName> qnames = null;
                if (contextQName != null) {
                    qnames = new ArrayList<>(1);
                    qnames.add(contextQName);
                }

                // throw an exception if substring match operation is applied to collated index
                if (usesCollation && !operator.supportsCollation()) {
                    throw new XPathException(this, RangeIndexModule.EXXQDYFT0001, "Index defines a collation which cannot be " +
                            "used with the '" + operator + "' operation.");
                }

                final int matchFlags = getMatchFlags(effectiveContextSequence);
                try {
                    NodeSet inNodes = input.toNodeSet();
                    DocumentSet docs = inNodes.getDocumentSet();
                    result = index.query(getExpressionId(), docs, inNodes, qnames, keys, operator, RangeIndexWorker.SELF, matchFlags, isRewrittenMatches());
                } catch (IOException e) {
                    throw new XPathException(this, e.getMessage());
                }
            }
            if( context.getProfiler().traceFunctions() ) {
                context.getProfiler().traceIndexUsage( context, "new-range", this, PerformanceStats.IndexOptimizationLevel.BASIC, System.currentTimeMillis() - start );
            }
//            LOG.info("eval plain took " + (System.currentTimeMillis() - start));
        } else {
            contextStep.setPreloadedData(preselectResult.getDocumentSet(), preselectResult);
            // Use effectiveContextSequence instead of contextSequence here. With contextSequence
            // (the full preloaded set), a lookup inside a predicate would "see" the entire nodeSet
            // for each iteration in a query like //x[@indexed-attribute = $v] and return duplicate
            // hits.
            result = getArgument(0).eval(effectiveContextSequence, contextItem).toNodeSet();
        }
        return result;
    }

    @Override
    public void resetState(boolean postOptimization) {
        super.resetState(postOptimization);
        if (fallback != null) {
            fallback.resetState(postOptimization);
        }
        if (!postOptimization) {
            preselectResult = null;
            canOptimize = false;
        }
    }

    @Override
    public Sequence canOptimizeSequence(final Sequence contextSequence) {
        if (!hasContextName() || !stepSelectsDownwards) {
            return Sequence.EMPTY_SEQUENCE;
        }

        ValueSequence optimizables = null;

        final NodePath path = contextPath != null ? contextPath : new NodePath(contextQName);

        // the configuration depends only on the collection: resolve it once per collection, not once per item
        final Map<Collection, Optional<RangeIndexConfigElement>> configs = new IdentityHashMap<>();
        int usesCollationCount = 0;
        for (int i = 0; i < contextSequence.getItemCount(); i++) {
            final Item item = contextSequence.itemAt(i);
            Collection collection = null;
            if (Type.subTypeOf(item.getType(), Type.NODE)) {
                final NodeValue node = (NodeValue) item;
                if (node.getImplementationType() == NodeValue.PERSISTENT_NODE) {
                    final NodeProxy nodeProxy = (NodeProxy) node;
                    collection = nodeProxy.getOwnerDocument().getCollection();
                }
            }

            if (collection == null) {
                continue;
            }

            final Optional<RangeIndexConfigElement> rice = configs.computeIfAbsent(collection,
                    c -> Optional.ofNullable(findConfiguration(c, path)));
            if (rice.isPresent()) {
                if (optimizables == null) {
                    optimizables = new ValueSequence(contextSequence.getItemCount());
                }
                optimizables.add(item);
                usesCollationCount += rice.get().usesCollation() ? 1 : 0;
            }
        }

        canOptimize = optimizables != null && optimizables.getItemCount() == contextSequence.getItemCount()
                && collationsAgree(contextSequence, configs.values())
                && keyTypesAgree(contextSequence, configs.values());
        usesCollation = usesCollationCount == contextSequence.getItemCount();

        if (canOptimize && isRewrittenMatches() && getOperator() == RangeIndex.Operator.MATCH) {
            // a pattern or flag the index cannot serve is decided here, not after the index was chosen: the fallback
            // then evaluates as written, or through a legacy index if the collection has one
            try {
                final AtomicValue[] keys = getKeys(contextSequence);
                if (keys.length > 0 && requiresFallback(RangeIndex.Operator.MATCH, keys, contextSequence)) {
                    canOptimize = false;
                }
            } catch (final XPathException e) {
                canOptimize = false;
            }
        }

        if (!canOptimize && fallback instanceof final Optimizable optimizableFallback) {
            return optimizableFallback.canOptimizeSequence(contextSequence);
        }

        return optimizables != null ? optimizables : Sequence.EMPTY_SEQUENCE;
    }

    /**
     * Whether every index found can answer in the collation the query names for the comparison this lookup replaced.
     * Only a named collation counts (see {@link GeneralComparison#hasExplicitCollation()}): without one, the index
     * compares with its own configuration, by design.
     *
     * @param contextSequence the context, to evaluate a collation argument against
     * @param configs the index configurations found for the context's collections
     * @return true if the index may answer the comparison
     */
    private boolean collationsAgree(final Sequence contextSequence,
            final Iterable<Optional<RangeIndexConfigElement>> configs) {
        final GeneralComparison comparison = fallback == null ? null : IndexCollation.namingCollation(fallback);
        if (comparison == null) {
            return true;
        }
        for (final Optional<RangeIndexConfigElement> config : configs) {
            if (config.isPresent() && !IndexCollation.answers(comparison, contextSequence, config.get().getCollator(),
                    config.get().isCaseSensitive(null), config.get().hasFilters(), getOperator())) {
                IndexCollation.reportDeclined(this, "New range index");
                return false;
            }
        }
        return true;
    }

    /**
     * Whether every index found compares in the type the comparison this lookup replaced compares in, for the keys it
     * has now. An explicit {@code range:} function has no such comparison: it types its key by the index, by design.
     *
     * @param contextSequence the context, to evaluate the keys against
     * @param configs the index configurations found for the context's collections
     * @return true if the index may answer the comparison
     */
    private boolean keyTypesAgree(final Sequence contextSequence,
            final Iterable<Optional<RangeIndexConfigElement>> configs) {
        final IndexKeyTyping.Kind kind = fallback instanceof final GeneralComparison comparison
                ? comparison.indexKeyKind() : null;
        if (kind == null) {
            return true;
        }
        final Sequence keys;
        try {
            keys = Atomize.atomize(getArgument(1).eval(contextSequence, null));
        } catch (final XPathException e) {
            // the comparison reports the error when it is evaluated; the index is no reason to say so here
            return false;
        }
        for (final Optional<RangeIndexConfigElement> config : configs) {
            if (config.isPresent() && !IndexKeyTyping.answers(kind, config.get().getType(), keys)) {
                IndexKeyTyping.reportDeclined(this, "New range index");
                return false;
            }
        }
        return true;
    }

    /** Pre-selecting finds hits below the step's input, which the nodes of these axes are not. */
    private static boolean isUpwardsOrSideways(final int axis) {
        return axis == Constants.PARENT_AXIS || axis == Constants.ANCESTOR_AXIS || axis == Constants.ANCESTOR_SELF_AXIS
                || axis == Constants.FOLLOWING_SIBLING_AXIS || axis == Constants.PRECEDING_SIBLING_AXIS
                || axis == Constants.FOLLOWING_AXIS || axis == Constants.PRECEDING_AXIS;
    }

    /**
     * A step without a name test searches all the indexes, through a {@link QName} with no local part. It has no single
     * configuration to look up, so it is not pre-selected and its keys are not converted to an index's type.
     */
    private boolean hasContextName() {
        return contextQName != null && contextQName.getLocalPart() != null && !QName.WILDCARD.equals(contextQName.getLocalPart());
    }

    private RangeIndexConfigElement findConfiguration(Sequence contextSequence) {
        NodePath path = contextPath;
        if (path == null) {
            if (!hasContextName()) {
                return null;
            }
            path = new NodePath(contextQName);
        }
        for (final Iterator<Collection> i = contextSequence.getCollectionIterator(); i.hasNext(); ) {
            final RangeIndexConfigElement rice = findConfiguration(i.next(), path);
            if (rice != null) {
                return rice;
            }
        }
        return null;
    }

    /**
     * Find the simple range index configuration that applies to the path in a collection.
     *
     * @param collection the collection
     * @param path the path of the compared node
     * @return the configuration, or null if the collection is a system collection or has no simple range index on the path
     */
    private @Nullable RangeIndexConfigElement findConfiguration(final Collection collection, final NodePath path) {
        if (collection.getURI().startsWith(XmldbURI.SYSTEM_COLLECTION_URI)) {
            return null;
        }
        final IndexSpec idxConf = collection.getIndexConfiguration(context.getBroker());
        if (idxConf == null) {
            return null;
        }
        final RangeIndexConfig config = (RangeIndexConfig) idxConf.getCustomIndexSpec(RangeIndex.ID);
        if (config == null) {
            return null;
        }
        // find returns only a simple configuration: a complex one indexes its fields, which Lookup doesn't query
        return config.find(path);
    }

    @Override
    public boolean optimizeOnSelf() {
        return optimizeSelf;
    }

    @Override
    public boolean optimizeOnChild() {
        return optimizeChild;
    }

    @Override
    public int getOptimizeAxis() {
        return axis;
    }

    @Override
    public int getDependencies() {
        final Expression stringArg = getArgument(0);
        // a key that reads the focus has a value for each item
        if (!Dependency.dependsOn(stringArg, Dependency.CONTEXT_ITEM) && !keyReadsFocus()) {
            return Dependency.CONTEXT_SET | focusDependencies();
        } else {
            return Dependency.CONTEXT_SET | Dependency.CONTEXT_ITEM | focusDependencies();
        }
    }

    public int returnsType() {
        return Type.NODE;
    }

    @Override
    public boolean hasUsedIndex() {
        return true; // Lookup is only used when range index optimization was applied
    }

    @Override
    public void clearPreSelection() {
        preselectResult = null;
        LocationStep.forgetPreloadedData(contextStep);
        if (fallback instanceof final Optimizable optimizableFallback) {
            optimizableFallback.clearPreSelection();
        }
    }
}
