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
package org.exist.xslt;

import net.sf.saxon.Configuration;
import net.sf.saxon.expr.XPathContext;
import net.sf.saxon.lib.CollectionFinder;
import net.sf.saxon.lib.OutputURIResolver;
import net.sf.saxon.lib.ResourceCollection;
import net.sf.saxon.lib.ResourceRequest;
import net.sf.saxon.lib.ResourceResolver;
import net.sf.saxon.lib.StandardOutputResolver;
import net.sf.saxon.lib.StandardUnparsedTextResolver;
import net.sf.saxon.lib.UnparsedTextURIResolver;
import net.sf.saxon.trans.XPathException;
import org.exist.EXistException;
import org.exist.security.ExternalAccess;
import org.exist.security.PermissionDeniedException;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;

import org.jspecify.annotations.Nullable;
import javax.xml.transform.Result;
import javax.xml.transform.Source;
import javax.xml.transform.TransformerException;
import javax.xml.transform.URIResolver;
import java.io.Reader;
import java.net.URI;
import java.net.URISyntaxException;

/**
 * Makes a Saxon {@link Configuration} ask {@link ExternalAccess} before a stylesheet writes a
 * result document, or reads a stylesheet module, a document, a collection or a text, outside the
 * database.
 *
 * Saxon would otherwise open any URI a stylesheet names, with the rights of the operating system
 * user the database runs as. The user who is asked for is the current subject of the broker of
 * the calling thread at the time the stylesheet reaches out: a compiled stylesheet may be cached
 * and run by somebody else than the user who compiled it.
 */
public final class SaxonExternalAccess {

    private SaxonExternalAccess() {
    }

    /**
     * Install the checks on a Saxon configuration.
     *
     * @param configuration the Saxon configuration
     * @param pool the database
     */
    public static void install(final Configuration configuration, final BrokerPool pool) {
        install(configuration, pool, null);
    }

    /**
     * Install the checks on a Saxon configuration.
     *
     * @param configuration the Saxon configuration
     * @param pool the database
     * @param trusted a resolver whose answers are not checked, because an administrator set up
     *     what it resolves to, such as the system catalog; or null
     */
    public static void install(final Configuration configuration, final BrokerPool pool, @Nullable final ResourceResolver trusted) {
        configuration.setOutputURIResolver(new CheckedOutputURIResolver(pool, StandardOutputResolver.getInstance()));
        configuration.setUnparsedTextURIResolver(new CheckedUnparsedTextURIResolver(pool, new StandardUnparsedTextResolver()));
        configuration.setCollectionFinder(new CheckedCollectionFinder(pool, configuration.getCollectionFinder()));
        configuration.setResourceResolver(new CheckedResourceResolver(pool, trusted));
    }

    /**
     * A resolver to put last in a chain of resolvers: it never resolves anything, but fails if
     * the current user may not access what the others left to the XSLT processor to fetch.
     *
     * @param pool the database
     *
     * @return the resolver
     */
    public static URIResolver lastResolver(final BrokerPool pool) {
        return (href, base) -> {
            checkUnresolved(pool, absolute(href, base));
            return null;
        };
    }

    /**
     * The absolute URI of a reference, as far as it can be told.
     */
    private static @Nullable URI absolute(@Nullable final String href, @Nullable final String base) throws XPathException {
        try {
            final URI hrefUri = new URI(href == null ? "" : href);
            if (hrefUri.getScheme() != null || base == null || base.isEmpty()) {
                return hrefUri;
            }
            final URI baseUri = new URI(base);
            if (baseUri.isOpaque()) {
                // xmldb:exist:///db/…: where the base is, the reference is
                return ExternalAccess.classify(baseUri) == ExternalAccess.Location.DATABASE ? null : baseUri;
            }
            return baseUri.resolve(hrefUri);
        } catch (final URISyntaxException e) {
            throw new XPathException("Invalid URI: " + e.getMessage());
        }
    }

    /**
     * Check a URI nobody resolved, before the XSLT processor fetches it itself.
     *
     * @param uri the absolute URI, or null if it is known to be in the database
     */
    private static void checkUnresolved(final BrokerPool pool, @Nullable final URI uri) throws XPathException {
        if (uri == null) {
            return;
        }
        if (uri.getScheme() == null) {
            // not a file: a URI without a scheme is a resource of the database, and was not found there
            throw new XPathException("Resource not found in the database: " + uri);
        }
        if (ExternalAccess.classify(uri) != ExternalAccess.Location.DATABASE) {
            check(pool, uri, ExternalAccess.Mode.READ);
        }
    }

