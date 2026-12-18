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
package org.exist.xmlrpc;

import javax.annotation.Nullable;
import com.evolvedbinary.j8fu.lazy.AtomicLazyVal;
import com.evolvedbinary.j8fu.lazy.LazyVal;
import com.evolvedbinary.j8fu.tuple.Tuple2;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.apache.xmlrpc.XmlRpcException;
import org.apache.xmlrpc.XmlRpcRequest;
import org.apache.xmlrpc.common.XmlRpcHttpRequestConfig;
import org.apache.xmlrpc.server.RequestProcessorFactoryFactory;
import org.exist.EXistException;
import org.exist.security.AuthenticationException;
import org.exist.security.SecurityManager;
import org.exist.security.Submission;
import org.exist.security.Subject;
import org.exist.storage.BrokerPool;
import org.exist.util.NamedThreadFactory;
import org.exist.util.io.ContentFilePool;
import org.exist.util.io.TemporaryFileManager;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

/**
 * Factory creates a new handler for each XMLRPC request. For eXist, the handler is implemented
 * by class {@link org.exist.xmlrpc.RpcConnection}. The factory is needed to make sure that each
 * RpcConnection is properly initialized.
 */
public class XmldbRequestProcessorFactory implements RequestProcessorFactoryFactory.RequestProcessorFactory {

    private final static Logger LOG = LogManager.getLogger(XmldbRequestProcessorFactory.class);
    public final static int CHECK_INTERVAL = 2000;

    private final boolean useDefaultUser;
    private final Submission xquerySubmission;
    private final Submission xupdateSubmission;
    private final Submission xslSubmission;
    private final BrokerPool brokerPool;
    private final ContentFilePool contentFilePool;
    protected final QueryResultCache resultSets = new QueryResultCache();

    protected final AtomicLazyVal<ExecutorService> restoreExecutorService;
    protected final Map<UUID, Tuple2<RpcConnection.BufferingRestoreListener, Future<Void>>> restoreTasks = new ConcurrentHashMap<>();

    /**
     * id of the database registered against the BrokerPool
     */
    protected String databaseId = BrokerPool.DEFAULT_INSTANCE_NAME;

    /**
     * A factory which lets those submit a query or an update who may according to the
     * configuration of the database.
     *
     * @param databaseId id of the database registered against the BrokerPool
     * @param useDefaultUser whether a request without credentials is served as guest
     *
     * @throws EXistException if the database is not available
     */
    public XmldbRequestProcessorFactory(final String databaseId, final boolean useDefaultUser) throws EXistException {
        this(databaseId, useDefaultUser, null, null, null);
    }

    /**
     * @param databaseId id of the database registered against the BrokerPool
     * @param useDefaultUser whether a request without credentials is served as guest
     * @param xquerySubmission who may submit an XQuery, or null for what is configured for the database
     * @param xupdateSubmission who may submit an XUpdate, or null for what is configured for the database
     *
     * @throws EXistException if the database is not available
     */
    public XmldbRequestProcessorFactory(final String databaseId, final boolean useDefaultUser, @Nullable final Submission xquerySubmission,
            @Nullable final Submission xupdateSubmission) throws EXistException {
        this(databaseId, useDefaultUser, xquerySubmission, xupdateSubmission, null);
    }

    /**
     * @param databaseId id of the database registered against the BrokerPool
     * @param useDefaultUser whether a request without credentials is served as guest
     * @param xquerySubmission who may submit an XQuery, or null for what is configured for the database
     * @param xupdateSubmission who may submit an XUpdate, or null for what is configured for the database
     * @param xslSubmission who may name a stylesheet with a request, or null for what is configured for the database
     *
     * @throws EXistException if the database is not available
     */
    public XmldbRequestProcessorFactory(final String databaseId, final boolean useDefaultUser, @Nullable final Submission xquerySubmission,
            @Nullable final Submission xupdateSubmission, @Nullable final Submission xslSubmission) throws EXistException {
        this.useDefaultUser = useDefaultUser;
        if (databaseId != null && !databaseId.isEmpty()) {
            this.databaseId = databaseId;
        }
        this.brokerPool = BrokerPool.getInstance(this.databaseId);
        // a setting of the servlet can only restrict what is configured for the database
        this.xquerySubmission = Submission.xquery(brokerPool.getConfiguration()).restrictedBy(xquerySubmission);
        this.xupdateSubmission = Submission.xupdate(brokerPool.getConfiguration()).restrictedBy(xupdateSubmission);
        this.xslSubmission = Submission.xsl(brokerPool.getConfiguration()).restrictedBy(xslSubmission);
        this.contentFilePool = new ContentFilePool(TemporaryFileManager.getInstance(), brokerPool.getId(),  brokerPool.getConfiguration());
        this.restoreExecutorService = new AtomicLazyVal<>(() -> Executors.newCachedThreadPool(new NamedThreadFactory(brokerPool, "rpc-db-restore")));
    }

    /**
     * @return who may submit an XQuery for execution
     */
    Submission getXQuerySubmission() {
        return xquerySubmission;
    }

    /**
     * @return who may submit an XUpdate for execution
     */
    Submission getXUpdateSubmission() {
        return xupdateSubmission;
    }

    /**
     * @return who may name a stylesheet with a request and have the server run it
     */
    Submission getXslSubmission() {
        return xslSubmission;
    }

    @Override
    public Object getRequestProcessor(final XmlRpcRequest pRequest) throws XmlRpcException {
        final XmlRpcHttpRequestConfig config = (XmlRpcHttpRequestConfig) pRequest.getConfig();
        final Subject user = authenticate(config.getBasicUserName(), config.getBasicPassword());
        return new RpcConnection(this, contentFilePool, user);
    }

    protected Subject authenticate(String username, String password) throws XmlRpcException {
        // assume guest user if no user is specified
        // set a password for admin to permit this
        if (username == null) {
            username = SecurityManager.GUEST_USER;
            password = username;
        }

        if (!useDefaultUser && username.equalsIgnoreCase(SecurityManager.GUEST_USER)) {
            final String message = "The user " + SecurityManager.GUEST_USER + " is prohibited from logging in through XML-RPC.";
            LOG.debug(message);
            throw new XmlRpcException(0, message);
        }
        // check user
        try {
            return brokerPool.getSecurityManager().authenticate(username, password);
        } catch (final AuthenticationException e) {
            LOG.debug(e.getMessage());
            throw new XmlRpcException(0, e.getMessage());
        }
    }

    protected BrokerPool getBrokerPool() {
        return brokerPool;
    }

    public synchronized void shutdown() {
        brokerPool.shutdown();
    }
}
