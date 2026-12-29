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
package org.exist.xquery.functions.system;

import org.exist.collections.Collection;
import org.exist.collections.CollectionConfigurationException;
import org.exist.dom.QName;
import org.exist.dom.memtree.MemTreeBuilder;
import org.exist.indexing.IndexConfigurationProblem;
import org.exist.security.Permission;
import org.exist.security.PermissionDeniedException;
import org.exist.storage.IndexSpec;
import org.exist.storage.lock.Lock.LockMode;
import org.exist.storage.serializers.Serializer;
import org.exist.xmldb.XmldbURI;
import org.exist.xquery.BasicFunction;
import org.exist.xquery.Cardinality;
import org.exist.xquery.ErrorCodes;
import org.exist.xquery.FunctionSignature;
import org.exist.xquery.XPathException;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.value.FunctionParameterSequenceType;
import org.exist.xquery.value.FunctionReturnSequenceType;
import org.exist.xquery.value.Item;
import org.exist.xquery.value.NodeValue;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.Type;
import org.xml.sax.SAXException;
import org.xml.sax.helpers.AttributesImpl;

import org.jspecify.annotations.Nullable;
import java.util.List;
import java.util.Locale;

/**
 * Reports what the indexes of a collection do not do as its configuration says.
 */
public class GetIndexProblems extends BasicFunction {

    public static final FunctionSignature signature = new FunctionSignature(
            new QName("get-index-problems", SystemModule.NAMESPACE_URI, SystemModule.PREFIX),
            "Returns the problems that the indexes found in a collection configuration: a definition that does not apply, "
                    + "or one that repeats another. Given the path of a collection, the configuration in effect there, which "
                    + "needs read access to the collection. Given a collection configuration element, that configuration, "
                    + "which is not stored; only a DBA may do that, as reading it creates instances of the classes it names.",
            new org.exist.xquery.value.SequenceType[]{
                    new FunctionParameterSequenceType("target", Type.ITEM, Cardinality.EXACTLY_ONE,
                            "the path of a collection, or a collection configuration element")
            },
            new FunctionReturnSequenceType(Type.ELEMENT, Cardinality.EXACTLY_ONE,
                    "a problems element with one problem element for each problem"));

    public GetIndexProblems(final XQueryContext context) {
        super(context, signature);
    }

    @Override
    public Sequence eval(final Sequence[] args, final Sequence contextSequence) throws XPathException {
        final Item target = args[0].itemAt(0);
        if (Type.subTypeOf(target.getType(), Type.NODE)) {
            return report(null, ofConfiguration((NodeValue) target));
        }
        final String path = target.getStringValue();
        return report(path, ofCollection(path));
    }

    private List<IndexConfigurationProblem> ofCollection(final String path) throws XPathException {
        try (final Collection collection = context.getBroker().openCollection(XmldbURI.create(path), LockMode.READ_LOCK)) {
            if (collection == null) {
                throw new XPathException(this, ErrorCodes.FODC0002, "No such collection: " + path);
            }
            if (!collection.getPermissionsNoLock().validate(context.getSubject(), Permission.READ)) {
                throw new PermissionDeniedException("Read access to " + path + " is required");
            }
            return problems(collection.getIndexConfiguration(context.getBroker()));
        } catch (final PermissionDeniedException | IllegalArgumentException e) {
            // the second for a path that is no URI
            throw new XPathException(this, ErrorCodes.FODC0002, e.getMessage());
        }
    }

    private List<IndexConfigurationProblem> ofConfiguration(final NodeValue configuration) throws XPathException {
        if (!context.getSubject().hasDbaRole()) {
            throw new XPathException(this, "Only a DBA can check a configuration that is not stored");
        }
        final Serializer serializer = context.getBroker().borrowSerializer();
        try {
            return problems(context.getBroker().getBrokerPool().getConfigurationManager()
                    .parseConfiguration(context.getBroker(), serializer.serialize(configuration)).getIndexConfiguration());
        } catch (final SAXException | CollectionConfigurationException e) {
            throw new XPathException(this, "Not a collection configuration: " + e.getMessage());
        } finally {
            context.getBroker().returnSerializer(serializer);
        }
    }

    private static List<IndexConfigurationProblem> problems(@Nullable final IndexSpec spec) {
        return spec == null ? List.of() : spec.getConfigurationProblems();
    }

    private Sequence report(@Nullable final String collection, final List<IndexConfigurationProblem> problems) {
        context.pushDocumentContext();
        try {
            final MemTreeBuilder builder = context.getDocumentBuilder();
            final AttributesImpl attributes = new AttributesImpl();
            if (collection != null) {
                attributes.addAttribute("", "collection", "collection", "CDATA", collection);
            }
            final int root = builder.startElement("", "problems", "problems", attributes);
            for (final IndexConfigurationProblem problem : problems) {
                final AttributesImpl kind = new AttributesImpl();
                kind.addAttribute("", "severity", "severity", "CDATA", problem.severity().name().toLowerCase(Locale.ROOT));
                kind.addAttribute("", "index", "index", "CDATA", problem.index());
                builder.startElement("", "problem", "problem", kind);
                text(builder, "definition", problem.definition());
                if (problem.conflictsWith() != null) {
                    text(builder, "conflicts-with", problem.conflictsWith());
                }
                text(builder, "effect", problem.effect());
                builder.endElement();
            }
            builder.endElement();
            return builder.getDocument().getNode(root);
        } finally {
            context.popDocumentContext();
        }
    }

    private static void text(final MemTreeBuilder builder, final String elementName, final String content) {
        builder.startElement("", elementName, elementName, null);
        builder.characters(content);
        builder.endElement();
    }
}
