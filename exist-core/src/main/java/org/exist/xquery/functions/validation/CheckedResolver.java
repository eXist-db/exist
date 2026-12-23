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
package org.exist.xquery.functions.validation;

import org.exist.util.XMLReaderObjectFactory;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.xerces.xni.XMLResourceIdentifier;
import org.apache.xerces.xni.XNIException;
import org.apache.xerces.xni.parser.XMLEntityResolver;
import org.apache.xerces.xni.parser.XMLInputSource;
import org.apache.xerces.impl.dtd.XMLDTDDescription;
import org.apache.xerces.util.XMLEntityDescriptionImpl;
import org.exist.resolver.XercesXmlResolverAdapter;
import org.exist.security.ExternalAccess;
import org.exist.security.PermissionDeniedException;
import org.exist.security.Subject;
import org.exist.storage.DBBroker;
import org.w3c.dom.ls.LSInput;
import org.w3c.dom.ls.LSResourceResolver;
import org.xmlresolver.CatalogManager;
import org.xmlresolver.Resolver;
import org.xmlresolver.ResolverFeature;

import org.jspecify.annotations.Nullable;
import java.io.IOException;
import java.net.URI;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Supplier;

/**
 * Decides what a parser or a schema processor may fetch while it validates: an external entity,
 * a DTD, a schema or anything else a document or a grammar points to.
 *
 * A document is supplied by the caller, so what it points to is fetched on behalf of the caller:
 * {@link ExternalAccess} is asked before anything outside the database is read. What the system
 * catalog maps is served without asking, as an administrator configured it. What a catalog of the
 * caller maps is served if the caller may read where it maps to. A system id that no catalog maps is
 * checked in either case, even if the catalog maps the same resource under another key, such as its
 * namespace: the parser may still fetch the system id.
 *
 * Set on every parser and schema processor of the validation functions, with or without a catalog:
 * without a resolver the parser fetches whatever it is pointed to.
 *
 * The functions which follow the parser features of conf.xml also refuse external entities here, whoever asks,
 * see {@link #refused}. The parser cannot do that: with a feature off it skips the entities of that kind
 * without asking a resolver, so it would not say that a part of the document is missing, and it would skip what
 * the DTDs of the distribution consist of, such as the named entities of XHTML.
 */
final class CheckedResolver implements XMLEntityResolver, LSResourceResolver {

    private static final Logger LOG = LogManager.getLogger(CheckedResolver.class);

    private final Subject subject;
    private final ExternalAccess.NetworkAccessGroup networkAccessGroup;
    private final @Nullable XMLEntityResolver entityResolver;
    private final @Nullable LSResourceResolver resourceResolver;
    private final @Nullable CatalogManager catalog;
    private final boolean trusted;
    private final boolean generalEntities;
    private final boolean parameterEntities;
    private final @Nullable Resolver systemResolver;

    /**
     * @param broker the broker of the query, its current user is the one who validates
     * @param delegate a catalog, a search of the database, or null
     * @param trusted true if the delegate is the system catalog
     */
    CheckedResolver(final DBBroker broker, @Nullable final LSResourceResolver delegate, final boolean trusted) {
        this(broker, delegate, trusted, true, true);
    }

    /**
     * @param broker the broker of the query, its current user is the one who validates
     * @param delegate a catalog, a search of the database, or null
     * @param trusted true if the delegate is the system catalog
     * @param generalEntities false to refuse external general entities
     * @param parameterEntities false to refuse external parameter entities, except for those the system
     *     catalog maps and those in the database
     */
    CheckedResolver(final DBBroker broker, @Nullable final LSResourceResolver delegate, final boolean trusted,
            final boolean generalEntities, final boolean parameterEntities) {
        this.generalEntities = generalEntities;
        this.parameterEntities = parameterEntities;
        this.systemResolver = (Resolver) broker.getConfiguration().getProperty(XMLReaderObjectFactory.CATALOG_RESOLVER);
        this.subject = broker.getCurrentSubject();
        this.networkAccessGroup = ExternalAccess.NetworkAccessGroup.from(broker.getConfiguration());
        this.trusted = trusted;
        this.resourceResolver = XercesXmlResolverAdapter.asLSResourceResolver(delegate);
        if (delegate instanceof Resolver resolver) {
            this.entityResolver = new XercesXmlResolverAdapter(resolver);
            this.catalog = resolver.getConfiguration().getFeature(ResolverFeature.CATALOG_MANAGER);
        } else {
            this.entityResolver = delegate instanceof XMLEntityResolver xmlEntityResolver ? xmlEntityResolver : null;
            this.catalog = null;
        }
    }

