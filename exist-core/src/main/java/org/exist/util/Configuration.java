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
package org.exist.util;

import com.evolvedbinary.j8fu.tuple.Tuple2;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import org.exist.backup.SystemExport;
import org.exist.collections.CollectionCache;
import org.exist.repo.Deployment;

import org.exist.resolver.ResolverFactory;
import org.exist.start.Main;
import org.exist.security.ExternalAccess;
import org.exist.security.Submission;
import org.exist.source.UrlConnections;
import org.exist.storage.BrokerPoolConstants;
import org.exist.storage.lock.LockManager;
import org.exist.storage.lock.LockTable;
import org.exist.util.io.ContentFilePool;
import org.exist.xquery.Expression;
import org.exist.xquery.ModuleFactory;
import org.exist.xquery.ModuleRegistration;
import org.exist.xquery.PerformanceStats;
import org.exist.xquery.XQueryWatchDog;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.w3c.dom.NodeList;

import org.xml.sax.ErrorHandler;
import org.xml.sax.InputSource;
import org.xml.sax.SAXException;
import org.xml.sax.SAXParseException;
import org.xml.sax.XMLReader;

import org.exist.Indexer;
import org.exist.indexing.IndexFactory;
import org.exist.indexing.IndexManager;
import org.exist.dom.memtree.SAXAdapter;
import org.exist.scheduler.JobConfig;
import org.exist.scheduler.JobException;
import org.exist.storage.DBBroker;
import org.exist.storage.DefaultCacheManager;
import org.exist.storage.IndexSpec;
import org.exist.storage.NativeBroker;
import org.exist.storage.XQueryPool;
import org.exist.storage.serializers.CustomMatchListenerFactory;
import org.exist.storage.serializers.Serializer;
import org.exist.validation.GrammarPool;
import org.exist.xmldb.DatabaseImpl;
import org.exist.xslt.TransformerFactoryAllocator;

import java.io.IOException;
import java.io.InputStream;

import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.HashSet;
import java.util.Map.Entry;
import java.util.Optional;
import java.util.Properties;
import java.util.ServiceLoader;
import java.util.Set;
import java.util.function.Function;

import org.jspecify.annotations.Nullable;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;

import org.exist.Namespaces;
import org.exist.scheduler.JobType;
import org.xmlresolver.Resolver;

import static com.evolvedbinary.j8fu.tuple.Tuple.Tuple;
import static java.lang.Boolean.FALSE;
import static java.lang.Boolean.TRUE;
import static javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING;
import static org.exist.Namespaces.XPATH_FUNCTIONS_NS;
import static org.exist.scheduler.JobConfig.JOB_CLASS_ATTRIBUTE;
import static org.exist.scheduler.JobConfig.JOB_CRON_TRIGGER_ATTRIBUTE;
import static org.exist.scheduler.JobConfig.JOB_DELAY_ATTRIBUTE;
import static org.exist.scheduler.JobConfig.JOB_NAME_ATTRIBUTE;
import static org.exist.scheduler.JobConfig.JOB_PERIOD_ATTRIBUTE;
import static org.exist.scheduler.JobConfig.JOB_REPEAT_ATTRIBUTE;
import static org.exist.scheduler.JobConfig.JOB_TYPE_ATTRIBUTE;
import static org.exist.scheduler.JobConfig.JOB_UNSCHEDULE_ON_EXCEPTION;
import static org.exist.scheduler.JobConfig.JOB_XQUERY_ATTRIBUTE;
import static org.exist.scheduler.JobConfig.PROPERTY_SCHEDULER_JOBS;
import static org.exist.storage.BrokerFactory.PROPERTY_DATABASE;
import static org.exist.Indexer.CONFIGURATION_INDEX_ELEMENT_NAME;
import static org.exist.Indexer.PRESERVE_WS_MIXED_CONTENT_ATTRIBUTE;
import static org.exist.Indexer.PROPERTY_INDEXER_CONFIG;
import static org.exist.Indexer.PROPERTY_PRESERVE_WS_MIXED_CONTENT;
import static org.exist.Indexer.PROPERTY_SUPPRESS_WHITESPACE;
import static org.exist.Indexer.SUPPRESS_WHITESPACE_ATTRIBUTE;
import static org.exist.collections.CollectionCache.PROPERTY_CACHE_SIZE_BYTES;
import static org.exist.storage.BrokerPoolConstants.CONFIGURATION_CONNECTION_ELEMENT_NAME;
import static org.exist.storage.BrokerPoolConstants.DATA_DIR_ATTRIBUTE;
import static org.exist.storage.BrokerPoolConstants.DISK_SPACE_MIN_PROPERTY;
import static org.exist.storage.BrokerPoolConstants.MAX_CONNECTIONS_ATTRIBUTE;
import static org.exist.storage.BrokerPoolConstants.MIN_CONNECTIONS_ATTRIBUTE;
import static org.exist.storage.BrokerPoolConstants.PROPERTY_COLLECTION_CACHE_SIZE;
import static org.exist.storage.BrokerPoolConstants.PROPERTY_DATA_DIR;
import static org.exist.storage.BrokerPoolConstants.PROPERTY_MAX_CONNECTIONS;
import static org.exist.storage.BrokerPoolConstants.PROPERTY_MIN_CONNECTIONS;
import static org.exist.storage.BrokerPoolConstants.PROPERTY_NODES_BUFFER;
import static org.exist.storage.BrokerPoolConstants.PROPERTY_PAGE_SIZE;
import static org.exist.storage.BrokerPoolConstants.PROPERTY_RECOVERY_CHECK;
import static org.exist.storage.BrokerPoolConstants.PROPERTY_RECOVERY_ENABLED;
import static org.exist.storage.BrokerPoolConstants.PROPERTY_RECOVERY_FORCE_RESTART;
import static org.exist.storage.BrokerPoolConstants.PROPERTY_RECOVERY_GROUP_COMMIT;
import static org.exist.storage.BrokerPoolConstants.PROPERTY_SHUTDOWN_DELAY;
import static org.exist.storage.BrokerPoolConstants.PROPERTY_STARTUP_TRIGGERS;
import static org.exist.storage.BrokerPoolConstants.PROPERTY_SYNC_PERIOD;
import static org.exist.storage.BrokerPoolConstants.RECOVERY_ENABLED_ATTRIBUTE;
import static org.exist.storage.BrokerPoolConstants.RECOVERY_FORCE_RESTART_ATTRIBUTE;
import static org.exist.storage.BrokerPoolConstants.RECOVERY_GROUP_COMMIT_ATTRIBUTE;
import static org.exist.storage.BrokerPoolConstants.RECOVERY_POST_RECOVERY_CHECK;
import static org.exist.storage.BrokerPoolConstants.SHUTDOWN_DELAY_ATTRIBUTE;
import static org.exist.storage.BrokerPoolConstants.SYNC_PERIOD_ATTRIBUTE;
import static org.exist.storage.DBBroker.POSIX_CHOWN_RESTRICTED_ATTRIBUTE;
import static org.exist.storage.DBBroker.POSIX_CHOWN_RESTRICTED_PROPERTY;
import static org.exist.storage.DBBroker.PRESERVE_ON_COPY_ATTRIBUTE;
import static org.exist.storage.DBBroker.PRESERVE_ON_COPY_PROPERTY;
import static org.exist.storage.DBBroker.PROPERTY_XUPDATE_CONSISTENCY_CHECKS;
import static org.exist.storage.DBBroker.PROPERTY_XUPDATE_FRAGMENTATION_FACTOR;
import static org.exist.storage.DBBroker.PreserveType;
import static org.exist.storage.DBBroker.XUPDATE_CONSISTENCY_CHECKS_ATTRIBUTE;
import static org.exist.storage.DBBroker.XUPDATE_FRAGMENTATION_FACTOR_ATTRIBUTE;
import static org.exist.storage.DefaultCacheManager.CACHE_CHECK_MAX_SIZE_ATTRIBUTE;
import static org.exist.storage.DefaultCacheManager.CACHE_SIZE_ATTRIBUTE;
import static org.exist.storage.DefaultCacheManager.DEFAULT_CACHE_CHECK_MAX_SIZE_STRING;
import static org.exist.storage.DefaultCacheManager.PROPERTY_CACHE_CHECK_MAX_SIZE;
import static org.exist.storage.DefaultCacheManager.PROPERTY_CACHE_SIZE;
import static org.exist.storage.DefaultCacheManager.SHRINK_THRESHOLD_ATTRIBUTE;
import static org.exist.storage.DefaultCacheManager.SHRINK_THRESHOLD_PROPERTY;
import static org.exist.storage.NativeBroker.INDEX_DEPTH_ATTRIBUTE;
import static org.exist.storage.NativeBroker.INDEX_SCAN_LIMIT_ATTRIBUTE;
import static org.exist.storage.NativeBroker.PROPERTY_INDEX_DEPTH;
import static org.exist.storage.NativeBroker.PROPERTY_INDEX_SCAN_LIMIT;
import static org.exist.storage.NativeValueIndex.INDEX_CASE_SENSITIVE_ATTRIBUTE;
import static org.exist.storage.NativeValueIndex.PROPERTY_INDEX_CASE_SENSITIVE;
import static org.exist.storage.XQueryPool.MAX_STACK_SIZE_ATTRIBUTE;
import static org.exist.storage.XQueryPool.POOL_SIZE_ATTTRIBUTE;
import static org.exist.storage.XQueryPool.PROPERTY_MAX_STACK_SIZE;
import static org.exist.storage.journal.Journal.PROPERTY_RECOVERY_JOURNAL_DIR;
import static org.exist.storage.journal.Journal.PROPERTY_RECOVERY_SIZE_LIMIT;
import static org.exist.storage.journal.Journal.PROPERTY_RECOVERY_SYNC_ON_COMMIT;
import static org.exist.storage.journal.Journal.RECOVERY_JOURNAL_DIR_ATTRIBUTE;
import static org.exist.storage.journal.Journal.RECOVERY_SIZE_LIMIT_ATTRIBUTE;
import static org.exist.storage.journal.Journal.RECOVERY_SYNC_ON_COMMIT_ATTRIBUTE;
import static org.exist.storage.serializers.Serializer.ADD_EXIST_ID_ATTRIBUTE;
import static org.exist.storage.serializers.Serializer.COMPRESS_OUTPUT_ATTRIBUTE;
import static org.exist.storage.serializers.Serializer.ENABLE_XINCLUDE_ATTRIBUTE;
import static org.exist.storage.serializers.Serializer.ENABLE_XSL_ATTRIBUTE;
import static org.exist.storage.serializers.Serializer.INDENT_ATTRIBUTE;
import static org.exist.storage.serializers.Serializer.OMIT_XML_DECLARATION_ATTRIBUTE;
import static org.exist.storage.serializers.Serializer.OUTPUT_DOCTYPE_ATTRIBUTE;
import static org.exist.storage.serializers.Serializer.PROPERTY_ADD_EXIST_ID;
import static org.exist.storage.serializers.Serializer.PROPERTY_COMPRESS_OUTPUT;
import static org.exist.storage.serializers.Serializer.PROPERTY_ENABLE_XINCLUDE;
import static org.exist.storage.serializers.Serializer.PROPERTY_ENABLE_XSL;
import static org.exist.storage.serializers.Serializer.PROPERTY_INDENT;
import static org.exist.storage.serializers.Serializer.PROPERTY_OMIT_XML_DECLARATION;
import static org.exist.storage.serializers.Serializer.PROPERTY_OUTPUT_DOCTYPE;
import static org.exist.storage.serializers.Serializer.PROPERTY_TAG_MATCHING_ATTRIBUTES;
import static org.exist.storage.serializers.Serializer.PROPERTY_TAG_MATCHING_ELEMENTS;
import static org.exist.storage.serializers.Serializer.TAG_MATCHING_ATTRIBUTES_ATTRIBUTE;
import static org.exist.storage.serializers.Serializer.TAG_MATCHING_ELEMENTS_ATTRIBUTE;
import static org.exist.util.HtmlToXmlParser.HTML_TO_XML_PARSER_CLASS_ATTRIBUTE;
import static org.exist.util.HtmlToXmlParser.HTML_TO_XML_PARSER_ELEMENT;
import static org.exist.util.HtmlToXmlParser.HTML_TO_XML_PARSER_FEATURES_ELEMENT;
import static org.exist.util.HtmlToXmlParser.HTML_TO_XML_PARSER_FEATURES_PROPERTY;
import static org.exist.util.HtmlToXmlParser.HTML_TO_XML_PARSER_PROPERTIES_ELEMENT;
import static org.exist.util.HtmlToXmlParser.HTML_TO_XML_PARSER_PROPERTIES_PROPERTY;
import static org.exist.util.HtmlToXmlParser.HTML_TO_XML_PARSER_PROPERTY;
import static org.exist.util.ParametersExtractor.PARAMETER_ELEMENT_NAME;
import static org.exist.util.XMLReaderObjectFactory.PROPERTY_VALIDATION_MODE;
import static org.exist.util.XMLReaderPool.XmlParser.XML_PARSER_ELEMENT;
import static org.exist.util.XMLReaderPool.XmlParser.XML_PARSER_FEATURES_ELEMENT;
import static org.exist.util.XMLReaderPool.XmlParser.XML_PARSER_FEATURES_PROPERTY;
import static org.exist.util.io.ContentFilePool.PROPERTY_IN_MEMORY_SIZE;
import static org.exist.util.io.VirtualTempPath.DEFAULT_IN_MEMORY_SIZE;
import static org.exist.xquery.FunctionFactory.DISABLE_DEPRECATED_FUNCTIONS_ATTRIBUTE;
import static org.exist.xquery.FunctionFactory.DISABLE_DEPRECATED_FUNCTIONS_BY_DEFAULT;
import static org.exist.xquery.FunctionFactory.ENABLE_JAVA_BINDING_ATTRIBUTE;
import static org.exist.xquery.FunctionFactory.PROPERTY_DISABLE_DEPRECATED_FUNCTIONS;
import static org.exist.xquery.FunctionFactory.PROPERTY_ENABLE_JAVA_BINDING;
import static org.exist.xquery.XQueryContext.BUILT_IN_MODULE_CLASS_ATTRIBUTE;
import static org.exist.xquery.XQueryContext.BUILT_IN_MODULE_SOURCE_ATTRIBUTE;
import static org.exist.xquery.XQueryContext.BUILT_IN_MODULE_URI_ATTRIBUTE;
import static org.exist.xquery.XQueryContext.ENABLE_QUERY_REWRITING_ATTRIBUTE;
import static org.exist.xquery.XQueryContext.ENFORCE_INDEX_USE_ATTRIBUTE;
import static org.exist.xquery.XQueryContext.PROPERTY_BUILT_IN_MODULES;
import static org.exist.xquery.XQueryContext.PROPERTY_ENABLE_QUERY_REWRITING;
import static org.exist.xquery.XQueryContext.PROPERTY_ENFORCE_INDEX_USE;
import static org.exist.xquery.XQueryContext.PROPERTY_MODULE_PARAMETERS;
import static org.exist.xquery.XQueryContext.PROPERTY_MODULE_REGISTRATIONS;
import static org.exist.xquery.XQueryContext.PROPERTY_RESOLVE_NAMESPACE_AS_URL;
import static org.exist.xquery.XQueryContext.PROPERTY_STATIC_MODULE_MAP;
import static org.exist.xquery.XQueryContext.PROPERTY_URL_CONNECT_TIMEOUT;
import static org.exist.xquery.XQueryContext.PROPERTY_URL_READ_TIMEOUT;
import static org.exist.xquery.XQueryContext.PROPERTY_XQUERY_BACKWARD_COMPATIBLE;
import static org.exist.xquery.XQueryContext.PROPERTY_XQUERY_RAISE_ERROR_ON_FAILED_RETRIEVAL;
import static org.exist.xquery.XQueryContext.RESOLVE_NAMESPACE_AS_URL_ATTRIBUTE;
import static org.exist.xquery.XQueryContext.RESOLVE_NAMESPACE_AS_URL_DEFAULT;
import static org.exist.xquery.XQueryContext.URL_CONNECT_TIMEOUT_ATTRIBUTE;
import static org.exist.xquery.XQueryContext.URL_READ_TIMEOUT_ATTRIBUTE;
import static org.exist.xquery.XQueryContext.XQUERY_BACKWARD_COMPATIBLE_ATTRIBUTE;
import static org.exist.xquery.XQueryContext.XQUERY_RAISE_ERROR_ON_FAILED_RETRIEVAL_ATTRIBUTE;
import static org.exist.xquery.XQueryContext.XQUERY_RAISE_ERROR_ON_FAILED_RETRIEVAL_DEFAULT;
import static org.exist.xquery.XQueryWatchDog.PROPERTY_OUTPUT_SIZE_LIMIT;
import static org.exist.xquery.XQueryWatchDog.PROPERTY_QUERY_TIMEOUT;
import static org.exist.xslt.TransformerFactoryAllocator.CONFIGURATION_TRANSFORMER_ATTRIBUTE_ELEMENT_NAME;
import static org.exist.xslt.TransformerFactoryAllocator.PROPERTY_CACHING_ATTRIBUTE;
import static org.exist.xslt.TransformerFactoryAllocator.PROPERTY_TRANSFORMER_ATTRIBUTES;
import static org.exist.xslt.TransformerFactoryAllocator.PROPERTY_TRANSFORMER_CLASS;
import static org.exist.xslt.TransformerFactoryAllocator.TRANSFORMER_CACHING_ATTRIBUTE;
import static org.exist.xslt.TransformerFactoryAllocator.TRANSFORMER_CLASS_ATTRIBUTE;


