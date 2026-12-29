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
package org.exist.indexing.lucene;

import org.apache.logging.log4j.LogManager;
import org.exist.indexing.IndexConfigurationProblem;
import org.apache.logging.log4j.Logger;
import org.apache.lucene.analysis.Analyzer;
import org.apache.lucene.analysis.CharArraySet;
import org.apache.lucene.analysis.standard.StandardAnalyzer;
import org.exist.collections.CollectionConfiguration;
import org.exist.util.DatabaseConfigurationException;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.File;
import java.io.IOException;
import java.io.Reader;
import java.io.Serial;
import java.io.StringReader;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.function.BiConsumer;

import static java.lang.invoke.MethodType.methodType;

public class AnalyzerConfig {

    /*

     Supported configurations

     <analyzer class="org.apache.lucene.analysis.standard.StandardAnalyzer"/>

     <analyzer id="ws" class="org.apache.lucene.analysis.core.WhitespaceAnalyzer"/>

     <analyzer id="stdstops" class="org.apache.lucene.analysis.standard.StandardAnalyzer">
     ..<param name="stopwords" type="java.io.File" value="/tmp/stop.txt"/>
     </analyzer>

     <analyzer id="stdstops" class="org.apache.lucene.analysis.standard.StandardAnalyzer">
     ..<param name="stopwords" type="set">
     ....<value>the</value>
     ....<value>this</value>
     ....<value>and</value>
     ....<value>that</value>
     ..</param>
     </analyzer>

     <analyzer id="sbstops" class="org.apache.lucene.analysis.snowball.SnowballAnalyzer">
     ..<param name="name" value="English"/>
     ..<param name="stopwords" type="org.apache.lucene.analysis.CharArraySet">
     ....<value>the</value>
     ....<value>this</value>
     ....<value>and</value>
     ....<value>that</value>
     ..</param>
     </analyzer>

     */
    private static final Logger LOG = LogManager.getLogger(AnalyzerConfig.class);
    private static final MethodHandles.Lookup LOOKUP = MethodHandles.lookup();

    private static final String ID_ATTRIBUTE = "id";

    private static final String NAME_ATTRIBUTE = "name";
    private static final String TYPE_ATTRIBUTE = "type";
    private static final String CLASS_ATTRIBUTE = "class";
    private static final String PARAM_VALUE_ENTRY = "value";
    private static final String PARAM_ELEMENT_NAME = "param";

    private final Map<String, Analyzer> analyzers = new TreeMap<>();
    private Analyzer defaultAnalyzer = new StandardAnalyzer();

    /**
     * Parse {@code <analyzer/>} element from xconf and initialize an analyzer with the
     * parameters.
     *
     * <p>The element either names an analyzer class, or configures a chain of analysis components (see
     * {@link AnalyzerChain}).</p>
     *
     * @param config The analyzer element
     * @return Initialized Analyzer object
     * @throws DatabaseConfigurationException if the element configures a chain that isn't valid
     */
    protected static Analyzer configureAnalyzer(final Element config) throws DatabaseConfigurationException {
        return configureAnalyzer(config, (severity, message) -> { });
    }

