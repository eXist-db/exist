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
package org.exist.xquery.functions.validation;

import java.io.IOException;
import java.net.MalformedURLException;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Collections;
import java.util.Map;

import org.jspecify.annotations.Nullable;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.parsers.SAXParser;
import javax.xml.parsers.SAXParserFactory;

import javax.xml.transform.OutputKeys;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerConfigurationException;
import javax.xml.transform.TransformerException;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.sax.SAXResult;
import javax.xml.transform.sax.SAXSource;
import javax.xml.transform.stream.StreamResult;
import javax.xml.transform.stream.StreamSource;
import javax.xml.validation.Schema;
import javax.xml.validation.SchemaFactory;
import javax.xml.validation.Validator;

import org.exist.Namespaces;
import org.exist.dom.QName;
import org.exist.dom.memtree.DocumentBuilderReceiver;
import org.exist.dom.memtree.MemTreeBuilder;
import org.exist.resolver.XercesXmlResolverAdapter;
import org.exist.storage.BrokerPool;
import org.exist.util.Configuration;
import org.exist.util.ExistSAXParserFactory;
import org.exist.util.XMLReaderObjectFactory;
import org.exist.util.XMLReaderPool;
import org.exist.util.io.TemporaryFileManager;
import org.exist.validation.GrammarPool;
import org.exist.validation.ReaderGrammarPool;
import org.exist.validation.ValidationContentHandler;
import org.exist.validation.ValidationReport;
import org.exist.validation.Xsd11SchemaDetection;
import org.exist.xquery.BasicFunction;
import org.exist.xquery.Cardinality;
import org.exist.xquery.FunctionSignature;
import org.exist.xquery.XPathException;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.value.BooleanValue;
import org.exist.xquery.value.FunctionParameterSequenceType;
import org.exist.xquery.value.FunctionReturnSequenceType;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.SequenceType;
import org.exist.xquery.value.Type;
import org.exist.xquery.value.ValueSequence;

import org.w3c.dom.Element;
import org.apache.xerces.xni.parser.XMLEntityResolver;
import org.w3c.dom.ls.LSResourceResolver;
import org.xml.sax.Attributes;
import org.xml.sax.ContentHandler;
import org.xml.sax.InputSource;
import org.xml.sax.Parser;
import org.xml.sax.SAXException;
import org.xml.sax.SAXNotRecognizedException;
import org.xml.sax.SAXNotSupportedException;
import org.xml.sax.XMLReader;
import org.xml.sax.helpers.XMLFilterImpl;

import static javax.xml.XMLConstants.FEATURE_SECURE_PROCESSING;

/**
 *   xQuery function for validation of XML instance documents
 * using grammars like XSDs and DTDs.
 *
 * @author Dannes Wessels (dizzzz@exist-db.org)
 */
public class Jaxp extends BasicFunction {

    private static final String XSD_1_1_NS = "http://www.w3.org/XML/XMLSchema/v1.1";
    private static final String XSI_NS = "http://www.w3.org/2001/XMLSchema-instance";

    private static final String simpleFunctionTxt = """
            Validate document by parsing $instance. Optionally \
            grammar caching can be enabled. Supported grammars types \
            are '.xsd' and '.dtd'.""";

    private static final String extendedFunctionTxt = """
            Validate document by parsing $instance. Optionally \
            grammar caching can be enabled and \
            an XML catalog can be specified. Supported grammars types \
            are '.xsd' and '.dtd'.""";

    private static final String documentTxt = """
            The document referenced as xs:anyURI, a node (element or result of fn:doc()) \
            or as a Java file object.""";

    private static final String catalogTxt = "The catalogs referenced as xs:anyURI's.";

    private static final String cacheTxt = "Set the flag to true() to enable grammar caching.";