public class Configuration implements ErrorHandler {
    public static final String BINARY_CACHE_CLASS_PROPERTY = "binary.cache.class";
    public static final String PROPERTY_VECTOR_MODELS = "vector.models";
    private static final String PRP_DETAILS = "{}: {}";
    private static final Logger LOG = LogManager.getLogger(Configuration.class); //Logger

    /** The smallest index-scan-limit that is not warned about. */
    private static final int RECOMMENDED_MIN_INDEX_SCAN_LIMIT = 8;
    private static final String XQUERY_CONFIGURATION_ELEMENT_NAME = "xquery";
    private static final String XQUERY_BUILTIN_MODULES_CONFIGURATION_MODULES_ELEMENT_NAME = "builtin-modules";
    private static final String XQUERY_BUILTIN_MODULES_CONFIGURATION_MODULE_ELEMENT_NAME = "module";
    private static final String CANNOT_CONVERT_VALUE_TO_INTEGER = "Cannot convert {} value to integer: {}";
    private static final String ORG_EXIST_STORAGE_STARTUP_TRIGGER = "org.exist.storage.StartupTrigger";
    private static final String ERROR_READING_CONFIGURATION_FILE_LINE = "Error occurred while reading configuration file [line: {}]:{}";

    private final Map<String, Object> config = new HashMap<>(); //Configuration

    protected Optional<Path> configFilePath = Optional.empty();
    protected Optional<Path> existHome = Optional.empty();

    /** The parsed conf.xml document, retained for {@code system:get-configuration()} et al. */
    private Document configurationDocument;

    public Configuration() throws DatabaseConfigurationException {
        this(DatabaseImpl.CONF_XML, Optional.empty());
    }

    public Configuration(@Nullable String configFilename) throws DatabaseConfigurationException {
        this(configFilename, Optional.empty());
    }

