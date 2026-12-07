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
package org.exist.indexing.range;

import org.exist.dom.persistent.AttrImpl;
import org.exist.dom.persistent.AbstractCharacterData;
import org.exist.dom.QName;
import org.exist.storage.NodePath;

import java.util.*;

public class ComplexTextCollector implements TextCollector {

    private NodePath parentPath;
    private ComplexRangeIndexConfigElement config;
    private List<Field> fields = new LinkedList<>();
    // several fields may match one element, or elements inside one another
    private final List<Open> open = new ArrayList<>();
    private int length = 0;

    public ComplexTextCollector(ComplexRangeIndexConfigElement configuration, NodePath parentPath) {
        this.config = configuration;
        this.parentPath = new NodePath(parentPath, false);
    }

    @Override
    public void startElement(QName qname, NodePath path) {
        for (final RangeIndexConfigField fieldConf : config.getFields(parentPath, path)) {
            final Field field = new Field(fieldConf.getName(), false, fieldConf.whitespaceTreatment(), fieldConf.isCaseSensitive());
            fields.add(field);
            open.add(new Open(fieldConf, field, path.length()));
        }
    }

    @Override
    public void endElement(QName qname, NodePath path) {
        /* A field ends with its own element, not with an element inside it, which its path also matches
           (GitHub #1353): compare the depth in the document. */
        open.removeIf(field -> field.depth() == path.length());
    }

    @Override
    public void attribute(AttrImpl attribute, NodePath path) {
        for (final RangeIndexConfigField fieldConf : config.getFields(parentPath, path)) {
            final Field field = new Field(fieldConf.getName(), true, fieldConf.whitespaceTreatment(), fieldConf.isCaseSensitive());
            field.append(attribute.getValue());
            fields.addFirst(field);
        }
    }

    @Override
    public void characters(AbstractCharacterData text, NodePath path) {
        for (final Open field : open) {
            // not nested: the text of the field's own element only, also where its path matches an element inside it
            if (field.config().includeNested() || path.length() == field.depth()) {
                field.field().append(text.getXMLString());
                length += text.getXMLString().length();
            }
        }
    }

    @Override
    public boolean hasFields() {
        return true;
    }

    @Override
    public int length() {
        return length;
    }

    public List<Field> getFields() {
        return fields;
    }

    public ComplexRangeIndexConfigElement getConfig() {
        return config;
    }

    /** A field whose element has started and not ended, and the depth of that element. */
    private record Open(RangeIndexConfigField config, Field field, int depth) {
    }
}
