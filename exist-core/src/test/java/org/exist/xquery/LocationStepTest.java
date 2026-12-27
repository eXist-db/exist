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

import org.exist.collections.Collection;
import org.exist.dom.persistent.ContextItem;
import org.exist.dom.persistent.DocumentImpl;
import org.exist.dom.persistent.ElementImpl;
import org.exist.dom.persistent.NewArrayNodeSet;
import org.exist.dom.persistent.NodeProxy;
import org.exist.numbering.DLN;
import org.exist.numbering.NodeId;
import org.exist.xquery.util.ExpressionDumper;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.Type;
import org.junit.jupiter.api.Test;
import org.w3c.dom.Node;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;

import static org.easymock.EasyMock.*;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LocationStepTest {

    @Test
    void insertPredicateNoPrevious() {
        final XQueryContext mockContext = mock(XQueryContext.class);
        expect(mockContext.nextExpressionId()).andReturn(Expression.EXPRESSION_ID_INVALID);

        final Predicate mockPredicate1 = mock(Predicate.class);
        final Predicate mockPredicate2 = mock(Predicate.class);
        final Predicate mockPredicate3 = mock(Predicate.class);
        final Predicate mockNotPreviousPredicate = mock(Predicate.class);

        mockPredicate1.dump(anyObject(ExpressionDumper.class));
        mockPredicate2.dump(anyObject(ExpressionDumper.class));
        mockNotPreviousPredicate.dump(anyObject(ExpressionDumper.class));

        replay(mockContext, mockPredicate1, mockPredicate2, mockPredicate3, mockNotPreviousPredicate);

        final LocationStep locationStep = new LocationStep(mockContext, Constants.UNKNOWN_AXIS);

        locationStep.addPredicate(mockPredicate1);
        locationStep.addPredicate(mockPredicate2);

        locationStep.insertPredicate(mockNotPreviousPredicate, mockPredicate3);
        assertArrayEquals(new Predicate[]{ mockPredicate1, mockPredicate2}, locationStep.getPredicates());

        verify(mockContext, mockPredicate1, mockPredicate2, mockPredicate3, mockNotPreviousPredicate);
    }

    @Test
    void insertPredicateInMiddleOddFirst() {
        final XQueryContext mockContext = mock(XQueryContext.class);
        expect(mockContext.nextExpressionId()).andReturn(Expression.EXPRESSION_ID_INVALID);

        final Predicate mockPredicate1 = mock(Predicate.class);
        final Predicate mockPredicate2 = mock(Predicate.class);
        final Predicate mockPredicate3 = mock(Predicate.class);

        replay(mockContext, mockPredicate1, mockPredicate2, mockPredicate3);

        final LocationStep locationStep = new LocationStep(mockContext, Constants.UNKNOWN_AXIS);

        locationStep.addPredicate(mockPredicate1);
        locationStep.addPredicate(mockPredicate2);

        locationStep.insertPredicate(mockPredicate1, mockPredicate3);
        assertArrayEquals(new Predicate[]{ mockPredicate1, mockPredicate3, mockPredicate2}, locationStep.getPredicates());

        verify(mockContext, mockPredicate1, mockPredicate2, mockPredicate3);
    }

    @Test
    void insertPredicateInMiddleOddSecond() {
        final XQueryContext mockContext = mock(XQueryContext.class);
        expect(mockContext.nextExpressionId()).andReturn(Expression.EXPRESSION_ID_INVALID);

        final Predicate mockPredicate1 = mock(Predicate.class);
        final Predicate mockPredicate2 = mock(Predicate.class);
        final Predicate mockPredicate3 = mock(Predicate.class);

        replay(mockContext, mockPredicate1, mockPredicate2, mockPredicate3);

        final LocationStep locationStep = new LocationStep(mockContext, Constants.UNKNOWN_AXIS);

        locationStep.addPredicate(mockPredicate1);
        locationStep.addPredicate(mockPredicate2);

        locationStep.insertPredicate(mockPredicate2, mockPredicate3);
        assertArrayEquals(new Predicate[]{ mockPredicate1, mockPredicate2, mockPredicate3}, locationStep.getPredicates());

        verify(mockContext, mockPredicate1, mockPredicate2, mockPredicate3);
    }

    @Test
    void insertPredicateInMiddleEvenFirst() {
        final XQueryContext mockContext = mock(XQueryContext.class);
        expect(mockContext.nextExpressionId()).andReturn(Expression.EXPRESSION_ID_INVALID);

        final Predicate mockPredicate1 = mock(Predicate.class);
        final Predicate mockPredicate2 = mock(Predicate.class);
        final Predicate mockPredicate3 = mock(Predicate.class);
        final Predicate mockPredicate4 = mock(Predicate.class);

        replay(mockContext, mockPredicate1, mockPredicate2, mockPredicate3, mockPredicate4);

        final LocationStep locationStep = new LocationStep(mockContext, Constants.UNKNOWN_AXIS);

        locationStep.addPredicate(mockPredicate1);
        locationStep.addPredicate(mockPredicate2);
        locationStep.addPredicate(mockPredicate3);

        locationStep.insertPredicate(mockPredicate1, mockPredicate4);
        assertArrayEquals(new Predicate[]{ mockPredicate1, mockPredicate4, mockPredicate2, mockPredicate3}, locationStep.getPredicates());

        verify(mockContext, mockPredicate1, mockPredicate2, mockPredicate3, mockPredicate4);
    }

    @Test
    void insertPredicateInMiddleEvenSecond() {
        final XQueryContext mockContext = mock(XQueryContext.class);
        expect(mockContext.nextExpressionId()).andReturn(Expression.EXPRESSION_ID_INVALID);

        final Predicate mockPredicate1 = mock(Predicate.class);
        final Predicate mockPredicate2 = mock(Predicate.class);
        final Predicate mockPredicate3 = mock(Predicate.class);
        final Predicate mockPredicate4 = mock(Predicate.class);

        replay(mockContext, mockPredicate1, mockPredicate2, mockPredicate3, mockPredicate4);

        final LocationStep locationStep = new LocationStep(mockContext, Constants.UNKNOWN_AXIS);

        locationStep.addPredicate(mockPredicate1);
        locationStep.addPredicate(mockPredicate2);
        locationStep.addPredicate(mockPredicate3);

        locationStep.insertPredicate(mockPredicate2, mockPredicate4);
        assertArrayEquals(new Predicate[]{ mockPredicate1, mockPredicate2, mockPredicate4, mockPredicate3}, locationStep.getPredicates());

        verify(mockContext, mockPredicate1, mockPredicate2, mockPredicate3, mockPredicate4);
    }

    @Test
    void insertPredicateInMiddleEvenThird() {
        final XQueryContext mockContext = mock(XQueryContext.class);
        expect(mockContext.nextExpressionId()).andReturn(Expression.EXPRESSION_ID_INVALID);

        final Predicate mockPredicate1 = mock(Predicate.class);
        final Predicate mockPredicate2 = mock(Predicate.class);
        final Predicate mockPredicate3 = mock(Predicate.class);
        final Predicate mockPredicate4 = mock(Predicate.class);

        replay(mockContext, mockPredicate1, mockPredicate2, mockPredicate3, mockPredicate4);

        final LocationStep locationStep = new LocationStep(mockContext, Constants.UNKNOWN_AXIS);

        locationStep.addPredicate(mockPredicate1);
        locationStep.addPredicate(mockPredicate2);
        locationStep.addPredicate(mockPredicate3);

        locationStep.insertPredicate(mockPredicate3, mockPredicate4);
        assertArrayEquals(new Predicate[]{ mockPredicate1, mockPredicate2, mockPredicate3, mockPredicate4}, locationStep.getPredicates());

        verify(mockContext, mockPredicate1, mockPredicate2, mockPredicate3, mockPredicate4);
    }

    @Test
    void wildcardAncestorComparisonsGrowNearLinearly() throws XPathException {
        final long small = countAncestorComparisons(250);
        final long large = countAncestorComparisons(1_000);

        assertTrue(large < small * 8,
                "4x the context nodes took " + small + " -> " + large + " node id comparisons");
    }

    @Test
    void wildcardAncestorOrSelfMergesSharedAncestorsPerDocument() throws XPathException {
        assertEquals(List.of(
                        "1:1=3", "1:1.1=2", "1:1.1.1=1", "1:1.2=1", "1:1.2.1=1",
                        "2:1=3", "2:1.1=2", "2:1.1.1=1", "2:1.2=1", "2:1.2.1=1"),
                contextNodeCountsOfAncestorsOrSelf(1));
    }

    @Test
    void wildcardAncestorOrSelfTracksNoContextWithoutContextId() throws XPathException {
        assertEquals(List.of(
                        "1:1=0", "1:1.1=0", "1:1.1.1=0", "1:1.2=0", "1:1.2.1=0",
                        "2:1=0", "2:1.1=0", "2:1.1.1=0", "2:1.2=0", "2:1.2.1=0"),
                contextNodeCountsOfAncestorsOrSelf(Expression.NO_CONTEXT_ID));
    }

    private static List<String> contextNodeCountsOfAncestorsOrSelf(final int contextId) throws XPathException {
        final DocumentImpl first = document(1);
        final DocumentImpl second = document(2);
        final NewArrayNodeSet contextNodes = new NewArrayNodeSet();
        for (final DocumentImpl doc : new DocumentImpl[] { second, first }) {
            for (final String id : new String[] { "1.2.1", "1.1", "1.1.1" }) {
                final NodeProxy node = new NodeProxy(null, doc, new DLN(id));
                node.setNodeType(Node.ELEMENT_NODE);
                contextNodes.add(node);
            }
        }

        final List<String> counts = new ArrayList<>();
        for (final NodeProxy node : ancestors(Constants.ANCESTOR_SELF_AXIS, contextNodes, contextId).toNodeSet()) {
            int contextNodeCount = 0;
            for (ContextItem item = node.getContext(); item != null; item = item.getNextDirect()) {
                contextNodeCount++;
            }
            counts.add(node.getOwnerDocument().getDocId() + ":" + node.getNodeId() + "=" + contextNodeCount);
        }
        return counts;
    }

    private static long countAncestorComparisons(final int sections) throws XPathException {
        final AtomicLong comparisons = new AtomicLong();
        final DocumentImpl doc = document(1);
        final NewArrayNodeSet contextNodes = new NewArrayNodeSet();
        for (int i = 1; i <= sections; i++) {
            contextNodes.add(new NodeProxy(null, doc, new CountingNodeId(new DLN("1." + i + ".1"), comparisons)));
        }
        contextNodes.getLength();
        comparisons.set(0);

        assertEquals(sections + 1,
                ancestors(Constants.ANCESTOR_AXIS, contextNodes, Expression.NO_CONTEXT_ID).getItemCount());
        return comparisons.get();
    }

    private static Sequence ancestors(final int axis, final NewArrayNodeSet contextNodes, final int contextId)
            throws XPathException {
        final XQueryContext mockContext = createNiceMock(XQueryContext.class);
        replay(mockContext);
        final LocationStep step = new LocationStep(mockContext, axis, new TypeTest(Type.ELEMENT));
        step.setContextId(contextId);
        return step.getAncestors(mockContext, contextNodes);
    }

    private static DocumentImpl document(final int docId) {
        final Collection collection = createNiceMock(Collection.class);
        final DocumentImpl doc = createNiceMock(DocumentImpl.class);
        expect(doc.getDocId()).andStubReturn(docId);
        expect(doc.getCollection()).andStubReturn(collection);
        final ElementImpl element = createNiceMock(ElementImpl.class);
        expect(element.getNodeType()).andStubReturn(Node.ELEMENT_NODE);
        expect(doc.getNode(anyObject(NodeProxy.class))).andStubReturn(element);
        replay(collection, element, doc);
        return doc;
    }

    private static final class CountingNodeId extends DLN {
        private final AtomicLong comparisons;

        private CountingNodeId(final DLN id, final AtomicLong comparisons) {
            super(id);
            this.comparisons = comparisons;
        }

        @Override
        public NodeId getParentId() {
            final NodeId parent = super.getParentId();
            if (parent == null || parent == NodeId.DOCUMENT_NODE) {
                return parent;
            }
            return new CountingNodeId((DLN) parent, comparisons);
        }

        @Override
        public int compareTo(final NodeId other) {
            comparisons.incrementAndGet();
            return super.compareTo(other);
        }
    }
}