    public Configuration(@Nullable String configFilename, Optional<Path> existHomeDirname)
            throws DatabaseConfigurationException {
        InputStream is = null;
        try {
            if (configFilename == null) {
                // Default file name
                configFilename = DatabaseImpl.CONF_XML;
            }

            existHomeDirname = existHomeDirname.map(Path::normalize);

            // firstly, try to read configuration from file. Guess the
            // location if necessary
            existHome = existHomeDirname.map(Optional::of)
                    .orElse(ConfigurationHelper.getExistHome(configFilename));

            if (existHome.isEmpty()) {

                // EB: try to create existHome based on location of config file
                // when config file points to absolute file location
                final Path absoluteConfigFile = Path.of(configFilename);

                if (absoluteConfigFile.isAbsolute() && Files.exists(absoluteConfigFile) && Files.isReadable(absoluteConfigFile)) {
                    existHome = Optional.of(absoluteConfigFile.getParent());
                    configFilename = FileUtils.fileName(absoluteConfigFile);
                }
            }

            Path configFile = Path.of(configFilename);

            if (!configFile.isAbsolute() && existHome.isPresent()) {

                // try the passed or constructed existHome first
                configFile = existHome.get().resolve(configFilename);

                if (!Files.exists(configFile)) {
                    configFile = existHome.get().resolve(Main.CONFIG_DIR_NAME).resolve(configFilename);
                }
            }

            if (Files.exists(configFile) && Files.isReadable(configFile)) {
                configFilePath = Optional.of(configFile.toAbsolutePath());
                is = Files.newInputStream(configFile);
            }

            // otherwise, secondly try to read the configuration from a file within the
            // classpath
            if (is == null) {
                try {
                    is = Configuration.class.getClassLoader().getResourceAsStream(configFilename);

                    if (is != null) {
                        LOG.info("Reading configuration from classloader");
                        configFilePath = Optional.of(Path.of(Configuration.class.getClassLoader().getResource(configFilename).toURI()));
                        existHome = configFilePath.map(p -> p.getParent().getParent());
                    }
                } catch (final Exception e) {
                    // EB: ignore and go forward, e.g. in case there is an absolute
                    // file name for configFileName
                    LOG.debug("Error reading configuration from classloader: {}", e.getMessage(), e);
                }
            }

            if (is == null) {
                throw new DatabaseConfigurationException("Unable to read configuration file at " + configFile);
            }

            LOG.info("Reading configuration from file {}", configFilePath.map(Path::toString).orElse("Unknown"));

            // set dbHome to parent of the conf file found, to resolve relative
            // path from conf file
            final Optional<Path> existHomePath = configFilePath.map(Path::getParent);

            // initialize xml parser
            // we use eXist's in-memory DOM implementation to work
            // around a bug in Xerces
            final SAXParserFactory factory = ExistSAXParserFactory.getSAXParserFactory();
            factory.setNamespaceAware(true);

            final InputSource src = new InputSource(is);
            final SAXParser parser = factory.newSAXParser();
            final XMLReader reader = parser.getXMLReader();

            reader.setFeature("http://xml.org/sax/features/external-general-entities", false);
            reader.setFeature("http://xml.org/sax/features/external-parameter-entities", false);
            reader.setFeature(FEATURE_SECURE_PROCESSING, true);

            final SAXAdapter adapter = new SAXAdapter((Expression) null);
            reader.setContentHandler(adapter);
            reader.setProperty(Namespaces.SAX_LEXICAL_HANDLER, adapter);
            reader.parse(src);

            final Document doc = adapter.getDocument();
            this.configurationDocument = doc;

            SchemaVersion.logDocumentVersion(LOG, doc.getDocumentElement(), SchemaVersion.CONF,
                    configFilePath.map(p -> "conf.xml (" + p + ")").orElse("conf.xml"));

            //indexer settings
            configureElement(doc, Indexer.CONFIGURATION_ELEMENT_NAME, element -> configureIndexer(doc, element));
            //scheduler settings
            configureElement(doc, JobConfig.CONFIGURATION_ELEMENT_NAME, this::configureScheduler);
            //db connection settings
            configureElement(doc, CONFIGURATION_CONNECTION_ELEMENT_NAME, element -> configureBackend(existHomePath, element));
            // lock-table settings
            configureElement(doc, "lock-manager", this::configureLockManager);
            // repository settings
            configureElement(doc, "repository", this::configureRepository);
            // binary manager settings
            configureElement(doc, "binary-manager", this::configureBinaryManager);
            // transformer settings
            configureElement(doc, TransformerFactoryAllocator.CONFIGURATION_ELEMENT_NAME, this::configureTransformer);
            // saxon settings (most importantly license file for PE or EE features)
            configureElement(doc, SaxonConfiguration.SAXON_CONFIGURATION_ELEMENT_NAME, this::configureSaxon);
            // parser settings
            configureElement(doc, HtmlToXmlParser.PARSER_ELEMENT_NAME, this::configureParser);
            // serializer settings
            configureElement(doc, Serializer.CONFIGURATION_ELEMENT_NAME, this::configureSerializer);
            // XUpdate settings
            configureElement(doc, DBBroker.CONFIGURATION_ELEMENT_NAME, this::configureXUpdate);
            // XQuery settings
            configureElement(doc, XQUERY_CONFIGURATION_ELEMENT_NAME, this::configureXQuery);
            // Validation
            configureElement(doc, XMLReaderObjectFactory.CONFIGURATION_ELEMENT_NAME, element -> configureValidation(existHomePath, element));
            // RPC server
            configureElement(doc, "rpc-server", this::configureRpcServer);
            // Vector model registry
            configureElement(doc, "vector-models", this::configureVectorModels);
        } catch (final SAXException | IOException | ParserConfigurationException e) {
            LOG.error("error while reading config file: {}", configFilename, e);
            throw new DatabaseConfigurationException(e.getMessage(), e);
        } finally {
            if (is != null) {
                try {
                    is.close();
                } catch (final IOException ioe) {
                    LOG.error(ioe);
                }
            }
        }
    }

    @FunctionalInterface
    interface ElementConfigurationAction {
        void apply(Element element) throws DatabaseConfigurationException;
    }
    private void configureElement(final Document doc, final String elementName, final ElementConfigurationAction action)
            throws DatabaseConfigurationException {
        configureFirstElement(doc.getElementsByTagName(elementName), action);
    }

    private void configureElement(final Element parent, final String elementName, final ElementConfigurationAction action)
            throws DatabaseConfigurationException {
        configureFirstElement(parent.getElementsByTagName(elementName), action);
    }

    private void configureFirstElement(final NodeList nodeList, final ElementConfigurationAction action)
            throws DatabaseConfigurationException {
        if (nodeList.getLength() > 0) {
            action.apply((Element)nodeList.item(0));
        }
    }

    /**
     * Parses an optional boolean attribute from an XML element. If the attribute is missing or empty, returns the default.
     * Otherwise, returns true for &quot;yes&quot; or &quot;true&quot; (case-insensitive), false for anything else.
     *
     * @param elem         The element
     * @param attrName     The attribute name
     * @param defaultValue The value when the attribute is missing or empty
     * @return The parsed boolean
     */
    public static boolean parseBooleanAttribute(final Element elem, final String attrName, final boolean defaultValue) {
        final String value = elem.getAttribute(attrName);
        if (value == null || value.isEmpty()) {
            return defaultValue;
        }
        return parseBoolean(value, defaultValue);
    }

    /**
     * Takes the passed string and converts it to a non-null <code>Boolean</code> object. If value is null, the specified default value is used.
     * Otherwise, Boolean.TRUE is returned if and only if the passed string equals &quot;yes&quot; or &quot;true&quot;, ignoring case.
     *
     * @param value        The string to parse
     * @param defaultValue The default if the string is null
     * @return The parsed <code>Boolean</code>
     */
    public static boolean parseBoolean(@Nullable final String value, final boolean defaultValue) {
        Boolean booleanValue = asBoolean(value);
        if (booleanValue == null)  {
            return defaultValue;
        }
        return booleanValue.booleanValue();
    }

    @Nullable
    private static Boolean asBoolean(@Nullable final String value) {
        if (value != null) {
            return Boolean.valueOf("yes".equalsIgnoreCase(value) || "true".equalsIgnoreCase(value));
        }
        return null;
    }

    @Nullable
    private static Integer asInteger(@Nullable final String value) {
        if (value != null) {
            try {
                return Integer.valueOf(value);
            } catch (NumberFormatException nfe) {
                LOG.warn("Cannot convert {} value to Integer", value, nfe);
            }
        }
        return null;
    }

    @Nullable
    private static Integer asIndexScanLimit(@Nullable final String value) {
        final Integer limit = asNonNegativeInteger(value);
        if (limit != null && limit > 0 && limit < RECOMMENDED_MIN_INDEX_SCAN_LIMIT) {
            LOG.warn("parameter index-scan-limit {} is low: about one record in {} gets an entry in the DOM index, "
                    + "which makes it much larger. {} or more is recommended, 0 turns the entries off",
                    limit, limit, RECOMMENDED_MIN_INDEX_SCAN_LIMIT);
        }
        return limit;
    }

    @Nullable
    private static Integer asNonNegativeInteger(@Nullable final String value) {
        final Integer integer = asInteger(value);
        if (integer != null && integer < 0) {
            LOG.warn("Negative value {} is not allowed, using the default", value);
            return null;
        }
        return integer;
    }

    @Nullable
    private static Long asLong(@Nullable final String value) {
        if (value != null) {
            try {
                return Long.valueOf(value);
            } catch (NumberFormatException nfe) {
                LOG.warn("Cannot convert {} value to Long", value, nfe);
            }
        }
        return null;
    }

    /**
     * Takes the passed string and converts it to a non-null <code>int</code> value. If value is null, the specified default value is used.
     * Otherwise, Boolean.TRUE is returned if and only if the passed string equals &quot;yes&quot; or &quot;true&quot;, ignoring case.
     *
     * @param value        The string to parse
     * @param defaultValue The default if the string is null or empty
     * @return The parsed <code>int</code>
     */
    public static int parseInt(@Nullable final String value, final int defaultValue) {
        if (value == null || value.isEmpty()) {
            return defaultValue;
        }

        try {
            return Integer.parseInt(value);
        } catch (final NumberFormatException e) {
            LOG.warn("Could not parse: {}, as an int: {}", value, e.getMessage());
            return defaultValue;
        }
    }

    private void configureLockManager(final Element lockManager) throws DatabaseConfigurationException {
        configureProperty(lockManager, "upgrade-check", LockManager.CONFIGURATION_UPGRADE_CHECK, Configuration::asBoolean, FALSE);
        configureProperty(lockManager, "warn-wait-on-read-for-write", LockManager.CONFIGURATION_WARN_WAIT_ON_READ_FOR_WRITE, Configuration::asBoolean, FALSE);
        configureProperty(lockManager, "paths-multi-writer", LockManager.CONFIGURATION_PATHS_MULTI_WRITER, Configuration::asBoolean, FALSE);

        configureElement(lockManager, "lock-table", lockTable -> {
            final boolean lockTableDisabled = parseBoolean(getConfigAttributeValue(lockTable, "disabled"), false);
            final int lockTableTraceStackDepth = parseInt(getConfigAttributeValue(lockTable, "trace-stack-depth"), 0);

            setProperty(LockTable.CONFIGURATION_DISABLED, lockTableDisabled);
            setProperty(LockTable.CONFIGURATION_TRACE_STACK_DEPTH, lockTableTraceStackDepth);
        });

        configureElement(lockManager, "document", document -> {
            final boolean documentUsePathLocks = parseBoolean(getConfigAttributeValue(document, "use-path-locks"), false);

            setProperty(LockManager.CONFIGURATION_PATH_LOCKS_FOR_DOCUMENTS, documentUsePathLocks);
        });
    }

    private void configureRepository(final Element element) {
        configureProperty(element, "root", Deployment.PROPERTY_APP_ROOT, root -> {
            if (root.isEmpty()) {
                return null;
            }
            if (root.endsWith("/")) {
                return root;
            }
            return root + "/";
        }, null);
    }

    private void configureBinaryManager(final Element binaryManager) throws DatabaseConfigurationException {
        configureElement(binaryManager, "cache", cache -> {
            final String binaryCacheClass = getConfigAttributeValue(cache, "class");
            setProperty(BINARY_CACHE_CLASS_PROPERTY, binaryCacheClass);
        });
    }

