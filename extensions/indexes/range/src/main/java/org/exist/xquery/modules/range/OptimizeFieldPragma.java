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

import org.exist.util.XMLString;
import org.exist.Namespaces;
import org.exist.collections.Collection;
import org.exist.dom.QName;
import org.exist.indexing.range.*;
import org.exist.storage.IndexSpec;
import org.exist.storage.NodePath;
import org.exist.xmldb.XmldbURI;
import org.exist.xquery.*;
import org.exist.xquery.value.*;

import org.jspecify.annotations.Nullable;
import java.util.*;

import org.exist.xquery.modules.lucene.Query;

/**
 * A pragma which checks if an XPath expression could be replaced with a range field lookup.
 *
 * @author wolf
 */
public class OptimizeFieldPragma extends AbstractPragma {

    public static final QName OPTIMIZE_RANGE_PRAGMA = new QName("optimize-field", Namespaces.EXIST_NS, "exist");

    private final XQueryContext context;
    private Expression rewritten = null;
    private AnalyzeContextInfo contextInfo;
    private int axis;

    public OptimizeFieldPragma(final Expression expression, final QName qname, final String contents, final XQueryContext context) {
        super(expression, qname, contents);
        this.context = context;
    }

    @Override
    public void analyze(final AnalyzeContextInfo contextInfo) throws XPathException {
        super.analyze(contextInfo);
        this.contextInfo = contextInfo;
    }

    @Override
    public Sequence eval(final Sequence contextSequence, final Item contextItem) throws XPathException {
        if (rewritten != null) {
            rewritten.analyze(contextInfo);
            return rewritten.eval(contextSequence, contextItem);
        }
        return null;
    }

    @Override
    public void before(final XQueryContext context, final Expression expression, final Sequence contextSequence) throws XPathException {
        final LocationStep locationStep = (LocationStep) expression;
        // Don't optimize when inside ft:query: range-only result would ignore Lucene matches.
        // See https://github.com/eXist-db/exist/issues/3114
        if (isInsideFtQuery(locationStep)) {
            return;
        }
        @Nullable final Predicate[] preds = locationStep.getPredicates();
        if (preds != null) {
            final Expression parentExpr = locationStep.getParentExpression();
            if (!(parentExpr instanceof RewritableExpression)) {
                return;
            }

            // get path of path expression before the predicates
            final NodePath contextPath = RangeQueryRewriter.toNodePath(RangeQueryRewriter.getPrecedingSteps(locationStep));

            rewritten = tryRewriteToFields(locationStep, preds, contextPath, contextSequence);
            axis = locationStep.getAxis();
        }
    }

    /**
     * Returns true if the expression is nested inside an ft:query() call.
     * Used to skip range optimization when the path feeds Lucene (#3114).
     *
     * @param expr the expression to check (typically a LocationStep)
     * @return true if an ancestor is {@link org.exist.xquery.modules.lucene.Query}
     */
    private static boolean isInsideFtQuery(final Expression expr) {
        Expression p = expr instanceof LocationStep ls ? ls.getParentExpression() : expr.getParent();
        while (p != null) {
            if (p instanceof Query) {
                return true;
            }
            p = p instanceof LocationStep ls ? ls.getParentExpression() : p.getParent();
        }
        return false;
    }