    /**
     * As {@link #configureAnalyzer(Element)}, telling {@code problems} what it could not do as written: an error when
     * no analyzer comes of the element, a warning when one does, but not as written.
     *
     * @param config The analyzer element
     * @param problems receives the severity and a reason
     * @return Initialized Analyzer object
     * @throws DatabaseConfigurationException if the element configures a chain that isn't valid
     */
    protected static Analyzer configureAnalyzer(final Element config, final BiConsumer<IndexConfigurationProblem.Severity, String> problems)
            throws DatabaseConfigurationException {

        // Get class name from attribute
        final String className = config.getAttribute(CLASS_ATTRIBUTE);
        if (AnalyzerChain.isChain(config)) {
            if (!className.isBlank()) {
                throw new DatabaseConfigurationException("Lucene analyzer " + className
                        + " has a class and a chain of components; it can have one or the other");
            }
            return AnalyzerChain.build(config);
        }
        if (className.isBlank()) {
            // No class name is defined.
            LOG.error("Missing class attribute or attribute is empty.");
            problems.accept(IndexConfigurationProblem.Severity.ERROR, "the analyzer has no class");
            // DW: throw exception?
            return null;
        }

        // Class name is defined.
        // Probe class
        final Class<?> untypedClazz;
        try {
            untypedClazz = Class.forName(className);
        } catch (final ClassNotFoundException e) {
            LOG.error("Lucene index: analyzer class {} not found. ({})", className, e.getMessage());
            problems.accept(IndexConfigurationProblem.Severity.ERROR, "the class " + className + " is not found");
            return null;
        }

        // Check if class is an Analyzer
        if (!Analyzer.class.isAssignableFrom(untypedClazz)) {
            LOG.error("Lucene index: analyzer class has to be a subclass of {}", Analyzer.class.getName());
            problems.accept(IndexConfigurationProblem.Severity.ERROR, "the class " + className + " is not a subclass of " + Analyzer.class.getName());
            return null;
        }

        final Class<? extends Analyzer> clazz = (Class<? extends Analyzer>) untypedClazz;

        // Get list of parameters
        List<KeyTypedValue<?>> cParams;
        try {
            cParams = getAllConstructorParameters(config);
        } catch (final ParameterException pe) {
            // Unable to parse parameters.
            LOG.error("Unable to get parameters for {}: {}", className, pe.getMessage(), pe);
            problems.accept(IndexConfigurationProblem.Severity.WARNING, "its parameters are not read: " + pe.getMessage());
            cParams = new ArrayList<>();
        }

        // Iterate over all parameters, convert data to two arrays
        // that can be used in the reflection code
        final Class<?>[] cParamClasses = new Class<?>[cParams.size()];
        final Object[] cParamValues = new Object[cParams.size()];
        for (int i = 0; i < cParams.size(); i++) {
            final KeyTypedValue<?> ktv = cParams.get(i);
            cParamClasses[i] = ktv.valueClass();
            cParamValues[i] = ktv.value();
        }

        // Create new analyzer
        // Note: Lucene 10 removed Version constants (LUCENE_4_*, etc.). Analyzers no longer take Version.
        final Analyzer newAnalyzer = createInstance(clazz, cParamClasses, cParamValues, false);

        if (newAnalyzer == null) {
            LOG.error("Unable to create analyzer '{}'", className);
            problems.accept(IndexConfigurationProblem.Severity.ERROR, "an instance of " + className + " cannot be created");
        }

        return newAnalyzer;
    }

    /**
     * Create instance of the lucene analyzer with provided arguments
     *
     * @param clazz          The analyzer class
     * @param vcParamClasses The parameter classes
     * @param vcParamValues  The parameter values
     * @param warnOnError    true if an error should be treated as a warning
     * @return The lucene analyzer
     */
    static <T extends Analyzer> T createInstance(final Class<T> clazz, final Class<?>[] vcParamClasses,
                                                 final Object[] vcParamValues, final boolean warnOnError) {

        final String className = clazz.getName();

        MethodType constructorType = methodType(void.class);
        for (final Class<?> vcParamClazz : vcParamClasses) {
            constructorType = constructorType.appendParameterTypes(vcParamClazz);
        }

        try {
            final MethodHandle methodHandle = LOOKUP.findConstructor(clazz, constructorType);
            if (LOG.isDebugEnabled()) {
                LOG.debug("Using analyzer {}", className);
            }
            return (T) methodHandle.invokeWithArguments(vcParamValues);
        } catch (final NoSuchMethodException e) {
            final String message = "Could not find matching analyzer class constructor %s: %s".formatted(className, e.getMessage());
            if (warnOnError) {
                LOG.warn("{}. Will retry...", message);
            } else {
                LOG.error(message, e);
            }
        } catch (final InterruptedException e) {
            // NOTE: must set interrupted flag
            Thread.currentThread().interrupt();
            final String message = "Exception while instantiating analyzer class %s: %s".formatted(className, e.getMessage());
            if (warnOnError) {
                LOG.warn("{}. Will retry...", message);
            } else {
                LOG.error(message, e);
            }
        } catch (final Throwable e) {
            final String message = "Exception while instantiating analyzer class %s: %s".formatted(className, e.getMessage());
            if (warnOnError) {
                LOG.warn("{}. Will retry...", message);
            } else {
                LOG.error(message, e);
            }
        }
        return null;
    }

