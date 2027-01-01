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

import java.lang.reflect.Constructor;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;

import com.evolvedbinary.j8fu.tuple.Tuple2;
import org.exist.dom.QName;
import org.exist.xquery.parser.XQueryAST;
import org.exist.xquery.util.Error;
import org.exist.xquery.util.ExpressionDumper;
import org.exist.xquery.util.Messages;
import org.exist.xquery.value.*;

import org.jspecify.annotations.Nullable;

import static com.evolvedbinary.j8fu.tuple.Tuple.Tuple;

/**
 * Abstract base class for all built-in and user-defined functions.
 * <p>
 * Built-in functions just extend this class. A new function instance
 * will be created for each function call. Subclasses <b>have</b> to
 * provide a function signature to the constructor.
 * <p>
 * User-defined functions extend class {@link org.exist.xquery.UserDefinedFunction},
 * which is again a subclass of Function. They will not be called directly, but through a
 * {@link org.exist.xquery.FunctionCall} object, which checks the type and cardinality of
 * all arguments and takes care that the current execution context is saved properly.
 *
 * @author wolf
 */
public abstract class Function extends PathExpr {

    // Declare it in Namespaces instead? /ljo
    public final static String BUILTIN_FUNCTION_NS = "http://www.w3.org/2005/xpath-functions";

    /**
     * The module that declared the function.
     */
    protected Module parentModule;
    /**
     * Flag to indicate if argument types are statically checked.
     * This is set to true by default (meaning: no further checks needed).
     * Method {@link #setArguments(java.util.List)} will set it to false
     * (unless overwritten), thus enforcing a check.
     */
    protected boolean argumentsChecked = true;
    /**
     * The signature of the function.
     */
    private FunctionSignature mySignature;
    /**
     * The parent expression from which this function is called.
     */
    private Expression parent;

    /**
     * Internal constructor. Subclasses should <b>always</b> call this and
     * pass the current context and their function signature.
     *
     * @param context   the xquery context.
     * @param signature the function signature.
     */
    protected Function(final XQueryContext context, final FunctionSignature signature) {
        super(context);
        this.mySignature = signature;
    }

    /**
     * Create a built-in function from the specified class.
     *
     * @param context the xquery context
     * @param ast     the ast node
     * @param module  the module from whence the function came
     * @param def     the function definition
     * @return the created function or null if the class could not be initialized.
     * @throws XPathException if the function could not be created
     */
    public static Function createFunction(
            final XQueryContext context,
            final XQueryAST ast,
            final Module module,
            final FunctionDef def
    ) throws XPathException {
        if (def == null) {
            throw new XPathException(ast, ErrorCodes.EXXQST0001, "Class for function is null");
        }
        final Class<? extends Function> fclazz = def.getImplementingClass();
        if (fclazz == null) {
            throw new XPathException(ast, ErrorCodes.EXXQST0001, "Class for function is null");
        }

        try {

            Function function;
            try {
                // attempt for a constructor that takes 1 argument
                final Constructor<? extends Function> cstr1 = fclazz.getConstructor(XQueryContext.class);
                function = cstr1.newInstance(context);
            } catch (final NoSuchMethodException nsme1) {
                try {
                    // attempt for a constructor that takes 2 arguments
                    final Constructor<? extends Function> cstr2 = fclazz.getConstructor(XQueryContext.class, FunctionSignature.class);
                    function = cstr2.newInstance(context, def.getSignature());
                } catch (final NoSuchMethodException nsme2) {
                    throw new XPathException(ast, ErrorCodes.EXXQST0001, "Constructor not found");
                }
            }

            function.setParentModule(module);
            function.setLocation(ast.getLine(), ast.getColumn());

            return function;

        } catch (final Throwable e) {
            if (e instanceof InterruptedException) {
                // NOTE: must set interrupted flag
                Thread.currentThread().interrupt();
            }

            LOG.debug(e.getMessage(), e);
            throw new XPathException(ast, ErrorCodes.EXXQST0001,
                    "Function implementation class " + fclazz.getName() + " not found");
        }
    }

    /**
     * Returns the module to which this function belongs.
     *
     * @return the parent module or null.
     */
    protected Module getParentModule() {
        return parentModule;
    }

    private void setParentModule(final Module parentModule) {
        this.parentModule = parentModule;
    }

