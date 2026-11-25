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

import org.exist.xquery.IndexKeyTyping.Kind;
import org.exist.xquery.value.Type;
import org.junit.jupiter.api.Named;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import java.util.Arrays;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;

/**
 * The rule by which a typed index may answer a comparison: it compares the stored text as the type the comparison
 * compares it as.
 */
public class IndexKeyTypingTest {

    @ParameterizedTest(name = "{0}: {1} on {2} index, keys {3}")
    @MethodSource("cases")
    void answers(final String rule, final Kind kind, final int indexType, final int[] keyTypes, final boolean expected) {
        assertEquals(expected, IndexKeyTyping.answers(kind, indexType, keyTypes));
    }

    private static Stream<Arguments> cases() {
        return Stream.of(
                answered("index without type converts no key", Kind.VALUE, Type.ITEM, Type.DATE_TIME),
                answered("index without type converts no key", Kind.GENERAL, Type.ITEM, Type.INTEGER),
                answered("index without type converts no key", Kind.TRUNCATION, Type.ITEM),
                answered("value comparison compares text as string", Kind.VALUE, Type.STRING, Type.STRING),
                answered("value comparison compares text as string", Kind.VALUE, Type.STRING, Type.UNTYPED_ATOMIC),
                answered("value comparison compares text as string", Kind.VALUE, Type.STRING, Type.ANY_URI),
                answered("value comparison compares text as string", Kind.VALUE, Type.STRING, Type.NORMALIZED_STRING),
                answered("value comparison compares text as string (no key, nothing to find)", Kind.VALUE, Type.STRING),
                declined("value comparison with typed key is a type error", Kind.VALUE, Type.DATE_TIME, Type.DATE_TIME),
                declined("value comparison with typed key is a type error", Kind.VALUE, Type.INTEGER, Type.INTEGER),
                declined("value comparison with typed key is a type error", Kind.VALUE, Type.DOUBLE, Type.DOUBLE),
                declined("value comparison with typed key is a type error", Kind.VALUE, Type.STRING, Type.INTEGER),
                declined("value comparison with typed key is a type error", Kind.VALUE, Type.STRING, Type.DATE_TIME),
                declined("value comparison with string key on typed index compares strings", Kind.VALUE, Type.DATE_TIME, Type.STRING),
                declined("value comparison with string key on typed index compares strings", Kind.VALUE, Type.INTEGER, Type.STRING),
                declined("value comparison with string key on typed index compares strings", Kind.VALUE, Type.INTEGER, Type.UNTYPED_ATOMIC),
                declined("value comparison takes one item", Kind.VALUE, Type.STRING, Type.STRING, Type.STRING),
                declined("value comparison takes one item", Kind.VALUE, Type.STRING, Type.STRING, Type.UNTYPED_ATOMIC),
                answered("general comparison with key of the index type", Kind.GENERAL, Type.STRING, Type.STRING),
                answered("general comparison with key of the index type", Kind.GENERAL, Type.STRING, Type.UNTYPED_ATOMIC),
                answered("general comparison with key of the index type", Kind.GENERAL, Type.DATE_TIME, Type.DATE_TIME),
                answered("general comparison with key of the index type", Kind.GENERAL, Type.DATE, Type.DATE),
                answered("general comparison with key of the index type", Kind.GENERAL, Type.TIME, Type.TIME),
                answered("general comparison with key of the index type", Kind.GENERAL, Type.BOOLEAN, Type.BOOLEAN),
                answered("general comparison with key of the index type (a subtype of the index type)", Kind.GENERAL, Type.DATE_TIME, Type.DATE_TIME_STAMP),
                answered("general comparison with key of the index type (a general comparison takes a sequence)", Kind.GENERAL, Type.STRING, Type.STRING, Type.STRING),
                declined("general comparison with string key on typed index compares strings", Kind.GENERAL, Type.DATE_TIME, Type.STRING),
                declined("general comparison with string key on typed index compares strings", Kind.GENERAL, Type.INTEGER, Type.STRING),
                declined("general comparison with string key on typed index compares strings", Kind.GENERAL, Type.DATE, Type.UNTYPED_ATOMIC),
                declined("general comparison with string key on typed index compares strings", Kind.GENERAL, Type.DOUBLE, Type.ANY_URI),
                declined("general comparison with typed key of another type", Kind.GENERAL, Type.DATE_TIME, Type.DATE),
                declined("general comparison with typed key of another type", Kind.GENERAL, Type.DATE, Type.DATE_TIME),
                declined("general comparison with typed key of another type", Kind.GENERAL, Type.STRING, Type.DATE_TIME),
                declined("general comparison with typed key of another type", Kind.GENERAL, Type.STRING, Type.INTEGER),
                declined("general comparison with typed key of another type", Kind.GENERAL, Type.BOOLEAN, Type.INTEGER),
                answered("general comparison with numeric key needs an index it promotes to", Kind.GENERAL, Type.INTEGER, Type.INTEGER),
                answered("general comparison with numeric key needs an index it promotes to (a derived integer type)", Kind.GENERAL, Type.INTEGER, Type.INT),
                answered("general comparison with numeric key needs an index it promotes to", Kind.GENERAL, Type.DECIMAL, Type.INTEGER),
                answered("general comparison with numeric key needs an index it promotes to", Kind.GENERAL, Type.DOUBLE, Type.INTEGER),
                answered("general comparison with numeric key needs an index it promotes to", Kind.GENERAL, Type.DOUBLE, Type.DECIMAL),
                answered("general comparison with numeric key needs an index it promotes to", Kind.GENERAL, Type.DOUBLE, Type.FLOAT),
                answered("general comparison with numeric key needs an index it promotes to", Kind.GENERAL, Type.DOUBLE, Type.DOUBLE),
                declined("general comparison with numeric key needs an index it promotes to (2.5 would be cut to 2)", Kind.GENERAL, Type.INTEGER, Type.DECIMAL),
                declined("general comparison with numeric key needs an index it promotes to", Kind.GENERAL, Type.INTEGER, Type.DOUBLE),
                declined("general comparison with numeric key needs an index it promotes to", Kind.GENERAL, Type.DECIMAL, Type.DOUBLE),
                declined("general comparison with numeric key needs an index it promotes to (the double would be rounded)", Kind.GENERAL, Type.FLOAT, Type.DOUBLE),
                answered("general comparison with several keys needs every key to agree", Kind.GENERAL, Type.DOUBLE, Type.INTEGER, Type.DOUBLE),
                declined("general comparison with several keys needs every key to agree", Kind.GENERAL, Type.INTEGER, Type.INTEGER, Type.DOUBLE),
                declined("general comparison with several keys needs every key to agree", Kind.GENERAL, Type.STRING, Type.STRING, Type.INTEGER),
                answered("truncation compares text as string", Kind.TRUNCATION, Type.STRING, Type.STRING),
                answered("truncation compares text as string", Kind.TRUNCATION, Type.NORMALIZED_STRING, Type.STRING),
                declined("truncation compares text as string", Kind.TRUNCATION, Type.DATE_TIME, Type.STRING),
                declined("truncation compares text as string", Kind.TRUNCATION, Type.INTEGER, Type.STRING)
        );
    }

    private static Arguments answered(final String rule, final Kind kind, final int indexType, final int... keyTypes) {
        return arguments(rule, kind, indexType, keyTypes, true);
    }

    private static Arguments declined(final String rule, final Kind kind, final int indexType, final int... keyTypes) {
        return arguments(rule, kind, indexType, keyTypes, false);
    }

    private static Arguments arguments(final String rule, final Kind kind, final int indexType, final int[] keyTypes,
            final boolean expected) {
        final String keys = Arrays.stream(keyTypes).mapToObj(Type::getTypeName).collect(Collectors.joining(", ", "(", ")"));
        return Arguments.of(rule, kind, Named.of(Type.getTypeName(indexType), indexType), Named.of(keys, keyTypes), expected);
    }
}
