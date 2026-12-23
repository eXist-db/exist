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
package org.exist.xquery.functions.xmldb;

import java.util.Optional;
import java.util.StringTokenizer;

import org.jspecify.annotations.Nullable;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.dom.persistent.NodeProxy;
import org.exist.xmldb.CollectionCloseUtil;
import org.exist.xmldb.LocalCollection;
import org.exist.xmldb.txn.bridge.InTxnLocalCollection;
import org.exist.xquery.BasicFunction;
import org.exist.xquery.Expression;
import org.exist.xquery.FunctionSignature;
import org.exist.xquery.XPathException;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.modules.ModuleUtils;
import org.exist.xquery.value.AnyURIValue;
import org.exist.xquery.value.Item;
import org.exist.xquery.value.NodeValue;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.Type;
import org.xmldb.api.base.Collection;
import org.xmldb.api.base.ErrorCodes;
import org.xmldb.api.base.XMLDBException;
import org.xmldb.api.modules.CollectionManagementService;

import static org.exist.xquery.XPathException.execAndAddErrorIfMissing;

/**
 * @author Luigi P. Bai, finder@users.sf.net, 2004
 * @author gev
 * @author delirium
 */
public abstract class XMLDBAbstractCollectionManipulator extends BasicFunction {

    private static final Logger LOGGER = LogManager.getLogger(XMLDBAbstractCollectionManipulator.class);

    private final boolean errorIfAbsent;

    private final int paramNumber = 0;  //collecton will be passed as parameter number 0 by default

    public XMLDBAbstractCollectionManipulator(final XQueryContext context, final FunctionSignature signature) {
        this(context, signature, true);
    }

    public XMLDBAbstractCollectionManipulator(final XQueryContext context, final FunctionSignature signature, final boolean errorIfAbsent) {
        super(context, signature);
        this.errorIfAbsent = errorIfAbsent;
    }

    public static LocalCollection getLocalCollection(final Expression callingExpression, final XQueryContext context, final String name) throws XMLDBException {
        try {
            return new InTxnLocalCollection(context.getSubject(), context.getBroker().getBrokerPool(), null, execAndAddErrorIfMissing(callingExpression, () -> new AnyURIValue(name).toXmldbURI()));
        } catch (final XPathException e) {
            throw new XMLDBException(ErrorCodes.INVALID_URI, e);
        }
    }

    public static Collection getCollection(final Expression callingExpression, final XQueryContext context, final String collectionUri, final Optional<String> username, final Optional<String> password) throws XMLDBException, XPathException {
        final Collection collection;
        if (!collectionUri.startsWith("xmldb:")) {
            // Must be a LOCAL collection
            collection = getLocalCollection(callingExpression, context, collectionUri);

        } else if (collectionUri.startsWith("xmldb:exist:///")) {
            // Must be a LOCAL collection
            collection = getLocalCollection(callingExpression, context, collectionUri.replaceFirst("xmldb:exist://", ""));

        } else if (collectionUri.startsWith("xmldb:exist://embedded-eXist-server")) {
            // Must be a LOCAL collection
            collection = getLocalCollection(callingExpression, context, collectionUri.replaceFirst("xmldb:exist://embedded-eXist-server", ""));

        } else if (collectionUri.startsWith("xmldb:exist://localhost")) {
            // Must be a LOCAL collection
            collection = getLocalCollection(callingExpression, context, collectionUri.replaceFirst("xmldb:exist://localhost", ""));

        } else if (collectionUri.startsWith("xmldb:exist://127.0.0.1")) {
            // Must be a LOCAL collection
            collection = getLocalCollection(callingExpression, context, collectionUri.replaceFirst("xmldb:exist://127.0.0.1", ""));

        } else {
            // the database API connects to another server
            ModuleUtils.checkNetworkAccess(callingExpression, context);
            // Right now, the collection is retrieved as GUEST. Need to figure out how to
            // get user information into the URL?
            if (username.isPresent() && password.isPresent()) {
                collection = org.xmldb.api.DatabaseManager.getCollection(collectionUri, username.get(), password.get());
            } else {
                collection = org.xmldb.api.DatabaseManager.getCollection(collectionUri);
            }
        }
        return collection;
    }

