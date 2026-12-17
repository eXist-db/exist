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
package xquery.range;

import net.sf.saxon.s9api.DocumentBuilder;
import net.sf.saxon.s9api.Processor;
import net.sf.saxon.s9api.QName;
import net.sf.saxon.s9api.SaxonApiException;
import net.sf.saxon.s9api.XQueryEvaluator;
import net.sf.saxon.s9api.XdmAtomicValue;
import net.sf.saxon.s9api.XdmMap;
import net.sf.saxon.s9api.XdmNode;
import net.sf.saxon.s9api.XdmValue;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.test.ExistEmbeddedServer;
import org.exist.test.pathshapes.PathShapes;
import org.exist.test.pathshapes.PathShapes.Cell;
import org.exist.test.pathshapes.PathShapes.Matrix;
import org.exist.xquery.XQuery;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.value.Sequence;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.xml.transform.stream.StreamSource;
import java.io.StringReader;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The expected answers of the path-shapes matrix, checked against two other engines. The answers were signed off by hand and
 * the matrix compares eXist with them; this test runs the same queries over in-memory copies of the documents, in eXist and in
 * Saxon-HE, and compares both with the same expected answer. A wrong answer in the matrix then shows as a disagreement, not as a
 * test that quietly passes.
 *
 * <p>Only a test that uses no extension function is checked: {@code range:}, {@code ft:}, {@code ngram:} and the like mean nothing
 * on a node that is not stored, and a test that expects an error has no answer to compare.
 */
class PathShapesOracleTest {

    @RegisterExtension
    static final ExistEmbeddedServer existEmbeddedServer = new ExistEmbeddedServer(true, true);

    private static final String NODE_SEPARATOR = "¦";
    private static final String FIELD_SEPARATOR = "¶";

    private static final Pattern EXTENSION_FUNCTION = Pattern.compile("\\b(range|ft|ngram|util|system|xmldb|inspect|vec)\\s*:");
    private static final Pattern COLLECTION_CALL = Pattern.compile("(?<![\\w:.-])collection\\(");
    private static final Pattern DOC_CALL = Pattern.compile("(?<![\\w:.-])doc\\(");

    private static final Processor SAXON = new Processor(false);

    private static final Map<String, Corpus> CORPORA = new LinkedHashMap<>();

    /** A matrix, and the file it is generated into. */
    private record Source(String label, Matrix matrix, Path file) {
    }

    /** What a matrix's tests run over: the stored documents, copied to memory and parsed by Saxon-HE. */
    private record Corpus(String variables, String prolog, String memoryVariables, String saxonVariables, XdmMap saxonCollections, XdmMap saxonDocuments) {
    }

    private static List<Source> sources() {
        return List.of(
                new Source("range", PathShapesTest.range(), Path.of("src/test/xquery/range/path-shapes.xqm")),
                new Source("noindex", PathShapesTest.noIndex(), Path.of("src/test/xquery/range/path-shapes-noindex.xqm")));
    }

    private static boolean isChecked(final Cell cell) {
        return !cell.expectsError() && !EXTENSION_FUNCTION.matcher(cell.query()).find();
    }

    static Stream<Arguments> checkedCells() {
        return sources().stream().flatMap(source -> source.matrix().cells().stream()
                .filter(PathShapesOracleTest::isChecked)
                .map(cell -> Arguments.of(source.label(), Named.of(cell.name(), cell))));
    }

    @BeforeAll
    static void setUp() throws Exception {
        for (final Source source : sources()) {
            CORPORA.put(source.label(), corpus(source));
        }
    }

    @AfterAll
    static void tearDown() throws Exception {
        for (final Source source : sources()) {
            run(imports(source) + "ps:tearDown()");
        }
        CORPORA.clear();
    }

    @ParameterizedTest(name = "{0}: {1}")
    @MethodSource("checkedCells")
    void answersAgree(final String label, final Cell cell) throws Exception {
        final Corpus corpus = CORPORA.get(label);
        final String body = overCopies(corpus.variables() + "ps:answer(" + cell.query() + ")");
        assertAll(
                () -> assertEquals(cell.expected(), inMemory(corpus, body), "eXist on in-memory copies of the documents"),
                () -> assertEquals(cell.expected(), saxon(corpus, body), "Saxon-HE on the same documents"));
    }

    /** The query with its stored collections and documents replaced by the copies. */
    private static String overCopies(final String query) {
        return COLLECTION_CALL.matcher(DOC_CALL.matcher(query).replaceAll("local:doc(")).replaceAll("local:collection(");
    }

    @Test
    void checksMostTests() {
        for (final Source source : sources()) {
            final List<Cell> cells = source.matrix().cells();
            final long checked = cells.stream().filter(PathShapesOracleTest::isChecked).count();
            assertTrue(checked * 2 > cells.size(), source.label() + ": only " + checked + " of " + cells.size() + " tests have no extension function");
        }
    }

    private static String imports(final Source source) {
        final String namespace = "http://exist-db.org/xquery/test/path-shapes/" + source.matrix().name();
        return "xquery version '3.1'; import module namespace ps = '" + namespace + "' at '" + source.file().toAbsolutePath().toUri() + "'; ";
    }