    private @Nullable Expression tryRewriteToFields(final LocationStep locationStep, final Predicate[] preds, final NodePath contextPath, final Sequence contextSequence) throws XPathException {
        // without context path, we cannot rewrite the entire query
        if (contextPath != null) {
            final List<Predicate> notOptimizable = new ArrayList<>(preds.length);
            final List<RangeIndexConfig> configs = getConfigurations(contextSequence);
            // walk through the predicates attached to the current location step
            // check if expression can be optimized

            final Map<Predicate, List<Expression>> predicateArgs = new IdentityHashMap<>(preds.length);

            for (final Predicate pred : preds) {
                List<Expression> args = null;
                SequenceConstructor arg0 = null;
                SequenceConstructor arg1 = null;

                if (pred.getLength() != 1) {
                    // can only optimize predicates with one expression
                    notOptimizable.add(pred);
                    continue;
                }
                final Expression innerExpr = pred.getExpression(0);
                final List<LocationStep> steps = RangeQueryRewriter.getStepsToOptimize(innerExpr);
                if (steps == null) {
                    notOptimizable.add(pred);
                    continue;
                }
                // compute left hand path
                final NodePath innerPath = RangeQueryRewriter.toNodePath(steps);
                if (innerPath == null) {
                    notOptimizable.add(pred);
                    continue;
                }
                final NodePath path = new NodePath(contextPath);
                path.append(innerPath);

                if (path.length() > 0) {
                    // find all complex range index configurations matching the full path to the predicate expression
                    final List<ComplexRangeIndexConfigElement> rices = findConfigurations(path, configs);

                    // config with most conditions for path comes first
                    rices.sort(ComplexRangeIndexConfigElement.NUM_CONDITIONS_COMPARATOR);

                    if (rices.isEmpty()) {
                        notOptimizable.add(pred);
                        continue;
                    }

                    // found index configuration with sub-fields
                    int predIdx = -1;
                    for (int i = 0; i < preds.length; i++) {
                        if (preds[i] == pred) {
                            predIdx = i;
                            break;
                        }
                    }

                    final Predicate[] precedingPreds = Arrays.copyOf(preds, predIdx);
                    final ArrayList<Predicate> matchedPreds = new ArrayList<>();

                    ComplexRangeIndexConfigElement rice = null;
                    for (final ComplexRangeIndexConfigElement testRice : rices) {

                        if (testRice.getNumberOfConditions() > 0) {
                            // find a config element where the conditions match preceding predicates

                            matchedPreds.clear();

                            for (final Predicate precedingPred : precedingPreds) {

                                if (testRice.findCondition(precedingPred)) {
                                    matchedPreds.add(precedingPred);
                                }

                            }

                            if (matchedPreds.size() == testRice.getNumberOfConditions()) {
                                // all conditions matched
                                rice = testRice;
                                // if any preceding predicates found to be part of a condition for this config
                                // had been matched to another config before, remove them as is is the correct match
                                predicateArgs.keySet().removeAll(matchedPreds);
                                // also do not re-add them after optimizing
                                notOptimizable.removeAll(matchedPreds);

                                break;
                            }

                        } else {
                            // no conditional configs for this node path, take the first one found if any
                            rice = testRice;
                        }
                    }

                    if (rice != null && rice.getNodePath().match(contextPath)) {
                        // check for a matching sub-path and retrieve field information
                        final RangeIndexConfigField field = answeringField(rice, path, innerExpr, contextSequence);
                        // fn:matches has no key to compare with a field, and keeps its own flags and regex syntax
                        @Nullable final Expression keyArg = getKeyArg(innerExpr);
                        if (field != null && keyArg != null) {
                            if (args == null) {
                                // initialize args
                                args = new ArrayList<>(4);
                                arg0 = new SequenceConstructor(context);
                                args.add(arg0);
                                arg1 = new SequenceConstructor(context);
                                args.add(arg1);
                            }
                            // field is added to the sequence in first parameter
                            arg0.add(new LiteralValue(context, new StringValue(field.getName())));
                            // operator
                            arg1.add(new LiteralValue(context, new StringValue(RangeQueryRewriter.getOperator(innerExpr).toString())));
                            // append right hand expression as additional parameter
                            args.add(keyArg);

                            // store the collected arguments with a reference to the predicate
                            // so they can be removed if a better match is found (if the predicate happens to be
                            // one of the conditions for the following predicate
                            predicateArgs.put(pred, args);
                        } else {
                            notOptimizable.add(pred);
                            continue;
                        }
                    } else {
                        notOptimizable.add(pred);
                        continue;
                    }

                } else {
                    notOptimizable.add(pred);
                    continue;
                }
            }

            if (!predicateArgs.isEmpty()) {

                // the entire filter expression can be replaced
                // create range:field-equals function
                final FieldLookup func = new FieldLookup(context, FieldLookup.signatures[0]);
                func.setFallback(locationStep);
                func.setLocation(locationStep.getLine(), locationStep.getColumn());

                if (predicateArgs.size() == 1) {
                    func.setArguments(predicateArgs.entrySet().iterator().next().getValue());
                } else {
                    final List<Expression> mergedArgs = new ArrayList<>(predicateArgs.size() * 4);
                    final SequenceConstructor arg0 = new SequenceConstructor(context);
                    mergedArgs.add(arg0);
                    final SequenceConstructor arg1 = new SequenceConstructor(context);
                    mergedArgs.add(arg1);
                    for (final List<Expression> args : predicateArgs.values()) {
                        arg0.add(args.getFirst());
                        arg1.add(args.get(1));
                        mergedArgs.addAll(args.subList(2, args.size()));
                    }

                    func.setArguments(mergedArgs);
                }

                Expression optimizedExpr = new InternalFunctionCall(func);
                if (!notOptimizable.isEmpty()) {
                    final FilteredExpression filtered = new FilteredExpression(context, optimizedExpr);
                    for (final Predicate pred : notOptimizable) {
                        filtered.addPredicate(pred);
                    }
                    optimizedExpr = filtered;
                }

                return optimizedExpr;
            }
        }
        return null;
    }