    private final BrokerPool brokerPool;
    // Setup function signature
    public final static FunctionSignature[] signatures = {
        new FunctionSignature(
        new QName("jaxp", ValidationModule.NAMESPACE_URI, ValidationModule.PREFIX),
        simpleFunctionTxt,
        new SequenceType[]{
            new FunctionParameterSequenceType("instance", Type.ITEM, Cardinality.EXACTLY_ONE,
            documentTxt),
            new FunctionParameterSequenceType("cache-grammars", Type.BOOLEAN, Cardinality.EXACTLY_ONE,
            cacheTxt)
        },
        new FunctionReturnSequenceType(Type.BOOLEAN, Cardinality.EXACTLY_ONE,
        Shared.simplereportText)),

        new FunctionSignature(
        new QName("jaxp", ValidationModule.NAMESPACE_URI, ValidationModule.PREFIX),
        extendedFunctionTxt,
        new SequenceType[]{
            new FunctionParameterSequenceType("instance", Type.ITEM, Cardinality.EXACTLY_ONE,
            documentTxt),
            new FunctionParameterSequenceType("cache-grammars", Type.BOOLEAN, Cardinality.EXACTLY_ONE,
            cacheTxt),
            new FunctionParameterSequenceType("catalogs", Type.ITEM, Cardinality.ZERO_OR_MORE,
            catalogTxt),},
        new FunctionReturnSequenceType(Type.BOOLEAN, Cardinality.EXACTLY_ONE,
        Shared.simplereportText)),

        new FunctionSignature(
        new QName("jaxp-report", ValidationModule.NAMESPACE_URI, ValidationModule.PREFIX),
        simpleFunctionTxt + " An XML report is returned.",
        new SequenceType[]{
            new FunctionParameterSequenceType("instance", Type.ITEM, Cardinality.EXACTLY_ONE,
            documentTxt),
            new FunctionParameterSequenceType("enable-grammar-cache", Type.BOOLEAN, Cardinality.EXACTLY_ONE,
            cacheTxt),},
        new FunctionReturnSequenceType(Type.NODE, Cardinality.EXACTLY_ONE,
        Shared.xmlreportText)),

        new FunctionSignature(
        new QName("jaxp-report", ValidationModule.NAMESPACE_URI, ValidationModule.PREFIX),
        extendedFunctionTxt + " An XML report is returned.",
        new SequenceType[]{
            new FunctionParameterSequenceType("instance", Type.ITEM, Cardinality.EXACTLY_ONE,
            documentTxt),
            new FunctionParameterSequenceType("enable-grammar-cache", Type.BOOLEAN, Cardinality.EXACTLY_ONE,
            cacheTxt),
            new FunctionParameterSequenceType("catalogs", Type.ITEM, Cardinality.ZERO_OR_MORE,
            catalogTxt),},
        new FunctionReturnSequenceType(Type.NODE, Cardinality.EXACTLY_ONE,
        Shared.xmlreportText)),

        new FunctionSignature(
        new QName("jaxp-parse", ValidationModule.NAMESPACE_URI, ValidationModule.PREFIX),
        "Parse document in validating mode, all defaults are filled in according to the " +
        "grammar (xsd).",
        new SequenceType[]{
            new FunctionParameterSequenceType("instance", Type.ITEM, Cardinality.EXACTLY_ONE,
            documentTxt),
            new FunctionParameterSequenceType("enable-grammar-cache", Type.BOOLEAN, Cardinality.EXACTLY_ONE,
            cacheTxt),
            new FunctionParameterSequenceType("catalogs", Type.ITEM, Cardinality.ZERO_OR_MORE,
            catalogTxt),},
        new FunctionReturnSequenceType(Type.NODE, Cardinality.EXACTLY_ONE,
        "the parsed document."))
    };

    public Jaxp(XQueryContext context, FunctionSignature signature) {
        super(context, signature);
        brokerPool = context.getBroker().getBrokerPool();
    }

