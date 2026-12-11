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

import org.exist.test.ExistXmldbEmbeddedServer;
import org.junit.jupiter.api.Test;
import org.xmldb.api.base.ResourceSet;
import org.xmldb.api.base.XMLDBException;
import org.xmldb.api.modules.XQueryService;
import org.junit.jupiter.api.extension.RegisterExtension;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * Tests for // (descendant-or-self) with non-LocationStep expressions.
 *
 * The XPath abbreviation // expands to /descendant-or-self::node()/. The tree
 * walker can merge that axis into simple location steps and some filtered child
 * steps. For parenthesized attribute expressions it must preserve the inner
 * attribute axis by inserting an explicit descendant-or-self::node() step.
 */
public class DescendantOrSelfWithNonLocationStepTest {

    @RegisterExtension
    public static final ExistXmldbEmbeddedServer existEmbeddedServer =
            new ExistXmldbEmbeddedServer(false, true, true);

    private ResourceSet execute(final String xquery) throws XMLDBException {
        final XQueryService xqs = existEmbeddedServer.getRoot().getService(XQueryService.class);
        return xqs.query(xquery);
    }

    @Test
    void parenthesizedAttribute() throws XMLDBException {
        // //(@x) should find all @x attributes at any depth
        final ResourceSet result = execute(
                """
                let $doc := <root x='1'><a x='2'><b x='3'/></a></root>
                return string-join($doc//(@x) ! string(), ",")""");
        assertEquals("1,2,3", result.getResource(0).getContent().toString());
    }

    @Test
    void parenthesizedAttributeUnion() throws XMLDBException {
        // //(@x | @y) should find all @x and @y attributes at any depth
        final ResourceSet result = execute(
                """
                let $doc := <root x='1' y='a'><a x='2'><b y='b'/></a></root>
                return string-join($doc//(@x | @y) ! string(), ",")""");
        assertEquals("1,a,2,b", result.getResource(0).getContent().toString());
    }

    @Test
    void parenthesizedElementUnion() throws XMLDBException {
        // //(b | c) should find elements at any depth, including direct children
        final ResourceSet result = execute(
                """
                let $doc := <root><b/><a><c/><b/></a></root>
                return count($doc//(b | c))""");
        assertEquals("3", result.getResource(0).getContent().toString());
    }

    @Test
    void parenthesizedUnionWithFollowingAxis() throws XMLDBException {
        // //(north | near-south)/preceding-sibling::comment() should work
        final ResourceSet result = execute(
                """
                let $doc :=
                  <far-north>
                    <!-- 1 -->
                    <north mark='1'>
                      <!-- 2 -->
                      <near-north>
                        <!-- 3 -->
                        <center mark='0'/>
                        <!-- 4 -->
                        <near-south/>
                      </near-north>
                    </north>
                  </far-north>
                return count($doc//(north | near-south)/preceding-sibling::comment())""");
        assertEquals("3", result.getResource(0).getContent().toString());
    }

    @Test
    void parenthesizedAttributePredicateAfterDescendantStep() throws XMLDBException {
        final ResourceSet result = execute(
                """
                let $d := document {
                  <r><a n="a1"><b n="1"/><b n="2"/><c><b n="3"/><a n="a2"/></c></a></r>
                }
                return string-join($d//a//(@n)[. = "3"] ! string(), ",")""");
        assertEquals("3", result.getResource(0).getContent().toString());
    }

    @Test
    void absoluteParenthesizedAttributeStep() throws XMLDBException {
        final ResourceSet result = execute(
                """
                let $d := document {
                  <r><a n="a1"><b n="1"/><b n="2"/><c><b n="3"/><a n="a2"/></c></a></r>
                }
                return string-join($d/r ! (//(@n)) ! string(), ",")""");
        assertEquals("a1,1,2,3,a2", result.getResource(0).getContent().toString());
    }

    @Test
    void absoluteParenthesizedAttributePredicate() throws XMLDBException {
        final ResourceSet result = execute(
                """
                let $d := document {
                  <r><a n="a1"><b n="1"/><b n="2"/><c><b n="3"/><a n="a2"/></c></a></r>
                }
                return string-join($d/r ! (//(@n)[. = "3"]) ! string(), ",")""");
        assertEquals("3", result.getResource(0).getContent().toString());
    }

    @Test
    void absoluteParenthesizedUnionFollowedByPath() throws XMLDBException {
        final ResourceSet result = execute(
                """
                let $d := document {
                  <r><chapter><title>XML</title></chapter><section><title>XML and semantics</title></section></r>
                }
                return count($d/r ! (//(chapter | section)/title))""");
        assertEquals("2", result.getResource(0).getContent().toString());
    }