    @Override
    public int returnsType() {
        if (mySignature == null) {
            return Type.ITEM;
        } // Type is not known yet
        if (mySignature.getReturnType() == null) {
            throw new IllegalArgumentException("Return type for function " + mySignature.getName() + " is not defined");
        }
        return mySignature.getReturnType().getPrimaryType();
    }

    @Override
    public Cardinality getCardinality() {
        if (mySignature.getReturnType() == null) {
            throw new IllegalArgumentException("Return type for function " + mySignature.getName() + " is not defined");
        }
        return mySignature.getReturnType().getCardinality();
    }

    /**
     * Returns the expression from which this function gets called.
     *
     * @return the parent expression
     */
    @Override
    public Expression getParent() {
        return parent;
    }

    /**
     * Set the parent expression of this function, i.e. the
     * expression from which the function is called.
     *
     * @param parent the parent expression
     */
    public void setParent(final Expression parent) {
        this.parent = parent;
    }

    /**
     * Set the (static) arguments for this function from a list of expressions.
     * <p>
     * This will also trigger a check on the type and cardinality of the
     * passed argument expressions. By default, the method sets the
     * argumentsChecked property to false, thus triggering the analyze method to
     * perform a type check.
     * <p>
     * Classes overwriting this method are typically optimized functions and will
     * handle type checks for arguments themselves.
     *
     * @param arguments the function arguments.
     * @throws XPathException if an error occurs setting the arguments
     */
    public void setArguments(final List<Expression> arguments) throws XPathException {
        if ((!mySignature.isVariadic()) && arguments.size() != mySignature.getArgumentCount()) {
            throw new XPathException(this, ErrorCodes.XPST0017,
                    functionNotFoundErrorDescription(context, mySignature.getName(), arguments.size()));
        }
        steps.clear();

        for (final Expression argument : arguments) {
            steps.add(argument.simplify());
        }

        argumentsChecked = false;
    }

    /**
     * Check the function arguments.
     *
     * @param argument       the argument
     * @param argType        the type of the argument if known, or null
     * @param argContextInfo the context info from analyzing the argument
     * @param argPosition    the position of the argument
     * @throws XPathException if an error occurs when checking the arguments.
     */
    protected void checkArgument(
            final Expression argument,
            @Nullable final SequenceType argType,
            final AnalyzeContextInfo argContextInfo,
            final int argPosition
    ) throws XPathException {
        final Expression next = checkArgumentType(argument, argType, argContextInfo, argPosition);
        steps.set(argPosition - 1, next);
    }

    /**
     * Statically check an argument against the sequence type specified in
     * the signature.
     *
     * @param argument       the argument
     * @param argType        the type of the argument if known, or null
     * @param argContextInfo the context info from analyzing the argument
     * @param argPosition    the position of the argument
     * @return The passed expression
     * @throws XPathException if an error occurs whilst checking the argument
     */
    private Expression checkArgumentType(
            Expression argument,
            @Nullable final SequenceType argType,
            final AnalyzeContextInfo argContextInfo,
            final int argPosition
    ) throws XPathException {
        if (argType == null || argument instanceof Placeholder) {
            return argument;
        }

        // check cardinality if expected cardinality is not zero or more
        final boolean cardinalityMatches = checkArgumentTypeCardinality(argument, argType, argPosition);

        argument = new DynamicCardinalityCheck(context, argType.getCardinality(), argument,
                new Error(Error.FUNC_PARAM_CARDINALITY, argPosition, mySignature));
        // check return type if both types are not Type.ITEM
        int returnType = argument.returnsType();
        if (returnType == Type.ANY_TYPE || returnType == Type.EMPTY_SEQUENCE) {
            returnType = Type.ITEM;
        }
        final boolean typeMatches = Type.subTypeOf(returnType, argType.getPrimaryType());
        if (typeMatches && cardinalityMatches) {
            if (argType.getNodeName() != null) {
                argument = new DynamicNameCheck(context,
                        new NameTest(argType.getPrimaryType(), argType.getNodeName()), argument);
            }
            if (argType instanceof final FunctionParameterFunctionSequenceType functionParameterType) {
                return new FunctionTypeCheck(context, functionParameterType, argument);
            }

            return argument;
        }

        //Loose argument check : we may move this, or a part hereof, to UntypedValueCheck
        if (context.isBackwardsCompatible()) {
            final Tuple2<Expression, Integer> looseCheckResult = looseCheckArgumentType(argument, argType, argContextInfo, argPosition, returnType);
            argument = looseCheckResult._1;
            returnType = looseCheckResult._2;

        //Strict argument check : we may move this, or a part hereof, to UntypedValueCheck
        } else {
            final Tuple2<Expression, Integer> strictCheckResult = strictCheckArgumentType(argument, argType, argContextInfo, argPosition, returnType);
            argument = strictCheckResult._1;
            returnType = strictCheckResult._2;
        }

        if (returnType != Type.ITEM && !Type.subTypeOf(returnType, argType.getPrimaryType())) {
            if (!(Type.subTypeOf(argType.getPrimaryType(), returnType) ||
                    //Because () is seen as a node
                    (argType.getCardinality().isSuperCardinalityOrEqualOf(Cardinality.EMPTY_SEQUENCE) && returnType == Type.NODE))) {
                LOG.debug(ExpressionDumper.dump(argument));
                throw new XPathException(this, ErrorCodes.XPTY0004, Messages.getMessage(Error.FUNC_PARAM_TYPE_STATIC,
                        String.valueOf(argPosition), mySignature, argType.toString(), Type.getTypeName(returnType)));
            }
        }

        if (typeMatches || context.isBackwardsCompatible()) {
            return argument;
        }
        if (argType.getNodeName() != null) {
            argument = new DynamicNameCheck(context,
                    new NameTest(argType.getPrimaryType(), argType.getNodeName()), argument);
        }
        if (argType instanceof final FunctionParameterFunctionSequenceType functionParameterType) {
            return new FunctionTypeCheck(context, functionParameterType, argument);
        }

        return new DynamicTypeCheck(context, argType.getPrimaryType(), argument);
    }