    @Override
    public Sequence eval(final Sequence[] args, final Sequence contextSequence) throws XPathException {
        final ValidationReport report = new ValidationReport();

        final ParseTarget target = newParseTarget();
        ContentHandler contenthandler = target.contenthandler();
        MemTreeBuilder instanceBuilder = target.instanceBuilder();

        InputSource instance = null;
        CheckedResolver resolver = null;
        try {
            report.start();

            // Get initialized parser
            final XMLReader xmlReader = getXMLReader();

            // Setup validation reporting
            xmlReader.setContentHandler(contenthandler);
            xmlReader.setErrorHandler(report);

            // Get inputstream for instance document
            instance = Shared.getInputSource(args[0].itemAt(0), context);

            // Handle catalog. SearchResourceResolver implements both XMLEntityResolver (for
            // this SAX pipeline) and LSResourceResolver (for the XSD 1.1 validator below), so
            // directory-search catalogs work the same way regardless of which pipeline ends up
            // validating.
            // The parser always gets a resolver: without one it fetches whatever the document
            // points to, for anyone.
            final LSResourceResolver catalogResolver;
            if (args.length == 2) {
                LOG.debug("No Catalog specified");
                catalogResolver = null;

            } else {
                catalogResolver = Shared.resolveCatalogArgument(this, brokerPool, context.getBroker(), context.getSubject(), args[2]);
            }
            resolver = new CheckedResolver(context.getBroker(), catalogResolver, args.length > 2 && args[2].isEmpty(),
                    isFeatureEnabled(Namespaces.SAX_EXTERNAL_GENERAL_ENTITIES), isFeatureEnabled(Namespaces.SAX_EXTERNAL_PARAMETER_ENTITIES));
            XercesXmlResolverAdapter.setXmlReaderEntityResolver(xmlReader, (XMLEntityResolver) resolver);

            // Use grammarpool
            final boolean useCache = ((BooleanValue) args[1].itemAt(0)).getValue();
            if (useCache) {
                LOG.debug("Grammar caching enabled.");
                // a view of the shared pool, which does not cache the DTD grammars of the documents it parses
                xmlReader.setProperty(XMLReaderObjectFactory.APACHE_PROPERTIES_INTERNAL_GRAMMARPOOL, new ReaderGrammarPool(getGrammarPool()));
            }

            /* The bundled Xerces XSD 1.1 support is only wired into the JAXP
               SchemaFactory/Validator API, not into this dynamic-discovery
               SAXParser pipeline -- it's a hard limitation of the dependency,
               not a configuration gap. Rather than always discovering this
               by parsing with the wrong pipeline
               and failing, peek (best-effort) at the schema the instance's own
               hint points to and pick the right pipeline up front when that
               succeeds. If the peek can't tell (catalog-mediated location,
               unresolvable hint, etc.), fall through to the unchanged default
               pipeline below, which still retries with the XSD 1.1 validator
               on the cvc-elt.1.a failure signature -- the peek is purely an
               optimization, never a correctness requirement. */
            if (peekIsXsd11ViaSchemaLocation(args)) {
                LOG.debug("Detected XSD 1.1 schema (vc:minVersion) via the instance's schemaLocation hint " +
                        "before parsing; using the XSD 1.1 validator directly.");

                final Validator validator = newXsd11Validator(resolver, useCache);
                validator.setErrorHandler(report);
                validator.validate(new SAXSource(newInstanceReader(resolver), instance), new SAXResult(contenthandler));

            } else {
                // Jaxp document
                LOG.debug("Start parsing document");
                xmlReader.parse(instance);
                LOG.debug("Stopped parsing document");

                final ParseTarget retried = retryWithXsd11ValidatorIfNeeded(args, report, resolver, contenthandler, instanceBuilder, useCache);
                contenthandler = retried.contenthandler();
                instanceBuilder = retried.instanceBuilder();
            }

            // Distill namespace from document
            if (contenthandler instanceof ValidationContentHandler handler) {
                report.setNamespaceUri(
                        handler.getNamespaceUri());
            }


        } catch (final MalformedURLException ex) {
            LOG.error(ex.getMessage());
            report.setException(ex);

        } catch (final IOException ex) {
            LOG.error(ex.getCause());
            report.setException(ex);

        } catch (final Throwable ex) {
            LOG.error(ex);
            report.setException(ex);

        } finally {
            report.stop();
            Shared.closeInputSource(instance);
        }

        // Create response
        if (isCalledAs("jaxp")) {
            final Sequence result = new ValueSequence();
            result.add(new BooleanValue(this, report.isValid()));
            return result;

        } else /* isCalledAs("jaxp-report or jaxp-parse ") */ {

            if(report.getThrowable()!=null){
                throw new XPathException(this, report.getThrowable().getMessage(), report.getThrowable());
            }

            if (contenthandler instanceof DocumentBuilderReceiver) {
                //DocumentBuilderReceiver dbr = (DocumentBuilderReceiver) contenthandler;
                return instanceBuilder.getDocument().getNode(0);

            } else {

                context.pushDocumentContext();
                try {
                    final MemTreeBuilder builder = context.getDocumentBuilder();
                    return Shared.writeReport(report, builder);
                } finally {
                    context.popDocumentContext();
                }

            }

        }
    }

