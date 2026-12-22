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
package org.exist.management.client;

import jakarta.servlet.ServletConfig;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServlet;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.storage.BrokerPool;
import org.exist.util.serializer.DOMSerializer;
import org.w3c.dom.Element;

import javax.management.InstanceNotFoundException;
import javax.management.IntrospectionException;
import javax.management.MBeanException;
import javax.management.MalformedObjectNameException;
import javax.management.ObjectName;
import javax.management.ReflectionException;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerException;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.function.Predicate;
import java.util.stream.Collectors;

import static jakarta.servlet.http.HttpServletResponse.SC_FORBIDDEN;
import static java.nio.charset.StandardCharsets.UTF_8;

/**
 * A servlet to monitor the database. It returns status information for the database based on the JMX interface. For
 * simplicity, the JMX beans provided by eXist are organized into categories. One calls the servlet with one or more
 * categories in parameter "c", e.g.:
 * <p>
 * /exist/jmx?c=instances&amp;c=memory
 * <p>
 * If no parameter is specified, all categories will be returned. Valid categories are "memory", "instances", "disk",
 * "system", "caches", "locking", "processes", "sanity", "vector", "all".
 * <p>
 * The servlet can also be used to test if the database is responsive by using parameter "operation=ping" and a timeout
 * (t=timeout-in-milliseconds). For example, the following call
 * <p>
 * /exist/jmx?operation=ping&amp;t=1000
 * <p>
 * will wait for a response within 1000ms. If the ping returns within the specified timeout, the servlet returns the
 * attributes of the SanityReport JMX bean, which will include an element &lt;jmx:Status&gt;PING_OK&lt;/jmx:Status&gt;.
 * If the ping takes longer than the timeout, you'll instead find an element &lt;jmx:error&gt; in the returned XML. In
 * this case, additional information on running queries, memory consumption and database locks will be provided.
 * <p>
 * Reports and the ping are answered for a request from localhost, or for any request with the token. Without the
 * token, only the categories monitoring needs ({@link #OPEN_CATEGORIES}) are reported, and they are what a request
 * without a category gets; the others, such as the system properties and arguments of the JVM, need the token.
 * Calling an operation ({@code operation} other than {@code ping}, or any request naming an {@code mbean}) always
 * needs the token, also from localhost: a reverse proxy on the same host, or the database itself fetching a URL,
 * would otherwise make every request local. Even with the token, only the operations that
 * {@link #isInvocable(String, String)} allows can be called. The HTTP request URIs that request URI tracking
 * records, with their query strings, are only part of a report for a request with the token.
 * <p>
 *
 * @author wolf
 */
public class JMXServlet extends HttpServlet {

    protected final static Logger LOG = LogManager.getLogger(JMXServlet.class);

    private static final String TOKEN_KEY = "token";
    private static final String OPERATION_KEY = "operation";
    private static final String MBEAN_KEY = "mbean";
    private static final String PING = "ping";
    private static final String CATEGORY_KEY = "c";
    private static final String EXIST_DOMAIN_PREFIX = "org.exist.management.";

    /**
     * The report categories answered without the token: what monitoring polls, and what the report on a ping timeout
     * holds. They are also what a request without the token and without a category gets.
     */
    static final List<String> OPEN_CATEGORIES = List.of(
            "sanity", "processes", "locking", "memory", "instances", "caches", "collectioncaches", "binarystreamcaches");

    /** What a request with the token and without a category gets. */
    private static final String[] ALL_CATEGORIES = {"all"};

    /** What the report on an answered ping holds. */
    private static final String[] PING_CATEGORIES = {"sanity"};

    /** What the report on a ping without an answer holds. */
    private static final String[] PING_TIMEOUT_CATEGORIES = {"sanity", "locking", "processes", "instances", "memory"};

    private static final String WEBINF_DATA_DIR = "WEB-INF/data";

    private final static Properties defaultProperties = new Properties();

    static {
        defaultProperties.setProperty(OutputKeys.INDENT, "yes");
        defaultProperties.setProperty(OutputKeys.OMIT_XML_DECLARATION, "no");
    }

    private final Set<String> localhostAddresses = new HashSet<>();
    private JMXtoXML client;
    private JMXTokenProvider tokenProvider;