    protected boolean checkArgumentTypeCardinality(
            final Expression argument,
            @Nullable final SequenceType argType,
            final int argPosition
    ) throws XPathException {
        boolean cardinalityMatches = argument instanceof VariableReference
                || argType.getCardinality() == Cardinality.ZERO_OR_MORE;

        if (!cardinalityMatches) {
            cardinalityMatches = argument.getCardinality().isSubCardinalityOrEqualOf(argType.getCardinality());
        }

        if (!cardinalityMatches) {
            if (argument.getCardinality() == Cardinality.EMPTY_SEQUENCE && argType.getCardinality().atLeastOne()) {
                throw new XPathException(this,  ErrorCodes.XPTY0004,
                        Messages.getMessage(Error.FUNC_EMPTY_SEQ_DISALLOWED,
                                argPosition, ExpressionDumper.dump(argument)));
            }
        }

        return cardinalityMatches;
    }

    protected Tuple2<Expression, Integer> looseCheckArgumentType(
            Expression argument,
            @Nullable final SequenceType argType,
            final AnalyzeContextInfo argContextInfo,
            final int argPosition,
            int returnType
    ) {
        if (Type.subTypeOf(argType.getPrimaryType(), Type.STRING)) {
            if (!Type.subTypeOf(returnType, Type.ANY_ATOMIC_TYPE)) {
                argument = new Atomize(context, argument);
            }
            argument = new AtomicToString(context, argument);
            returnType = Type.STRING;
        } else if (Type.subTypeOfUnion(argType.getPrimaryType(), Type.NUMERIC)) {
            if (!Type.subTypeOf(returnType, Type.ANY_ATOMIC_TYPE)) {
                argument = new Atomize(context, argument);
            }
            argument = new UntypedValueCheck(context, argType.getPrimaryType(), argument,
                    new Error(Error.FUNC_PARAM_TYPE, String.valueOf(argPosition), mySignature));
            returnType = argType.getPrimaryType();
        }
        //If the required type is an atomic type, convert the argument to an atomic
        if (Type.subTypeOf(argType.getPrimaryType(), Type.ANY_ATOMIC_TYPE)) {
            if (!Type.subTypeOf(returnType, Type.ANY_ATOMIC_TYPE)) {
                argument = new Atomize(context, argument);
            }
            if (argType.getPrimaryType() != Type.ANY_ATOMIC_TYPE) {
                argument = new UntypedValueCheck(context, argType.getPrimaryType(),
                        argument, new Error(Error.FUNC_PARAM_TYPE, String.valueOf(argPosition), mySignature));
            }
            returnType = argument.returnsType();
        }

        return Tuple(argument, returnType);
    }