    private void configureXQuery(final Element xquery) throws DatabaseConfigurationException {
        //java binding
        configureProperty(xquery, ENABLE_JAVA_BINDING_ATTRIBUTE, PROPERTY_ENABLE_JAVA_BINDING);
        configureProperty(xquery, DISABLE_DEPRECATED_FUNCTIONS_ATTRIBUTE, PROPERTY_DISABLE_DEPRECATED_FUNCTIONS, Configuration::asBoolean, DISABLE_DEPRECATED_FUNCTIONS_BY_DEFAULT);
        configureProperty(xquery, ENABLE_QUERY_REWRITING_ATTRIBUTE, PROPERTY_ENABLE_QUERY_REWRITING);
        configureProperty(xquery, ENFORCE_INDEX_USE_ATTRIBUTE, PROPERTY_ENFORCE_INDEX_USE);
        configureProperty(xquery, XQUERY_BACKWARD_COMPATIBLE_ATTRIBUTE, PROPERTY_XQUERY_BACKWARD_COMPATIBLE);
        configureProperty(xquery, XQUERY_RAISE_ERROR_ON_FAILED_RETRIEVAL_ATTRIBUTE, PROPERTY_XQUERY_RAISE_ERROR_ON_FAILED_RETRIEVAL, Configuration::asBoolean, XQUERY_RAISE_ERROR_ON_FAILED_RETRIEVAL_DEFAULT);
        configureProperty(xquery, PerformanceStats.CONFIG_ATTR_TRACE, PerformanceStats.CONFIG_PROPERTY_TRACE);
        configureProperty(xquery, RESOLVE_NAMESPACE_AS_URL_ATTRIBUTE, PROPERTY_RESOLVE_NAMESPACE_AS_URL, Configuration::asBoolean, RESOLVE_NAMESPACE_AS_URL_DEFAULT);
        configureProperty(xquery, URL_CONNECT_TIMEOUT_ATTRIBUTE, PROPERTY_URL_CONNECT_TIMEOUT, Configuration::asNonNegativeInteger, UrlConnections.DEFAULT_CONNECT_TIMEOUT);
        configureProperty(xquery, URL_READ_TIMEOUT_ATTRIBUTE, PROPERTY_URL_READ_TIMEOUT, Configuration::asNonNegativeInteger, UrlConnections.DEFAULT_READ_TIMEOUT);
        configureProperty(xquery, Submission.SUBMISSION_ATTRIBUTE, Submission.PROPERTY_XQUERY_SUBMISSION, Submission::parse, Submission.DEFAULT);
        configureProperty(xquery, ExternalAccess.NETWORK_ACCESS_GROUP_ATTRIBUTE, ExternalAccess.PROPERTY_NETWORK_ACCESS_GROUP, ExternalAccess.NetworkAccessGroup::parse, ExternalAccess.NetworkAccessGroup.DEFAULT);

        // built-in-modules
        final Map<String, Class<?>> classMap = new HashMap<>();
        final Map<String, String> knownMappings = new HashMap<>();
        final Map<String, Map<String, List<? extends Object>>> moduleParameters = new HashMap<>();
        final Map<String, ModuleRegistration> moduleRegistrations = new LinkedHashMap<>();
        loadModuleClasses(xquery, classMap, knownMappings, moduleParameters, moduleRegistrations);
        setProperty(PROPERTY_BUILT_IN_MODULES, classMap);
        setProperty(PROPERTY_STATIC_MODULE_MAP, knownMappings);
        setProperty(PROPERTY_MODULE_PARAMETERS, moduleParameters);
        setProperty(PROPERTY_MODULE_REGISTRATIONS, List.copyOf(moduleRegistrations.values()));
    }

    /**
     * Read list of built-in modules from the configuration. This method will only make sure
     * that the specified module class exists and is a subclass of {@link org.exist.xquery.Module}.
     *
     * @param xquery              configuration root
     * @param modulesClassMap     map containing all classes of modules
     * @param modulesSourceMap    map containing all source uris to external resources
     * @param moduleRegistrations provenance record per Java module uri (active and
     *                            {@code enabled="no"}-suppressed), for {@code system:get-registered-modules()}
     * @throws DatabaseConfigurationException if one of the modules is configured incorrectly
     */
    private void loadModuleClasses(final Element xquery,
                                   final Map<String, Class<?>> modulesClassMap,
                                   final Map<String, String> modulesSourceMap,
                                   final Map<String, Map<String, List<? extends Object>>> moduleParameters,
                                   final Map<String, ModuleRegistration> moduleRegistrations
    ) throws DatabaseConfigurationException {
        // add the standard function module
        modulesClassMap.put(XPATH_FUNCTIONS_NS, org.exist.xquery.functions.fn.FnModule.class);
        moduleRegistrations.put(XPATH_FUNCTIONS_NS, new ModuleRegistration(XPATH_FUNCTIONS_NS,
                org.exist.xquery.functions.fn.FnModule.class.getName(), ModuleRegistration.SOURCE_BUILT_IN, true));

        // SPI-discovered modules: any JAR on the classpath that provides a ModuleFactory
        // implementation in META-INF/services/org.exist.xquery.ModuleFactory is auto-registered.
        // conf.xml entries processed below can override or suppress these entries.
        ServiceLoader.load(ModuleFactory.class, Configuration.class.getClassLoader())
                .forEach(factory -> {
                    final String uri = factory.getNamespaceURI();
                    if (!modulesClassMap.containsKey(uri)) {
                        modulesClassMap.put(uri, factory.getModuleClass());
                        moduleRegistrations.put(uri, new ModuleRegistration(uri,
                                factory.getModuleClass().getName(), ModuleRegistration.SOURCE_SPI, true));
                        LOG.debug("Auto-registered module '{}' via ModuleFactory SPI", uri);
                    }
                });

        // add other modules specified in configuration
        configureElement(xquery, XQUERY_BUILTIN_MODULES_CONFIGURATION_MODULES_ELEMENT_NAME, builtIn -> {

            final NodeList modules = builtIn.getElementsByTagName(XQUERY_BUILTIN_MODULES_CONFIGURATION_MODULE_ELEMENT_NAME);

            // iterate over all <module src= uri= class=> entries
            for (int i = 0; i < modules.getLength(); i++) {
                // Get element.
                final Element elem = (Element) modules.item(i);

                // Get attributes uri class and src
                final String uri = elem.getAttribute(BUILT_IN_MODULE_URI_ATTRIBUTE);

                // uri attribute is the identifier and is always required
                if (uri.isEmpty()) {
                    throw (new DatabaseConfigurationException("element 'module' requires an attribute 'uri'"));
                }

                // enabled="no" disables the module; also suppresses any SPI-discovered entry
                if ("no".equalsIgnoreCase(elem.getAttribute("enabled"))) {
                    LOG.debug("Module '{}' is disabled via enabled=\"no\", skipping", uri);
                    modulesClassMap.remove(uri);
                    final ModuleRegistration existing = moduleRegistrations.get(uri);
                    final String disabledClass = existing != null ? existing.className() : elem.getAttribute(BUILT_IN_MODULE_CLASS_ATTRIBUTE);
                    final String disabledSource = existing != null ? existing.source() : ModuleRegistration.SOURCE_CONF_XML;
                    moduleRegistrations.put(uri, new ModuleRegistration(uri, disabledClass, disabledSource, false));
                    continue;
                }

                final String clazz = elem.getAttribute(BUILT_IN_MODULE_CLASS_ATTRIBUTE);
                final String source = elem.getAttribute(BUILT_IN_MODULE_SOURCE_ATTRIBUTE);
                // either class or source attribute must be present
                if (clazz.isEmpty() && source.isEmpty()) {
                    throw (new DatabaseConfigurationException("element 'module' requires either an attribute " + "'class' or 'src'"));
                }

                if (source.isEmpty()) {
                    // source class attribute info
                    // Get class of module
                    final Class<?> moduleClass = lookupModuleClass(uri, clazz);

                    // Store class if thw module class actually exists
                    if (moduleClass != null) {
                        modulesClassMap.put(uri, moduleClass);
                        // explicit conf.xml entry always wins over an SPI-discovered one
                        moduleRegistrations.put(uri, new ModuleRegistration(uri, moduleClass.getName(),
                                ModuleRegistration.SOURCE_CONF_XML, true));
                    }

                    LOG.debug("Configured module '{}' implemented in '{}'", uri, clazz);
                } else {
                    // Store src attribute info
                    modulesSourceMap.put(uri, source);
                    LOG.debug("Registered mapping for module '{}' to '{}'", uri, source);
                }

                //parse any module parameters
                moduleParameters.put(uri, ParametersExtractor.extract(
                        elem.getElementsByTagName(PARAMETER_ELEMENT_NAME)));
            }
        });
    }

    /**
     * Returns the Class object associated with the given module class name. All
     * important exceptions are caught. @see org.exist.xquery.Module
     *
     * @param uri   namespace of class. For logging purposes only.
     * @param clazz the fully qualified name of the desired module class.
     * @return the module Class object for the module with the specified name.
     * @throws DatabaseConfigurationException if the given module class is not an instance
     *                                        of org.exist.xquery.Module
     */
    private Class<?> lookupModuleClass(final String uri, final String clazz) throws DatabaseConfigurationException {
        try {
            final Class<?> mClass = Class.forName(clazz);

            if (!(org.exist.xquery.Module.class.isAssignableFrom(mClass))) {
                throw (new DatabaseConfigurationException("Failed to load module: " + uri + ". " +
                        "Class " + clazz + " is not an instance of org.exist.xquery.Module."));
            }
            return mClass;
        } catch (final ClassNotFoundException e) {
            // Note: can't throw an exception here since this would create
            // problems with test cases and jar dependencies
            LOG.error("Configuration problem: class not found for module '{}' (ClassNotFoundException); " +
                    "class:'{}'; message:'{}'", uri, clazz, e.getMessage());

        } catch (final NoClassDefFoundError e) {
            LOG.error("Module {} could not be initialized due to a missing dependency (NoClassDefFoundError): " +
                    "{}", uri, e.getMessage(), e);
        }
        return null;
    }

    /**
     * Reads the XUpdate configuration.
     *
     * @param xupdate configuration element
     * @throws NumberFormatException if one of the settings is not parseable
     */
    private void configureXUpdate(final Element xupdate) throws NumberFormatException {
        configureProperty(xupdate, XUPDATE_FRAGMENTATION_FACTOR_ATTRIBUTE, PROPERTY_XUPDATE_FRAGMENTATION_FACTOR, Configuration::asInteger, null);
        configureProperty(xupdate, XUPDATE_CONSISTENCY_CHECKS_ATTRIBUTE, PROPERTY_XUPDATE_CONSISTENCY_CHECKS, Configuration::asBoolean, FALSE);
        configureProperty(xupdate, Submission.SUBMISSION_ATTRIBUTE, Submission.PROPERTY_XUPDATE_SUBMISSION, Submission::parse, Submission.DEFAULT);
    }

