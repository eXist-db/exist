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

import com.tngtech.archunit.core.domain.JavaClass;
import com.tngtech.archunit.core.domain.JavaCodeUnit;
import com.tngtech.archunit.core.domain.JavaFieldAccess;
import com.tngtech.archunit.core.domain.JavaMethod;
import com.tngtech.archunit.core.domain.JavaModifier;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchCondition;
import com.tngtech.archunit.lang.ArchRule;
import com.tngtech.archunit.lang.ConditionEvents;
import com.tngtech.archunit.lang.SimpleConditionEvent;
import com.tngtech.archunit.library.freeze.FreezingArchRule;
import org.exist.xquery.Expression;
import org.exist.xquery.RewritableExpression;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Stream;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.codeUnits;
import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.methods;

/**
 * Rules for the XQuery optimizer and the expression tree it rewrites. Included by {@link ArchitectureTest}.
 */
public final class OptimizerRules {

    /**
     * An expression must not keep state between evaluations: compiled queries are reused, so a value cached on an
     * expression during one evaluation is seen by the next. Writes are followed through calls into the expression's
     * own class and its supertypes, including {@code super.eval} and method references, and from there into the
     * overrides of every subclass that runs that {@code eval}.
     * Writes to other expressions created during evaluation are not counted, because ArchUnit cannot tell which
     * instance a call targets.
     */
    @ArchTest
    static final ArchRule EVAL_WRITES_NO_EXPRESSION_FIELD = FreezingArchRule.freeze(
            methods().that().haveName("eval")
                    .and().areDeclaredInClassesThat().areAssignableTo(Expression.class)
                    .should(notWriteAnExpressionField())
                    .allowEmptyShould(true)
                    .as("eval does not write a field of an expression"));

    /**
     * New rewrites must not use {@link RewritableExpression#replace}: if the parent cannot replace the child, the
     * rewrite silently does nothing.
     */
    @ArchTest
    static final ArchRule NO_NEW_REPLACE_CALL_SITES = FreezingArchRule.freeze(
            codeUnits().that().areDeclaredInClassesThat().resideInAPackage("org.exist..")
                    .should(notCallRewritableExpressionReplace())
                    .allowEmptyShould(true)
                    .as("no method calls RewritableExpression.replace"));

    private OptimizerRules() {
        // rules only
    }

    private static ArchCondition<JavaMethod> notWriteAnExpressionField() {
        return new ArchCondition<>("not write a field of an expression") {
            @Override
            public void check(final JavaMethod eval, final ConditionEvents events) {
                final Set<String> reported = new HashSet<>();
                for (final JavaFieldAccess write : writesReachableOnItself(eval)) {
                    final String message = eval.getFullName() + " writes " + write.getTargetOwner().getName() + "."
                            + write.getName() + " in " + write.getOrigin().getFullName();
                    if (reported.add(message)) {
                        events.add(SimpleConditionEvent.violated(eval, message));
                    }
                }
            }
        };
    }

    /**
     * Collects the writes to fields of expression classes made by {@code eval}, for its own class and for every
     * subclass that inherits it.
     */
    private static Set<JavaFieldAccess> writesReachableOnItself(final JavaMethod eval) {
        final Set<JavaFieldAccess> writes = new HashSet<>();
        collectWrites(eval, eval.getOwner(), writes);
        for (final JavaClass subclass : eval.getOwner().getAllSubclasses()) {
            if (implementation(subclass, eval).equals(eval)) {
                collectWrites(eval, subclass, writes);
            }
        }
        return writes;
    }

