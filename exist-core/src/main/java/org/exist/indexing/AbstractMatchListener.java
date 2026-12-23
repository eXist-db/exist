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
package org.exist.indexing;

import org.exist.dom.persistent.NodeHandle;
import org.exist.dom.QName;
import org.exist.util.serializer.AttrList;
import org.exist.util.serializer.Receiver;
import org.w3c.dom.Document;
import org.xml.sax.SAXException;

import org.jspecify.annotations.Nullable;

/**
 * Utility implementation of interface {@link org.exist.indexing.MatchListener} which forwards all
 * events to a second receiver. Subclass this class and overwrite the methods you are interested in.
 * After processing an event, call the corresponding super method to forward it to the next receiver
 * in the chain.
 */
public class AbstractMatchListener implements MatchListener {

    protected Receiver nextListener;
    protected NodeHandle currentNode = null;

    @Override
    public void setNextInChain(Receiver next) {
        this.nextListener = next;
    }

    @Override
    public Receiver getNextInChain() {
        return nextListener;
    }

    @Override
    public Receiver getLastInChain() {
        Receiver last = this;
        Receiver next = getNextInChain();
        while (next != null) {
            last = next;
            next = ((MatchListener)next).getNextInChain();
        }
        return last;
    }

    @Override
    public void setCurrentNode(final NodeHandle node) {
        this.currentNode = node;
        if (nextListener != null) {
            getNextInChain().setCurrentNode(node);
        }
    }

    protected NodeHandle getCurrentNode() {
        return currentNode;
    }

    @Override
    public Document getDocument() {
        //TODO return currentNode.getDocument() ?
        return null;
    }

    @Override
    public void startDocument() throws SAXException {
        if (nextListener != null) {nextListener.startDocument();}
    }

    @Override
    public void endDocument() throws SAXException {
        if (nextListener != null) {nextListener.endDocument();}
    }

    @Override
    public void declaration(@Nullable final String version, @Nullable final String encoding, @Nullable final String standalone) throws SAXException {
        if (nextListener != null) {
            nextListener.declaration(version, encoding, standalone);
        }
    }

    @Override
    public void startPrefixMapping(String prefix, String namespaceURI) throws SAXException {
        if (nextListener != null) {nextListener.startPrefixMapping(prefix, namespaceURI);}
    }

    @Override
    public void endPrefixMapping(String prefix) throws SAXException {
        if (nextListener != null) {nextListener.endPrefixMapping(prefix);}
    }

    @Override
    public void startElement(QName qname, AttrList attribs) throws SAXException {
        if (nextListener != null) {nextListener.startElement(qname, attribs);}
    }

    @Override
    public void endElement(QName qname) throws SAXException {
        if (nextListener != null) {nextListener.endElement(qname);}
    }

    @Override
    public void characters(CharSequence seq) throws SAXException {
        if (nextListener != null) {nextListener.characters(seq);}
    }

    @Override
    public void attribute(QName qname, String value) throws SAXException {
        if (nextListener != null) {nextListener.attribute(qname, value);}
    }

    @Override
    public void comment(char[] ch, int start, int length) throws SAXException {
        if (nextListener != null) {nextListener.comment(ch, start, length);}
    }

    @Override
    public void cdataSection(char[] ch, int start, int len) throws SAXException {
        if (nextListener != null) {nextListener.cdataSection(ch, start, len);}
    }

    @Override
    public void processingInstruction(String target, String data) throws SAXException {
        if (nextListener != null) {nextListener.processingInstruction(target, data);}
    }

    @Override
    public void documentType(String name, String publicId, String systemId) throws SAXException {
        if (nextListener != null) {nextListener.documentType(name, publicId, systemId);}
    }

    @Override
    public void documentType(final String name, final String publicId, final String systemId, final String internalSubset) throws SAXException {
        if (nextListener != null) {nextListener.documentType(name, publicId, systemId, internalSubset);}
    }

    @Override
    public void highlightText(CharSequence seq) throws SAXException {
        if (nextListener != null) {
            //Nothing to do
        }
    }
}