    @Override
    protected void doGet(final HttpServletRequest request, final HttpServletResponse response) throws ServletException, IOException {
        // read once, so that all decisions for this request are taken with the same token
        final boolean withToken = hasSecretToken(request, tokenProvider.getToken().orElse(null));

        if (callsOperation(request)) {
            // An operation changes the database or the JVM: being local is not enough
            if (!withToken) {
                LOG.warn("Refused to call an operation without the token, requested by {}", request.getRemoteAddr());
                response.sendError(SC_FORBIDDEN, "Calling an operation requires the token.");
                return;
            }
            final String[] mbeans = request.getParameterValues(MBEAN_KEY);
            final String[] operations = request.getParameterValues(OPERATION_KEY);
            if (mbeans != null) {
                for (final String mbean : mbeans) {
                    for (final String operation : operations != null ? operations : new String[]{null}) {
                        if (!isInvocable(mbean, operation)) {
                            LOG.warn("Refused to call operation {} on {}, requested by {}", operation, mbean,
                                    request.getRemoteAddr());
                            response.sendError(SC_FORBIDDEN,
                                    "Only killQuery and configure on the ProcessReport MBean, and gc on the java.lang Memory MBean, can be called.");
                            return;
                        }
                    }
                }
            }
            LOG.debug("Operation with correct token requested by {}", request.getRemoteHost());

        } else if (withToken) {
            // Correct token is provided
            LOG.debug("Correct token provided by {}", request.getRemoteHost());

        } else if (isFromLocalHost(request)) {
            // Localhost may read what monitoring needs
            if (!isOpen(request.getParameterValues(CATEGORY_KEY))) {
                response.sendError(SC_FORBIDDEN,
                        OPEN_CATEGORIES.stream().collect(
                                Collectors.joining(", ", "Without the token, only these categories are reported: ", ".")));
                return;
            }
            LOG.debug("Local access granted");

        } else {
            response.sendError(SC_FORBIDDEN, "Access allowed for localhost, or when correct token has been provided.");
            return;
        }

        // Perform actual writing of data; tracked request URIs may carry secrets in their query strings
        final Set<String> omit = withToken ? Set.of() : Set.of(JMXtoXML.REQUEST_URI_FIELD);
        writeXmlData(request, response, withToken, omit);
    }

    /**
     * @param categories the categories a request without the token asks for, or null for none
     * @return TRUE if all of them may be reported without the token
     */
    static boolean isOpen(final String[] categories) {
        if (categories == null) {
            return true;
        }
        for (final String category : categories) {
            if (!OPEN_CATEGORIES.contains(category)) {
                return false;
            }
        }
        return true;
    }

    private void writeXmlData(final HttpServletRequest request, final HttpServletResponse response, final boolean withToken,
            final Set<String> omit) throws ServletException, IOException {
        final Element root;

        final String operation = request.getParameter(OPERATION_KEY);
        if (PING.equals(operation)) {
            long timeout = 5000;
            final String timeoutParam = request.getParameter("t");
            if (timeoutParam != null && !timeoutParam.isBlank()) {
                try {
                    timeout = Long.parseLong(timeoutParam);
                } catch (final NumberFormatException e) {
                    throw new ServletException("timeout parameter needs to be a number. Got: " + timeoutParam);
                }
            }

            final long responseTime = client.ping(BrokerPool.DEFAULT_INSTANCE_NAME, timeout);
            if (responseTime == JMXtoXML.PING_TIMEOUT) {
                root = client.generateXMLReport("no response on ping after %sms".formatted(timeout),
                        PING_TIMEOUT_CATEGORIES, omit);
            } else {
                root = client.generateXMLReport(null, PING_CATEGORIES, omit);
            }
        } else if (operation != null && !operation.isEmpty()) {
            final String mbean = request.getParameter(MBEAN_KEY);
            if (mbean == null) {
                throw new ServletException("to call an operation, you also need to specify parameter 'mbean'");
            }
            final String[] args = request.getParameterValues("args");
            try {
                root = client.invoke(mbean, operation, args);
                if (root == null) {
                    throw new ServletException("operation " + operation + " not found on " + mbean);
                }
            } catch (final InstanceNotFoundException e) {
                throw new ServletException("mbean " + mbean + " not found: " + e.getMessage(), e);
            } catch (final MalformedObjectNameException | IntrospectionException | ReflectionException |
                           MBeanException e) {
                throw new ServletException(e.getMessage(), e);
            }
        } else {
            String[] categories = request.getParameterValues(CATEGORY_KEY);
            if (categories == null) {
                categories = withToken ? ALL_CATEGORIES : OPEN_CATEGORIES.toArray(String[]::new);
            }
            root = client.generateXMLReport(null, categories, omit);
        }

        response.setContentType("application/xml");

        final Object useAttribute = request.getAttribute("jmx.attribute");
        if (useAttribute != null) {
            request.setAttribute(useAttribute.toString(), root);

        } else {
            final Writer writer = new OutputStreamWriter(response.getOutputStream(), UTF_8);
            final DOMSerializer streamer = new DOMSerializer(writer, defaultProperties);
            try {
                streamer.serialize(root);
            } catch (final TransformerException e) {
                LOG.error(e.getMessageAndLocation());
                throw new ServletException("Error while serializing result: " + e.getMessage(), e);
            }
            writer.flush();
        }
    }

    @Override
    public void init(final ServletConfig config) throws ServletException {
        super.init(config);

        // Setup JMS client
        client = new JMXtoXML();
        client.connect();

        // Register all known localhost addresses
        registerLocalHostAddresses();

        // Resolve the token, backed by the DiskUsage MBean's DataDirectory, falling back to
        // WEB-INF/data if that MBean attribute is unavailable. getRealPath() can return null
        // (e.g. when the webapp isn't unpacked to disk), in which case there is no fallback.
        final String realPath = config.getServletContext().getRealPath(WEBINF_DATA_DIR);
        final Path fallbackDataDir = realPath != null ? Path.of(realPath).normalize() : null;
        tokenProvider = new JMXTokenProvider(client, fallbackDataDir);

        // the token is the only gate for operations: never log its value
        LOG.info("JMXservlet token is stored in {}", tokenProvider.getDataDir()
                .map(dir -> dir.resolve(JMXTokenProvider.TOKEN_FILE).toString()).orElse("(no data directory found)"));

    }