    /**
     * Retrieve parameter info from all <param/> elements.
     *
     * @param config The <analyzer/> element from the provided configuration
     * @return List of triples key-value-valueType
     * @throws org.exist.indexing.lucene.AnalyzerConfig.ParameterException an invalid param element was found
     */
    static List<KeyTypedValue<?>> getAllConstructorParameters(final Element config) throws ParameterException {
        final List<KeyTypedValue<?>> parameters = new ArrayList<>();
        final NodeList params = config.getElementsByTagNameNS(CollectionConfiguration.NAMESPACE, PARAM_ELEMENT_NAME);

        // iterate over all <param/> elements
        for (int i = 0; i < params.getLength(); i++) {
            parameters.add(getConstructorParameter((Element) params.item(i)));
        }

        return parameters;
    }

    /**
     * Retrieve configuration information from one <param/> element. Type
     * information is used to construct actual data containing objects.
     *
     * @param param Element that represents <param/>
     * @return Record of key, value, and type(-class)
     * @throws org.exist.indexing.lucene.AnalyzerConfig.ParameterException issue with parameter type or value
     */
    static KeyTypedValue<?> getConstructorParameter(final Element param) throws ParameterException {
        // Get name of parameter, or empty string when not set
        final String name = param.getAttribute(NAME_ATTRIBUTE);

        // Get value type information of parameter, or empty string when not set
        final String type = param.getAttribute(TYPE_ATTRIBUTE);

        // Get actual value from attribute, or empty string when not set
        final String value = param.getAttribute(PARAM_VALUE_ENTRY);

        // String or no type is provided, assume string.
        if (type.isBlank() || "java.lang.String".equals(type)) {
            if (value.isEmpty()) {
                throw new ParameterException("The 'value' attribute must exist and must contain String value.");
            }
            return new KeyTypedValue<>(name, value, String.class);
        }

        return switch (type) {
            case "java.lang.reflect.Field" -> {
                if (value.isEmpty()) {
                    throw new ParameterException("The 'value' attribute must exist and must contain a full class name.");
                }

                // Use reflection
                // - retrieve class name from the value field
                // - retrieve field name from the value field
                final String clazzName = value.substring(0, value.lastIndexOf('.'));
                final String fieldName = value.substring(value.lastIndexOf('.') + 1);
                try {
                    // Retrieve value from Field
                    final Class<?> fieldClazz = Class.forName(clazzName);
                    final Field field = fieldClazz.getField(fieldName);
                    final Object fValue = field.get(fieldClazz.getDeclaredConstructor().newInstance());
                    yield new KeyTypedValue<>(name, fValue, Object.class);

                } catch (final NoSuchFieldException | NoSuchFieldError e) {
                    if (clazzName.contains("lucene") && clazzName.contains("Version")) {
                        throw new ParameterException("Lucene Version constants (e.g. LUCENE_4_10_4) were removed in Lucene 10. "
                                + "Use analyzers that do not require a Version parameter.", e);
                    }
                    throw new ParameterException(e.getMessage(), e);
                } catch (final ClassNotFoundException | InstantiationException |
                               IllegalAccessException | NoSuchMethodException |
                               InvocationTargetException reflectiveOperationException) {
                    throw new ParameterException(reflectiveOperationException.getMessage(), reflectiveOperationException);
                }
            }
            case "java.io.File" -> {
                if (value.isEmpty()) {
                    throw new ParameterException("The 'value' attribute must exist and must contain a file name.");
                }

                LOG.info("Type '{}' has been deprecated in recent Lucene versions, "
                        + "please use 'java.io.FileReader' (short 'file') instead.", type);

                yield new KeyTypedValue<>(name, new File(value), File.class);
            }
            case "java.io.FileReader", "file" -> {
                if (value.isEmpty()) {
                    throw new ParameterException("The 'value' attribute must exist and must contain a file name.");
                }

                try {
                    final String fileContent = Files.readString(Path.of(value), StandardCharsets.UTF_8);
                    yield new KeyTypedValue<>(name, new StringReader(fileContent), Reader.class);

                } catch (final IOException ex) {
                    LOG.error("Error reading file '{}'. {}", value, ex.getMessage());
                    yield null;
                }
            }
            case "java.util.Set" -> {
                LOG.info("Type '{}' has been deprecated in recent Lucene versions, "
                        + "please use 'org.apache.lucene.analysis.CharArraySet' (short 'set') instead.", type);

                final Set<String> s = getConstructorParameterSetValues(param);
                yield new KeyTypedValue<>(name, s, Set.class);
            }
            case "java.lang.String[]" -> {
                final String[] ary = getConstructorParameterStringArrayValues(param);
                yield new KeyTypedValue<>(name, ary, String[].class);
            }
            case "char[]" -> {
                final char[] ary = getConstructorParameterCharArrayValues(param);
                yield new KeyTypedValue<>(name, ary, char[].class);
            }
            case "org.apache.lucene.analysis.util.CharArraySet", "org.apache.lucene.analysis.CharArraySet", "set" -> {
                // This is mandatory to use instead of a normal Set since Lucene 4
                final CharArraySet s = getConstructorParameterCharArraySetValues(param);
                yield new KeyTypedValue<>(name, s, CharArraySet.class);
            }
            case "java.lang.Integer" -> {
                if (value.isEmpty()) {
                    throw new ParameterException("The 'value' attribute must exist and must contain an integer value.");
                }
                try {
                    final Integer n = Integer.parseInt(value);
                    yield new KeyTypedValue<>(name, n, Integer.class);
                } catch (final NumberFormatException ex) {
                    LOG.error("Value {} could not be converted to an integer. {}", value, ex.getMessage());
                    yield null;
                }
            }
            case "int" -> {
                if (value.isEmpty()) {
                    throw new ParameterException("The 'value' attribute must exist and must contain an int value.");
                }
                try {
                    final Integer n = Integer.parseInt(value);
                    yield new KeyTypedValue<>(name, n, int.class);
                } catch (final NumberFormatException ex) {
                    LOG.error("Value {} could not be converted to an int. {}", value, ex.getMessage());
                    yield null;
                }
            }
            case "java.lang.Boolean" -> {
                if (value.isEmpty()) {
                    throw new ParameterException("The 'value' attribute must exist and must contain a Boolean value.");
                }
                final Boolean b1 = Boolean.parseBoolean(value);
                yield new KeyTypedValue<>(name, b1, Boolean.class);
            }
            case "boolean" -> {
                if (value.isEmpty()) {
                    throw new ParameterException("The 'value' attribute must exist and must contain a boolean value.");
                }
                final Boolean b2 = Boolean.parseBoolean(value);
                yield new KeyTypedValue<>(name, b2, boolean.class);
            }
            default -> {
                // FallBack there was no match
                if (value.isEmpty()) {
                    throw new ParameterException("The 'value' attribute must exist and must contain a value.");
                }

                try {
                    //if the type is an Enum then use valueOf()
                    final Class clazz = Class.forName(type);
                    if (clazz.isEnum()) {
                        yield new KeyTypedValue<>(name, Enum.valueOf(clazz, value), clazz);
                    }
                    //default, assume java.lang.String
                    yield new KeyTypedValue<>(name, value, String.class);
                } catch (final ClassNotFoundException cnfe) {
                    throw new ParameterException("Class for type: %s not found. %s".formatted(type, cnfe.getMessage()), cnfe);
                }
            }
        };
    }

