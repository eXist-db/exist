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

/**
 * State an expression keeps from one evaluation to the next, such as a cached result, that a
 * function call populated and that has to be released when the call is finished.
 *
 * <p>Releasing a function item after a call used to reset the whole expression tree of the called
 * function, at a cost proportional to the size of its body. An expression that populates such state
 * registers itself instead, with {@link XQueryContext#registerCallScopedState(CallScopedState)},
 * and the caller releases only what was registered during the call, see
 * {@link XQueryContext#releaseCallScopedState(int)}.</p>
 *
 * <p>The context keeps each registered expression once until it is released, so an implementation
 * registers on every evaluation that populates state and keeps no flag of its own.</p>
 */
public interface CallScopedState {

    /**
     * Releases the state this expression populated, as {@link Expression#resetState(boolean)}
     * would, without resetting any other expression.
     */
    void releaseCallState();
}