    /**
     * Register all known IP-addresses for localhost.
     */
    void registerLocalHostAddresses() {

        try {
            final Predicate<NetworkInterface> isLoopback = networkInterface -> {
                try {
                    return networkInterface.isLoopback();
                } catch (final SocketException e) {
                    LOG.error("Unable to determine if {} is a loopback interface", e.getMessage(), e);
                    return false;
                }
            };

            NetworkInterface.networkInterfaces()
                    .filter(isLoopback)
                    .flatMap(NetworkInterface::inetAddresses)
                    .map(InetAddress::getHostAddress)
                    .map(a -> a.replaceFirst("%.+", ""))
                    .forEach(localhostAddresses::add);

        } catch (final SocketException e) {
            LOG.error("Unable to determine localhost loopback addresses: {}  ", e.getMessage(), e);
        }

        if (localhostAddresses.isEmpty()) {
            LOG.error("Unable to determine addresses for localhost, jmx servlet might be dysfunctional.");
        } else {
            LOG.info("Detected loopback addresses: {}", localhostAddresses);
        }
    }

    /**
     * Determine if HTTP request is originated from localhost.
     *
     * @param request The HTTP request
     * @return TRUE if request is from LOCALHOST otherwise FALSE
     */
    boolean isFromLocalHost(final HttpServletRequest request) {
        String remoteAddr = request.getRemoteAddr();
        remoteAddr = remoteAddr.startsWith("[") ? remoteAddr.substring(1, remoteAddr.length() - 1) : remoteAddr;
        return localhostAddresses.contains(remoteAddr);
    }

    /**
     * Determine if the request calls an operation, which needs the token whatever the address it comes from.
     *
     * @param request The HTTP request
     * @return TRUE if it names an MBean, or an operation other than ping, otherwise FALSE
     */
    static boolean callsOperation(final HttpServletRequest request) {
        if (request.getParameterValues(MBEAN_KEY) != null) {
            return true;
        }
        final String[] operations = request.getParameterValues(OPERATION_KEY);
        if (operations != null) {
            for (final String operation : operations) {
                if (operation != null && !operation.isEmpty() && !PING.equals(operation)) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Determine if an operation may be called on an MBean. Only three are allowed, those the monitoring application
     * monex uses: {@code killQuery} and {@code configure} on the ProcessReport of an eXist-db instance
     * ({@code org.exist.management.<instance>:type=ProcessReport}), to kill a query and to configure the query
     * history, and {@code gc} on the memory of the JVM ({@code java.lang:type=Memory}). Anything else is refused,
     * also an operation added to one of these MBeans later.
     *
     * @param mbean the name of the MBean as given in the request
     * @param operation the name of the operation as given in the request
     * @return TRUE if the MBean is named exactly, without a pattern and without further keys, and the operation is
     *     one allowed on it, otherwise FALSE
     */
    static boolean isInvocable(final String mbean, final String operation) {
        if (operation == null) {
            return false;
        }
        final ObjectName name;
        try {
            name = new ObjectName(mbean);
        } catch (final MalformedObjectNameException | NullPointerException e) {
            return false;
        }
        if (name.isPattern()) {
            return false;
        }
        final Map<String, String> keys = name.getKeyPropertyList();
        if (keys.size() != 1) {
            return false;
        }
        final String type = keys.get("type");
        final String domain = name.getDomain();
        if ("java.lang".equals(domain)) {
            return "Memory".equals(type) && "gc".equals(operation);
        }
        if (domain.startsWith(EXIST_DOMAIN_PREFIX)) {
            final String instance = domain.substring(EXIST_DOMAIN_PREFIX.length());
            return !instance.isEmpty() && !instance.contains(".") && "ProcessReport".equals(type)
                    && ("killQuery".equals(operation) || "configure".equals(operation));
        }
        return false;
    }

    /**
     * Check if URL contains magic Token
     *
     * @param request The HTTP request
     * @return TRUE if request contains correct value for token, else FALSE
     */
    boolean hasSecretToken(final HttpServletRequest request, final String token) {
        if (token == null || token.isBlank()) {
            // Refuse to authenticate against an empty or whitespace-only token,
            // even if the request supplied a matching empty value.
            return false;
        }
        final String[] tokenValues = request.getParameterValues(TOKEN_KEY);
        if (tokenValues == null) {
            return false;
        }
        final byte[] expected = token.getBytes(UTF_8);
        boolean found = false;
        for (final String tokenValue : tokenValues) {
            // in constant time, so the time taken tells nothing about the token
            found |= tokenValue != null && MessageDigest.isEqual(expected, tokenValue.getBytes(UTF_8));
        }
        return found;
    }

}