    private void configureSaxon(final Element saxon) {
        configureProperty(saxon, SaxonConfiguration.SAXON_CONFIGURATION_FILE_ATTRIBUTE, SaxonConfiguration.SAXON_CONFIGURATION_FILE_PROPERTY);
    }

    private void configureTransformer(final Element transformer) {
        final String className = getConfigAttributeValue(transformer, TRANSFORMER_CLASS_ATTRIBUTE);

        if (className != null) {
            setProperty(PROPERTY_TRANSFORMER_CLASS, className);

            // Process any specified attributes that should be passed to the transformer factory

            final NodeList attrs = transformer.getElementsByTagName(CONFIGURATION_TRANSFORMER_ATTRIBUTE_ELEMENT_NAME);
            final Properties attributes = new Properties();

            for (int a = 0; a < attrs.getLength(); a++) {
                final Element attr = (Element) attrs.item(a);
                final String name = attr.getAttribute("name");
                final String value = attr.getAttribute("value");
                final String type = attr.getAttribute("type");

                if (name.isEmpty()) {
                    LOG.warn("Discarded invalid attribute for TransformerFactory: '{}', name not specified", className);
                } else if (type.isEmpty() || "string".equalsIgnoreCase(type)) {
                    attributes.put(name, value);
                } else if ("boolean".equalsIgnoreCase(type)) {
                    attributes.put(name, Boolean.valueOf(value));
                } else if ("integer".equalsIgnoreCase(type)) {
                    try {
                        attributes.put(name, Integer.valueOf(value));
                    } catch (final NumberFormatException nfe) {
                        LOG.warn("Discarded invalid attribute for TransformerFactory: '{}', name: {}, value not integer: {}", className, name, value, nfe);
                    }
                } else {
                    // Assume string type
                    attributes.put(name, value);
                }
            }

            setProperty(PROPERTY_TRANSFORMER_ATTRIBUTES, attributes);
        }

        configureProperty(transformer, TRANSFORMER_CACHING_ATTRIBUTE, PROPERTY_CACHING_ATTRIBUTE, Configuration::asBoolean, FALSE);
        configureProperty(transformer, Submission.SUBMISSION_ATTRIBUTE, Submission.PROPERTY_XSL_SUBMISSION, Submission::parse, Submission.DEFAULT);
    }

    private void configureParser(final Element parser) throws DatabaseConfigurationException {
        configureXmlParser(parser);
        configureHtmlToXmlParser(parser);
    }

    private void configureXmlParser(final Element parser) throws DatabaseConfigurationException {
        configureElement(parser, XML_PARSER_ELEMENT, xml ->
            configureElement(xml, XML_PARSER_FEATURES_ELEMENT, nlFeature -> {
                final Properties pFeatures = ParametersExtractor.parseFeatures(nlFeature);

                if (pFeatures.isEmpty()) {
                    return;
                }

                final Map<String, Boolean> features = new HashMap<>();
                pFeatures.forEach((k, v) -> features.put(k.toString(), Boolean.valueOf(v.toString())));
                setProperty(XML_PARSER_FEATURES_PROPERTY, features);
            })
        );
    }

    private void configureHtmlToXmlParser(final Element parser) throws DatabaseConfigurationException {
        configureElement(parser, HTML_TO_XML_PARSER_ELEMENT, htmlToXml -> {
            final String htmlToXmlParserClass = getConfigAttributeValue(htmlToXml, HTML_TO_XML_PARSER_CLASS_ATTRIBUTE);
            setProperty(HTML_TO_XML_PARSER_PROPERTY, htmlToXmlParserClass);

            configureElement(htmlToXml, HTML_TO_XML_PARSER_PROPERTIES_ELEMENT, nlProperties -> {
                final Properties pProperties = ParametersExtractor.parseProperties(nlProperties);
                final Map<String, Object> properties = new HashMap<>();
                pProperties.forEach((k, v) -> properties.put(k.toString(), v));
                setProperty(HTML_TO_XML_PARSER_PROPERTIES_PROPERTY, properties);
            });

            configureElement(htmlToXml, HTML_TO_XML_PARSER_FEATURES_ELEMENT, nlFeatures -> {
                final Properties pFeatures = ParametersExtractor.parseFeatures(nlFeatures);
                final Map<String, Boolean> features = new HashMap<>();
                pFeatures.forEach((k, v) -> features.put(k.toString(), Boolean.valueOf(v.toString())));
                setProperty(HTML_TO_XML_PARSER_FEATURES_PROPERTY, features);
            });
        });
    }

    /**
     * Reads the serializer configuration.
     *
     * @param serializer element with serializer settings
     */
    private void configureSerializer(final Element serializer) {
        configureProperty(serializer, OMIT_XML_DECLARATION_ATTRIBUTE, PROPERTY_OMIT_XML_DECLARATION);
        configureProperty(serializer, OUTPUT_DOCTYPE_ATTRIBUTE, PROPERTY_OUTPUT_DOCTYPE);
        configureProperty(serializer, ENABLE_XINCLUDE_ATTRIBUTE, PROPERTY_ENABLE_XINCLUDE);
        configureProperty(serializer, ENABLE_XSL_ATTRIBUTE, PROPERTY_ENABLE_XSL);
        configureProperty(serializer, INDENT_ATTRIBUTE, PROPERTY_INDENT);
        configureProperty(serializer, COMPRESS_OUTPUT_ATTRIBUTE, PROPERTY_COMPRESS_OUTPUT);
        configureProperty(serializer, ADD_EXIST_ID_ATTRIBUTE, PROPERTY_ADD_EXIST_ID);
        configureProperty(serializer, TAG_MATCHING_ELEMENTS_ATTRIBUTE, PROPERTY_TAG_MATCHING_ELEMENTS);
        configureProperty(serializer, TAG_MATCHING_ATTRIBUTES_ATTRIBUTE, PROPERTY_TAG_MATCHING_ATTRIBUTES);

        final NodeList nlFilters = serializer.getElementsByTagName(CustomMatchListenerFactory.CONFIGURATION_ELEMENT);
        if (nlFilters.getLength() > 0) {
            final List<String> filters = new ArrayList<>(nlFilters.getLength());

            for (int i = 0; i < nlFilters.getLength(); i++) {
                final Element filterElem = (Element) nlFilters.item(i);
                final String filterClass = filterElem.getAttribute(CustomMatchListenerFactory.CONFIGURATION_ATTR_CLASS);

                if (filterClass.isEmpty()) {
                    LOG.warn("Configuration element " + CustomMatchListenerFactory.CONFIGURATION_ELEMENT + " needs an attribute 'class'");
                } else {
                    filters.add(filterClass);
                    LOG.debug(PRP_DETAILS, CustomMatchListenerFactory.CONFIG_MATCH_LISTENERS, filterClass);
                }
            }
            setProperty(CustomMatchListenerFactory.CONFIG_MATCH_LISTENERS, filters);
        }

        final NodeList backupFilters = serializer.getElementsByTagName(SystemExport.CONFIGURATION_ELEMENT);
        if (backupFilters.getLength() > 0) {
            final List<String> filters = new ArrayList<>(backupFilters.getLength());

            for (int i = 0; i < backupFilters.getLength(); i++) {
                final Element filterElem = (Element) backupFilters.item(i);
                final String filterClass = filterElem.getAttribute(CustomMatchListenerFactory.CONFIGURATION_ATTR_CLASS);

                if (filterClass.isEmpty()) {
                    LOG.warn("Configuration element " + SystemExport.CONFIGURATION_ELEMENT + " needs an attribute 'class'");
                } else {
                    filters.add(filterClass);
                    LOG.debug(PRP_DETAILS, CustomMatchListenerFactory.CONFIG_MATCH_LISTENERS, filterClass);
                }
            }
            if (!filters.isEmpty()) {
                setProperty(SystemExport.CONFIG_FILTERS, filters);
            }
        }
    }

    /**
     * Reads the scheduler configuration.
     *
     * @param scheduler the configuration element for the scheduler.
     */
    private void configureScheduler(final Element scheduler) {
        final NodeList nlJobs = scheduler.getElementsByTagName(JobConfig.CONFIGURATION_JOB_ELEMENT_NAME);
        final List<JobConfig> jobList = new ArrayList<>();

        for (int i = 0; i < nlJobs.getLength(); i++) {
            final Element job = (Element) nlJobs.item(i);
            if (job != null) {
                addJobToList(jobList, job);
            }
        }

        if (jobList.isEmpty()) {
            return;
        }

        final JobConfig[] jobConfigs = new JobConfig[jobList.size()];
        for (int i = 0; i < jobList.size(); i++) {
            jobConfigs[i] = jobList.get(i);
        }
        setProperty(PROPERTY_SCHEDULER_JOBS, jobConfigs);
    }

    private void addJobToList(final List<JobConfig> jobList, final Element job) {
        // enabled="no" disables the job without removing it from conf.xml
        if ("no".equalsIgnoreCase(getConfigAttributeValue(job, "enabled"))) {
            LOG.debug("Job '{}' is disabled via enabled=\"no\", skipping", getConfigAttributeValue(job, JOB_NAME_ATTRIBUTE));
            return;
        }

        //get the job type
        final String strJobType = getConfigAttributeValue(job, JOB_TYPE_ATTRIBUTE);

        final JobType jobType;
        if (strJobType == null) {
            jobType = JobType.USER; //default to user if unspecified
        } else {
            jobType = JobType.valueOf(strJobType.toUpperCase(Locale.ENGLISH));
        }
        //get the job resource
        String jobResource = getConfigAttributeValue(job, JOB_CLASS_ATTRIBUTE);
        if (jobResource == null) {
            jobResource = getConfigAttributeValue(job, JOB_XQUERY_ATTRIBUTE);
        }

        //get the job schedule
        String jobSchedule = getConfigAttributeValue(job, JOB_CRON_TRIGGER_ATTRIBUTE);
        if (jobSchedule == null) {
            jobSchedule = getConfigAttributeValue(job, JOB_PERIOD_ATTRIBUTE);
        }

        //create the job config
        try {
            final String jobName = getConfigAttributeValue(job, JOB_NAME_ATTRIBUTE);
            final String jobUnschedule = getConfigAttributeValue(job, JOB_UNSCHEDULE_ON_EXCEPTION);
            final JobConfig jobConfig = new JobConfig(jobType, jobName, jobResource, jobSchedule, jobUnschedule);

            //get and set the job delay
            final String jobDelay = getConfigAttributeValue(job, JOB_DELAY_ATTRIBUTE);
            if (jobDelay != null && !jobDelay.isEmpty()) {
                jobConfig.setDelay(Long.parseLong(jobDelay));
            }

            //get and set the job repeat
            final String jobRepeat = getConfigAttributeValue(job, JOB_REPEAT_ATTRIBUTE);
            if (jobRepeat != null && !jobRepeat.isEmpty()) {
                jobConfig.setRepeat(Integer.parseInt(jobRepeat));
            }

            final NodeList nlParam = job.getElementsByTagName(PARAMETER_ELEMENT_NAME);
            final Map<String, List<? extends Object>> params = ParametersExtractor.extract(nlParam);

            for (final Entry<String, List<?>> param : params.entrySet()) {
                final List<?> values = param.getValue();
                if (values != null && !values.isEmpty()) {
                    jobConfig.addParameter(param.getKey(), values.getFirst().toString());

                    if (values.size() > 1) {
                        LOG.warn("Parameter '{}' for job '{}' has more than one value, ignoring further values.", param.getKey(), jobName);
                    }
                }
            }

            jobList.add(jobConfig);

            LOG.debug("Configured scheduled '{}' job '{}{}{}{}'", jobType, jobResource,
                    (jobSchedule == null) ? "" : ("' with trigger '" + jobSchedule),
                    (jobDelay == null) ? "" : ("' with delay '" + jobDelay),
                    (jobRepeat == null) ? "" : ("' repetitions '" + jobRepeat));
        } catch (final JobException je) {
            LOG.error(je);
        }
    }