    protected Tuple2<Expression, Integer> strictCheckArgumentType(
            Expression argument,
            @Nullable final SequenceType argType,
            final AnalyzeContextInfo argContextInfo,
            final int argPosition,
            int returnType
    ) {

        // if the required type is an atomic type, convert the argument to an atomic
        if (Type.subTypeOf(argType.getPrimaryType(), Type.ANY_ATOMIC_TYPE)) {

            if (!Type.subTypeOf(returnType, Type.ANY_ATOMIC_TYPE)) {
                // Atomization!
                argument = new Atomize(context, argument);
            }
            argument = new UntypedValueCheck(context, argType.getPrimaryType(),
                    argument, new Error(Error.FUNC_PARAM_TYPE, String.valueOf(argPosition), mySignature));
            returnType = argument.returnsType();
        }

        return Tuple(argument, returnType);
    }

    @Override
    public void analyze(final AnalyzeContextInfo contextInfo) throws XPathException {
        inPredicate = (contextInfo.getFlags() & IN_PREDICATE) > 0;
        unordered = (contextInfo.getFlags() & UNORDERED) > 0;
        contextId = contextInfo.getContextId();
        contextInfo.setParent(this);

        final SequenceType[] argumentTypes = mySignature.getArgumentTypes();
        for (int i = 0; i < getArgumentCount(); i++) {
            final Expression arg = getArgument(i);

            if (arg != null) {
                // call analyze for each argument
                final AnalyzeContextInfo argContextInfo = new AnalyzeContextInfo(contextInfo);
                // The function call boundary breaks the predicate chain: a
                // GeneralComparison nested inside a function argument is
                // consumed by the function as a value and must not switch to
                // node-set-filter semantics. See issue #4958.
                // However, Optimizable functions (e.g. ft:query) depend on
                // IN_PREDICATE to set up index-based query optimization, so
                // preserve it for those.
                if (!(this instanceof Optimizable)) {
                    argContextInfo.removeFlag(IN_PREDICATE);
                }
                arg.analyze(argContextInfo);

                if (!argumentsChecked) {
                    // statically check the argument
                    SequenceType argType = null;
                    if (argumentTypes != null && i < argumentTypes.length) {
                        argType = argumentTypes[i];
                    }
                    checkArgument(arg, argType, argContextInfo, i + 1);
                }
            }
        }
        argumentsChecked = true;
    }

    public Sequence[] getArguments(Sequence contextSequence, final Item contextItem) throws XPathException {
        if (contextItem != null) {
            contextSequence = contextItem.toSequence();
        }
        final int argCount = getArgumentCount();
        final Sequence[] args = new Sequence[argCount];
        for (int i = 0; i < argCount; i++) {
            args[i] = getArgument(i).eval(contextSequence, contextItem);
        }
        return args;
    }

    /**
     * Get an argument expression by its position in the
     * argument list.
     *
     * @param pos the position of the argument
     * @return the expression.
     */
    public Expression getArgument(final int pos) {
        return getSubExpression(pos);
    }

    /**
     * Get the number of arguments passed to this function.
     *
     * @return number of arguments
     */
    public int getArgumentCount() {
        return steps.size();
    }

    /**
     * Overrides {@link PathExpr#replace} to also look one or more levels
     * inside a chain of runtime type/cardinality check wrappers.
     *
     * <p>{@link #checkArgument} statically type-checks each argument during
     * {@link #analyze}, and for an argument whose static type doesn't fully
     * guarantee the declared parameter type, wraps the (already-analyzed)
     * argument in a {@link DynamicCardinalityCheck}, then -- depending on the
     * declared parameter type -- further in any combination of
     * {@link DynamicNameCheck}, {@link DynamicTypeCheck},
     * {@link FunctionTypeCheck}, {@link Atomize}, {@link AtomicToString}, or
     * {@link UntypedValueCheck}, <em>after</em> {@code analyze()} has already
     * fixed the argument's {@code parent} pointer. A rewrite that resolves
     * its target's parent via {@code getParent()} (e.g.
     * {@code Optimizer#visitFilteredExpr} attaching an
     * {@code (#exist:optimize#)} pragma to a predicate inside
     * {@code count($a[pred])} or {@code sum($a[pred])}) then finds this
     * Function as the parent, but {@code oldExpr} is no longer a direct entry
     * in {@link #steps} -- it's nested one or more wrapper levels deep now --
     * so the inherited {@code steps.indexOf()} lookup misses and the rewrite
     * would silently no-op. See GH-873 and GH-6759.
     */
    @Override
    public void replace(final Expression oldExpr, final Expression newExpr) {
        for (final Expression step : steps) {
            final RewritableExpression rewritable = findRewritableWrapper(step, oldExpr);
            if (rewritable != null) {
                rewritable.replace(oldExpr, newExpr);
                return;
            }
        }
        super.replace(oldExpr, newExpr);
    }

