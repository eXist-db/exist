/*
 * Copyright (C) 2014, Evolved Binary Ltd
 *
 * This file was originally ported from FusionDB to eXist-db by
 * Evolved Binary, for the benefit of the eXist-db Open Source community.
 * Only the ported code as it appears in this file, at the time that
 * it was contributed to eXist-db, was re-licensed under The GNU
 * Lesser General Public License v2.1 only for use in eXist-db.
 *
 * This license grant applies only to a snapshot of the code as it
 * appeared when ported, it does not offer or infer any rights to either
 * updates of this source code or access to the original source code.
 *
 * The GNU Lesser General Public License v2.1 only license follows.
 *
 * ---------------------------------------------------------------------
 *
 * Copyright (C) 2014, Evolved Binary Ltd
 *
 * This library is free software; you can redistribute it and/or
 * modify it under the terms of the GNU Lesser General Public
 * License as published by the Free Software Foundation; version 2.1.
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
package org.exist.resolver;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.xerces.impl.dtd.XMLDTDDescription;
import org.apache.xerces.impl.xs.XSDDescription;
import org.apache.xerces.util.SAXInputSource;
import org.apache.xerces.util.XMLEntityDescriptionImpl;
import org.apache.xerces.xni.QName;
import org.apache.xerces.xni.XMLResourceIdentifier;
import org.apache.xerces.xni.XNIException;
import org.apache.xerces.xni.grammars.XMLSchemaDescription;
import org.apache.xerces.xni.parser.XMLEntityResolver;
import org.apache.xerces.xni.parser.XMLInputSource;
import org.exist.util.XMLReaderObjectFactory;
import org.w3c.dom.ls.LSResourceResolver;
import org.xml.sax.*;
import org.xmlresolver.Resolver;

import org.jspecify.annotations.Nullable;
import java.io.IOException;
import java.io.StringReader;

/**
 * Adapts an {@link org.xmlresolver.Resolver} for use
 * with Xerces SAX Parser by implementing {@link org.apache.xerces.xni.parser.XMLEntityResolver}.
 *
 * @author <a href="mailto:adam@evolvedbinary.com">Adam Retter</a>
 */
public class XercesXmlResolverAdapter implements XMLEntityResolver {
    private static final Logger LOG = LogManager.getLogger(XercesXmlResolverAdapter.class);

    private final Resolver resolver;

    /**
     * When true, an external DTD subset that the catalog cannot resolve is only fetched if it lives
     * in the database; anything else is treated as an empty subset. The system id of an untrusted
     * document must not make the server open arbitrary files or network connections (see #2476).
     */
    private volatile boolean restrictExternalSubset = false;

    public XercesXmlResolverAdapter(final Resolver resolver) {
        this.resolver = resolver;
    }

    @Override
    public XMLInputSource resolveEntity(final XMLResourceIdentifier xmlResourceIdentifier) throws XNIException, IOException {

        try {
            // get the name
            final String name;
            switch (xmlResourceIdentifier) {
                case XSDDescription xsdDescription -> {
                    final QName triggeringComponent = xsdDescription.getTriggeringComponent();
                    name = triggeringComponent != null ? triggeringComponent.localpart : null;
                }
                case XMLSchemaDescription xmlSchemaDescription -> {
                    final QName triggeringComponent = xmlSchemaDescription.getTriggeringComponent();
                    name = triggeringComponent != null ? triggeringComponent.localpart : null;
                }
                case XMLEntityDescriptionImpl xmlEntityDescription -> name = xmlEntityDescription.getEntityName();
                case XMLDTDDescription xmldtdDescription -> name = xmldtdDescription.getRootName();
                case null, default -> name = null;
            }

            // get the systemId
            final String systemId;
            if (xmlResourceIdentifier.getExpandedSystemId() !=  null) {
                systemId = xmlResourceIdentifier.getExpandedSystemId();
            } else {
                systemId = xmlResourceIdentifier.getNamespace();
            }

//            System.out.println(String.format("xri=(name=%s publicId=%s baseSystemId=%s systemId=%s)", name, xmlResourceIdentifier.getPublicId(), xmlResourceIdentifier.getBaseSystemId(), systemId));

            // resolve the entity via an org.xmlresolver.Resolver
            final InputSource src = resolver.resolveEntity(name, xmlResourceIdentifier.getPublicId(), xmlResourceIdentifier.getBaseSystemId(), systemId);
            if (src == null) {
                if (restrictExternalSubset && xmlResourceIdentifier instanceof XMLDTDDescription && !isDatabaseUri(systemId)) {
                    LOG.debug("External DTD subset '{}' is not in the catalog, treating it as empty", systemId);
                    return new XMLInputSource(xmlResourceIdentifier.getPublicId(), systemId,
                            xmlResourceIdentifier.getBaseSystemId(), new StringReader(""), null);
                }
                return null;
            }

            return new SAXInputSource(src);

        } catch (final SAXException e) {
            throw new XNIException(e);
        }
    }