    /**
     * Reads the backend configuration.
     *
     * @param dbHome the database home directory.
     * @param con the configuration element for the backend.
     * @throws DatabaseConfigurationException if a configuration error occurs.
     */
    private void configureBackend(final Optional<Path> dbHome, Element con) throws DatabaseConfigurationException {
        configureProperty(con, PROPERTY_DATABASE, PROPERTY_DATABASE);

        // directory for database files
        final String dataFiles = getConfigAttributeValue(con, DATA_DIR_ATTRIBUTE);

        if (dataFiles != null) {
            final Path df = ConfigurationHelper.lookup(dataFiles, dbHome);
            if (!Files.isReadable(df)) {
                try {
                    Files.createDirectories(df);
                } catch (final IOException ioe) {
                    throw new DatabaseConfigurationException("cannot read data directory: " + df, ioe);
                }
            }
            setProperty(PROPERTY_DATA_DIR, df);
        }

        String cacheMem = getConfigAttributeValue(con, CACHE_SIZE_ATTRIBUTE);

        if (cacheMem != null) {

            if (cacheMem.endsWith("M") || cacheMem.endsWith("m")) {
                cacheMem = cacheMem.substring(0, cacheMem.length() - 1);
            }

            try {
                setProperty(PROPERTY_CACHE_SIZE, Integer.valueOf(cacheMem));
            } catch (final NumberFormatException nfe) {
                LOG.warn(CANNOT_CONVERT_VALUE_TO_INTEGER, PROPERTY_CACHE_SIZE, cacheMem, nfe);
            }
        }

        // Process the Check Max Cache value

        String checkMaxCache = getConfigAttributeValue(con, CACHE_CHECK_MAX_SIZE_ATTRIBUTE);

        if (checkMaxCache == null) {
            checkMaxCache = DEFAULT_CACHE_CHECK_MAX_SIZE_STRING;
        }

        setProperty(PROPERTY_CACHE_CHECK_MAX_SIZE, parseBoolean(checkMaxCache, true));

        String cacheShrinkThreshold = getConfigAttributeValue(con, SHRINK_THRESHOLD_ATTRIBUTE);

        if (cacheShrinkThreshold == null) {
            cacheShrinkThreshold = DefaultCacheManager.DEFAULT_SHRINK_THRESHOLD_STRING;
        }

        try {
            setProperty(SHRINK_THRESHOLD_PROPERTY, Integer.valueOf(cacheShrinkThreshold));
        } catch (final NumberFormatException nfe) {
            LOG.warn(CANNOT_CONVERT_VALUE_TO_INTEGER, SHRINK_THRESHOLD_PROPERTY, cacheShrinkThreshold, nfe);
        }

        String collectionCache = getConfigAttributeValue(con, CollectionCache.CACHE_SIZE_ATTRIBUTE);
        if (collectionCache != null) {
            collectionCache = collectionCache.toLowerCase();

            try {
                final int collectionCacheBytes;
                if (collectionCache.endsWith("k")) {
                    collectionCacheBytes = 1024 * Integer.parseInt(collectionCache.substring(0, collectionCache.length() - 1));
                } else if (collectionCache.endsWith("kb")) {
                    collectionCacheBytes = 1024 * Integer.parseInt(collectionCache.substring(0, collectionCache.length() - 2));
                } else if (collectionCache.endsWith("m")) {
                    collectionCacheBytes = 1024 * 1024 * Integer.parseInt(collectionCache.substring(0, collectionCache.length() - 1));
                } else if (collectionCache.endsWith("mb")) {
                    collectionCacheBytes = 1024 * 1024 * Integer.parseInt(collectionCache.substring(0, collectionCache.length() - 2));
                } else if (collectionCache.endsWith("g")) {
                    collectionCacheBytes = 1024 * 1024 * 1024 * Integer.parseInt(collectionCache.substring(0, collectionCache.length() - 1));
                } else if (collectionCache.endsWith("gb")) {
                    collectionCacheBytes = 1024 * 1024 * 1024 * Integer.parseInt(collectionCache.substring(0, collectionCache.length() - 2));
                } else {
                    collectionCacheBytes = Integer.parseInt(collectionCache);
                }

                setProperty(PROPERTY_CACHE_SIZE_BYTES, collectionCacheBytes);
            } catch (final NumberFormatException nfe) {
                LOG.warn(CANNOT_CONVERT_VALUE_TO_INTEGER, PROPERTY_CACHE_SIZE_BYTES, collectionCache, nfe);
            }
        }

        configureProperty(con, NativeBroker.PAGE_SIZE_ATTRIBUTE, PROPERTY_PAGE_SIZE, Configuration::asInteger, null);

        //Not clear : rather looks like a buffers count
        configureProperty(con, BrokerPoolConstants.COLLECTION_CACHE_SIZE_ATTRIBUTE, PROPERTY_COLLECTION_CACHE_SIZE, Configuration::asInteger, null);

        configureProperty(con, BrokerPoolConstants.NODES_BUFFER_ATTRIBUTE, PROPERTY_NODES_BUFFER, Configuration::asInteger, null);

        String diskSpace = getConfigAttributeValue(con, BrokerPoolConstants.DISK_SPACE_MIN_ATTRIBUTE);
        if (diskSpace != null) {
            if (diskSpace.endsWith("M") || diskSpace.endsWith("m")) {
                diskSpace = diskSpace.substring(0, diskSpace.length() - 1);
            }

            try {
                setProperty(DISK_SPACE_MIN_PROPERTY, Short.valueOf(diskSpace));
            } catch (final NumberFormatException nfe) {
                LOG.warn(CANNOT_CONVERT_VALUE_TO_INTEGER, DISK_SPACE_MIN_PROPERTY, diskSpace, nfe);
            }
        }

        configureProperty(con, POSIX_CHOWN_RESTRICTED_ATTRIBUTE, POSIX_CHOWN_RESTRICTED_PROPERTY, Configuration::asBoolean, TRUE);

        // default or configuration explicitly specifies that attributes should be preserved on copy
        configureProperty(con, PRESERVE_ON_COPY_ATTRIBUTE, PRESERVE_ON_COPY_PROPERTY,
                preserveOnCopyStr -> Boolean.parseBoolean(preserveOnCopyStr) ? PreserveType.PRESERVE : PreserveType.NO_PRESERVE,
                PreserveType.NO_PRESERVE);

        final NodeList startupConf = con.getElementsByTagName(BrokerPoolConstants.CONFIGURATION_STARTUP_ELEMENT_NAME);
        if (startupConf.getLength() > 0) {
            configureStartup((Element) startupConf.item(0));
        } else {
            // Prevent NPE
            final List<StartupTriggerConfig> startupTriggers = new ArrayList<>();
            setProperty(PROPERTY_STARTUP_TRIGGERS, startupTriggers);
        }

        configureElement(con, BrokerPoolConstants.CONFIGURATION_POOL_ELEMENT_NAME, this::configurePool);
        configureElement(con, XQueryPool.CONFIGURATION_ELEMENT_NAME, this::configureXQueryPool);
        configureElement(con, XQueryWatchDog.CONFIGURATION_ELEMENT_NAME, this::configureWatchdog);
        configureElement(con, BrokerPoolConstants.CONFIGURATION_RECOVERY_ELEMENT_NAME, element -> configureRecovery(dbHome, element));
    }

    private void configureRecovery(final Optional<Path> dbHome, final Element recovery) throws DatabaseConfigurationException {
        configureProperty(recovery, RECOVERY_ENABLED_ATTRIBUTE, PROPERTY_RECOVERY_ENABLED, Configuration::asBoolean, TRUE);
        configureProperty(recovery, RECOVERY_SYNC_ON_COMMIT_ATTRIBUTE, PROPERTY_RECOVERY_SYNC_ON_COMMIT, Configuration::asBoolean, TRUE);
        configureProperty(recovery, RECOVERY_GROUP_COMMIT_ATTRIBUTE, PROPERTY_RECOVERY_GROUP_COMMIT, Configuration::asBoolean, FALSE);

        final String journalDir = getConfigAttributeValue(recovery, RECOVERY_JOURNAL_DIR_ATTRIBUTE);
        if (journalDir != null) {
            final Path rf = ConfigurationHelper.lookup(journalDir, dbHome);

            if (!Files.isReadable(rf)) {
                throw new DatabaseConfigurationException("cannot read data directory: " + rf);
            }
            setProperty(PROPERTY_RECOVERY_JOURNAL_DIR, rf);
        }

        final String sizeLimit = getConfigAttributeValue(recovery, RECOVERY_SIZE_LIMIT_ATTRIBUTE);
        if (sizeLimit != null) {
            try {
                final int size;
                if (sizeLimit.endsWith("M") || sizeLimit.endsWith("m")) {
                    size = Integer.parseInt(sizeLimit.substring(0, sizeLimit.length() - 1));
                } else {
                    size = Integer.parseInt(sizeLimit);
                }
                setProperty(PROPERTY_RECOVERY_SIZE_LIMIT, size);
            } catch (final NumberFormatException e) {
                throw (new DatabaseConfigurationException("size attribute in recovery section needs to be a number"));
            }
        }

        configureProperty(recovery, RECOVERY_FORCE_RESTART_ATTRIBUTE, PROPERTY_RECOVERY_FORCE_RESTART, Configuration::asBoolean, FALSE);
        configureProperty(recovery, RECOVERY_POST_RECOVERY_CHECK, PROPERTY_RECOVERY_CHECK, Configuration::asBoolean, FALSE);
    }