    /**
     * Collects the writes made by {@code eval} and, transitively, by the methods it calls on an instance of
     * {@code self}. Of the calls to an {@code eval}, only those to super are followed.
     */
    private static void collectWrites(final JavaMethod eval, final JavaClass self, final Set<JavaFieldAccess> writes) {
        final Set<JavaCodeUnit> visited = new HashSet<>();
        final Deque<JavaCodeUnit> pending = new ArrayDeque<>();
        pending.push(eval);
        while (!pending.isEmpty()) {
            final JavaCodeUnit unit = pending.pop();
            if (!visited.add(unit)) {
                continue;
            }
            for (final JavaFieldAccess access : unit.getFieldAccesses()) {
                // a field named with a $ is the compiler's, e.g. the table AspectJ's compiler fills for a switch on an enum
                if (access.getAccessType() == JavaFieldAccess.AccessType.SET && !access.getName().startsWith("$")
                        && access.getTargetOwner().isAssignableTo(Expression.class)) {
                    writes.add(access);
                }
            }
            usedMethods(unit).forEach(use -> {
                final JavaMethod target = use.method();
                if (self.isAssignableTo(target.getOwner().getName())
                        && (!"eval".equals(target.getName()) || isSuperCall(unit, use.receiver(), target))) {
                    pending.push(mayDispatch(unit, use.receiver(), self, target)
                            ? implementation(self, target) : target);
                }
            });
        }
    }

    /** A method that a code unit calls or references, and the class the call or reference names. */
    private record MethodUse(JavaClass receiver, JavaMethod method) {
    }

    private static Stream<MethodUse> usedMethods(final JavaCodeUnit unit) {
        return Stream.concat(
                unit.getMethodCallsFromSelf().stream().flatMap(call -> call.getTarget().resolveMember().stream()
                        .map(method -> new MethodUse(call.getTargetOwner(), method))),
                unit.getMethodReferencesFromSelf().stream().flatMap(reference -> reference.getTarget().resolveMember().stream()
                        .map(method -> new MethodUse(reference.getTargetOwner(), method))));
    }

    /**
     * A method calling its own signature in the direct superclass. This also takes a call to another object of that
     * type for one, as ArchUnit does not tell them apart.
     */
    private static boolean isSuperCall(final JavaCodeUnit unit, final JavaClass receiver, final JavaMethod target) {
        return sameSignature(unit, target)
                && unit.getOwner().getRawSuperclass().map(receiver::equals).orElse(false);
    }

    /**
     * Whether {@code unit} may be calling {@code target} on itself, so that an override in {@code self} runs. A call
     * through an interface or an unrelated class goes to another object, and a method calling its own signature is a
     * call to super.
     */
    private static boolean mayDispatch(final JavaCodeUnit unit, final JavaClass receiver, final JavaClass self,
            final JavaMethod target) {
        return !receiver.isInterface() && self.isAssignableTo(receiver.getName()) && !sameSignature(unit, target);
    }

    /** The method that runs when {@code method} is called on an instance of {@code self}. */
    private static JavaMethod implementation(final JavaClass self, final JavaMethod method) {
        if (method.getModifiers().contains(JavaModifier.PRIVATE) || method.getModifiers().contains(JavaModifier.STATIC)) {
            return method;
        }
        for (Optional<JavaClass> type = Optional.of(self); type.isPresent(); type = type.get().getRawSuperclass()) {
            for (final JavaMethod candidate : type.get().getMethods()) {
                if (sameSignature(candidate, method)) {
                    return candidate;
                }
            }
        }
        return method;
    }

    private static boolean sameSignature(final JavaCodeUnit first, final JavaCodeUnit second) {
        return first.getName().equals(second.getName())
                && first.getRawParameterTypes().equals(second.getRawParameterTypes());
    }

    private static ArchCondition<JavaCodeUnit> notCallRewritableExpressionReplace() {
        return new ArchCondition<>("not call RewritableExpression.replace") {
            @Override
            public void check(final JavaCodeUnit unit, final ConditionEvents events) {
                usedMethods(unit)
                        .filter(use -> "replace".equals(use.method().getName())
                                && use.receiver().isAssignableTo(RewritableExpression.class))
                        .forEach(use -> events.add(SimpleConditionEvent.violated(unit, unit.getFullName() + " calls "
                                + use.receiver().getName() + ".replace")));
            }
        };
    }
}
