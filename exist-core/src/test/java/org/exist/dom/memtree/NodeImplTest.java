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

package org.exist.dom.memtree;

import org.exist.dom.QName;
import org.exist.xquery.NodeTest;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.SequenceIterator;
import org.junit.jupiter.api.Test;

import javax.xml.XMLConstants;

import static org.junit.jupiter.api.Assertions.assertEquals;

class NodeImplTest {

    @Test
    void iterate_loop() {
        final SequenceIterator it = new StubNodeImpl().iterate();
        int count = 0;
        while (it.hasNext()) {
            it.nextItem();
            count++;
        }

        assertEquals(1, count);
    }

    @Test
    void iterate_skip_loop() {
        final SequenceIterator it = new StubNodeImpl().iterate();

        assertEquals(1, it.skippable());

        assertEquals(1, it.skip(10));

        assertEquals(0, it.skippable());

        int count = 0;
        while (it.hasNext()) {
            it.nextItem();
            count++;
        }

        assertEquals(0, count);
    }

    @Test
    void iterate_loop_skip_loop() {
        final SequenceIterator it = new StubNodeImpl().iterate();

        int len = 20;
        int count = 0;
        for (int i = 0; it.hasNext() && i < len; i++) {
            it.nextItem();
            count++;
        }
        assertEquals(1, count);

        assertEquals(0, it.skippable());

        assertEquals(0, it.skip(10));

        assertEquals(0, it.skippable());

        count = 0;
        while (it.hasNext()) {
            it.nextItem();
            count++;
        }

        assertEquals(0, count);
    }

    @Test
    void compareToFollowsDocumentOrder() {
        final MemTreeBuilder builder = new MemTreeBuilder();
        builder.startDocument();
        builder.startElement(new QName("a", XMLConstants.NULL_NS_URI), null);
        builder.namespaceNode("p", "http://p");
        builder.addAttribute(new QName("x", XMLConstants.NULL_NS_URI), "1");
        builder.startElement(new QName("b", XMLConstants.NULL_NS_URI), null);
        builder.addAttribute(new QName("y", XMLConstants.NULL_NS_URI), "2");
        builder.endElement();
        builder.endElement();
        builder.endDocument();
        final DocumentImpl doc = builder.getDocument();

        final NodeImpl a = doc.getNode(1);
        final NodeImpl p = doc.getNamespaceNode(0);
        final NodeImpl x = doc.getAttribute(0);
        final NodeImpl b = doc.getNode(2);
        final NodeImpl y = doc.getAttribute(1);

        final NodeImpl[] documentOrder = {doc, a, p, x, b, y};
        for (int i = 0; i < documentOrder.length; i++) {
            for (int j = 0; j < documentOrder.length; j++) {
                final int expected = Integer.compare(i, j);
                assertEquals(expected, documentOrder[i].compareTo(documentOrder[j]), i + " compared to " + j);
            }
        }
    }

    private static class StubNodeImpl extends NodeImpl<StubNodeImpl> {
        public StubNodeImpl() {
            super(null, null, 1);
        }

        @Override
        public int compareTo(StubNodeImpl o) {
            return 0;
        }

        @Override
        public void selectAttributes(final NodeTest test, final Sequence result) {
        }

        @Override
        public void selectDescendantAttributes(final NodeTest test, final Sequence result) {
        }

        @Override
        public void selectChildren(final NodeTest test, final Sequence result) {
        }
    }
}
