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
package org.exist.architecture;

import com.tngtech.archunit.core.domain.JavaCall;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.library.freeze.FreezingArchRule;
import org.exist.xquery.value.NodeValue;
import org.exist.xquery.value.Sequence;

import java.util.Set;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.codeUnits;

/**
 * Rules for the predicate context that nodes and node sets carry. Included by {@link ArchitectureTest}.
 */
public final class PredicateContextRules {

    /** The methods that change the context of the node or sequence they are called on. */
    private static final Set<String> IN_PLACE_WRITERS = Set.of("addContextNode", "addContext", "copyContext",
            "deepCopyContext", "clearContext", "setSelfAsContext", "propagatePredicateContextFrom");

    /**
     * A node a method was handed may still be held by its caller, so context written onto it shows up in the caller's
     * sequence. New code takes a copy, e.g. {@code NodeProxy.withContextNode} or {@code withPredicateContext}. ArchUnit
     * cannot tell a copy from the caller's node, so calls on a node the method has just made count as well.
     */
    @ArchTest
    static final ArchRule NO_NEW_IN_PLACE_CONTEXT_WRITES = FreezingArchRule.freeze(
            codeUnits().that().areDeclaredInClassesThat().resideInAPackage("org.exist..")
                    .should(notWriteContextInPlace())
                    .allowEmptyShould(true)
                    .as("no method writes predicate context onto an existing node or sequence"));

    private PredicateContextRules() {
        // rules only
    }

    private static ArchCondition<JavaCodeUnit> notWriteContextInPlace() {
        return new ArchCondition<>("not write context onto an existing node or sequence") {
            @Override
            public void check(final JavaCodeUnit unit, final ConditionEvents events) {
                unit.getCallsFromSelf().stream()
                        .filter(PredicateContextRules::isInPlaceWrite)
                        .map(call -> unit.getFullName() + " calls " + call.getTargetOwner().getSimpleName() + "."
                                + call.getName())
                        .distinct()
                        .forEach(message -> events.add(SimpleConditionEvent.violated(unit, message)));
            }
        };
    }

    private static boolean isInPlaceWrite(final JavaCall<?> call) {
        return IN_PLACE_WRITERS.contains(call.getName())
                && (call.getTargetOwner().isAssignableTo(Sequence.class)
                || call.getTargetOwner().isAssignableTo(NodeValue.class));
    }
}
