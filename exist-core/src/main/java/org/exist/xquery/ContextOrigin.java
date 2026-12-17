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
package org.exist.xquery;

import java.util.stream.IntStream;
import java.util.stream.Stream;

/**
 * Where the nodes of an expression in a predicate come from, a static property each expression computes from its parts
 * ({@link Expression#contextOrigin()}). A predicate may evaluate its expression once over the whole context set only if
 * every node it returns was found from a context node. Only what produces the nodes counts: the left side of a
 * comparison, the node argument of a function. A search key may be anything.
 */
public enum ContextOrigin {

    /** every node is found from a context node */
    CONTEXT,

    /** nothing is read from the context, so the value is the same for every item: a variable and what follows from it */
    INDEPENDENT,

    /** some of both, or not known: evaluating per item is never wrong */
    MIXED;

    /**
     * @param other the origin of another part of the same value
     * @return the origin of both parts together
     */
    public ContextOrigin and(final ContextOrigin other) {
        return (this == other) ? this : MIXED;
    }

    /**
     * @param key the origin of a search key, such as the right side of a comparison
     * @return this origin of the nodes searched; the key matters only if that reads nothing from the context
     */
    public ContextOrigin withSearchKey(final ContextOrigin key) {
        return (this == INDEPENDENT) ? and(key) : this;
    }

    /**
     * @param parts expressions whose values together make up one value
     * @return their common origin; {@link #INDEPENDENT} of no parts
     */
    public static ContextOrigin ofEach(final Stream<? extends Expression> parts) {
        return parts.map(Expression::contextOrigin).reduce(ContextOrigin::and).orElse(INDEPENDENT);
    }

    /**
     * @param expression an expression whose value is made of the values of all its sub-expressions
     * @return their common origin
     */
    static ContextOrigin ofAll(final Expression expression) {
        return ofEach(IntStream.range(0, expression.getSubExpressionCount()).mapToObj(expression::getSubExpression));
    }
}