    /**
     * @return true if there is a catalog or a search of the database to resolve with
     */
    boolean hasDelegate() {
        return resourceResolver != null;
    }

    @Override
    public @Nullable XMLInputSource resolveEntity(final XMLResourceIdentifier identifier) throws XNIException, IOException {
        final String name = switch (identifier) {
            case XMLEntityDescriptionImpl entity -> entity.getEntityName();
            case XMLDTDDescription dtd -> dtd.getRootName();
            default -> null;
        };
        final boolean entity = identifier instanceof XMLEntityDescriptionImpl;
        final boolean parameterEntity = entity && name != null && name.startsWith("%");
        final boolean disabled = entity && !(parameterEntity ? parameterEntities : generalEntities);
        if (disabled && parameterEntity && systemCatalogMaps(name, identifier.getPublicId(), identifier.getExpandedSystemId())) {
            final XMLInputSource found = new XercesXmlResolverAdapter(systemResolver).resolveEntity(identifier);
            if (found != null) {
                return found;
            }
        }

        if (catalog == null && entityResolver != null) {
            // a search of the database: what it finds is in the database
            final XMLInputSource found = entityResolver.resolveEntity(identifier);
            if (found != null) {
                if (disabled && !parameterEntity) {
                    throw refused(name);
                }
                return found;
            }
        }

        authorize(name, identifier.getPublicId(), identifier.getExpandedSystemId(), identifier.getNamespace());
        // after the check: who may not read it is told so, as for anything else
        if (disabled && !(parameterEntity && isInDatabase(name, identifier.getPublicId(), identifier.getExpandedSystemId()))) {
            throw refused(name);
        }

        // null: the parser fetches it, as it may
        final XMLInputSource mapped = catalog != null ? entityResolver.resolveEntity(identifier) : null;
        if (mapped == null) {
            checkFallback(identifier.getExpandedSystemId());
        }
        return mapped;
    }

    @Override
    public @Nullable LSInput resolveResource(final String type, @Nullable final String namespaceURI, @Nullable final String publicId,
            @Nullable final String systemId, @Nullable final String baseURI) {
        if (catalog == null && resourceResolver != null) {
            final LSInput found = resourceResolver.resolveResource(type, namespaceURI, publicId, systemId, baseURI);
            if (found != null) {
                return found;
            }
        }

        authorize(null, publicId, absolute(systemId, baseURI), namespaceURI);

        final LSInput mapped = catalog != null ? resourceResolver.resolveResource(type, namespaceURI, publicId, systemId, baseURI) : null;
        if (mapped == null) {
            checkFallback(absolute(systemId, baseURI));
        }
        return mapped;
    }

    /**
     * Ends the validation at an external entity whose kind is disabled. Leaving it out instead would call a
     * document valid which was not read as a whole. The setting is for the log only.
     */
    private static XNIException refused(@Nullable final String name) {
        LOG.warn("External entity '{}' is not allowed: the parser features in conf.xml disable external entities of its kind", name);
        return new XNIException("External entity '" + name + "' is not allowed");
    }

    /**
     * @return true if whatever the entity is read from is in the database: where the catalog maps it to, and
     *     its system id unless the catalog replaces it
     */
    private boolean isInDatabase(@Nullable final String name, @Nullable final String publicId, @Nullable final String systemId) {
        for (final URI target : lookup(catalog, name, publicId, systemId, null)) {
            if (ExternalAccess.classify(target) != ExternalAccess.Location.DATABASE) {
                return false;
            }
        }
        return replacesSystemId(publicId, systemId)
                || (systemId != null && ExternalAccess.classify(systemId) == ExternalAccess.Location.DATABASE);
    }

