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
package org.exist.xquery.functions.fn;

import org.exist.dom.persistent.NodeSet;
import org.exist.dom.persistent.NodeSetHelper;
import org.exist.dom.QName;
import org.exist.xquery.AnalyzeContextInfo;
import org.exist.xquery.Cardinality;
import org.exist.xquery.Constants;
import org.exist.xquery.ContextOrigin;
import org.exist.xquery.Dependency;
import org.exist.xquery.DynamicCardinalityCheck;
import org.exist.xquery.Expression;
import org.exist.xquery.LocationStep;
import org.exist.xquery.Function;
import org.exist.xquery.FunctionSignature;
import org.exist.xquery.Profiler;
import org.exist.xquery.XPathException;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.value.BooleanValue;
import org.exist.xquery.value.FunctionParameterSequenceType;
import org.exist.xquery.value.FunctionReturnSequenceType;
import org.exist.xquery.value.Item;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.SequenceType;
import org.exist.xquery.value.Type;

public class FunNot extends Function {

	public final static FunctionSignature signature =
		new FunctionSignature(
			new QName("not", Function.BUILTIN_FUNCTION_NS),
			"""
             Returns true if the effective boolean \
            value is false, and false if the effective boolean value is true.\s
            
             $arg is reduced to an effective boolean value by applying \
            the fn:boolean() function.""",
			new SequenceType[] {
				 new FunctionParameterSequenceType("arg", Type.ITEM, Cardinality.ZERO_OR_MORE, "The input items")},
			new FunctionReturnSequenceType(Type.BOOLEAN, Cardinality.EXACTLY_ONE, "the negated effective boolean value (ebv) of $arg"));

	private boolean inWhereClause = false;
	
	public FunNot(XQueryContext context) {
		super(context, signature);
	}

	/* (non-Javadoc)
     * @see org.exist.xquery.Function#analyze(org.exist.xquery.Expression, int)
     */
    public void analyze(AnalyzeContextInfo contextInfo) throws XPathException {
        super.analyze(contextInfo);
        inWhereClause = (contextInfo.getFlags() & IN_WHERE_CLAUSE) != 0;
    }
    
	public int returnsType() {
		//TODO: test for possible performance lost
		//return Type.BOOLEAN;
		return Type.subTypeOf(getArgument(0).returnsType(), Type.NODE) && !isNotFromContext(getArgument(0))
			? Type.NODE
			: Type.BOOLEAN;
	}

	/**
	 * In a predicate, only nodes found from the context can be subtracted from it. In a where clause the context is what
	 * the variables are bound to.
	 */
	private boolean isNotFromContext(final Expression arg) {
		return inPredicate && !inWhereClause && arg.contextOrigin() != ContextOrigin.CONTEXT;
	}

	/* (non-Javadoc)
	 * @see org.exist.xquery.functions.Function#getDependencies()
	 */
	public int getDependencies() {
		final Expression arg = getArgument(0);
		int deps = Dependency.CONTEXT_SET | arg.getDependencies();
		// When the argument is the context item expression "." used inside a
		// predicate on an atomic sequence (e.g., (0, 1, 2)[not(.)]), Predicate
		// must iterate per-item. LocationStep.getDependencies() does not report
		// CONTEXT_ITEM inside predicates (for the set-difference optimization),
		// so we add it here to ensure correct per-item evaluation (GitHub #2308).
		if (inPredicate) {
			// Unwrap DynamicCardinalityCheck and similar wrappers to find the
			// underlying LocationStep, since fn:not()'s argument signature
			// accepts zero-or-more items which triggers cardinality wrapping.
			Expression unwrapped = arg;
			while (unwrapped instanceof DynamicCardinalityCheck) {
				unwrapped = ((DynamicCardinalityCheck) unwrapped).getExpression();
			}
			if (unwrapped instanceof LocationStep step
					&& step.getAxis() == Constants.SELF_AXIS
					&& step.getTest().getType() == Type.NODE) {
				deps = deps | Dependency.CONTEXT_ITEM;
			}
		}
		return deps;
	}
	
    @Override
    public Sequence eval(final Sequence contextSequence, final Item contextItem) throws XPathException {
        if (context.getProfiler().isEnabled()) {
            startProfiling(contextSequence, contextItem);
        }

        final Sequence input = (contextItem == null) ? contextSequence : contextItem.toSequence();
        final Expression arg = getArgument(0);
        // case 2: simply invert the boolean value
        if (!Type.subTypeOf(arg.returnsType(), Type.NODE)
                || (input != null && !input.isPersistentSet())
                || Dependency.dependsOn(arg, Dependency.CONTEXT_ITEM)
                || isNotFromContext(arg)) {
            return evalBoolean(input, contextItem, arg);
        }

        // case 1: if the argument expression returns a node set,
        // subtract the set from the context node set and return
        // the remaining set
        final Sequence result;
        if (input != null && !input.isEmpty()) {
            result = subtractSelected(input, arg);
        } else if (inPredicate) {
            // When used inside a predicate in NODE mode, the result is consumed
            // as a node set by Predicate.selectByNodeSet(). An empty context
            // means there are no nodes to filter — the set-difference result
            // is always empty. Returning a boolean here would crash with
            // "cannot convert xs:boolean to a node set" (GitHub #2159).
            result = Sequence.EMPTY_SEQUENCE;
        } else {
            result = evalBoolean(input, contextItem, arg);
        }

        if (context.getProfiler().isEnabled()) {
            context.getProfiler().end(this, "", result);
        }
        return result;
    }

    private void startProfiling(final Sequence contextSequence, final Item contextItem) throws XPathException {
        context.getProfiler().start(this);
        context.getProfiler().message(this, Profiler.DEPENDENCIES, "DEPENDENCIES",
                Dependency.getDependenciesName(this.getDependencies()));
        if (contextSequence != null) {
            context.getProfiler().message(this, Profiler.START_SEQUENCES, "CONTEXT SEQUENCE", contextSequence);
        }
        if (contextItem != null) {
            context.getProfiler().message(this, Profiler.START_SEQUENCES, "CONTEXT ITEM", contextItem.toSequence());
        }
    }

    /** The nodes of the context that the argument does not select. */
    private Sequence subtractSelected(final Sequence input, final Expression arg) throws XPathException {
        final int tagId = (contextId == Expression.NO_CONTEXT_ID) ? getExpressionId() : contextId;
        final NodeSet candidates = inPredicate
                ? NodeSetHelper.selfAsContext(input.toNodeSet(), tagId)
                : input.toNodeSet().copy();
        final NodeSet selected = arg.eval(candidates, null).toNodeSet().getContextNodes(tagId);
        return candidates.except(selected);
    }

	/**
	 * @param contextSequence
	 * @param contextItem
	 * @param arg
	 * @throws XPathException
	 */
	private Sequence evalBoolean(Sequence contextSequence, Item contextItem, Expression arg) throws XPathException {
        final Sequence seq = arg.eval(contextSequence, contextItem);
		return seq.effectiveBooleanValue() ? BooleanValue.FALSE : BooleanValue.TRUE;
	}

    @Override
    public ContextOrigin contextOrigin() {
        return getArgument(0).contextOrigin();
    }
}
