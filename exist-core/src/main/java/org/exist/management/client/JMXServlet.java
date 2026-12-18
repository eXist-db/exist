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

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.net.InetAddress;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import javax.management.*;
import javax.servlet.ServletConfig;
import javax.servlet.ServletException;
import javax.servlet.http.HttpServlet;
import javax.servlet.http.HttpServletRequest;
import javax.servlet.http.HttpServletResponse;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerException;

import org.apache.commons.lang3.StringUtils;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.storage.BrokerPool;
import org.exist.util.UUIDGenerator;
import org.exist.util.serializer.DOMSerializer;
import org.w3c.dom.Element;

/**
 * A servlet to monitor the database. It returns status information for the database based on the JMX interface. For
 * simplicity, the JMX beans provided by eXist are organized into categories. One calls the servlet with one or more
 * categories in parameter "c", e.g.:
 *
 * /exist/jmx?c=instances&amp;c=memory
 *
 * If no parameter is specified, all categories will be returned. Valid categories are "memory", "instances", "disk",
 * "system", "caches", "locking", "processes", "sanity", "all".
 *
 * The servlet can also be used to test if the database is responsive by using parameter "operation=ping" and a timeout
 * (t=timeout-in-milliseconds). For example, the following call
 *
 * /exist/jmx?operation=ping&amp;t=1000
 *
 * will wait for a response within 1000ms. If the ping returns within the specified timeout, the servlet returns the
 * attributes of the SanityReport JMX bean, which will include an element &lt;jmx:Status&gt;PING_OK&lt;/jmx:Status&gt;.
 * If the ping takes longer than the timeout, you'll instead find an element &lt;jmx:error&gt; in the returned XML. In
 * this case, additional information on running queries, memory consumption and database locks will be provided.
 *
 * Reports and the ping are answered for a request from localhost, or for any request with the token. Calling an
 * operation ({@code operation} other than {@code ping}, or any request naming an {@code mbean}) always needs the
 * token, also from localhost: a reverse proxy on the same host, or the database itself fetching a URL, would
 * otherwise make every request local. Even with the token, operations can only be called on the MBeans that
 * {@link #isInvocable(String, String)} allows. The HTTP request URIs that request URI tracking records, with their
 * query strings, and the system properties, arguments and paths of the JVM ({@link #TOKEN_ONLY_FIELDS}) are only part
 * of a report for a request with the token.
 *
 * @author wolf
 */
public class JMXServlet extends HttpServlet {

    protected final static Logger LOG = LogManager.getLogger(JMXServlet.class);

    private static final String TOKEN_KEY = "token";
    private static final String OPERATION_KEY = "operation";
    private static final String MBEAN_KEY = "mbean";
    private static final String PING = "ping";
    private static final String EXIST_DOMAIN_PREFIX = "org.exist.management.";
    private static final String TOKEN_FILE = "jmxservlet.token";

    /**
     * Fields of a report that only a request with the token gets: the request URIs that request URI tracking records,
     * with their query strings, and what the JVM was started with, where passwords given as -D options end up.
     */
    static final Set<String> TOKEN_ONLY_FIELDS = Collections.unmodifiableSet(new HashSet<>(Arrays.asList(
            JMXtoXML.REQUEST_URI_FIELD, "SystemProperties", "InputArguments", "ClassPath", "LibraryPath",
            "BootClassPath")));
    private static final String WEBINF_DATA_DIR = "WEB-INF/data";

    private final static Properties defaultProperties = new Properties();

    static {
        defaultProperties.setProperty(OutputKeys.INDENT, "yes");
        defaultProperties.setProperty(OutputKeys.OMIT_XML_DECLARATION, "no");
    }

    private JMXtoXML client;
    private final Set<String> localhostAddresses = new HashSet<>();

    private Path dataDir;
    private Path tokenFile;