    /**
     * Get parameter configuration data as standard Java (Hash)Set.
     *
     * @param param The parameter-configuration element.
     * @return Set of parameter values
     */
    private static Set<String> getConstructorParameterSetValues(final Element param) {
        final Set<String> set = new HashSet<>();
        final NodeList values = param.getElementsByTagNameNS(CollectionConfiguration.NAMESPACE, PARAM_VALUE_ENTRY);
        for (int i = 0; i < values.getLength(); i++) {
            final Element value = (Element) values.item(i);
            set.add(value.getTextContent());
        }

        return set;
    }

    /**
     * Get parameter configuration data as a String[].
     *
     * @param param The parameter-configuration element.
     * @return Parameter data as String[]
     */
    private static String[] getConstructorParameterStringArrayValues(final Element param) {
        final NodeList values = param.getElementsByTagNameNS(CollectionConfiguration.NAMESPACE, PARAM_VALUE_ENTRY);
        final String[] ary = new String[values.getLength()];
        for (int i = 0; i < values.getLength(); i++) {
            final Element value = (Element) values.item(i);
            ary[i] = value.getTextContent();
        }
        return ary;
    }

    /**
     * Get parameter configuration data as a char[].
     *
     * @param param The parameter-configuration element.
     * @return Parameter data as char[]
     */
    private static char[] getConstructorParameterCharArrayValues(final Element param) throws ParameterException {
        final NodeList values = param.getElementsByTagNameNS(CollectionConfiguration.NAMESPACE, PARAM_VALUE_ENTRY);
        final char[] ary = new char[values.getLength()];
        for (int i = 0; i < values.getLength(); i++) {
            final Element value = (Element) values.item(i);
            final String s = value.getTextContent();
            if (s == null || s.isEmpty()) {
                throw new ParameterException("The 'value[" + (i + 1) + "]' must be a single character.");
            }
            ary[i] = s.charAt(0);
        }
        return ary;
    }