    private static boolean isDatabaseUri(@Nullable final String systemId) {
        return systemId != null && systemId.startsWith("xmldb:");
    }

    /**
     * Restricts, or not, where an external DTD subset that the catalog cannot resolve may be loaded
     * from. See {@link #restrictExternalSubset}.
     *
     * @param restrict true to only load such a subset from the database
     */
    public void setRestrictExternalSubset(final boolean restrict) {
        this.restrictExternalSubset = restrict;
    }

    /**
     * Get the adapter that is set as the entity resolver of the {@code xmlReader}.
     *
     * @param xmlReader the Xerces XML Reader
     *
     * @return the adapter, or null if the reader has no entity resolver or a different one
     */
    @Nullable
    public static XercesXmlResolverAdapter getFrom(final XMLReader xmlReader) {
        try {
            final Object current = xmlReader.getProperty(XMLReaderObjectFactory.APACHE_PROPERTIES_INTERNAL_ENTITYRESOLVER);
            return current instanceof XercesXmlResolverAdapter adapter ? adapter : null;
        } catch (final SAXNotRecognizedException | SAXNotSupportedException e) {
            return null;
        }
    }

    /**
     * Wraps the {@code resolver} in a XercesXMLResolverAdapter
     * and then sets it as the property {@code http://apache.org/xml/properties/internal/entity-resolver}
     * on the {@code xmlReader}.
     *
     * @param xmlReader the Xerces XML Reader
     * @param resolver the resolver, or null to unset the property
     *
     * @throws SAXNotSupportedException if the property is not supported by the XMLReader
     * @throws SAXNotRecognizedException if the property is not recognised by the XMLReader
     */
    public static void setXmlReaderEntityResolver(final XMLReader xmlReader, @Nullable final Resolver resolver) throws SAXNotSupportedException, SAXNotRecognizedException {
        final XMLEntityResolver xmlEntityResolver = resolver != null ? new XercesXmlResolverAdapter(resolver) : null;
        setXmlReaderEntityResolver(xmlReader, xmlEntityResolver);
    }

    /**
     * Sets the {@code xmlEntityResolver} as the property {@code http://apache.org/xml/properties/internal/entity-resolver}
     * on the {@code xmlReader}.
     *
     * @param xmlReader the Xerces XML Reader
     * @param xmlEntityResolver the resolver, or null to unset the resolver
     *
     * @throws SAXNotSupportedException if the property is not supported by the XMLReader
     * @throws SAXNotRecognizedException if the property is not recognised by the XMLReader
     */
    public static void setXmlReaderEntityResolver(final XMLReader xmlReader, @Nullable final XMLEntityResolver xmlEntityResolver) throws SAXNotSupportedException, SAXNotRecognizedException {
        xmlReader.setProperty(XMLReaderObjectFactory.APACHE_PROPERTIES_INTERNAL_ENTITYRESOLVER, xmlEntityResolver);
    }