    /**
     * The field of a configuration that matches a predicate's path and can answer its comparison. Of several that
     * match, one that compares the text as the comparison does without an index comes first, then one whose
     * configuration changes the comparison ({@code case="no"}, whitespace treatment, a converter); within each, the
     * order of the configuration decides.
     *
     * @param config the configuration matching the context path
     * @param path the predicate's path
     * @param expression the predicate's expression
     * @param contextSequence the context, to evaluate a collation argument against
     * @return the field, or null if no field matches or none of those that match can answer
     */
    private @Nullable RangeIndexConfigField answeringField(final ComplexRangeIndexConfigElement config,
            final NodePath path, final Expression expression, final Sequence contextSequence) {
        final List<RangeIndexConfigField> matching = new ArrayList<>(config.getFields(path));
        // stable: fields that compare alike keep the order of the configuration
        matching.sort(Comparator.comparing(OptimizeFieldPragma::changesComparison));
        // a field passed over is only worth reporting if no other answers
        final List<Runnable> declined = new ArrayList<>();
        for (final RangeIndexConfigField field : matching) {
            final RangeIndexConfigField answering = answeringOrNull(config, field, expression, contextSequence, declined);
            if (answering != null) {
                return answering;
            }
        }
        declined.forEach(Runnable::run);
        return null;
    }

    /**
     * Whether the field compares something other than the text of a node, as it is or as XPath casts it to the type of
     * the field.
     */
    private static boolean changesComparison(final RangeIndexConfigField field) {
        return field.getTypeConverter() != null || Type.subTypeOf(field.getType(), Type.STRING)
                && (!field.isCaseSensitive() || field.whitespaceTreatment() != XMLString.SUPPRESS_NONE);
    }

    /**
     * The field itself if it can answer the comparison, or null if it cannot. A field compares in the
     * collation of its configuration (one analyzer serves them all), by codepoint if it has none, or case-insensitively
     * with {@code case="no"}, and through the configuration's filters if it has any; a comparison naming another
     * collation is left to a lookup, which evaluates it as written.
     */
    private @Nullable RangeIndexConfigField answeringOrNull(final ComplexRangeIndexConfigElement config,
            final RangeIndexConfigField field, final Expression expression, final Sequence contextSequence,
            final List<Runnable> declined) {
        if (!keyTypeAgrees(field, expression, contextSequence)) {
            declined.add(() -> IndexKeyTyping.reportDeclined(expression, "Range index field " + field.getName()));
            return null;
        }
        final GeneralComparison comparison = IndexCollation.namingCollation(expression);
        if (comparison == null || IndexCollation.answers(comparison, contextSequence, config.getCollator(),
                field.isCaseSensitive(), config.hasFilters(), RangeQueryRewriter.getOperator(expression))) {
            return field;
        }
        declined.add(() -> IndexCollation.reportDeclined(expression, "Range index field " + field.getName()));
        return null;
    }

    /**
     * Whether a field compares in the type the comparison compares in, for the keys it has now. The field's lookup
     * evaluates its key the same way, against the whole context.
     *
     * @param field the field that matches the predicate's path
     * @param expression the predicate's expression
     * @param contextSequence the context, to evaluate the key against
     * @return true if the field may answer the comparison
     */
    private boolean keyTypeAgrees(final RangeIndexConfigField field, final Expression expression,
            final Sequence contextSequence) {
        final GeneralComparison comparison = RangeQueryRewriter.comparisonOf(expression);
        if (comparison == null) {
            return true;
        }
        try {
            return IndexKeyTyping.answers(comparison.indexKeyKind(), field.getType(),
                    Atomize.atomize(comparison.getRight().eval(contextSequence, null)));
        } catch (final XPathException e) {
            // the comparison reports the error when it is evaluated; the index is no reason to say so here
            return false;
        }
    }

    private @Nullable Expression getKeyArg(final Expression expression) {
        if (expression instanceof GeneralComparison comparison) {
            return comparison.getRight();
        } else if (expression instanceof InternalFunctionCall fcall) {
            final Function function = fcall.getFunction();
            if (function instanceof Lookup) {
                return function.getArgument(1);
            }
        }
        return null;
    }

    /**
     * Find all complex configurations matching the path
     */
    private List<ComplexRangeIndexConfigElement> findConfigurations(final NodePath path, final List<RangeIndexConfig> configs) {
        final List<ComplexRangeIndexConfigElement> rices = new ArrayList<>();
        for (final RangeIndexConfig config : configs) {
            final List<ComplexRangeIndexConfigElement> foundRices = config.findAll(path);
            if (rices.addAll(foundRices)) {
                break;
            }
        }
        return rices;
    }

    private List<RangeIndexConfig> getConfigurations(final Sequence contextSequence) {
        final List<RangeIndexConfig> configs = new ArrayList<>();
        for (final Iterator<Collection> i = contextSequence.getCollectionIterator(); i.hasNext(); ) {
            final Collection collection = i.next();
            if (collection.getURI().startsWith(XmldbURI.SYSTEM_COLLECTION_URI)) {
                continue;
            }
            final IndexSpec idxConf = collection.getIndexConfiguration(context.getBroker());
            if (idxConf != null) {
                final RangeIndexConfig config = (RangeIndexConfig) idxConf.getCustomIndexSpec(RangeIndex.ID);
                if (config != null) {
                    configs.add(config);
                }
            }
        }
        return configs;
    }
}