    @Override
    protected void doGet(HttpServletRequest request, HttpServletResponse response) throws ServletException, IOException {
        // read once, so that all decisions for this request are taken with the same token
        final boolean withToken = hasSecretToken(request, getToken());

        if (callsOperation(request)) {
            // An operation changes the database or the JVM: being local is not enough
            if (!withToken) {
                LOG.warn("Refused to call an operation without the token, requested by {}", request.getRemoteAddr());
                response.sendError(HttpServletResponse.SC_FORBIDDEN, "Calling an operation requires the token.");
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
                            response.sendError(HttpServletResponse.SC_FORBIDDEN,
                                    "Only killQuery and configure on the ProcessReport MBean, and gc on the java.lang Memory MBean, can be called.");
                            return;
                        }
                    }
                }
            }
            LOG.debug("Operation with correct token requested by {}", request.getRemoteHost());

        } else if (isFromLocalHost(request)) {
            // Localhost is always authorized to access
            LOG.debug("Local access granted");

        } else if (withToken) {
            // Correct token is provided
            LOG.debug("Correct token provided by {}", request.getRemoteHost());

        } else {
            // Check if user is already authorized, e.g. via MONEX allow user too
            response.sendError(HttpServletResponse.SC_FORBIDDEN, "Access allowed for localhost, or when correct token has been provided.");
            return;
        }

        // Perform actual writing of data; some fields may carry secrets
        final Set<String> omit = withToken ? Collections.<String>emptySet() : TOKEN_ONLY_FIELDS;
        writeXmlData(request, response, omit);
    }

    private void writeXmlData(HttpServletRequest request, HttpServletResponse response, final Set<String> omit) throws ServletException, IOException {
        Element root = null;

        final String operation = request.getParameter(OPERATION_KEY);
        if (PING.equals(operation)) {
            long timeout = 5000;
            final String timeoutParam = request.getParameter("t");
            if (StringUtils.isNotBlank(timeoutParam)) {
                try {
                    timeout = Long.parseLong(timeoutParam);
                } catch (final NumberFormatException e) {
                    throw new ServletException("timeout parameter needs to be a number. Got: " + timeoutParam);
                }
            }

            final long responseTime = client.ping(BrokerPool.DEFAULT_INSTANCE_NAME, timeout);
            if (responseTime == JMXtoXML.PING_TIMEOUT) {
                root = client.generateXMLReport(String.format("no response on ping after %sms", timeout),
                        new String[]{"sanity", "locking", "processes", "instances", "memory"}, omit);
            } else {
                root = client.generateXMLReport(null, new String[]{"sanity"}, omit);
            }
        } else if (operation != null && operation.length() > 0) {
            final String mbean = request.getParameter(MBEAN_KEY);
            if (mbean == null) {
                throw new ServletException("to call an operation, you also need to specify parameter 'mbean'");
            }
            String[] args = request.getParameterValues("args");
            try {
                root = client.invoke(mbean, operation, args);
                if (root == null) {
                    throw new ServletException("operation " + operation + " not found on " + mbean);
                }
            } catch (InstanceNotFoundException e) {
                throw new ServletException("mbean " + mbean + " not found: " + e.getMessage(), e);
            } catch (MalformedObjectNameException | IntrospectionException | ReflectionException | MBeanException e) {
                throw new ServletException(e.getMessage(), e);
            }
        } else {
            String[] categories = request.getParameterValues("c");
            if (categories == null) {
                categories = new String[]{"all"};
            }
            root = client.generateXMLReport(null, categories, omit);
        }

        response.setContentType("application/xml");

        final Object useAttribute = request.getAttribute("jmx.attribute");
        if (useAttribute != null) {
            request.setAttribute(useAttribute.toString(), root);

        } else {
            final Writer writer = new OutputStreamWriter(response.getOutputStream(), StandardCharsets.UTF_8);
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
    public void init(ServletConfig config) throws ServletException {
        super.init(config);

        // Setup JMS client
        client = new JMXtoXML();
        client.connect();

        // Register all known localhost addresses
        registerLocalHostAddresses();

        // Get directory for token file
        final String jmxDataDir = client.getDataDir();
        if (jmxDataDir == null) {
            dataDir = Paths.get(config.getServletContext().getRealPath(WEBINF_DATA_DIR)).normalize();
        } else {
            dataDir = Paths.get(jmxDataDir).normalize();
        }
        if (!Files.isDirectory(dataDir) || !Files.isWritable(dataDir)) {
            LOG.error("Cannot access directory {}", WEBINF_DATA_DIR);
        }

        // Setup token and tokenfile
        obtainTokenFileReference();

        // creates the token if there is none; the token is the only gate for operations: never log its value
        getToken();

    }

    /**
     * Register all known IP-addresses for localhost.
     */
    void registerLocalHostAddresses() {
        // The external IP address of the server
        try {
            localhostAddresses.add(InetAddress.getLocalHost().getHostAddress());
        } catch (UnknownHostException ex) {
            LOG.warn("Unable to get HostAddress for localhost: {}", ex.getMessage());
        }

        // The configured Localhost addresses
        try {
            for (InetAddress address : InetAddress.getAllByName("localhost")) {
                localhostAddresses.add(address.getHostAddress());
            }
        } catch (UnknownHostException ex) {
            LOG.warn("Unable to retrieve ipaddresses for localhost: {}", ex.getMessage());
        }

        if (localhostAddresses.isEmpty()) {
            LOG.error("Unable to determine addresses for localhost, jmx servlet might be disfunctional.");
        }
    }

    /**
     * Determine if HTTP request is originated from localhost.
     *
     * @param request The HTTP request
     * @return TRUE if request is from LOCALHOST otherwise FALSE
     */
    boolean isFromLocalHost(HttpServletRequest request) {
        return localhostAddresses.contains(request.getRemoteAddr());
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
            return !instance.isEmpty() && instance.indexOf('.') < 0 && "ProcessReport".equals(type)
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
    boolean hasSecretToken(HttpServletRequest request, String token) {
        if (StringUtils.isBlank(token)) {
            // Refuse to authenticate against an empty or whitespace-only token,
            // even if the request supplied a matching empty value.
            return false;
        }
        final String[] tokenValues = request.getParameterValues(TOKEN_KEY);
        if (tokenValues == null) {
            return false;
        }
        final byte[] expected = token.getBytes(StandardCharsets.UTF_8);
        boolean found = false;
        for (final String tokenValue : tokenValues) {
            // in constant time, so the time taken tells nothing about the token
            found |= tokenValue != null && MessageDigest.isEqual(expected, tokenValue.getBytes(StandardCharsets.UTF_8));
        }
        return found;
    }

    /**
     * Obtain reference to token file
     */
    private void obtainTokenFileReference() {

        if (tokenFile == null) {
            tokenFile = dataDir.resolve(TOKEN_FILE);
            LOG.info("Token file:  {}", tokenFile.toAbsolutePath().toAbsolutePath());
        }
    }

    /**
     * Get token from file, create if not existent. Data is read for each call so the file can be updated run-time.
     *
     * @return Toke for servlet
     */
    private String getToken() {

        Properties props = new Properties();
        String token = null;

        // Read if possible
        if (Files.exists(tokenFile)) {

            try (final InputStream is = Files.newInputStream(tokenFile)) {
                props.load(is);
                token = props.getProperty(TOKEN_KEY);
            } catch (IOException ex) {
                LOG.error(ex.getMessage());
            }

        }

        // Create and write when needed
        if (!Files.exists(tokenFile) || token == null) {

            // Create random token
            token = UUIDGenerator.getUUIDversion4();

            // Set value to properties
            props.setProperty(TOKEN_KEY, token);

            // Write data to file
            try (final OutputStream os = Files.newOutputStream(tokenFile)) {
                props.store(os, "JMXservlet token: http://localhost:8080/exist/status?token=......");
            } catch (IOException ex) {
                LOG.error(ex.getMessage());
            }

            LOG.debug("Token written to file {}", tokenFile.toAbsolutePath().toString());

        }

        return token;
    }

}