    private static Corpus corpus(final Source source) throws Exception {
        final String name = source.matrix().name();
        final String namespace = "http://exist-db.org/xquery/test/path-shapes/" + name;
        final String collection = "/db/test-path-shapes-" + name;
        run(imports(source) + "ps:setUp()");

        // every collection of the module, with the documents under it
        final String entries = run("xquery version '3.1'; import module namespace xmldb = 'http://exist-db.org/xquery/xmldb'; "
                + "declare function local:all($c) { $c, for $s in xmldb:get-child-collections($c) return local:all($c || '/' || $s) }; "
                + "for $root in (" + quote(collection) + ", " + quote(collection + "-bare") + ", " + quote(collection + "-partial") + ") "
                + "where xmldb:collection-available($root) "
                + "for $c in local:all($root) "
                + "for $r in xmldb:get-child-resources($c) "
                + "return $c || '" + FIELD_SEPARATOR + "' || $r || '" + FIELD_SEPARATOR + "' || serialize(doc($c || '/' || $r), map {'omit-xml-declaration': true()})");

        final DocumentBuilder builder = SAXON.newDocumentBuilder();
        final Map<String, List<XdmNode>> saxonCollections = new LinkedHashMap<>();
        final Map<String, XdmNode> saxonDocuments = new LinkedHashMap<>();
        for (final String entry : entries.split(NODE_SEPARATOR)) {
            final String[] fields = entry.split(FIELD_SEPARATOR, 3);
            final StreamSource streamSource = new StreamSource(new StringReader(fields[2]));
            streamSource.setSystemId("file://" + fields[0] + "/" + fields[1]);
            final XdmNode node = builder.build(streamSource);
            // a collection holds the documents under it: every ancestor collection of this one too
            for (String c = fields[0]; c.length() > "/db".length(); c = c.substring(0, c.lastIndexOf('/'))) {
                saxonCollections.computeIfAbsent(c, k -> new ArrayList<>()).add(node);
            }
            saxonDocuments.put(fields[0] + "/" + fields[1], node);
        }

        final String prolog = "xquery version '3.1'; declare namespace ps = '" + namespace + "'; declare namespace h = 'http://www.w3.org/1999/xhtml'; "
                + "declare variable $ps:COLLECTION := " + quote(collection) + "; "
                + "declare function local:collection($u as xs:string) as document-node()* { $colls($u) }; "
                + "declare function local:doc($u as xs:string) as document-node()? { $docs($u) }; " + PathShapes.queryFunctions();

        final StringBuilder memory = new StringBuilder("declare variable $colls := map:merge((");
        memory.append(String.join(", ", saxonCollections.keySet().stream().map(c -> "map { " + quote(c) + " : (for $d in collection("
                + quote(c) + ") return document { $d/node() }) }").toList()));
        memory.append(")); declare variable $docs := map:merge((");
        memory.append(String.join(", ", saxonDocuments.keySet().stream().map(d -> "map { " + quote(d) + " : document { doc("
                + quote(d) + ")/node() } }").toList()));
        memory.append(")); ");

        XdmMap collectionsMap = new XdmMap();
        for (final Map.Entry<String, List<XdmNode>> e : saxonCollections.entrySet()) {
            collectionsMap = collectionsMap.put(new XdmAtomicValue(e.getKey()), new XdmValue(e.getValue()));
        }
        XdmMap documentsMap = new XdmMap();
        for (final Map.Entry<String, XdmNode> e : saxonDocuments.entrySet()) {
            documentsMap = documentsMap.put(new XdmAtomicValue(e.getKey()), e.getValue());
        }
        return new Corpus(source.matrix().variables(), prolog, memory.toString(), "declare variable $colls external; declare variable $docs external; ", collectionsMap, documentsMap);
    }

    private static String inMemory(final Corpus corpus, final String body) throws Exception {
        try {
            return run(corpus.prolog() + corpus.memoryVariables() + body);
        } catch (final Exception e) {
            return "ERROR " + String.valueOf(e.getMessage()).replace('\n', ' ');
        }
    }

    private static String saxon(final Corpus corpus, final String body) {
        try {
            final XQueryEvaluator evaluator = SAXON.newXQueryCompiler().compile(corpus.prolog() + corpus.saxonVariables() + body).load();
            evaluator.setExternalVariable(new QName("colls"), corpus.saxonCollections());
            evaluator.setExternalVariable(new QName("docs"), corpus.saxonDocuments());
            final XdmValue value = evaluator.evaluate();
            return value.size() == 0 ? "" : value.itemAt(0).getStringValue();
        } catch (final SaxonApiException e) {
            return "ERROR " + String.valueOf(e.getMessage()).replace('\n', ' ');
        }
    }

    private static String run(final String query) throws Exception {
        final BrokerPool pool = existEmbeddedServer.getBrokerPool();
        try (final DBBroker broker = pool.get(Optional.of(pool.getSecurityManager().getSystemSubject()))) {
            final XQuery xquery = pool.getXQueryService();
            final Sequence result = xquery.execute(broker, xquery.compile(new XQueryContext(pool), query), null);
            final StringBuilder out = new StringBuilder();
            for (int i = 0; i < result.getItemCount(); i++) {
                out.append(i == 0 ? "" : NODE_SEPARATOR).append(result.itemAt(i).getStringValue());
            }
            return out.toString();
        }
    }

    private static String quote(final String s) {
        return "'" + s.replace("'", "''") + "'";
    }
}