    private boolean systemCatalogMaps(@Nullable final String name, @Nullable final String publicId, @Nullable final String systemId) {
        return systemResolver != null && !lookup(systemResolver.getConfiguration().getFeature(ResolverFeature.CATALOG_MANAGER),
                name, publicId, systemId, null).isEmpty();
    }

    private static @Nullable String absolute(@Nullable final String systemId, @Nullable final String baseURI) {
        if (systemId == null || baseURI == null) {
            return systemId;
        }
        try {
            return URI.create(baseURI).resolve(systemId).toString();
        } catch (final IllegalArgumentException e) {
            return systemId;
        }
    }

    /**
     * Checks where the catalog maps to, unless it is the system catalog, and the system id itself unless the
     * catalog maps it: a mapping under another key, such as the namespace, does not stop the system id from
     * being fetched.
     *
     * @throws XNIException if the user may not read what is about to be fetched: it ends the validation
     */
    private void authorize(@Nullable final String name, @Nullable final String publicId, @Nullable final String systemId,
            @Nullable final String namespace) throws XNIException {
        try {
            if (!trusted) {
                for (final URI target : lookup(catalog, name, publicId, systemId, namespace)) {
                    check(target.toString());
                }
            }
            if (!replacesSystemId(publicId, systemId)) {
                check(systemId);
            }
        } catch (final PermissionDeniedException e) {
            throw new XNIException(e.getMessage(), e);
        }
    }

    /**
     * Checks the system id when the catalog did not deliver: it may map to a file which does not exist, and then
     * the parser fetches the system id after all.
     */
    private void checkFallback(@Nullable final String systemId) throws XNIException {
        try {
            check(systemId);
        } catch (final PermissionDeniedException e) {
            throw new XNIException(e.getMessage(), e);
        }
    }

    private void check(@Nullable final String location) throws PermissionDeniedException {
        if (location != null) {
            ExternalAccess.check(subject, networkAccessGroup, location, ExternalAccess.Mode.READ);
        }
    }

    /**
     * @return true if the catalog maps the system id, or the public id that goes with it, so the system id
     *     itself is not fetched
     */
    private boolean replacesSystemId(@Nullable final String publicId, @Nullable final String systemId) {
        if (catalog == null || systemId == null) {
            return false;
        }
        final CatalogManager manager = catalog;
        final List<URI> mapped = new ArrayList<>();
        add(mapped, () -> manager.lookupSystem(systemId));
        add(mapped, () -> manager.lookupURI(systemId));
        if (publicId != null) {
            add(mapped, () -> manager.lookupPublic(systemId, publicId));
        }
        return !mapped.isEmpty();
    }

    /**
     * Where the catalog maps to, without fetching it. All the ways the catalog can be asked are
     * tried, as which of them the resolver uses depends on what is resolved.
     */
    private static List<URI> lookup(@Nullable final CatalogManager manager, @Nullable final String name,
            @Nullable final String publicId, @Nullable final String systemId, @Nullable final String namespace) {
        final List<URI> mapped = new ArrayList<>();
        if (manager == null) {
            return mapped;
        }
        if (systemId != null) {
            add(mapped, () -> manager.lookupSystem(systemId));
            add(mapped, () -> manager.lookupURI(systemId));
        }
        if (publicId != null) {
            add(mapped, () -> manager.lookupPublic(systemId, publicId));
        }
        if (namespace != null) {
            add(mapped, () -> manager.lookupURI(namespace));
            add(mapped, () -> manager.lookupNamespaceURI(namespace, null, null));
        }
        if (name != null) {
            add(mapped, () -> manager.lookupEntity(name, systemId, publicId));
            add(mapped, () -> manager.lookupDoctype(name, systemId, publicId));
        }
        return mapped;
    }

    private static void add(final List<URI> mapped, final Supplier<URI> lookup) {
        try {
            final URI target = lookup.get();
            if (target != null) {
                mapped.add(target);
            }
        } catch (final RuntimeException e) {
            // not mapped
        }
    }
}