    /**
     * Descends through a chain of single-child wrapper expressions (as built
     * by {@link #checkArgumentType}) looking for the wrapper whose immediate
     * child is {@code oldExpr}.
     *
     * @return the {@link RewritableExpression} directly wrapping
     *     {@code oldExpr}, or {@code null} if {@code node} does not lead to
     *     it through such a chain.
     */
    private static RewritableExpression findRewritableWrapper(final Expression node, final Expression oldExpr) {
        if (node instanceof PathExpr || node.getSubExpressionCount() != 1) {
            return null;
        }
        final Expression child = node.getSubExpression(0);
        if (child == oldExpr) {
            return node instanceof final RewritableExpression rewritable ? rewritable : null;
        }
        return findRewritableWrapper(child, oldExpr);
    }

    @Override
    public void setPrimaryAxis(final int axis) {
    }

    /**
     * Return the name of this function.
     *
     * @return name of this function
     */
    public QName getName() {
        if (mySignature == null) {
            return null;
        }
        return mySignature.getName();
    }

    /**
     * Get the signature of this function.
     *
     * @return signature of this function
     */
    public FunctionSignature getSignature() {
        return mySignature;
    }

    /**
     * Set the signature of this function.
     *
     * @param functionSignature the signature of this function
     */
    protected void setSignature(final FunctionSignature functionSignature) {
        this.mySignature = functionSignature;
    }

    public boolean isCalledAs(final String localName) {
        return localName.equals(mySignature.getName().getLocalPart());
    }

    /**
     * Indicates whether this function's behaviour depends on the dynamic
     * context (focus, current dateTime, default collation, static base URI,
     * implicit timezone, ...).
     * <p>
     * Used by {@link FunctionFactory#wrap(XQueryContext, Function)} to decide
     * whether the lifted wrapper around a built-in must forward the caller's
     * focus into the wrapped body when the built-in is used as a function
     * item -- e.g. when retrieved via {@code fn:function-lookup} or as a
     * named function reference. F&amp;O 3.1 section 16.1.1 requires the
     * static and dynamic context of the lookup site to form part of the
     * closure of the returned function.
     * <p>
     * Default is {@code false}. Overridden to {@code true} in each
     * context-dependent built-in (the 0-arg forms of {@code fn:position},
     * {@code fn:last}, {@code fn:node-name}, {@code fn:string},
     * {@code fn:data}, {@code fn:base-uri}, {@code fn:string-length},
     * {@code fn:normalize-space}, {@code fn:has-children},
     * {@code fn:document-uri}, {@code fn:nilled}; the focus-using forms of
     * {@code fn:lang}, {@code fn:id}, {@code fn:idref},
     * {@code fn:element-with-id}; and {@code fn:current-dateTime},
     * {@code fn:current-date}, {@code fn:current-time},
     * {@code fn:implicit-timezone}, {@code fn:default-collation},
     * {@code fn:default-language}, {@code fn:static-base-uri}).
     *
     * @return {@code true} if this function depends on the dynamic context
     */
    public boolean isContextDependent() {
        return false;
    }

    @Override
    public int getDependencies() {
        return Dependency.CONTEXT_ITEM | Dependency.CONTEXT_SET | focusDependencies();
    }

    /**
     * Whether a call reads the focus itself, not through its arguments: the forms that default to the context item,
     * such as {@code fn:string()}, and {@code fn:last} and {@code fn:position}. Functions that read only the rest of
     * the dynamic context ({@code fn:current-dateTime}, {@code fn:default-collation}, ...) do not.
     *
     * @return true if the call reads the focus
     */
    public boolean readsFocus() {
        return isContextDependent();
    }