    // ####################################

    @SuppressWarnings("deprecation") // org.xml.sax.Parser is the only way to force this Xerces fork's message locale
    private XMLReader getXMLReader() throws ParserConfigurationException, SAXException {

        // setup sax factory ; be sure just one instance!
        final SAXParserFactory saxFactory = ExistSAXParserFactory.getSAXParserFactory();

        // Enable validation stuff
        saxFactory.setValidating(true);
        saxFactory.setNamespaceAware(true);

        saxFactory.setFeature(XMLReaderObjectFactory.APACHE_FEATURES_VALIDATION_SCHEMA, true);

        // Create xml reader
        final SAXParser saxParser = saxFactory.newSAXParser();
        final XMLReader xmlReader = saxParser.getXMLReader();

        xmlReader.setFeature(FEATURE_SECURE_PROCESSING, true);

        // Force English error messages, regardless of server locale: isMissingElementDeclaration()
        // below matches on this Xerces fork's formatted "cvc-elt.1.a:" message text, which is
        // otherwise sensitive to the JVM's default locale.
        if (xmlReader instanceof Parser legacyParser) {
            try {
                legacyParser.setLocale(Locale.ENGLISH);
            } catch (final SAXException ex) {
                LOG.debug("Could not force the XMLReader's locale to English: {}", ex.getMessage());
            }
        }

        configureParserFeatures(xmlReader);
        setXmlReaderFeature(xmlReader, Namespaces.SAX_VALIDATION, true);
        setXmlReaderFeature(xmlReader, Namespaces.SAX_VALIDATION_DYNAMIC, false);
        setXmlReaderFeature(xmlReader, XMLReaderObjectFactory.APACHE_FEATURES_VALIDATION_SCHEMA, true);
        setXmlReaderFeature(xmlReader, XMLReaderObjectFactory.APACHE_PROPERTIES_LOAD_EXT_DTD, true);
        setXmlReaderFeature(xmlReader, Namespaces.SAX_NAMESPACES_PREFIXES, true);

        return xmlReader;
    }

    private void configureParserFeatures(final XMLReader xmlReader) {
        // the parser features of conf.xml apply here as well
        final Map<String, Boolean> features = parserFeatures();
        for (final Map.Entry<String, Boolean> feature : features.entrySet()) {
            setXmlReaderFeature(xmlReader, feature.getKey(), feature.getValue());
        }
        // the CheckedResolver refuses them if they are disabled: the parser would skip them without a word,
        // and would not even ask for those the system catalog maps
        setXmlReaderFeature(xmlReader, Namespaces.SAX_EXTERNAL_GENERAL_ENTITIES, true);
        setXmlReaderFeature(xmlReader, Namespaces.SAX_EXTERNAL_PARAMETER_ENTITIES, true);
    }