    @Test
    void absoluteParenthesizedUnionWithNestedDescendantPath() throws XMLDBException {
        final ResourceSet result = execute(
                """
                let $d := document {
                  <r><employee><location>Denver</location></employee>
                    <employee><location>Denver</location></employee>
                    <employee><location>Denver</location></employee>
                    <employee><location>Boston</location></employee></r>
                }
                return count($d/r ! (//(employee[location = "Denver"] union //employee[last()])/./location))""");
        assertEquals("4", result.getResource(0).getContent().toString());
    }

    @Test
    void absoluteParenthesizedExceptWithNestedDescendantPath() throws XMLDBException {
        final ResourceSet result = execute(
                """
                let $d := document {
                  <r><employee><location>Denver</location></employee>
                    <employee><location>Denver</location></employee>
                    <employee><location>Denver</location></employee>
                    <employee><location>Boston</location></employee></r>
                }
                return count($d/r ! (//(employee[location = "Denver"] except //employee[last()])/./location))""");
        assertEquals("3", result.getResource(0).getContent().toString());
    }

    @Test
    void absoluteParenthesizedMixedUnionWithAttributeOnRight() throws XMLDBException {
        final ResourceSet result = execute(
                """
                let $d := document {
                  <r><a n="a1"><b n="1"/><b n="2"/><c><b n="3"/><a n="a2"/></c></a></r>
                }
                return string-join(sort($d/r ! (//(b | @n)) ! (name() || "=" || string())), ",")""");
        assertEquals("b=,b=,b=,n=1,n=2,n=3,n=a1,n=a2", result.getResource(0).getContent().toString());
    }

    @Test
    void absoluteParenthesizedMixedSequenceWithAttributeOnRight() throws XMLDBException {
        final ResourceSet result = execute(
                """
                let $d := document {
                  <r><a n="a1"><b n="1"/><b n="2"/><c><b n="3"/><a n="a2"/></c></a></r>
                }
                return string-join(sort($d/r ! (//(b, @n)) ! (name() || "=" || string())), ",")""");
        assertEquals("b=,b=,b=,n=1,n=2,n=3,n=a1,n=a2", result.getResource(0).getContent().toString());
    }

    @Test
    void absoluteParenthesizedElementUnionKeepsFollowingAttributePath() throws XMLDBException {
        final ResourceSet result = execute(
                """
                let $d := document {
                  <r><b n="1"/><c><b n="2"/><b n="3"/></c></r>
                }
                return string-join(sort($d/r ! (//(b | c)/@n) ! string()), ",")""");
        assertEquals("1,2,3", result.getResource(0).getContent().toString());
    }

    @Test
    void absoluteFilteredMixedUnionPreservesAttributeAxis() throws XMLDBException {
        final ResourceSet result = execute(
                """
                let $d := document {
                  <r><a n="a1"><b n="1"/><b n="2"/><c><b n="3"/><a n="a2"/></c></a></r>
                }
                return string-join(sort($d//(b | @n)[1] ! (name() || "=" || string())), ",")""");
        assertEquals("b=,n=1,n=2,n=3,n=a1,n=a2", result.getResource(0).getContent().toString());
    }

    @Test
    void absoluteFilteredMixedUnionInMapPreservesAttributeAxis() throws XMLDBException {
        final ResourceSet result = execute(
                """
                let $d := document {
                  <r><a n="a1"><b n="1"/><b n="2"/><c><b n="3"/><a n="a2"/></c></a></r>
                }
                return string-join(sort($d/r ! (//(b | @n)[1]) ! (name() || "=" || string())), ",")""");
        assertEquals("b=,n=1,n=2,n=3,n=a1,n=a2", result.getResource(0).getContent().toString());
    }

    @Test
    void storedDocumentParenthesizedAttributesPreserveValues() throws XMLDBException {
        final ResourceSet result = execute(
                """
                let $uri := xmldb:store(
                  "/db",
                  "descendant-or-self-attributes.xml",
                  <r><a n="a1"><b n="1"/><b n="2"/><c><b n="3"/><a n="a2"/></c></a></r>
                )
                return string-join(doc($uri)//(@n) ! string(), ",")""");
        assertEquals("a1,1,2,3,a2", result.getResource(0).getContent().toString());
    }

    @Test
    void absoluteDescendantPathForVariableReference() throws XMLDBException {
        final ResourceSet result = execute(
                """
                let $d := document { <r><a/></r> }
                let $v := $d/r
                return $v ! (//$v) ! name()""");
        assertEquals("r", result.getResource(0).getContent().toString());
    }
}