    /**
     * Get parameter configuration data as a Lucene CharArraySet.
     *
     * @param param The parameter-configuration element.
     * @return Parameter data as Lucene CharArraySet
     */
    private static CharArraySet getConstructorParameterCharArraySetValues(final Element param) {
        final Set<String> set = getConstructorParameterSetValues(param);
        return CharArraySet.copy(set);
    }

    public Analyzer getAnalyzerById(final String id) {
        return analyzers.get(id);
    }

    public Analyzer getDefaultAnalyzer() {
        return defaultAnalyzer;
    }

    /**
     * Set default the analyzer.
     *
     * @param analyzer Lucene analyzer
     */
    public void setDefaultAnalyzer(final Analyzer analyzer) {
        defaultAnalyzer = analyzer;
    }

    /**
     * Parse {@code <analyzer/>} element and register configured analyzer.
     *
     * @param config The analyzer element from .xconf file.
     * @throws DatabaseConfigurationException Something unexpected happened.
     */
    public void addAnalyzer(final Element config) throws DatabaseConfigurationException {
        addAnalyzer(config, (severity, message) -> { });
    }

    /**
     * As {@link #addAnalyzer(Element)}, telling {@code problems} what it could not do as written.
     *
     * @param config The analyzer element
     * @param problems receives the severity and a reason
     * @throws DatabaseConfigurationException Something unexpected happened.
     */
    public void addAnalyzer(final Element config, final BiConsumer<IndexConfigurationProblem.Severity, String> problems)
            throws DatabaseConfigurationException {

        // Configure lucene analyzer with configuration
        final Analyzer analyzer = configureAnalyzer(config, problems);
        if (analyzer == null) {
            return;
        }

        // Get (optional) id-attribute of analyzer
        final String id = config.getAttribute(ID_ATTRIBUTE);

        // If no ID is provided, register as default analyzer
        // else register analyzer
        if (id.isBlank()) {
            setDefaultAnalyzer(analyzer);
        } else {
            analyzers.put(id, analyzer);
        }
    }

    /**
     * CLass for containing the Triple : key (name), corresponding value and
     * class type of value.
     */
    record KeyTypedValue<T>(String key, T value, Class<T> valueClass) {
    }

    /**
     * Exception class to for reporting problems with the parameters.
     */
    static class ParameterException extends Exception {

        @Serial
        private static final long serialVersionUID = -4823392401966008877L;

        public ParameterException(final String message) {
            super(message);
        }

        public ParameterException(final String message, final Throwable cause) {
            super(message, cause);
        }
    }
}