    /**
     * The reader of the instance for the XSD 1.1 validator. Without one the validator creates a reader of its
     * own, which knows nothing of the parser features of conf.xml.
     */
    private XMLReader newInstanceReader(final CheckedResolver resolver) throws ParserConfigurationException, SAXException {
        final SAXParserFactory saxFactory = ExistSAXParserFactory.getSAXParserFactory();
        saxFactory.setNamespaceAware(true);
        final XMLReader xmlReader = saxFactory.newSAXParser().getXMLReader();
        xmlReader.setFeature(FEATURE_SECURE_PROCESSING, true);
        configureParserFeatures(xmlReader);
        // the validator checks against the schema
        setXmlReaderFeature(xmlReader, Namespaces.SAX_VALIDATION, false);
        XercesXmlResolverAdapter.setXmlReaderEntityResolver(xmlReader, (XMLEntityResolver) resolver);

        return new XMLFilterImpl(xmlReader) {
            @Override
            public void parse(final InputSource input) throws SAXException, IOException {
                // the validator sets an entity resolver which does not tell one kind of entity from another:
                // the reader keeps its own
                xmlReader.setContentHandler(getContentHandler());
                xmlReader.setDTDHandler(getDTDHandler());
                xmlReader.setErrorHandler(getErrorHandler());
                xmlReader.parse(input);
            }
        };
    }

    @SuppressWarnings("unchecked")
    private Map<String, Boolean> parserFeatures() {
        final Map<String, Boolean> features = (Map<String, Boolean>) brokerPool.getConfiguration()
                .getProperty(XMLReaderPool.XmlParser.XML_PARSER_FEATURES_PROPERTY);
        return features != null ? features : Collections.emptyMap();
    }

    private boolean isFeatureEnabled(final String feature) {
        return parserFeatures().getOrDefault(feature, true);
    }

    private void setXmlReaderFeature(XMLReader xmlReader, String featureName, boolean value){

        try {
            xmlReader.setFeature(featureName, value);

        } catch (final SAXNotRecognizedException | SAXNotSupportedException ex) {
            LOG.error(ex.getMessage());

        }
    }

    /**
     * @return true if any reported error is the "no global declaration for
     * the root element" signature ({@code cvc-elt.1.a}) produced when this
     * Xerces fork's dynamic-discovery pipeline meets an XSD 1.1-only schema.
     *
     * <p>Package-private (not {@code private}) so {@code
     * IsMissingElementDeclarationTest}, in this package, can pin this match against
     * the bundled Xerces fork's actual message text directly, without going through
     * the full {@code validation:jaxp()} pipeline.</p>
     */
    static boolean isMissingElementDeclaration(final ValidationReport report) {
        return report.getValidationReportItemList().stream()
                .anyMatch(item -> Xsd11SchemaDetection.isMissingElementDeclaration(item.getMessage()));
    }

    /**
     * Cheaply checks whether the instance document references a schema via
     * {@code xsi:schemaLocation}/{@code xsi:noNamespaceSchemaLocation}, using
     * only data already captured by the first (failed) parse -- no re-parsing
     * of the instance is needed. One of two ways the XSD 1.1 fallback retry's
     * guard decides retrying could plausibly help when there's no catalog/resolver
     * configured at all (the other being a configured catalog/resolver, which can
     * resolve a schema purely by namespace with no hint present -- see the retry
     * guard in {@code eval()}). A DTD-only document with neither produces the
     * cvc-elt.1.a signature in the first place, so it never reaches this check.
     *
     * @param contenthandler the content handler used for the first parse pass.
     * @param instanceBuilder for {@code jaxp-parse}, the document builder used for the first
     *                        parse pass; {@code null} for {@code jaxp}/{@code jaxp-report}.
     */
    private static boolean hasSchemaLocationHint(final ContentHandler contenthandler, @Nullable final MemTreeBuilder instanceBuilder) {
        if (contenthandler instanceof ValidationContentHandler handler) {
            final Attributes attrs = handler.getRootAttributes();
            return attrs != null
                    && (attrs.getValue(XSI_NS, "schemaLocation") != null || attrs.getValue(XSI_NS, "noNamespaceSchemaLocation") != null);
        }
        if (instanceBuilder != null) {
            final Element root = instanceBuilder.getDocument().getDocumentElement();
            return root != null
                    && (root.hasAttributeNS(XSI_NS, "schemaLocation") || root.hasAttributeNS(XSI_NS, "noNamespaceSchemaLocation"));
        }
        return false;
    }

