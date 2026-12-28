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

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.exist.test.pathshapes.PathShapes;
import org.exist.test.pathshapes.PathShapes.Matrix;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Range comparisons and functions over the shapes a path can have, with the range index and with no index: the matrices {@code path-shapes.xqm} and {@code path-shapes-noindex.xqm} are generated from, see {@link PathShapes}.
 */
class PathShapesTest {

    /** The answers of a predicate that holds where a child {@code t} is "hit". */
    private static final String ARGUMENT_HITS = """
            desc               1 2 3 #3
            child              1 2 3 #3
            desc-after-child   1 2 3 #3
            self               1 2 3 #3
            wildcard           1 2 3 o1 o2 o3 #6
            wildcard-desc      1 2 3 o1 o2 o3 #6
            union              1 2 3 o1 o2 o3 #6
            variable           1 2 3 #3
            two-filters        2 3 #2
            typed-argument     1 2 3 #3
            parent             1 2 3 #3
            following-sibling  o1 o2 o3 #3
            nested-child       #0
            nested-desc        c1 c2 c3 #3
            pred-before        2 3 #2
            narrowed           3 #1
            for                1 2 #2
            doc-filter         #0
            """;

    /** The answers of a predicate that holds nowhere. */
    private static final String ARGUMENT_NONE = """
            desc               #0
            child              #0
            desc-after-child   #0
            self               #0
            wildcard           #0
            wildcard-desc      #0
            union              #0
            variable           #0
            two-filters        #0
            typed-argument     #0
            parent             #0
            following-sibling  #0
            nested-child       #0
            nested-desc        #0
            pred-before        #0
            narrowed           #0
            for                #0
            doc-filter         #0
            """;

    /** The answers of a predicate that holds everywhere. */
    private static final String ARGUMENT_ALL = """
            desc               1 10 2 3 4 5 6 7 8 9 #10
            child              1 10 2 3 4 5 6 7 8 9 #10
            desc-after-child   1 10 2 3 4 5 6 7 8 9 #10
            self               1 10 2 3 4 5 6 7 8 9 #10
            wildcard           1 10 2 3 4 5 6 7 8 9 o1 o10 o2 o3 o4 o5 o6 o7 o8 o9 #20
            wildcard-desc      1 10 2 3 4 5 6 7 8 9 o1 o10 o2 o3 o4 o5 o6 o7 o8 o9 #50
            union              1 10 2 3 4 5 6 7 8 9 o1 o10 o2 o3 o4 o5 o6 o7 o8 o9 #20
            variable           1 10 2 3 4 5 6 7 8 9 #10
            two-filters        10 2 3 4 5 6 7 8 9 #9
            typed-argument     1 10 2 3 4 5 6 7 8 9 #10
            parent             1 10 2 3 4 5 6 7 8 9 #10
            following-sibling  o1 o10 o2 o3 o4 o5 o6 o7 o8 o9 #10
            nested-child       t1 t10 t2 t3 t4 t5 t6 t7 t8 t9 #10
            nested-desc        c1 c10 c2 c3 c4 c5 c6 c7 c8 c9 t1 t10 t2 t3 t4 t5 t6 t7 t8 t9 #20
            pred-before        10 2 3 4 5 6 7 8 9 #9
            narrowed           10 3 4 5 6 7 8 9 #8
            for                1 2 #2
            doc-filter         #10
            """;

    @Test
    void rangeIsGenerated() throws IOException {
        final Path file = Path.of("src/test/xquery/range/path-shapes.xqm");
        final Matrix matrix = range();
        PathShapes.writeIfRequested(matrix, file);
        assertEquals(matrix.render(), Files.readString(file, StandardCharsets.UTF_8), PathShapes.notGenerated(file));
    }

    @Test
    void noIndexIsGenerated() throws IOException {
        final Path file = Path.of("src/test/xquery/range/path-shapes-noindex.xqm");
        final Matrix matrix = noIndex();
        PathShapes.writeIfRequested(matrix, file);
        assertEquals(matrix.render(), Files.readString(file, StandardCharsets.UTF_8), PathShapes.notGenerated(file));
    }