    private static void check(final BrokerPool pool, final URI uri, final ExternalAccess.Mode mode) throws XPathException {
        try (final DBBroker broker = pool.getBroker()) {
            ExternalAccess.check(broker, uri, mode);
        } catch (final PermissionDeniedException | EXistException e) {
            throw new XPathException(e.getMessage());
        }
    }

    /**
     * xsl:result-document.
     */
    private static final class CheckedOutputURIResolver implements OutputURIResolver {
        private final BrokerPool pool;
        private final OutputURIResolver resolver;

        private CheckedOutputURIResolver(final BrokerPool pool, final OutputURIResolver resolver) {
            this.pool = pool;
            this.resolver = resolver;
        }

        @Override
        public OutputURIResolver newInstance() {
            return new CheckedOutputURIResolver(pool, resolver.newInstance());
        }

        @Override
        public Result resolve(final String href, final String base) throws TransformerException {
            final URI uri;
            try {
                final URI hrefUri = new URI(href);
                uri = base == null || base.isEmpty() ? hrefUri : new URI(base).resolve(hrefUri);
            } catch (final URISyntaxException e) {
                throw new XPathException("Invalid URI of a result document: " + e.getMessage());
            }

            if (ExternalAccess.classify(uri) == ExternalAccess.Location.DATABASE) {
                // a URI without a scheme is not a file, and Saxon cannot write to the database
                throw new XPathException("A result document cannot be written to the database: " + uri);
            }
            check(pool, uri, ExternalAccess.Mode.WRITE);

            return resolver.resolve(uri.toString(), null);
        }

        @Override
        public void close(final Result result) throws TransformerException {
            resolver.close(result);
        }
    }

    /**
     * unparsed-text(), unparsed-text-lines() and unparsed-text-available() in a stylesheet.
     */
    private static final class CheckedUnparsedTextURIResolver implements UnparsedTextURIResolver {
        private final BrokerPool pool;
        private final UnparsedTextURIResolver resolver;

        private CheckedUnparsedTextURIResolver(final BrokerPool pool, final UnparsedTextURIResolver resolver) {
            this.pool = pool;
            this.resolver = resolver;
        }

        @Override
        public Reader resolve(final URI absoluteUri, final String encoding, final Configuration configuration) throws XPathException {
            if (ExternalAccess.classify(absoluteUri) != ExternalAccess.Location.DATABASE) {
                check(pool, absoluteUri, ExternalAccess.Mode.READ);
            }
            return resolver.resolve(absoluteUri, encoding, configuration);
        }
    }

    /**
     * xsl:import, xsl:include, document() and doc(): whatever the resolvers of the stylesheet
     * did not resolve.
     */
    private static final class CheckedResourceResolver implements ResourceResolver {
        private final BrokerPool pool;
        private final @Nullable ResourceResolver trusted;

        private CheckedResourceResolver(final BrokerPool pool, @Nullable final ResourceResolver trusted) {
            this.pool = pool;
            this.trusted = trusted;
        }

        @Override
        public Source resolve(final ResourceRequest request) throws XPathException {
            if (trusted != null) {
                final Source source = trusted.resolve(request);
                if (source != null) {
                    return source;
                }
            }

            if (request.uri != null) {
                try {
                    checkUnresolved(pool, new URI(request.uri));
                } catch (final URISyntaxException e) {
                    throw new XPathException("Invalid URI: " + e.getMessage());
                }
            } else {
                checkUnresolved(pool, absolute(request.relativeUri, request.baseUri));
            }

            // leave it to Saxon to fetch
            return null;
        }
    }

    /**
     * collection() and uri-collection() in a stylesheet: Saxon reads directories and archives.
     */
    private static final class CheckedCollectionFinder implements CollectionFinder {
        private final BrokerPool pool;
        private final CollectionFinder finder;

        private CheckedCollectionFinder(final BrokerPool pool, final CollectionFinder finder) {
            this.pool = pool;
            this.finder = finder;
        }

        @Override
        public ResourceCollection findCollection(final XPathContext context, @Nullable final String collectionUri) throws XPathException {
            if (collectionUri != null) {
                try {
                    checkUnresolved(pool, new URI(collectionUri));
                } catch (final URISyntaxException e) {
                    throw new XPathException("Invalid collection URI: " + e.getMessage());
                }
            }
            return finder.findCollection(context, collectionUri);
        }
    }
}