    /**
     * The content handler/document builder pair currently receiving parse events. Used to thread
     * the (possibly freshly-rebuilt, see {@link #retryWithXsd11ValidatorIfNeeded}) pair back out
     * of a retry attempt without a mutable shared field.
     *
     * @param contenthandler the content handler currently wired up to receive SAX events.
     * @param instanceBuilder for {@code jaxp-parse}, the document builder backing {@code contenthandler};
     *                        {@code null} for {@code jaxp}/{@code jaxp-report}.
     */
    private record ParseTarget(ContentHandler contenthandler, @Nullable MemTreeBuilder instanceBuilder) {
    }

    /** The handler the parse reports to: one that builds the instance for jaxp-parse, one that only validates otherwise. */
    private ParseTarget newParseTarget() {
        if (isCalledAs("jaxp-parse")) {
            final MemTreeBuilder instanceBuilder = context.getDocumentBuilder();
            return new ParseTarget(new DocumentBuilderReceiver(this, instanceBuilder, true), instanceBuilder); // (namespace?)
        }
        return new ParseTarget(new ValidationContentHandler(), null);
    }

    /**
     * Acquires a fresh, disposable {@link InputSource} for the instance and runs
     * {@link Xsd11SchemaDetection#detectXsd11ViaSchemaLocation(String, InputSource)} against it.
     * <p>
     * Deliberately does NOT reuse the caller's own {@code instance} {@link InputSource} (which
     * would save this second acquisition): unlike the {@code EXistInputSource} subclasses {@code
     * org.exist.collections.MutableCollection}'s peek relies on, {@link Shared#getInputSource} here
     * returns a plain {@link InputSource} wrapping a single-use {@link java.io.InputStream} --
     * {@code getByteStream()} returns the same, already-consumed stream on a second call, not a
     * fresh one. Reusing it would silently feed the real parse an exhausted stream. Investigated
     * and accepted as the cost of this peek; not a candidate for the InputSource-reuse pattern used
     * elsewhere.
     */
    private boolean peekIsXsd11ViaSchemaLocation(final Sequence[] args) throws XPathException, IOException {
        final InputSource peekInstance = Shared.getInputSource(args[0].itemAt(0), context);
        try {
            return Xsd11SchemaDetection.detectXsd11ViaSchemaLocation(context.getSubject().getName(), peekInstance);
        } finally {
            Shared.closeInputSource(peekInstance);
        }
    }