    static Matrix range() {
        final Matrix matrix = new Matrix("range")
                .imports("import module namespace range=\"http://exist-db.org/xquery/range\";")
                .index("<range><create qname=\"item\" type=\"xs:string\"/><create qname=\"sec\" type=\"xs:string\"/><create qname=\"part\" type=\"xs:string\"/><create qname=\"h:body\" type=\"xs:string\"/><create qname=\"t\" type=\"xs:string\"/><create qname=\"@a\" type=\"xs:string\"/><create qname=\"other\"><field name=\"ps-range\" match=\"t\" type=\"xs:string\"/></create></range>")
                .withStateCollections("<range><create qname=\"t\" type=\"xs:string\"/></range>");

        matrix.section("A range comparison", "eq", ". = \"hit\"", PathShapes.STEP, """
                desc                    1 2 3 #3
                child                   1 2 3 #3
                desc-after-child        1 2 3 #3
                after-wildcard          1 2 3 #3
                element-test            1 2 3 #3
                dos                     1 2 3 #3
                self                    1 2 3 #3
                wildcard                1 2 3 o1 o2 o3 #6
                wildcard-desc           1 2 3 o1 o2 o3 #12
                node                    1 2 3 o1 o2 o3 #6
                node-desc               1 2 3 o1 o2 o3 #18
                element                 1 2 3 o1 o2 o3 #6
                other-child             o1 o2 o3 #3
                other-desc              o1 o2 o3 #3
                ns-child                1 2 3 #3
                ns-wildcard             1 2 3 #3
                any-ns                  1 2 3 #3
                union                   1 2 3 o1 o2 o3 #6
                paren-step              1 2 3 #3
                paren-path              1 2 3 #3
                variable                1 2 3 #3
                two-filters             2 3 #2
                typed-argument          1 2 3 #3
                typed-variable          1 2 3 #3
                parent                  1 2 3 #3
                ancestor                1 2 3 #3
                following-sibling       o1 o2 o3 #3
                preceding-sibling       1 2 3 #3
                nested-child            #0
                nested-desc             c1 c2 c3 #3
                nested-any              c1 c2 c3 #3
                nested-first            #0
                pred-before             2 3 #2
                pred-after              2 3 #2
                narrowed                3 #1
                in-predicate            1 2 3 #3
                for                     1 2 #2
                doc-filter              #0
                doc-variable            #0
                doc-self                #0
                doc-one                 #0
                doc-root                #0
                doc-root-step           #0
                from-doc-variable       1 2 3 #3
                desc-from-doc-variable  1 2 3 #3
                text                    #3
                text-desc               #6
                comment                 #0
                comment-desc            #0
                pi                      #0
                attribute-no-index      #0
                attribute               1 2 3 #3
                attribute-desc          1 2 3 #3
                attribute-wildcard      1 2 3 #3
                attribute-vector        #0
                attribute-vector-desc   #0
                unindexed               u1 u2 u3 #3
                """)
                .note("unindexed", "A comparison is not an index function: a node that no configuration indexes is scanned and found, as XPath says");
        matrix.section("fn:matches", "matches", "matches(., \"hit\")", PathShapes.STEP, """
                desc                    1 2 3 #3
                child                   1 2 3 #3
                desc-after-child        1 2 3 #3
                after-wildcard          1 2 3 #3
                element-test            1 2 3 #3
                dos                     1 2 3 #3
                self                    1 2 3 #3
                wildcard                1 2 3 o1 o2 o3 #6
                wildcard-desc           1 2 3 o1 o2 o3 #15
                node                    1 2 3 o1 o2 o3 #6
                node-desc               1 2 3 o1 o2 o3 #21
                element                 1 2 3 o1 o2 o3 #6
                other-child             o1 o2 o3 #3
                other-desc              o1 o2 o3 #3
                ns-child                1 2 3 #3
                ns-wildcard             1 2 3 #3
                any-ns                  1 2 3 #3
                union                   1 2 3 o1 o2 o3 #6
                paren-step              1 2 3 #3
                paren-path              1 2 3 #3
                variable                1 2 3 #3
                two-filters             2 3 #2
                typed-argument          1 2 3 #3
                typed-variable          1 2 3 #3
                parent                  1 2 3 #3
                ancestor                1 2 3 #3
                following-sibling       o1 o2 o3 #3
                preceding-sibling       1 2 3 #3
                nested-child            t1 t2 t3 #3
                nested-desc             c1 c2 c3 t1 t2 t3 #6
                nested-any              c1 c2 c3 t1 t2 t3 #6
                nested-first            t1 t2 t3 #3
                pred-before             2 3 #2
                pred-after              2 3 #2
                narrowed                3 #1
                in-predicate            1 2 3 #3
                for                     1 2 #2
                doc-filter              #3
                doc-variable            #3
                doc-self                #3
                doc-one                 #1
                doc-root                #3
                doc-root-step           #3
                from-doc-variable       1 2 3 #3
                desc-from-doc-variable  1 2 3 #3
                text                    #3
                text-desc               #6
                comment                 #0
                comment-desc            #0
                pi                      #0
                attribute-no-index      #0
                attribute               1 2 3 #3
                attribute-desc          1 2 3 #3
                attribute-wildcard      1 2 3 #3
                attribute-vector        #0
                attribute-vector-desc   #0
                unindexed               u1 u2 u3 #3
                """)
                .note("unindexed", "fn:matches is not an index function: a node that no configuration indexes is scanned and found, as XPath says");
        matrix.section("A range comparison on a child", "eq-child", "t = \"hit\"", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("A range comparison on an attribute", "eq-attribute", "@a = \"hit\"", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 #3
                wildcard-desc      1 2 3 #3
                union              1 2 3 #3
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("fn:matches on a child", "matches-child", "matches(t, \"hit\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("fn:contains on a child", "contains-child", "contains(t, \"hit\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("A key that depends on the item: a comparison on an attribute", "key-by-item-attribute", "@a = (if (@n = (\"2\", \"5\", \"7\", \"9\")) then \"hit\" else \"miss\")", PathShapes.ARGUMENT, """
                desc               10 2 4 6 8 #5
                child              10 2 4 6 8 #5
                desc-after-child   10 2 4 6 8 #5
                self               10 2 4 6 8 #5
                wildcard           10 2 4 6 8 #5
                wildcard-desc      10 2 4 6 8 #5
                union              10 2 4 6 8 #5
                variable           10 2 4 6 8 #5
                two-filters        10 2 4 6 8 #5
                typed-argument     10 2 4 6 8 #5
                parent             10 2 4 6 8 #5
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        10 2 4 6 8 #5
                narrowed           10 4 6 8 #4
                for                2 #1
                doc-filter         #0
                """);
        matrix.section("A key that depends on the item: a comparison on a child", "key-by-item-child", "t = (if (@n = (\"2\", \"5\", \"7\", \"9\")) then \"hit\" else \"miss\")", PathShapes.ARGUMENT, """
                desc               10 2 4 6 8 #5
                child              10 2 4 6 8 #5
                desc-after-child   10 2 4 6 8 #5
                self               10 2 4 6 8 #5
                wildcard           10 2 4 6 8 o10 o4 o5 o6 o7 o8 o9 #12
                wildcard-desc      10 2 4 6 8 o10 o4 o5 o6 o7 o8 o9 #12
                union              10 2 4 6 8 o10 o4 o5 o6 o7 o8 o9 #12
                variable           10 2 4 6 8 #5
                two-filters        10 2 4 6 8 #5
                typed-argument     10 2 4 6 8 #5
                parent             10 2 4 6 8 #5
                following-sibling  o10 o4 o5 o6 o7 o8 o9 #7
                nested-child       t1 t10 t2 t3 t4 t5 t6 t7 t8 t9 #10
                nested-desc        c10 c4 c5 c6 c7 c8 c9 t1 t10 t2 t3 t4 t5 t6 t7 t8 t9 #17
                pred-before        10 2 4 6 8 #5
                narrowed           10 4 6 8 #4
                for                2 #1
                doc-filter         #0
                """);
        matrix.section("A key that is another path of the item", "key-is-path-of-item", "t = @a", PathShapes.ARGUMENT, """
                desc               1 10 2 3 4 5 6 7 8 9 #10
                child              1 10 2 3 4 5 6 7 8 9 #10
                desc-after-child   1 10 2 3 4 5 6 7 8 9 #10
                self               1 10 2 3 4 5 6 7 8 9 #10
                wildcard           1 10 2 3 4 5 6 7 8 9 #10
                wildcard-desc      1 10 2 3 4 5 6 7 8 9 #10
                union              1 10 2 3 4 5 6 7 8 9 #10
                variable           1 10 2 3 4 5 6 7 8 9 #10
                two-filters        10 2 3 4 5 6 7 8 9 #9
                typed-argument     1 10 2 3 4 5 6 7 8 9 #10
                parent             1 10 2 3 4 5 6 7 8 9 #10
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        10 2 3 4 5 6 7 8 9 #9
                narrowed           10 3 4 5 6 7 8 9 #8
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("A key that depends on the size of the focus", "key-by-last", "@a = (if (last() = 1) then \"hit\" else \"miss\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           10 4 5 6 7 8 9 #7
                wildcard-desc      10 4 5 6 7 8 9 #7
                union              10 4 5 6 7 8 9 #7
                variable           10 4 5 6 7 8 9 #7
                two-filters        10 4 5 6 7 8 9 #7
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.partialSection("range:eq", "range-eq", "range:eq(., \"hit\")", """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 #3
                wildcard-desc      1 2 3 #9
                node               1 2 3 #3
                other-child        #0
                other-desc         #0
                ns-child           1 2 3 #3
                ns-wildcard        1 2 3 #3
                any-ns             1 2 3 #3
                union              1 2 3 #3
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  #0
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                unindexed          #0
                """)
                .note("unindexed", "An index function finds nothing on a node that no configuration indexes")
                .pending("ns-wildcard", "A namespace wildcard searches an index of an element named *, see https://github.com/eXist-db/exist/issues/6990")
                .pending("any-ns", "A namespace wildcard searches an index of an element named *, see https://github.com/eXist-db/exist/issues/6990");
        matrix.section("range:eq on a child", "range-eq-child", "range:eq(t, \"hit\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.partialSection("range:eq with a key that depends on the item", "range-eq-key-by-item", "range:eq(@a, (if (@n = (\"2\", \"5\", \"7\", \"9\")) then \"hit\" else \"miss\"))", """
                desc               10 2 4 6 8 #5
                child              10 2 4 6 8 #5
                desc-after-child   10 2 4 6 8 #5
                narrowed           10 4 6 8 #4
                for                2 #1
                """);
        matrix.partialSection("range:eq with a key that depends on the size of the focus", "range-eq-key-by-last", "range:eq(@a, (if (last() = 1) then \"hit\" else \"miss\"))", """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                narrowed           3 #1
                for                1 2 #2
                """);
        matrix.partialSection("range:matches", "range-matches", "range:matches(., \"hit\")", """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 #3
                wildcard-desc      1 2 3 #9
                node               1 2 3 #3
                other-child        #0
                other-desc         #0
                ns-child           1 2 3 #3
                ns-wildcard        1 2 3 #3
                any-ns             1 2 3 #3
                union              1 2 3 #3
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  #0
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                unindexed          #0
                """)
                .note("unindexed", "An index function finds nothing on a node that no configuration indexes")
                .pending("ns-wildcard", "A namespace wildcard searches an index of an element named *, see https://github.com/eXist-db/exist/issues/6990")
                .pending("any-ns", "A namespace wildcard searches an index of an element named *, see https://github.com/eXist-db/exist/issues/6990");
        matrix.partialSection("range:field-eq", "range-field", "range:field-eq(\"ps-range\", \"hit\")", """
                wildcard           o1 o2 o3 #3
                wildcard-desc      o1 o2 o3 #6
                node               o1 o2 o3 #3
                element            o1 o2 o3 #3
                other-child        o1 o2 o3 #3
                other-desc         o1 o2 o3 #3
                union              o1 o2 o3 #3
                variable           #0
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                for                #0
                doc-filter         #3
                unindexed          #0
                """)
                .note("unindexed", "An index function finds nothing on a node that no configuration indexes")
                .pending("wildcard", "An element test drops the nodes with their own entry, see https://github.com/eXist-db/exist/issues/6987")
                .pending("wildcard-desc", "An element test drops the nodes with their own entry, see https://github.com/eXist-db/exist/issues/6987")
                .pending("element", "An element test drops the nodes with their own entry, see https://github.com/eXist-db/exist/issues/6987");
        matrix.section("After a sequence that was empty: a comparison on an attribute", "after-nothing-eq-attribute", "@a = \"hit\"", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: a comparison on a child", "after-nothing-eq-child", "t = \"hit\"", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: fn:matches on a child", "after-nothing-matches-child", "matches(t, \"hit\")", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: fn:contains on a child", "after-nothing-contains-child", "contains(t, \"hit\")", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: a quantified fn:matches", "after-nothing-quantified", "some $s in t satisfies matches($s, \"hit\")", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: range:eq on a child", "after-nothing-range-eq-child", "range:eq(t, \"hit\")", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.partialSection("After another collection: a comparison on an attribute", "elsewhere-eq-attribute", "@a = \"hit\"", PathShapes.ELSEWHERE, """
                indexed-then-bare      1 1 2 2 3 3 #6
                bare-then-indexed      1 1 2 2 3 3 #6
                indexed-then-partial   1 1 2 2 3 3 #6
                partial-then-indexed   1 1 2 2 3 3 #6
                """);
        matrix.partialSection("After another collection: fn:matches on an attribute", "elsewhere-matches-attribute", "matches(@a, \"^hit\")", PathShapes.ELSEWHERE, """
                indexed-then-bare      1 1 2 2 3 3 #6
                bare-then-indexed      1 1 2 2 3 3 #6
                indexed-then-partial   1 1 2 2 3 3 #6
                partial-then-indexed   1 1 2 2 3 3 #6
                """);
        matrix.partialSection("After another collection: range:eq on a child, which has no fallback", "elsewhere-range-eq-child", "range:eq(t, \"hit\")", PathShapes.ELSEWHERE, """
                indexed-then-bare      1 2 3 #3
                bare-then-indexed      1 2 3 #3
                """);
        matrix.raw("""
                (: Fast forms stay pre-selected, and forms that cannot be stay evaluated as written: the answers cannot show a
                   lost optimization. Without the optimizer, the fast group is on the known failures list. :)
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--comparison() { collection($ps:COLLECTION || "/flat")//item[. = "hit"] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--comparison-child() { collection($ps:COLLECTION || "/flat")/wrap/item[. = "hit"] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--range-eq() { collection($ps:COLLECTION || "/flat")//item[range:eq(., "hit")] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range']) and empty($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:as-written--range-eq-of-a-child-on-a-sibling-axis() { collection($ps:COLLECTION || "/flat")//item/following-sibling::other[range:eq(t, "hit")] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--comparison-on-a-field() { collection($ps:COLLECTION || "/flat")//other[t = "hit"] };
                (: A direct range:field-* call is never pre-selected, only a comparison the optimizer rewrites to a field. :)
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range']) and empty($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:as-written--field-eq() { collection($ps:COLLECTION || "/flat")//other[range:field-eq("ps-range", "hit")] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'range']) and empty($result//stats:index[@optimization-level eq 'OPTIMIZED'])") function ps:as-written--unanchored-matches-of-self() { collection($ps:COLLECTION || "/flat")//item[matches(., "hit")] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'range']) and empty($result//stats:index[@optimization-level eq 'OPTIMIZED'])") function ps:as-written--unanchored-matches-of-a-child() { collection($ps:COLLECTION || "/flat")//item[matches(t, "hit")] };
                (: An anchored pattern means the same in XPath and in Lucene, so the optimizer sends it to the range index; an unanchored one stays with fn:matches. :)
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--anchored-matches-of-self() { collection($ps:COLLECTION || "/flat")//item[matches(., "^hit$")] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--anchored-matches-of-a-child() { collection($ps:COLLECTION || "/flat")//item[matches(t, "^hi")] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--anchored-matches-of-an-attribute() { collection($ps:COLLECTION || "/flat")//item[matches(@a, "it$")] };
                declare %test:stats %test:assertXPath("exists($result//stats:index[@type eq 'new-range'][@optimization-level eq 'OPTIMIZED'])") function ps:fast--anchored-matches-ignoring-case() { collection($ps:COLLECTION || "/flat")//item[matches(t, "^HIT$", "i")] };
                declare %test:assertEquals("1 2 3 #3") function ps:anchored-matches-of-self() { ps:answer(collection($ps:COLLECTION || "/flat")//item[matches(., "^hit$")]) };
                declare %test:assertEquals("1 2 3 #3") function ps:anchored-matches-of-a-child() { ps:answer(collection($ps:COLLECTION || "/flat")//item[matches(t, "^hi")]) };
                declare %test:assertEquals("1 2 3 #3") function ps:anchored-matches-of-an-attribute() { ps:answer(collection($ps:COLLECTION || "/flat")//item[matches(@a, "it$")]) };
                declare %test:assertEquals("1 2 3 #3") function ps:anchored-matches-ignoring-case() { ps:answer(collection($ps:COLLECTION || "/flat")//item[matches(t, "^HIT$", "i")]) };
                """);
        return matrix;
    }

    static Matrix noIndex() {
        final Matrix matrix = new Matrix("noindex")
                .index("");

        // nodes that are not found from the step, https://github.com/eXist-db/exist/issues/7178
        matrix.variable("declare variable $ps:HITS := collection($ps:COLLECTION || \"/flat\")//t[. = \"hit\"];")
                .variable("declare variable $ps:NONE := collection($ps:COLLECTION || \"/flat\")//nothing;");
        matrix.section("A range comparison", "eq", ". = \"hit\"", PathShapes.STEP, """
                desc                    1 2 3 #3
                child                   1 2 3 #3
                desc-after-child        1 2 3 #3
                after-wildcard          1 2 3 #3
                element-test            1 2 3 #3
                dos                     1 2 3 #3
                self                    1 2 3 #3
                wildcard                1 2 3 o1 o2 o3 #6
                wildcard-desc           1 2 3 o1 o2 o3 #12
                node                    1 2 3 o1 o2 o3 #6
                node-desc               1 2 3 o1 o2 o3 #18
                element                 1 2 3 o1 o2 o3 #6
                other-child             o1 o2 o3 #3
                other-desc              o1 o2 o3 #3
                ns-child                1 2 3 #3
                ns-wildcard             1 2 3 #3
                any-ns                  1 2 3 #3
                union                   1 2 3 o1 o2 o3 #6
                paren-step              1 2 3 #3
                paren-path              1 2 3 #3
                variable                1 2 3 #3
                two-filters             2 3 #2
                typed-argument          1 2 3 #3
                typed-variable          1 2 3 #3
                parent                  1 2 3 #3
                ancestor                1 2 3 #3
                following-sibling       o1 o2 o3 #3
                preceding-sibling       1 2 3 #3
                nested-child            #0
                nested-desc             c1 c2 c3 #3
                nested-any              c1 c2 c3 #3
                nested-first            #0
                pred-before             2 3 #2
                pred-after              2 3 #2
                narrowed                3 #1
                in-predicate            1 2 3 #3
                for                     1 2 #2
                doc-filter              #0
                doc-variable            #0
                doc-self                #0
                doc-one                 #0
                doc-root                #0
                doc-root-step           #0
                from-doc-variable       1 2 3 #3
                desc-from-doc-variable  1 2 3 #3
                text                    #3
                text-desc               #6
                comment                 #0
                comment-desc            #0
                pi                      #0
                attribute-no-index      #0
                attribute               1 2 3 #3
                attribute-desc          1 2 3 #3
                attribute-wildcard      1 2 3 #3
                attribute-vector        #0
                attribute-vector-desc   #0
                unindexed               u1 u2 u3 #3
                """);
        matrix.section("fn:matches", "matches", "matches(., \"hit\")", PathShapes.STEP, """
                desc                    1 2 3 #3
                child                   1 2 3 #3
                desc-after-child        1 2 3 #3
                after-wildcard          1 2 3 #3
                element-test            1 2 3 #3
                dos                     1 2 3 #3
                self                    1 2 3 #3
                wildcard                1 2 3 o1 o2 o3 #6
                wildcard-desc           1 2 3 o1 o2 o3 #15
                node                    1 2 3 o1 o2 o3 #6
                node-desc               1 2 3 o1 o2 o3 #21
                element                 1 2 3 o1 o2 o3 #6
                other-child             o1 o2 o3 #3
                other-desc              o1 o2 o3 #3
                ns-child                1 2 3 #3
                ns-wildcard             1 2 3 #3
                any-ns                  1 2 3 #3
                union                   1 2 3 o1 o2 o3 #6
                paren-step              1 2 3 #3
                paren-path              1 2 3 #3
                variable                1 2 3 #3
                two-filters             2 3 #2
                typed-argument          1 2 3 #3
                typed-variable          1 2 3 #3
                parent                  1 2 3 #3
                ancestor                1 2 3 #3
                following-sibling       o1 o2 o3 #3
                preceding-sibling       1 2 3 #3
                nested-child            t1 t2 t3 #3
                nested-desc             c1 c2 c3 t1 t2 t3 #6
                nested-any              c1 c2 c3 t1 t2 t3 #6
                nested-first            t1 t2 t3 #3
                pred-before             2 3 #2
                pred-after              2 3 #2
                narrowed                3 #1
                in-predicate            1 2 3 #3
                for                     1 2 #2
                doc-filter              #3
                doc-variable            #3
                doc-self                #3
                doc-one                 #1
                doc-root                #3
                doc-root-step           #3
                from-doc-variable       1 2 3 #3
                desc-from-doc-variable  1 2 3 #3
                text                    #3
                text-desc               #6
                comment                 #0
                comment-desc            #0
                pi                      #0
                attribute-no-index      #0
                attribute               1 2 3 #3
                attribute-desc          1 2 3 #3
                attribute-wildcard      1 2 3 #3
                attribute-vector        #0
                attribute-vector-desc   #0
                unindexed               u1 u2 u3 #3
                """);
        matrix.section("A range comparison on a child", "eq-child", "t = \"hit\"", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("A range comparison on an attribute", "eq-attribute", "@a = \"hit\"", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 #3
                wildcard-desc      1 2 3 #3
                union              1 2 3 #3
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("fn:matches on a child", "matches-child", "matches(t, \"hit\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("fn:contains on a child", "contains-child", "contains(t, \"hit\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           1 2 3 o1 o2 o3 #6
                wildcard-desc      1 2 3 o1 o2 o3 #6
                union              1 2 3 o1 o2 o3 #6
                variable           1 2 3 #3
                two-filters        2 3 #2
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  o1 o2 o3 #3
                nested-child       #0
                nested-desc        c1 c2 c3 #3
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("A key that depends on the item: a comparison on an attribute", "key-by-item-attribute", "@a = (if (@n = (\"2\", \"5\", \"7\", \"9\")) then \"hit\" else \"miss\")", PathShapes.ARGUMENT, """
                desc               10 2 4 6 8 #5
                child              10 2 4 6 8 #5
                desc-after-child   10 2 4 6 8 #5
                self               10 2 4 6 8 #5
                wildcard           10 2 4 6 8 #5
                wildcard-desc      10 2 4 6 8 #5
                union              10 2 4 6 8 #5
                variable           10 2 4 6 8 #5
                two-filters        10 2 4 6 8 #5
                typed-argument     10 2 4 6 8 #5
                parent             10 2 4 6 8 #5
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        10 2 4 6 8 #5
                narrowed           10 4 6 8 #4
                for                2 #1
                doc-filter         #0
                """);
        matrix.section("A key that depends on the item: a comparison on a child", "key-by-item-child", "t = (if (@n = (\"2\", \"5\", \"7\", \"9\")) then \"hit\" else \"miss\")", PathShapes.ARGUMENT, """
                desc               10 2 4 6 8 #5
                child              10 2 4 6 8 #5
                desc-after-child   10 2 4 6 8 #5
                self               10 2 4 6 8 #5
                wildcard           10 2 4 6 8 o10 o4 o5 o6 o7 o8 o9 #12
                wildcard-desc      10 2 4 6 8 o10 o4 o5 o6 o7 o8 o9 #12
                union              10 2 4 6 8 o10 o4 o5 o6 o7 o8 o9 #12
                variable           10 2 4 6 8 #5
                two-filters        10 2 4 6 8 #5
                typed-argument     10 2 4 6 8 #5
                parent             10 2 4 6 8 #5
                following-sibling  o10 o4 o5 o6 o7 o8 o9 #7
                nested-child       t1 t10 t2 t3 t4 t5 t6 t7 t8 t9 #10
                nested-desc        c10 c4 c5 c6 c7 c8 c9 t1 t10 t2 t3 t4 t5 t6 t7 t8 t9 #17
                pred-before        10 2 4 6 8 #5
                narrowed           10 4 6 8 #4
                for                2 #1
                doc-filter         #0
                """);
        matrix.section("A key that is another path of the item", "key-is-path-of-item", "t = @a", PathShapes.ARGUMENT, """
                desc               1 10 2 3 4 5 6 7 8 9 #10
                child              1 10 2 3 4 5 6 7 8 9 #10
                desc-after-child   1 10 2 3 4 5 6 7 8 9 #10
                self               1 10 2 3 4 5 6 7 8 9 #10
                wildcard           1 10 2 3 4 5 6 7 8 9 #10
                wildcard-desc      1 10 2 3 4 5 6 7 8 9 #10
                union              1 10 2 3 4 5 6 7 8 9 #10
                variable           1 10 2 3 4 5 6 7 8 9 #10
                two-filters        10 2 3 4 5 6 7 8 9 #9
                typed-argument     1 10 2 3 4 5 6 7 8 9 #10
                parent             1 10 2 3 4 5 6 7 8 9 #10
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        10 2 3 4 5 6 7 8 9 #9
                narrowed           10 3 4 5 6 7 8 9 #8
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("A key that depends on the size of the focus", "key-by-last", "@a = (if (last() = 1) then \"hit\" else \"miss\")", PathShapes.ARGUMENT, """
                desc               1 2 3 #3
                child              1 2 3 #3
                desc-after-child   1 2 3 #3
                self               1 2 3 #3
                wildcard           10 4 5 6 7 8 9 #7
                wildcard-desc      10 4 5 6 7 8 9 #7
                union              10 4 5 6 7 8 9 #7
                variable           10 4 5 6 7 8 9 #7
                two-filters        10 4 5 6 7 8 9 #7
                typed-argument     1 2 3 #3
                parent             1 2 3 #3
                following-sibling  #0
                nested-child       #0
                nested-desc        #0
                pred-before        2 3 #2
                narrowed           3 #1
                for                1 2 #2
                doc-filter         #0
                """);
        matrix.section("After a sequence that was empty: a comparison on an attribute", "after-nothing-eq-attribute", "@a = \"hit\"", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: a comparison on a child", "after-nothing-eq-child", "t = \"hit\"", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: fn:matches on a child", "after-nothing-matches-child", "matches(t, \"hit\")", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: fn:contains on a child", "after-nothing-contains-child", "contains(t, \"hit\")", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("After a sequence that was empty: a quantified fn:matches", "after-nothing-quantified", "some $s in t satisfies matches($s, \"hit\")", PathShapes.AFTER_NOTHING, """
                empty-first            1 2 #2
                empty-between          1 2 #2
                typed-count            1 2 #2
                """);
        matrix.section("A variable compared with a child", "var-on-the-left", "$ps:HITS = t", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A child compared with a variable", "var-on-the-right", "t = $ps:HITS", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A path into another document", "other-document", "doc($ps:COLLECTION || \"/flat/d1.xml\")//t = t", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A variable filtered by position, as a search key", "var-positional-key", "t = $ps:HITS[1]", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A child through a simple map", "simple-map", "t[. = \"hit\"] ! .", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A child through an arrow", "arrow", "t[. = \"hit\"] => reverse()", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A child through an array lookup", "array-lookup", "[ t[. = \"hit\"] ]?1", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A child through a map lookup", "map-lookup", "map { \"a\": t[. = \"hit\"] }?a", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A child united with an empty variable", "union-with-var", "t[. = \"hit\"] | $ps:NONE", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("An empty variable", "var-empty", "$ps:NONE", PathShapes.ARGUMENT, ARGUMENT_NONE);
        matrix.section("fn:not of a variable", "not-var", "not($ps:HITS)", PathShapes.ARGUMENT, ARGUMENT_NONE);
        matrix.section("A variable as the predicate", "var-value", "$ps:HITS", PathShapes.ARGUMENT, ARGUMENT_ALL);
        matrix.section("A variable filtered by position", "var-positional", "$ps:HITS[1]", PathShapes.ARGUMENT, ARGUMENT_ALL);
        matrix.section("fn:not of an empty variable", "not-empty-var", "not($ps:NONE)", PathShapes.ARGUMENT, ARGUMENT_ALL);
        // a let clause leaves the focus alone
        matrix.section("A let returning a child", "let-child", "let $v := 1 return t[. = \"hit\"]", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A let returning a path from the item", "let-self-path", "let $v := 1 return ./t[. = \"hit\"]", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A let binding a search key", "let-key", "let $v := \"hit\" return t = $v", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A let returning its variable", "let-variable", "let $v := t[. = \"hit\"] return $v", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A let binding a key from the item", "let-item-key", "let $k := @a return t != $k", PathShapes.ARGUMENT, ARGUMENT_NONE);
        matrix.section("A let binding the item", "let-from-item", "let $v := . return $v/t[. = \"hit\"]", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("Two let clauses", "let-nested", "let $a := 1 let $b := \"hit\" return t[. = $b]", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A let with a position", "let-position", "let $v := 1 return t[position() = $v][. = \"hit\"]", PathShapes.ARGUMENT, ARGUMENT_HITS);
        matrix.section("A let returning nodes from outside", "let-outside", "let $v := 1 return $ps:HITS", PathShapes.ARGUMENT, ARGUMENT_ALL);
        return matrix;
    }
}