    /**
     * Reads the watchDog configuration.
     *
     * @param watchDog element with watchDog settings
     */
    private void configureWatchdog(final Element watchDog) {
        configureProperty(watchDog, "query-timeout", PROPERTY_QUERY_TIMEOUT, Configuration::asLong, null);
        configureProperty(watchDog, "output-size-limit", PROPERTY_OUTPUT_SIZE_LIMIT, Configuration::asInteger, null);
    }

    /**
     * Reads the queryPool configuration.
     *
     * @param queryPool element with queryPool settings
     */
    private void configureXQueryPool(final Element queryPool) {
        configureProperty(queryPool, MAX_STACK_SIZE_ATTRIBUTE, PROPERTY_MAX_STACK_SIZE, Configuration::asInteger, null);
        configureProperty(queryPool, POOL_SIZE_ATTTRIBUTE, XQueryPool.PROPERTY_POOL_SIZE, Configuration::asInteger, null);
        configureProperty(queryPool, XQueryPool.EVAL_CACHE_SIZE_ATTRIBUTE, XQueryPool.PROPERTY_EVAL_CACHE_SIZE, Configuration::asInteger, null);
    }

    private void configureStartup(final Element startup) throws DatabaseConfigurationException {
        // Retrieve <triggers>
        configureElement(startup, "triggers", triggers -> {
            // Get <trigger>
            final NodeList nlTrigger = triggers.getElementsByTagName("trigger");

            // If <trigger> exists and there are more than 0
            if (nlTrigger.getLength() == 0) {
                return;
            }

            // Initialize trigger configuration
            var startupTriggers = (List<StartupTriggerConfig>) config
                    .computeIfAbsent(PROPERTY_STARTUP_TRIGGERS, key -> new ArrayList<StartupTriggerConfig>());

            // Iterate over <trigger> elements
            for (int i = 0; i < nlTrigger.getLength(); i++) {

                // Get <trigger> element
                final Element trigger = (Element) nlTrigger.item(i);

                // enabled="no" disables the trigger without removing it from conf.xml
                if ("no".equalsIgnoreCase(trigger.getAttribute("enabled"))) {
                    LOG.debug("Startup trigger '{}' is disabled via enabled=\"no\", skipping", trigger.getAttribute("class"));
                    continue;
                }

                // Get @class
                final String startupTriggerClass = trigger.getAttribute("class");

                try {
                    // Verify if class is StartupTrigger
                    final boolean isStartupTrigger = isStartupTrigger(startupTriggerClass);

                    // if it actually is a StartupTrigger
                    if (isStartupTrigger) {
                        // Parse additional parameters
                        final Map<String, List<? extends Object>> params = ParametersExtractor.extract(trigger.getElementsByTagName(PARAMETER_ELEMENT_NAME));

                        // Register trigger
                        startupTriggers.add(new StartupTriggerConfig(startupTriggerClass, params));

                        // Done
                        LOG.info("Registered StartupTrigger: {}", startupTriggerClass);

                    } else {
                        LOG.warn("StartupTrigger: {} does not implement org.exist.storage.StartupTrigger. IGNORING!", startupTriggerClass);
                    }

                } catch (final ClassNotFoundException cnfe) {
                    LOG.error("Could not find StartupTrigger class: {}. {}", startupTriggerClass, cnfe.getMessage(), cnfe);
                }
            }
        });
    }

    private static boolean isStartupTrigger(String startupTriggerClass) throws ClassNotFoundException {
        for (final Class<?> iface : Class.forName(startupTriggerClass).getInterfaces()) {
            if (ORG_EXIST_STORAGE_STARTUP_TRIGGER.equals(iface.getName())) {
                return true;
            }
        }
        return false;
    }

    private void configurePool(final Element pool) {
        configureProperty(pool, MIN_CONNECTIONS_ATTRIBUTE, PROPERTY_MIN_CONNECTIONS, Configuration::asInteger, null);
        configureProperty(pool, MAX_CONNECTIONS_ATTRIBUTE, PROPERTY_MAX_CONNECTIONS, Configuration::asInteger, null);
        configureProperty(pool, SYNC_PERIOD_ATTRIBUTE, PROPERTY_SYNC_PERIOD, Configuration::asLong, null);
        configureProperty(pool, SHUTDOWN_DELAY_ATTRIBUTE, PROPERTY_SHUTDOWN_DELAY, Configuration::asLong, null);
    }

    private void configureIndexer(final Document doc, final Element indexer) throws DatabaseConfigurationException {
        configureProperty(indexer, INDEX_CASE_SENSITIVE_ATTRIBUTE, PROPERTY_INDEX_CASE_SENSITIVE, Configuration::asBoolean, FALSE);

        final String indexDepth = getConfigAttributeValue(indexer, INDEX_DEPTH_ATTRIBUTE);

        if (indexDepth != null) {
            try {
                int depth = Integer.parseInt(indexDepth);

                if (depth < 3) {
                    LOG.warn("parameter index-depth should be >= 3 or you will experience a severe "
                            + "performance loss for node updates (XUpdate or XQuery update extensions)");
                    depth = 3;
                }
                setProperty(PROPERTY_INDEX_DEPTH, depth);
            } catch (final NumberFormatException e) {
                LOG.warn(e);
            }
        }

        configureProperty(indexer, INDEX_SCAN_LIMIT_ATTRIBUTE, PROPERTY_INDEX_SCAN_LIMIT, Configuration::asIndexScanLimit, null);

        configureProperty(indexer, SUPPRESS_WHITESPACE_ATTRIBUTE, PROPERTY_SUPPRESS_WHITESPACE);
        configureProperty(indexer, PRESERVE_WS_MIXED_CONTENT_ATTRIBUTE, PROPERTY_PRESERVE_WS_MIXED_CONTENT, Configuration::asBoolean, FALSE);

        // index settings
        final NodeList cl = doc.getElementsByTagName(CONFIGURATION_INDEX_ELEMENT_NAME);

        if (cl.getLength() > 0) {
            final Element elem = (Element) cl.item(0);
            final IndexSpec spec = new IndexSpec(null, elem);
            setProperty(PROPERTY_INDEXER_CONFIG, spec);
        }

        // index modules
        final NodeList modules = indexer.getElementsByTagName(IndexManager.CONFIGURATION_ELEMENT_NAME);

        // full registry: active AND enabled="no"-suppressed entries, for system:get-registered-indexes()
        final List<IndexModuleConfig> registry = new ArrayList<>();
        final Set<String> confXmlIds = new HashSet<>();

        if (modules.getLength() > 0) {
            final NodeList module = ((Element) modules.item(0)).getElementsByTagName(IndexManager.CONFIGURATION_MODULE_ELEMENT_NAME);

            for (int i = 0; i < module.getLength(); i++) {
                final Element elem = (Element) module.item(i);
                final String id = elem.getAttribute(IndexManager.INDEXER_MODULES_ID_ATTRIBUTE);
                confXmlIds.add(id);

                // enabled="no" disables the index module without removing it from conf.xml
                if ("no".equalsIgnoreCase(elem.getAttribute("enabled"))) {
                    LOG.debug("Index module '{}' is disabled via enabled=\"no\", skipping", id);
                    registry.add(new IndexModuleConfig(id, elem.getAttribute(IndexManager.INDEXER_MODULES_CLASS_ATTRIBUTE), elem, false, IndexModuleConfig.SOURCE_CONF_XML));
                    continue;
                }

                final String className = elem.getAttribute(IndexManager.INDEXER_MODULES_CLASS_ATTRIBUTE);

                if (className.isEmpty()) {
                    throw (new DatabaseConfigurationException("Required attribute class is missing for module"));
                }

                if (id.isEmpty()) {
                    throw (new DatabaseConfigurationException("Required attribute id is missing for module"));
                }

                registry.add(new IndexModuleConfig(id, className, elem, true, IndexModuleConfig.SOURCE_CONF_XML));
            }
        }

        // SPI: auto-discover index modules whose id is not explicitly listed in conf.xml
        for (final IndexFactory factory : ServiceLoader.load(IndexFactory.class, Configuration.class.getClassLoader())) {
            final String id = factory.getDefaultId();
            if (id == null || id.isBlank()) {
                LOG.warn("IndexFactory {} returned a null or blank default id; skipping SPI registration", factory.getClass().getName());
                continue;
            }
            if (confXmlIds.contains(id)) {
                continue;
            }
            LOG.debug("SPI-registered index module: {} ({})", id, factory.getIndexClass().getName());
            registry.add(new IndexModuleConfig(id, factory.getIndexClass().getName(), null, true, IndexModuleConfig.SOURCE_SPI));
        }

        final List<IndexModuleConfig> active = registry.stream().filter(IndexModuleConfig::enabled).toList();
        setProperty(IndexManager.PROPERTY_INDEXER_MODULES, active.toArray(new IndexModuleConfig[0]));
        setProperty(IndexManager.PROPERTY_INDEXER_MODULES_REGISTRY, List.copyOf(registry));
    }

    private void configureValidation(final Optional<Path> dbHome, final Element validation) {
        // Determine validation mode
        configureProperty(validation, XMLReaderObjectFactory.VALIDATION_MODE_ATTRIBUTE, PROPERTY_VALIDATION_MODE);

        // Configure the Entity Resolver
        final NodeList entityResolverElements = validation.getElementsByTagName(XMLReaderObjectFactory.CONFIGURATION_ENTITY_RESOLVER_ELEMENT_NAME);
        if (entityResolverElements.getLength() != 0) {
            final Element elemEntityResolver = (Element) entityResolverElements.item(0);
            configureEntityResolver(dbHome, elemEntityResolver);
        }

        // Configure the grammar pool
        final NodeList grammarPoolElements = validation.getElementsByTagName(GrammarPool.GRAMMAR_POOL_ELEMENT);
        configureGrammarCache(grammarPoolElements);

    }

    private void configureGrammarCache(final NodeList grammarCacheElements) {
        if (grammarCacheElements.getLength() == 0) {
            setProperty(GrammarPool.GRAMMAR_POOL_ELEMENT, new GrammarPool());

        } else {
            final Element grammarPoolElem = (Element) grammarCacheElements.item(0);
            configureProperty(grammarPoolElem, GrammarPool.ATTRIBUTE_MAXIMUM_SIZE,
                    GrammarPool.PROPERTY_MAXIMUM_SIZE, Configuration::asInteger, null);
            configureProperty(grammarPoolElem, GrammarPool.ATTRIBUTE_EXPIRE_AFTER_ACCESS,
                    GrammarPool.PROPERTY_EXPIRE_AFTER_ACCESS, Configuration::asInteger, null);
            setProperty(GrammarPool.GRAMMAR_POOL_ELEMENT,
                    new GrammarPool(getInteger(GrammarPool.PROPERTY_MAXIMUM_SIZE), getInteger(GrammarPool.PROPERTY_EXPIRE_AFTER_ACCESS)));
        }
    }