    /**
     * Safety net for when {@link #peekIsXsd11ViaSchemaLocation} didn't (or couldn't) detect XSD 1.1
     * up front: after the default pipeline's first parse, retries once with the XSD-1.1-capable
     * {@link Validator} when retrying could plausibly help -- but only then. Retrying is plausible
     * when the failure is specifically the "no global declaration for the root element" signature
     * ({@link #isMissingElementDeclaration(ValidationReport)}) <em>and</em> either the instance
     * carries an explicit schemaLocation hint (the no-catalog case, where Xerces' own default
     * resolution would have used it), or a catalog/resolver is configured (system catalog, .xml
     * catalog, or directory-search), since any of those can resolve a schema purely by the root
     * element's namespace -- the directory-search fixtures in this codebase, for example, carry no
     * schemaLocation hint at all and rely entirely on namespace-based lookup. DTD-only documents
     * with neither a hint nor a catalog never produce this cvc-* signature in the first place, so
     * they never retry.
     *
     * @param contenthandler the content handler used for the first (failed) parse pass.
     * @param instanceBuilder for {@code jaxp-parse}, the document builder used for the first parse
     *                        pass; {@code null} for {@code jaxp}/{@code jaxp-report}.
     * @param useCache whether grammar caching was requested (see {@code cache-grammars}); honored
     *                 by the XSD 1.1 validator built here the same way it is for the default
     *                 pipeline.
     * @return {@code contenthandler}/{@code instanceBuilder} unchanged if no retry was attempted;
     *         otherwise a <em>fresh</em> pair -- the first pass already fed the original pair a
     *         complete document, so reusing either for the retry would silently double-build the
     *         result (see {@code jaxp:xsd11_parse_single_root} in jaxp.xql).
     */
    private ParseTarget retryWithXsd11ValidatorIfNeeded(final Sequence[] args, final ValidationReport report,
            final CheckedResolver catalogResolver, final ContentHandler contenthandler,
            @Nullable final MemTreeBuilder instanceBuilder, final boolean useCache)
            throws XPathException, IOException, SAXException, ParserConfigurationException {
        // Three independent reasons retrying can't help, checked in order: the first pass
        // already succeeded; the failure isn't the cvc-elt.1.a signature retrying addresses;
        // or there's no way to resolve a schema for the retry to use (no catalog/resolver
        // configured, and no schemaLocation hint on the instance either).
        if (report.isValid()) {
            return new ParseTarget(contenthandler, instanceBuilder);
        }
        if (!isMissingElementDeclaration(report)) {
            return new ParseTarget(contenthandler, instanceBuilder);
        }
        if (!catalogResolver.hasDelegate() && !hasSchemaLocationHint(contenthandler, instanceBuilder)) {
            return new ParseTarget(contenthandler, instanceBuilder);
        }

        LOG.debug("Retrying validation with XSD 1.1 validator after cvc-elt.1.a");
        report.clear();

        final ContentHandler retryContenthandler;
        final MemTreeBuilder retryInstanceBuilder;
        if (isCalledAs("jaxp-parse")) {
            context.pushDocumentContext();
            try {
                retryInstanceBuilder = context.getDocumentBuilder();
            } finally {
                context.popDocumentContext();
            }
            retryContenthandler = new DocumentBuilderReceiver(this, retryInstanceBuilder, true);
        } else {
            retryInstanceBuilder = null;
            retryContenthandler = new ValidationContentHandler();
        }

        final Validator validator = newXsd11Validator(catalogResolver, useCache);
        validator.setErrorHandler(report);

        final InputSource retryInstance = Shared.getInputSource(args[0].itemAt(0), context);
        try {
            validator.validate(new SAXSource(newInstanceReader(catalogResolver), retryInstance), new SAXResult(retryContenthandler));
        } finally {
            Shared.closeInputSource(retryInstance);
        }

        return new ParseTarget(retryContenthandler, retryInstanceBuilder);
    }

    /**
     * Package-private delegate to {@link Xsd11SchemaDetection#isXsd11Schema(String, String,
     * String)} so {@code JaxpSchemaLocationSecurityTest}/{@code JaxpXsd11DetectionCacheTest}, both
     * in this package, can keep calling it directly.
     */
    static boolean isXsd11Schema(final String subjectName, final String baseUri, final String location) {
        return Xsd11SchemaDetection.isXsd11Schema(subjectName, baseUri, location);
    }

    /**
     * Package-private delegate to {@link Xsd11SchemaDetection#clearCache()}, so {@link
     * GrammarTooling}'s {@code clear-grammar-cache()} can clear this alongside the Xerces grammar
     * pool.
     */
    static void clearXsd11DetectionCache() {
        Xsd11SchemaDetection.clearCache();
    }

    /**
     * @return the shared {@link GrammarPool} used to honor {@code cache-grammars}, on whichever
     * pipeline (the default SAX {@code xmlReader} or the XSD 1.1 {@link SchemaFactory}) ends up
     * validating.
     */
    private GrammarPool getGrammarPool() {
        final Configuration config = brokerPool.getConfiguration();
        return (GrammarPool) config.getProperty(GrammarPool.GRAMMAR_POOL_ELEMENT);
    }