    /**
     * As the other overloads, but accepting whichever concrete resolver type {@code
     * Shared#resolveCatalogArgument} returns -- either an {@link org.xmlresolver.Resolver}
     * (wrapped via this adapter) or a {@link org.exist.validation.resolver.SearchResourceResolver}
     * (which already implements Xerces' {@link XMLEntityResolver} directly, so no wrapping is
     * needed).
     *
     * @param xmlReader the Xerces XML Reader
     * @param resolver the resolver, or null to unset the property
     *
     * @throws SAXNotSupportedException if the property is not supported by the XMLReader
     * @throws SAXNotRecognizedException if the property is not recognised by the XMLReader
     */
    public static void setXmlReaderEntityResolver(final XMLReader xmlReader, final org.w3c.dom.ls.@Nullable LSResourceResolver resolver) throws SAXNotSupportedException, SAXNotRecognizedException {
        switch (resolver) {
            case null -> setXmlReaderEntityResolver(xmlReader, (XMLEntityResolver) null);
            case Resolver xmlResolver -> setXmlReaderEntityResolver(xmlReader, xmlResolver);
            case XMLEntityResolver xmlEntityResolver -> setXmlReaderEntityResolver(xmlReader, xmlEntityResolver);
            default -> throw new SAXNotSupportedException("Unsupported LSResourceResolver implementation: " + resolver.getClass().getName());
        }
    }

    /**
     * Get the underlying resolver.
     *
     * @return the underlying resolver.
     */
    public Resolver getResolver() {
        return resolver;
    }

    /**
     * Wraps {@code resolver} as an {@link LSResourceResolver}, falling back to {@code namespaceURI}
     * as the system id whenever the caller doesn't supply one -- the same fallback {@link
     * #resolveEntity} already performs for the XNI/SAX pipeline (see its {@code systemId} lookup).
     *
     * <p>This fallback matters because {@link Resolver#resolveResource} requires a non-null system
     * id before it will consult its catalog at all; without it, an OASIS catalog's {@code <uri>}
     * entry keyed purely by namespace (no {@code schemaLocation} hint on the instance) is invisible
     * to the XSD 1.1 dynamic-discovery {@link javax.xml.validation.Validator}, which calls {@link
     * LSResourceResolver#resolveResource} with the root element's namespace but no system id --
     * even though the same catalog entry already works for the default SAX pipeline via {@link
     * #resolveEntity}.</p>
     *
     * @param resolver the resolver to wrap.
     *
     * @return an {@link LSResourceResolver} view of {@code resolver} with the namespace fallback applied.
     */
    public static LSResourceResolver asLSResourceResolver(final Resolver resolver) {
        return (type, namespaceURI, publicId, systemId, baseURI) -> {
            final String effectiveSystemId = systemId != null ? systemId : namespaceURI;
            return resolver.resolveResource(type, namespaceURI, publicId, effectiveSystemId, baseURI);
        };
    }

    /**
     * As {@link #asLSResourceResolver(Resolver)}, but accepting whichever concrete resolver type
     * {@code Shared#resolveCatalogArgument} returns -- the namespace fallback is only applied when
     * {@code resolver} is an {@link Resolver} (the implementation that needs it); any other {@link
     * LSResourceResolver} (e.g. {@link org.exist.validation.resolver.SearchResourceResolver}, which
     * already resolves purely by namespace on its own) is returned unchanged, as is {@code null}.
     *
     * @param resolver the resolver to adapt, or null.
     *
     * @return an {@link LSResourceResolver} with the namespace fallback applied where needed, or
     * {@code null} if {@code resolver} was {@code null}.
     */
    @Nullable
    public static LSResourceResolver asLSResourceResolver(@Nullable final LSResourceResolver resolver) {
        return resolver instanceof Resolver xmlResolver ? asLSResourceResolver(xmlResolver) : resolver;
    }
}