    @Override
    public Sequence eval(final Sequence[] args, final Sequence contextSequence)
            throws XPathException {

        if (0 == args.length) {
            throw new XPathException(this, "Expected a collection as the argument " + (paramNumber + 1) + ".");
        }

        final boolean collectionNeedsClose = false;

        Collection collection = null;
        final Item item = args[paramNumber].itemAt(0);
        if (Type.subTypeOf(item.getType(), Type.NODE)) {
            final NodeValue node = (NodeValue) item;
            if (LOGGER.isDebugEnabled()) {
                LOGGER.debug("Found node");
            }
            if (node.getImplementationType() == NodeValue.PERSISTENT_NODE) {
                final org.exist.collections.Collection internalCol = ((NodeProxy) node).getOwnerDocument().getCollection();
                if (LOGGER.isDebugEnabled()) {
                    LOGGER.debug("Found node");
                }
                try {
                    //TODO: use xmldbURI
                    collection = getLocalCollection(this, context, internalCol.getURI().toString());
                    if (LOGGER.isDebugEnabled()) {
                        LOGGER.debug("Loaded collection {}", collection.getName());
                    }
                } catch (final XMLDBException e) {
                    throw new XPathException(this, "Failed to access collection: " + internalCol.getURI(), e);
                }
            } else {
                return Sequence.EMPTY_SEQUENCE;
            }
        }

        if (collection == null) {
            //Otherwise, just extract the name as a string:
            final String collectionURI = args[paramNumber].getStringValue();
            if (collectionURI != null) {
                try {
                    collection = getCollection(this, context, collectionURI, Optional.empty(), Optional.empty());
                } catch (final XMLDBException xe) {
                    if (errorIfAbsent) {
                        throw new XPathException(this, "Could not locate collection: " + collectionURI, xe);
                    }
                    collection = null;
                }
            }
            if (collection == null && errorIfAbsent) {
                throw new XPathException(this, "Unable to find collection: " + collectionURI);
            }
        }

        Sequence s = Sequence.EMPTY_SEQUENCE;
        try {
            s = evalWithCollection(collection, args, contextSequence);
        } finally {
            if (collectionNeedsClose && collection != null) {
                try {
                    collection.close();
                } catch (final Exception e) {
                    throw new XPathException(this, "Unable to close collection", e);
                }
            }
        }
        return s;
    }

    abstract protected Sequence evalWithCollection(final Collection c, final Sequence[] args, final Sequence contextSequence) throws XPathException;

    static public final Collection createCollection(final Collection parentColl, final String name) throws XMLDBException {
        final Collection child = parentColl.getChildCollection(name);
        if (child == null) {
            final CollectionManagementService mgtService = parentColl.getService(CollectionManagementService.class);
            return mgtService.createCollection(name);
        }
        return child;
    }

    protected final Collection createCollectionPath(final Collection parentColl, final String relPath) throws XMLDBException, XPathException {
        Collection current = parentColl;
        final StringTokenizer tok = new StringTokenizer(execAndAddErrorIfMissing(this, () -> new AnyURIValue(relPath).toXmldbURI().toString()), "/");
        try {
            while (tok.hasMoreTokens()) {
                final String token = tok.nextToken();
                final Collection next = createCollection(current, token);
                // createCollection() always returns a distinct child collection, so `current`
                // is only ever `parentColl` on the first iteration -- every collection created
                // in a later iteration is an intermediate step this method owns and must close
                // once we've walked past it; the last one becomes the return value instead.
                closeIfOwn(parentColl, current);
                current = next;
            }
            return current;
        } catch (final XMLDBException e) {
            // createCollection() failed for a later segment -- `current` (the last
            // successfully created/looked-up intermediate) would otherwise never be closed.
            closeIfOwn(parentColl, current);
            throw e;
        }
    }

    /**
     * Closes {@code candidate} unless it is {@code borrowed} -- a collection passed in by,
     * and owned by, the caller -- or {@code null}. Used by subclasses and this class's own
     * path-walking helpers to release intermediate collections they created themselves
     * without ever closing a collection they don't own. A close failure is logged rather
     * than thrown, since it's cleanup of an already-superseded or already-returned
     * collection, not a reason to fail whatever operation produced it.
     */
    protected static void closeIfOwn(final Collection borrowed, @Nullable final Collection candidate) {
        CollectionCloseUtil.closeIfOwn(borrowed, candidate,
                e -> LOGGER.warn("Unable to close collection: {}", e.getMessage(), e));
    }

}