    /**
     * @param resolver catalog resolver to use for schema/entity resolution, or null.
     * @param useCache whether grammar caching was requested (see {@code cache-grammars}); when
     *                 true, wires the same shared {@link GrammarPool} the default SAX pipeline
     *                 uses (see {@code eval()}) into the underlying Xerces {@link SchemaFactory}
     *                 via the same {@code APACHE_PROPERTIES_INTERNAL_GRAMMARPOOL} property --
     *                 the bundled Xerces fork's {@code BaseSchemaFactory} (the XSD 1.1
     *                 implementation's superclass) supports it, even though {@code
     *                 javax.xml.validation.SchemaFactory} doesn't declare it generically.
     *                 Without this, {@code cache-grammars} would be silently ignored whenever
     *                 validation routes through the XSD 1.1 validator.
     * @return a {@link Validator} for the only XSD 1.1-capable pipeline this
     * Xerces fork supports: {@link SchemaFactory}/{@link Schema} with no
     * pre-supplied schema documents, so it dynamically discovers the schema
     * from the instance's own schemaLocation hint or, when {@code resolver} is
     * an OASIS/system catalog, purely from the root element's namespace via
     * {@link XercesXmlResolverAdapter#asLSResourceResolver}, mirroring how the
     * default SAXParser pipeline behaves for XSD 1.0.
     */
    private Validator newXsd11Validator(final CheckedResolver resolver, final boolean useCache) throws SAXException {
        final SchemaFactory schemaFactory = SchemaFactory.newInstance(XSD_1_1_NS);
        if (useCache) {
            LOG.debug("Grammar caching enabled for XSD 1.1 validator.");
            try {
                schemaFactory.setProperty(XMLReaderObjectFactory.APACHE_PROPERTIES_INTERNAL_GRAMMARPOOL, getGrammarPool());
            } catch (final SAXNotRecognizedException | SAXNotSupportedException ex) {
                LOG.debug("XSD 1.1 SchemaFactory does not support grammar pool caching: {}", ex.getMessage());
            }
        }
        final Schema schema = schemaFactory.newSchema();
        final Validator validator = schema.newValidator();
        {
            // org.xmlresolver.Resolver#resolveResource requires a non-null systemId before it will
            // consult its catalog at all (unlike SearchResourceResolver, which resolves purely by
            // namespace), so an OASIS catalog's <uri> entry keyed by namespace alone is otherwise
            // invisible to this dynamic-discovery validator when the instance carries no
            // schemaLocation hint.
            validator.setResourceResolver(resolver);
            // the same resolver once more, by the interface which tells an entity from a DTD
            validator.setProperty(XMLReaderObjectFactory.APACHE_PROPERTIES_INTERNAL_ENTITYRESOLVER, resolver);
        }
        return validator;
    }

    // No-go ...processor is in validating mode
    private Path preparseDTD(StreamSource instance, String systemId)
            throws IOException, TransformerConfigurationException, TransformerException {

        // prepare output tmp storage
        final TemporaryFileManager temporaryFileManager = TemporaryFileManager.getInstance();
        final Path tmp = temporaryFileManager.getTemporaryFile();

        final StreamResult result = new StreamResult(tmp.toFile());

        final TransformerFactory tf = TransformerFactory.newInstance();

        final Transformer transformer = tf.newTransformer();

        transformer.setOutputProperty(OutputKeys.DOCTYPE_SYSTEM, systemId);
        transformer.transform(instance, result);

        return tmp;
    }

    /*
     *           // Prepare grammar ; does not work
    /*
    if (args[1].hasOne()) {
    // Get URL for grammar
    grammarUrl = Shared.getUrl(args[1].itemAt(0));

    // Special case for DTD, the document needs to be rewritten.
    if (grammarUrl.endsWith(".dtd")) {
    StreamSource newInstance = Shared.getStreamSource(instance);
    tmpFile = preparseDTD(newInstance, grammarUrl);
    instance = new InputSource(new FileInputStream(tmpFile));

    } else if (grammarUrl.endsWith(".xsd")) {
    xmlReader.setProperty(XMLReaderObjectFactory.APACHE_PROPERTIES_NONAMESPACESCHEMALOCATION, grammarUrl);

    } else {
    throw new XPathException("Grammar type not supported.");
    }
    }
     */
}