    private void configureEntityResolver(final Optional<Path> dbHome, final Element entityResolverElement) {
        LOG.info("Creating xmlresolver.org OASIS Catalog resolver");

        final NodeList catalogElements = entityResolverElement
                .getElementsByTagName(XMLReaderObjectFactory.CONFIGURATION_CATALOG_ELEMENT_NAME);
        final Path webappHome = getWebappHome(dbHome, catalogElements);

        // Store all configured URIs
        final List<String> catalogUris = getCatalogUris(dbHome, catalogElements, webappHome);
        setProperty(XMLReaderObjectFactory.CATALOG_URIS, catalogUris);

        // Create and Store the resolver
        try {
            final List<Tuple2<String, Optional<InputSource>>> catalogs = catalogUris.stream()
                    .map(catalogUri -> Tuple(catalogUri, Optional.<InputSource>empty()))
                    .toList();
            final Resolver resolver = ResolverFactory.newResolver(catalogs);
            setProperty(XMLReaderObjectFactory.CATALOG_RESOLVER, resolver);
        } catch (final URISyntaxException e) {
            LOG.error("Unable to parse catalog uri: {}", e.getMessage(), e);
        }
    }

    /*
        Determine webapps directory. SingleInstanceConfiguration cannot
        be used at this phase. Trick is to check whether dbHOME is
        pointing to a WEB-INF directory, meaning inside the war file.
     */
    private static Path getWebappHome(final Optional<Path> dbHome, final NodeList catalogElements) {

        final Path webappHome = dbHome.map(h -> {
            if (FileUtils.fileName(h).endsWith("WEB-INF")) {
                return h.getParent().toAbsolutePath();
            }
            return h.resolve("webapp").toAbsolutePath();
        }).orElse(Path.of("webapp").toAbsolutePath());

        if (LOG.isDebugEnabled()) {
            LOG.debug("Found {} catalog uri entries.", catalogElements.getLength());
            LOG.debug("Using dbHome={}", dbHome);
            LOG.debug("using webappHome={}", webappHome);
        }
        return webappHome;
    }

    private static List<String> getCatalogUris(final Optional<Path> dbHome, final NodeList catalogElements, final Path webappHome) {
        // Get the Catalog URIs
        final List<String> catalogUris = new ArrayList<>();
        for (int i = 0; i < catalogElements.getLength(); i++) {
            final String uriAttributeValue = ((Element) catalogElements.item(i)).getAttribute("uri");

            if (!uriAttributeValue.isEmpty()) {
                final String uri;
                // Substitute string, creating an uri from a local file
                if (uriAttributeValue.contains("${WEBAPP_HOME}")) {
                    uri = uriAttributeValue.replace("${WEBAPP_HOME}", webappHome.toUri().toString());
                } else if (uriAttributeValue.contains("${EXIST_HOME}")) {
                    uri = uriAttributeValue.replace("${EXIST_HOME}", dbHome.toString());
                } else {
                    uri = uriAttributeValue;
                }

                // Add uri to configuration
                LOG.info("Adding Catalog URI: {}", uri);
                catalogUris.add(uri);
            }
        }
        return catalogUris;
    }

    private void configureRpcServer(final Element validation) throws DatabaseConfigurationException {
        configureElement(validation, "content-file", element ->
            configureProperty(element, "in-memory-size", PROPERTY_IN_MEMORY_SIZE, Configuration::asInteger, DEFAULT_IN_MEMORY_SIZE)
        );
        configureElement(validation, "content-file-pool", element -> {
            configureProperty(element, "size", ContentFilePool.PROPERTY_POOL_SIZE, Configuration::asInteger, -1);
            configureProperty(element, "max-idle", ContentFilePool.PROPERTY_POOL_MAX_IDLE, Configuration::asInteger, 5);
        });
    }

    private void configureVectorModels(final Element vectorModels) {
        if ("no".equalsIgnoreCase(vectorModels.getAttribute("enabled"))) {
            return;
        }
        final NodeList models = vectorModels.getElementsByTagName("model");
        final Map<String, String[]> entries = new HashMap<>();
        for (int i = 0; i < models.getLength(); i++) {
            final Element model = (Element) models.item(i);
            final String id = model.getAttribute("id");
            final String path = model.getAttribute("path");
            final String dimension = model.getAttribute("dimension");
            if (id.isEmpty() || path.isEmpty()) {
                continue;
            }
            entries.put(id.trim(), new String[]{path.trim(), dimension.trim()});
        }
        setProperty(PROPERTY_VECTOR_MODELS, entries);
    }

    /**
     * Gets the value of a configuration attribute
     * <p>
     * The value typically is specified in the conf.xml file, but can be overridden with using a System Property
     *
     * @param element       The attribute's parent element
     * @param attributeName The name of the attribute
     * @return The value of the attribute
     */
    private String getConfigAttributeValue(final Element element, final String attributeName) {
        if (element == null || attributeName == null) {
            return null;
        }

        final String property = getAttributeSystemPropertyName(element, attributeName);
        final String value = System.getProperty(property);

        if (value != null) {
            LOG.warn("Configuration value overridden by system property: {}, with value: {}", property, value);
            return value;
        }
        // If the value has not been overridden in a system property, then get it from the configuration
        final String uuuu = element.getAttribute(attributeName);
        return uuuu.isEmpty() ? null : element.getAttribute(attributeName);
    }

    private <T> void configureProperty(final Element element, final String attributeName, final String propertyName,
                                       final Function<String, T> valueConverter, final T defaultValue) {
        final String attributeValue = getConfigAttributeValue(element, attributeName);
        if (attributeValue != null) {
            T value = valueConverter.apply(attributeValue);
            if (value != null) {
                setProperty(propertyName, value);
                return;
            }
        }
        if (defaultValue != null) {
            setProperty(propertyName, defaultValue);
        }
    }

    private void configureProperty(final Element element, final String attributeName, final String propertyName) {
        configureProperty(element, attributeName, propertyName, Function.identity(), null);
    }

    /**
     * Generates a suitable system property name from the given config attribute and parent element.
     * <p>
     * values are of the form org.element.element.....attribute and follow the hierarchical structure of the conf.xml file.
     * For example, the db-connection cacheSize property name would be org.exist.db-connection.cacheSize
     *
     * @param element       The attribute's parent element
     * @param attributeName The name of the attribute
     * @return The generated system property name
     */
    private String getAttributeSystemPropertyName(Element element, String attributeName) {
        final StringBuilder property = new StringBuilder(attributeName);

        property.insert(0, ".");
        property.insert(0, element.getLocalName());

        Node parent = element.getParentNode();
        while (parent instanceof Element) {
            final String parentName = parent.getLocalName();

            property.insert(0, ".");
            property.insert(0, parentName);

            parent = parent.getParentNode();
        }

        property.insert(0, "org.");

        return property.toString();
    }

    public Optional<Path> getConfigFilePath() {
        return configFilePath;
    }

    /**
     * The effective, parsed {@code conf.xml} document — as loaded, not necessarily identical
     * to the file on disk. Used by {@code system:get-configuration()} and
     * {@code system:get-configuration-property()}.
     *
     * @return the parsed configuration document
     */
    public Document getConfigurationDocument() {
        return configurationDocument;
    }

    public Optional<Path> getExistHome() {
        return existHome;
    }

    public Object getProperty(final String name) {
        return config.get(name);
    }

    public <T> T getProperty(final String name, final T defaultValue) {
        return Optional.ofNullable((T) config.get(name)).orElse(defaultValue);
    }

    public boolean hasProperty(final String name) {
        return config.containsKey(name);
    }

    public void setProperty(final String name, final Object obj) {
        config.put(name, obj);
        LOG.debug(PRP_DETAILS, name, obj);
    }

    public void removeProperty(final String name) {
        config.remove(name);
    }

    public int getInteger(final String name) {
        return getInteger(name, -1);
    }

    public int getInteger(final String name, final int defaultValue) {
        return Optional.ofNullable(getProperty(name))
                .filter(Integer.class::isInstance)
                .map(v -> (int) v)
                .orElse(defaultValue);
    }

    /**
     * Reports a configuration error.
     *
     * @param exception the exception that occurred.
     * @throws SAXException if a SAX error occurs.
     * @see org.xml.sax.ErrorHandler#error(org.xml.sax.SAXParseException)
     */
    @Override
    public void error(SAXParseException exception) throws SAXException {
        LOG.error(ERROR_READING_CONFIGURATION_FILE_LINE, exception.getLineNumber(), exception.getMessage(), exception);
    }

    /**
     * Reports a fatal configuration error.
     *
     * @param exception the exception that occurred.
     * @throws SAXException if a SAX error occurs.
     * @see org.xml.sax.ErrorHandler#fatalError(org.xml.sax.SAXParseException)
     */
    @Override
    public void fatalError(SAXParseException exception) throws SAXException {
        LOG.error(ERROR_READING_CONFIGURATION_FILE_LINE, exception.getLineNumber(), exception.getMessage(), exception);
    }

    /**
     * Reports a configuration warning.
     *
     * @param exception the exception that occurred.
     * @throws SAXException if a SAX error occurs.
     * @see org.xml.sax.ErrorHandler#warning(org.xml.sax.SAXParseException)
     */
    @Override
    public void warning(SAXParseException exception) throws SAXException {
        LOG.error(ERROR_READING_CONFIGURATION_FILE_LINE, exception.getLineNumber(), exception.getMessage(), exception);
    }

    public record StartupTriggerConfig(String clazz, Map<String, List<? extends Object>> params) {
    }

    /**
     * @param config {@code conf.xml} {@code <module>} element, or {@code null} for an
     *               SPI-discovered or built-in entry with no matching {@code conf.xml} element
     * @param enabled whether the index module is currently active ({@code false} if
     *                suppressed via {@code enabled="no"})
     * @param source how the index module was registered: {@link #SOURCE_BUILT_IN} (always
     *               present, e.g. the structural index), {@link #SOURCE_SPI} (auto-discovered
     *               via {@link org.exist.indexing.IndexFactory}), or {@link #SOURCE_CONF_XML}
     *               (explicit {@code <module>} entry)
     */
    public record IndexModuleConfig(String id, String className, Element config, boolean enabled, String source) {
        public static final String SOURCE_BUILT_IN = "built-in";
        public static final String SOURCE_SPI = "spi";
        public static final String SOURCE_CONF_XML = "conf.xml";
    }

}