    /**
     * What a call hands on about the focus: the focus it reads itself and the focus and position its arguments read.
     * A function that overrides {@link #getDependencies()} adds this to what it reports.
     *
     * @return the focus bits of the call
     */
    protected final int focusDependencies() {
        int deps = readsFocus() ? Dependency.CONTEXT_FOCUS : Dependency.NO_DEPENDENCY;
        for (int i = 0; i < getArgumentCount(); i++) {
            deps |= Dependency.focusOf(getArgument(i));
        }
        return deps;
    }

    @Override
    public void dump(final ExpressionDumper dumper) {
        dumper.display(getName());
        dumper.display('(');
        boolean moreThanOne = false;
        for (final Expression e : steps) {
            if (moreThanOne) {
                dumper.display(", ");
            }
            moreThanOne = true;
            e.dump(dumper);
        }
        dumper.display(')');
    }

    @Override
    public String toString() {
        final StringBuilder result = new StringBuilder();
        final String name = getName() != null ? getName().getStringValue() : "<UNKNOWN>";
        result.append(name);
        result.append('(');
        boolean moreThanOne = false;
        for (final Expression step : steps) {
            if (moreThanOne) {
                result.append(", ");
            }
            moreThanOne = true;
            result.append(step.toString());
        }
        result.append(')');
        return result.toString();
    }

    @Override
    public void accept(final ExpressionVisitor visitor) {
        visitor.visitBuiltinFunction(this);
    }

    @Override
    public Expression simplify() {
        return this;
    }

    public static class Placeholder extends AbstractExpression {

        public Placeholder(final XQueryContext context) {
            super(context);
        }

        @Override
        public int getDependencies() {
            return Dependency.DEFAULT_DEPENDENCIES;
        }

        @Override
        public void analyze(final AnalyzeContextInfo contextInfo) throws XPathException {
        }

        @Override
        public void dump(final ExpressionDumper dumper) {
            dumper.display('?');
        }

        @Override
        public Sequence eval(final Sequence contextSequence, final Item contextItem) throws XPathException {
            throw new XPathException(this, ErrorCodes.EXXQDY0001,
                    "Internal error: function argument placeholder not expanded.");
        }

        @Override
        public int returnsType() {
            return Type.ITEM;
        }
    }

    /**
     * Raise an error with an actionable description for a function that could not be resolved
     * Checks if a function with the same name exists at other arities
     *
     * @param callContext XQueryContext in which to resolve function name
     * @param qname the function name
     * @param argumentCount the number of arguments this function is called with
     */
    public static String functionNotFoundErrorDescription(final XQueryContext callContext, final QName qname, final int argumentCount) {
        final String uri = qname.getNamespaceURI();

        // Check local declared functions
        final Iterator<FunctionSignature> localSigs = callContext.getSignaturesForFunction(qname);

        // Also check external modules
        final List<FunctionSignature> allSignatures = new ArrayList<>();
        while (localSigs.hasNext()) {
            allSignatures.add(localSigs.next());
        }

        final Module[] modules = callContext.getModules(uri);
        if (modules != null) {
            for (final Module module : modules) {
                allSignatures.addAll(module.getFunctionsByName(qname));
            }
        }

        if (allSignatures.isEmpty()) {
            return "Function " + qname.getStringValue() + "() is not defined in module namespace: " + uri;
        }

        return String.format(Locale.ROOT, """
            Unexpectedly received %d parameter(s) in call to function '%s()'.
            Defined function signatures are:
            %s
            in module namespace: %s""",
                argumentCount,
                qname.getStringValue(),
                allSignatures.stream().map(FunctionSignature::toString).collect(Collectors.joining("\n")),
                uri
        );
    }

    /**
     * A function that an index can answer returns nodes it found: from its first argument if it takes nodes there, else,
     * as the functions that search named fields do, from the context set. Of any other function nothing is known.
     */
    @Override
    public ContextOrigin contextOrigin() {
        if (!(this instanceof Optimizable || this instanceof IndexUseReporter)) {
            return ContextOrigin.MIXED;
        }
        if (!takesNodesFirst()) {
            return ContextOrigin.CONTEXT;
        }
        // the other arguments only: a part asked twice is asked 2^n times at depth n
        return getArgument(0).contextOrigin().withSearchKey(ContextOrigin.ofEach(steps.stream().skip(1)));
    }

    /**
     * @return true if the nodes this function returns are found from its first argument
     */
    protected boolean takesNodesFirst() {
        return Type.subTypeOf(getSignature().getArgumentTypes()[0].getPrimaryType(), Type.NODE);
    }
}
