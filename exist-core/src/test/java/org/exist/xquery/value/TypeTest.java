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
package org.exist.xquery.value;

import org.exist.xquery.XPathException;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

/**
 * Tests for the relations between the types of {@link Type}, and for the types of DOM nodes.
 */
class TypeTest {

    static IntStream types() {
        return IntStream.rangeClosed(1, Type.EMPTY_SEQUENCE);
    }

    /**
     * {@link Type#subTypeOf(int, int)} reads a table, which has to hold what the type hierarchy says.
     */
    @ParameterizedTest
    @MethodSource("types")
    void subTypeOfAgreesWithTheHierarchy(final int subtype) {
        for (final int supertype : types().toArray()) {
            assertEquals(Type.deriveSubTypeOf(subtype, supertype), Type.subTypeOf(subtype, supertype),
                    () -> Type.getTypeName(subtype) + " as a subtype of " + Type.getTypeName(supertype));
        }
    }

    @ParameterizedTest
    @CsvSource({
            "xs:int, xs:int, true",
            "xs:int, xs:decimal, true",
            "xs:decimal, xs:int, false",
            "xs:int, xs:string, false",
            "xs:NCName, xs:string, true",
            "xs:int, item(), true",
            "element(), node(), true",
            "node(), element(), false",
            "map(*), function(*), true",
            // a union type: its members and their subtypes belong to it
            "xs:double, xs:numeric, true",
            "xs:int, xs:numeric, true",
            "xs:string, xs:numeric, false",
            "xs:numeric, xs:anyAtomicType, true",
            "xs:numeric, xs:double, false",
            "xs:string, xs:error, false",
            // no other type but item() and xs:anyType has the empty sequence as a subtype
            "empty-sequence(), item(), true",
            "empty-sequence(), xs:string, false",
            "xs:string, empty-sequence(), false"
    })
    void subTypeOf(final String subtype, final String supertype, final boolean expected) throws XPathException {
        assertEquals(expected, Type.subTypeOf(Type.getType(subtype), Type.getType(supertype)));
    }

    /**
     * {@link Type#subTypeOfUnion(int, int)} answers for union types only.
     */
    @ParameterizedTest
    @CsvSource({
            "xs:numeric, xs:numeric, true",
            "xs:double, xs:numeric, true",
            "xs:int, xs:numeric, true",
            "xs:string, xs:numeric, false",
            "xs:anyAtomicType, xs:numeric, false",
            "empty-sequence(), xs:numeric, false",
            "xs:int, xs:error, false",
            "xs:int, xs:decimal, false"
    })
    void subTypeOfUnion(final String subtype, final String unionType, final boolean expected) throws XPathException {
        assertEquals(expected, Type.subTypeOfUnion(Type.getType(subtype), Type.getType(unionType)));
    }

    @Test
    void subTypeOfRejectsACodeThatIsNoType() {
        assertThrows(IllegalArgumentException.class, () -> Type.subTypeOf(0, Type.STRING));
    }

    @ParameterizedTest
    @CsvSource({
            "xs:int, xs:int, xs:int",
            "xs:int, xs:decimal, xs:decimal",
            "xs:decimal, xs:int, xs:decimal",
            "xs:byte, xs:unsignedByte, xs:integer",
            "xs:string, xs:int, xs:anyAtomicType",
            "element(), text(), node()",
            // a union type is the common super type of itself and its members
            "xs:numeric, xs:double, xs:numeric",
            "xs:int, xs:numeric, xs:numeric",
            "map(*), array(*), function(*)",
            "element(), xs:string, item()",
            "empty-sequence(), xs:string, xs:string",
            "xs:string, empty-sequence(), xs:string"
    })
    void commonSuperType(final String type1, final String type2, final String expected) throws XPathException {
        assertEquals(Type.getType(expected), Type.getCommonSuperType(Type.getType(type1), Type.getType(type2)));
    }

    @ParameterizedTest
    @CsvSource({
            "1, element()", "2, attribute()", "3, text()", "4, cdata-section()", "7, processing-instruction()",
            "8, comment()", "9, document-node()",
            // kinds of DOM node that XQuery does not have
            "5, node()", "6, node()", "10, node()", "11, node()", "12, node()"
    })
    void fromDomNodeType(final short domNodeType, final String expected) throws XPathException {
        assertEquals(Type.getType(expected), Type.fromDomNodeType(domNodeType));
    }

    @Test
    void fromDomNodeTypeRejectsAnUnknownNodeType() {
        assertThrows(IllegalArgumentException.class, () -> Type.fromDomNodeType((short) 13));
    }
}
