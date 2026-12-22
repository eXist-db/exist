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

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.dom.QName;
import org.exist.dom.memtree.MemTreeBuilder;
import org.exist.management.Cache;
import org.exist.management.CacheManager;
import org.exist.management.impl.BinaryValues;
import org.exist.management.impl.CollectionCache;
import org.exist.management.impl.NodeLookups;
import org.exist.management.impl.Database;
import org.exist.management.impl.DiskUsage;
import org.exist.management.impl.LockTable;
import org.exist.management.impl.ProcessReport;
import org.exist.management.impl.SanityReport;
import org.exist.management.impl.SystemInfo;
import org.exist.management.impl.VectorStore;
import org.exist.start.CompatibleJavaVersionCheck;
import org.exist.start.StartException;
import org.exist.util.NamedThreadFactory;
import org.exist.util.serializer.DOMSerializer;
import org.exist.xquery.Expression;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

import javax.management.AttributeNotFoundException;
import javax.management.InstanceNotFoundException;
import javax.management.IntrospectionException;
import javax.management.MBeanAttributeInfo;
import javax.management.MBeanException;
import javax.management.MBeanInfo;
import javax.management.MBeanOperationInfo;
import javax.management.MBeanParameterInfo;
import javax.management.MBeanServer;
import javax.management.MBeanServerConnection;
import javax.management.MBeanServerFactory;
import javax.management.MalformedObjectNameException;
import javax.management.ObjectName;
import javax.management.ReflectionException;
import javax.management.openmbean.CompositeData;
import javax.management.openmbean.CompositeType;
import javax.management.openmbean.TabularData;
import javax.management.remote.JMXConnector;
import javax.management.remote.JMXConnectorFactory;
import javax.management.remote.JMXServiceURL;
import javax.xml.XMLConstants;
import javax.xml.transform.OutputKeys;
import javax.xml.transform.TransformerException;
import java.beans.BeanInfo;
import java.beans.Introspector;
import java.beans.PropertyDescriptor;
import java.io.IOException;
import java.io.StringWriter;
import java.lang.management.ManagementFactory;
import java.net.MalformedURLException;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import static java.lang.management.ManagementFactory.CLASS_LOADING_MXBEAN_NAME;
import static java.lang.management.ManagementFactory.MEMORY_MXBEAN_NAME;
import static java.lang.management.ManagementFactory.OPERATING_SYSTEM_MXBEAN_NAME;
import static java.lang.management.ManagementFactory.RUNTIME_MXBEAN_NAME;
import static java.lang.management.ManagementFactory.THREAD_MXBEAN_NAME;

/**
 * Utility class to output database status information from eXist's JMX interface as XML.
 *
 * @author wolf
 */
public class JMXtoXML {

    public static final String JMX_NAMESPACE = "http://exist-db.org/jmx";
    public static final String JMX_PREFIX = "jmx";
    public static final long PING_TIMEOUT = -99;
    public static final int VERSION = 1;
    private final static Logger LOG = LogManager.getLogger(JMXtoXML.class);
    /**
     * The field of a running query and of the query history that holds the HTTP request URI, with its query string,
     * when request URI tracking is enabled.
     */
    public static final String REQUEST_URI_FIELD = "requestURI";

    private final static Map<String, ObjectName[]> CATEGORIES = new TreeMap<>();
    private static final Properties defaultProperties = new Properties();
    private static final QName ROW_ELEMENT = new QName("row", JMX_NAMESPACE, JMX_PREFIX);
    private static final QName MODEL_ROW_ELEMENT = new QName("Model", JMX_NAMESPACE, JMX_PREFIX);
    private static final QName JMX_ELEMENT = new QName("jmx", JMX_NAMESPACE, JMX_PREFIX);
    private static final QName JMX_RESULT = new QName("result", JMX_NAMESPACE, JMX_PREFIX);
    private static final QName JMX_RESULT_TYPE_ATTR = new QName("class", JMX_NAMESPACE, JMX_PREFIX);
    private static final QName JMX_CONNECTION_ATTR = new QName("connection", XMLConstants.NULL_NS_URI);
    private static final QName JMX_ERROR = new QName("error", JMX_NAMESPACE, JMX_PREFIX);
    private static final QName VERSION_ATTR = new QName("version", XMLConstants.NULL_NS_URI);

    static {
        // Java
        putCategory("memory", MEMORY_MXBEAN_NAME);
        putCategory("runtime", RUNTIME_MXBEAN_NAME);
        putCategory("operatingsystem", OPERATING_SYSTEM_MXBEAN_NAME);
        putCategory("thread", THREAD_MXBEAN_NAME);
        putCategory("classloading", CLASS_LOADING_MXBEAN_NAME);

        // eXist cross-instance
        putCategory("system", SystemInfo.OBJECT_NAME);

        // eXist per-instance
        putCategory("instances", Database.getAllInstancesQuery());
        putCategory("locking", LockTable.getAllInstancesQuery());
        putCategory("disk", DiskUsage.getAllInstancesQuery());
        putCategory("collectioncaches", CollectionCache.getAllInstancesQuery());
        putCategory("nodelookups", NodeLookups.getAllInstancesQuery());
        putCategory("caches",
                CacheManager.getAllInstancesQuery(),
                Cache.getAllInstancesQuery()
        );
        putCategory("binarystreamcaches", BinaryValues.getAllInstancesQuery());
        putCategory("processes", ProcessReport.getAllInstancesQuery());
        putCategory("sanity", SanityReport.getAllInstancesQuery());
        putCategory("vector",
                VectorStore.getAllInstancesQuery(),
                "org.exist.management.*:type=VectorEmbedding"
        );

        // Jetty
        putCategory("jetty.threads", "org.eclipse.jetty.util.thread:type=queuedthreadpool,*");
        putCategory("jetty.nio", "org.eclipse.jetty.server.nio:type=selectchannelconnector,id=0");

        // Special case: all data
        putCategory("all", "org.exist.*:*", "java.lang:*");
    }

    static {
        defaultProperties.setProperty(OutputKeys.INDENT, "yes");
        defaultProperties.setProperty(OutputKeys.OMIT_XML_DECLARATION, "no");
    }

    private final MBeanServerConnection platformConnection = ManagementFactory.getPlatformMBeanServer();
    private MBeanServerConnection connection;
    private JMXServiceURL url;

    private static void putCategory(final String categoryName, final String... objectNames) {
        final ObjectName[] aryObjectNames = new ObjectName[objectNames.length];
        try {
            for (int i = 0; i < aryObjectNames.length; i++) {
                aryObjectNames[i] = new ObjectName(objectNames[i]);
            }
        } catch (final MalformedObjectNameException | NullPointerException e) {
            LOG.warn("Error in initialization: {}", e.getMessage(), e);
        }

        CATEGORIES.put(categoryName, aryObjectNames);
    }

    /**
     * @param args program arguments
     */
    public static void main(final String[] args) {
        try {
            CompatibleJavaVersionCheck.checkForCompatibleJavaVersion();
        } catch (final StartException e) {
            if (e.getMessage() != null && !e.getMessage().isEmpty()) {
                System.err.println(e.getMessage());
            }
            System.exit(e.getErrorCode());
        }

        final JMXtoXML client = new JMXtoXML();
        try {
            client.connect("localhost", 1099);
            System.out.println(client.generateReport(args));
        } catch (final IOException | TransformerException e) {
            e.printStackTrace();
        }
    }

    /**
     * Connect to the local JMX instance.
     */
    public void connect() {
        final List<MBeanServer> servers = MBeanServerFactory.findMBeanServer(null);
        if (!servers.isEmpty()) {
            this.connection = servers.getFirst();
        }
    }

    /**
     * Connect to a remote JMX instance using address and port.
     *
     * @param address The remote address
     * @param port    The report port
     * @throws MalformedURLException The RMI url could not be constructed
     * @throws IOException           An IO error occurred
     */
    public void connect(final String address, final int port) throws MalformedURLException, IOException {
        this.url = new JMXServiceURL("service:jmx:rmi:///jndi/rmi://" + address + ":" + port + "/jmxrmi");
        final Map<String, String[]> env = new HashMap<>();
        final String[] creds = {"guest", "guest"};
        env.put(JMXConnector.CREDENTIALS, creds);

        final JMXConnector jmxc = JMXConnectorFactory.connect(url, env);
        this.connection = jmxc.getMBeanServerConnection();

        if (LOG.isDebugEnabled()) {
            LOG.debug("Connected to JMX server at {}", url.toString());
        }
    }

    /**
     * Retrieve JMX output for the given categories and return a string of XML. Valid categories are "memory",
     * "instances", "disk", "system", "caches", "locking", "processes", "sanity", "vector", "all".
     *
     * @param categories array of categories to include in the report
     * @return string containing an XML report
     * @throws TransformerException in case of serialization errors
     */
    public String generateReport(final String[] categories) throws TransformerException {
        final Element root = generateXMLReport(null, categories);
        final StringWriter writer = new StringWriter();
        final DOMSerializer streamer = new DOMSerializer(writer, defaultProperties);
        streamer.serialize(root);
        return writer.toString();
    }

    /**
     * Ping the database to see if it is still responsive. This will first try to get a database broker object and if it
     * succeeds, run a simple query. If the server does not respond within the given timeout, the method will return an
     * error code -99 ({@link JMXtoXML#PING_TIMEOUT}). If there's an error on the server, the return value will be less
     * than 0. Otherwise the return value is the response time in milliseconds.
     *
     * @param instance the name of the database instance (default instance is "exist")
     * @param timeout  a timeout in milliseconds
     * @return Response time in msec, less than 0 in case of an error on server or PING_TIMEOUT when server does not
     * respond in time
     */
    public long ping(final String instance, final long timeout) {
        final long start = System.currentTimeMillis();
        final ThreadFactory jmxPingFactory = new NamedThreadFactory(instance, "jmx.ping");
        final ExecutorService executorService = Executors.newSingleThreadExecutor(jmxPingFactory);
        final Future<Long> futurePing = executorService.submit(new Ping(instance, connection));
        executorService.shutdown();

        while (true) {
            try {
                return futurePing.get(timeout, TimeUnit.MILLISECONDS);
            } catch (final ExecutionException e) {
                LOG.error(e);
                return PING_TIMEOUT;
            } catch (final TimeoutException e) {
                return PING_TIMEOUT;
            } catch (final InterruptedException e) {
                if ((System.currentTimeMillis() - start) >= timeout) {
                    return PING_TIMEOUT;
                }
                // else will retry in loop
            }
        }
    }

    /**
     * Retrieve JMX output for the given categories and return it as an XML DOM. Valid categories are "memory",
     * "instances", "disk", "system", "caches", "locking", "processes", "sanity", "all".
     *
     * @param errcode    an optional error description
     * @param categories the categories to generate the report for
     * @return xml report
     */
    public Element generateXMLReport(final String errcode, final String[] categories) {
        return generateXMLReport(errcode, categories, Collections.emptySet());
    }

    /**
     * Retrieve a report, leaving out some fields of the MBeans' data.
     *
     * @param errcode    an optional error description
     * @param categories the categories to generate the report for
     * @param omit       the names of fields to leave out wherever they occur in the data of an MBean,
     *                   for example {@link #REQUEST_URI_FIELD}
     * @return xml report
     */
    public Element generateXMLReport(final String errcode, final String[] categories, final Set<String> omit) {
        final MemTreeBuilder builder = new MemTreeBuilder((Expression) null);

        try {
            builder.startDocument();

            builder.startElement(JMX_ELEMENT, null);
            builder.addAttribute(VERSION_ATTR, Integer.toString(VERSION));
            if (url != null) {
                builder.addAttribute(JMX_CONNECTION_ATTR, url.toString());
            }

            if (errcode != null) {
                builder.startElement(JMX_ERROR, null);
                builder.characters(errcode);
                builder.endElement();
            }

            for (final String category : categories) {
                final ObjectName[] names = CATEGORIES.get(category);
                if (names == null) {
                    continue;
                }
                for (final ObjectName name : names) {
                    queryMBeans(builder, name, omit);
                }
            }

            builder.endElement();

            builder.endDocument();

        } catch (final Exception e) {
            e.printStackTrace();
            LOG.warn("Could not generate XML report from JMX: {}", e.getMessage());
        }
        return (Element) builder.getDocument().getNode(1);
    }

    public String getDataDir() {
        try {
            final Object dir = connection.getAttribute(new ObjectName("org.exist.management.exist:type=DiskUsage"), "DataDirectory");
            return dir == null ? null : dir.toString();
        } catch (final MBeanException | AttributeNotFoundException | InstanceNotFoundException | ReflectionException |
                       IOException | MalformedObjectNameException e) {
            return null;
        }
    }

    public Element invoke(final String objectName, final String operation, final String[] args) throws InstanceNotFoundException, MalformedObjectNameException, MBeanException, IOException, ReflectionException, IntrospectionException {
        final ObjectName name = new ObjectName(objectName);
        MBeanServerConnection conn = connection;
        MBeanInfo info;
        try {
            info = conn.getMBeanInfo(name);
        } catch (final InstanceNotFoundException e) {
            conn = platformConnection;
            info = conn.getMBeanInfo(name);
        }
        final MBeanOperationInfo[] operations = info.getOperations();
        for (final MBeanOperationInfo op : operations) {
            if (operation.equals(op.getName())) {
                final MBeanParameterInfo[] sig = op.getSignature();
                final Object[] params = new Object[sig.length];
                final String[] types = new String[sig.length];
                for (int i = 0; i < sig.length; i++) {
                    final String type = sig[i].getType();
                    types[i] = type;
                    params[i] = mapParameter(type, args[i]);
                }
                final Object result = conn.invoke(name, operation, params, types);

                final MemTreeBuilder builder = new MemTreeBuilder((Expression) null);

                try {
                    builder.startDocument();

                    builder.startElement(JMX_ELEMENT, null);
                    builder.addAttribute(VERSION_ATTR, Integer.toString(VERSION));
                    if (url != null) {
                        builder.addAttribute(JMX_CONNECTION_ATTR, url.toString());
                    }

                    builder.startElement(JMX_RESULT, null);
                    builder.addAttribute(JMX_RESULT_TYPE_ATTR, op.getReturnType());
                    serializeObject(builder, result, Collections.emptySet());
                    builder.endElement();

                    builder.endElement();

                    builder.endDocument();

                } catch (final Exception e) {
                    e.printStackTrace();
                    LOG.warn("Could not generate XML report from JMX: {}", e.getMessage());
                }
                return (Element) builder.getDocument().getNode(1);
            }
        }
        return null;
    }

    private void queryMBeans(final MemTreeBuilder builder, final ObjectName query, final Set<String> omit)
            throws IOException, InstanceNotFoundException, IntrospectionException, ReflectionException, NullPointerException {

        MBeanServerConnection conn = connection;
        Set<ObjectName> beans = conn.queryNames(query, null);

        //if the query is not found in the eXist specific MBeans server, then attempt to query the platform for it
        if (beans.isEmpty()) {
            beans = platformConnection.queryNames(query, null);
            conn = platformConnection;
        } //TODO examine JUnit source code as alternative method

        for (final ObjectName name : beans) {
            final MBeanInfo info = conn.getMBeanInfo(name);
            String className = info.getClassName().replace('$', '.');
            final int p = className.lastIndexOf('.');
            if (p > -1 && p + 1 < className.length()) {
                className = className.substring(p + 1);
            }

            final QName qname = new QName(className, JMX_NAMESPACE, JMX_PREFIX);
            builder.startElement(qname, null);
            builder.addAttribute(new QName("name", XMLConstants.NULL_NS_URI), name.toString());

            final MBeanAttributeInfo[] beanAttribs = info.getAttributes();
            for (final MBeanAttributeInfo beanAttrib : beanAttribs) {
                if (beanAttrib.isReadable() && !omit.contains(beanAttrib.getName())) {
                    try {
                        final QName attrQName = new QName(beanAttrib.getName(), JMX_NAMESPACE, JMX_PREFIX);
                        final Object attrib = conn.getAttribute(name, beanAttrib.getName());

                        builder.startElement(attrQName, null);
                        serializeObject(builder, attrib, omit);
                        builder.endElement();
                    } catch (final Exception e) {
                        LOG.debug("exception caught: {}", e.getMessage(), e);
                    }
                }
            }
            builder.endElement();
        }
    }

    private void serializeObject(final MemTreeBuilder builder, final Object object, final Set<String> omit) throws SAXException {
        switch (object) {
            case null -> {
            }
            case final List<?> list -> serializeList(builder, list, omit);
            case final TabularData tabularData -> serialize(builder, tabularData, omit);
            case final CompositeData[] compositeData -> serialize(builder, compositeData, omit);
            case final CompositeData compositeData -> serialize(builder, compositeData, omit);
            case final Object[] objects -> serialize(builder, objects, omit);
            default -> builder.characters(object.toString());
        }

    }

    private void serializeList(final MemTreeBuilder builder, final List<?> data, final Set<String> omit) throws SAXException {
        for (final Object item : data) {
            builder.startElement(MODEL_ROW_ELEMENT, null);
            serializeJavaBean(builder, item, omit);
            builder.endElement();
        }
    }

    private void serializeJavaBean(final MemTreeBuilder builder, final Object bean, final Set<String> omit) throws SAXException {
        if (bean == null) {
            return;
        }
        if (bean instanceof CompositeData compositeData) {
            serialize(builder, compositeData, omit);
            return;
        }
        try {
            final BeanInfo info = Introspector.getBeanInfo(bean.getClass(), Object.class);
            for (final PropertyDescriptor property : info.getPropertyDescriptors()) {
                if (property.getReadMethod() == null || "class".equals(property.getName())
                        || omit.contains(property.getName())) {
                    continue;
                }
                final Object value = property.getReadMethod().invoke(bean);
                final String propertyName = property.getName();
                final String xmlName = propertyName.substring(0, 1).toUpperCase(Locale.ROOT) + propertyName.substring(1);
                final QName qname = new QName(xmlName, JMX_NAMESPACE, JMX_PREFIX);
                builder.startElement(qname, null);
                serializeObject(builder, value, omit);
                builder.endElement();
            }
        } catch (ReflectiveOperationException | java.beans.IntrospectionException e) {
            builder.characters(bean.toString());
        }
    }

    private void serialize(final MemTreeBuilder builder, final Object[] data, final Set<String> omit) throws SAXException {
        for (final Object o : data) {
            serializeObject(builder, o, omit);
        }
    }

    private void serialize(final MemTreeBuilder builder, final CompositeData data, final Set<String> omit) throws SAXException {
        final CompositeType type = data.getCompositeType();
        for (final String key : type.keySet()) {
            if (omit.contains(key)) {
                continue;
            }
            final QName qname = new QName(key, JMX_NAMESPACE, JMX_PREFIX);
            builder.startElement(qname, null);
            serializeObject(builder, data.get(key), omit);
            builder.endElement();
        }
    }

    private void serialize(final MemTreeBuilder builder, final TabularData data, final Set<String> omit) throws SAXException {
        final CompositeType rowType = data.getTabularType().getRowType();
        for (final Object rowObj : data.values()) {
            final CompositeData row = (CompositeData) rowObj;
            builder.startElement(ROW_ELEMENT, null);
            for (final String key : rowType.keySet()) {
                if (omit.contains(key)) {
                    continue;
                }
                final Object columnData = row.get(key);
                final QName columnQName = new QName(key, JMX_NAMESPACE, JMX_PREFIX);
                builder.startElement(columnQName, null);
                serializeObject(builder, columnData, omit);
                builder.endElement();
            }
            builder.endElement();
        }
    }

    private void serialize(final MemTreeBuilder builder, final CompositeData[] array, final Set<String> omit) throws SAXException {
        for (final CompositeData data : array) {
            builder.startElement(ROW_ELEMENT, null);
            serialize(builder, data, omit);
            builder.endElement();
        }
    }

    private Object mapParameter(final String type, final String value) {
        return switch (type) {
            case "int", "java.lang.Integer" -> Integer.parseInt(value);
            case "long", "java.lang.Long" -> Long.parseLong(value);
            case "float", "java.lang.Float" -> Float.parseFloat(value);
            case "double", "java.lang.Double" -> Double.parseDouble(value);
            case "boolean", "java.lang.Boolean" -> Boolean.parseBoolean(value);
            default -> value;
        };
    }

    private record Ping(String instance, MBeanServerConnection connection) implements Callable<Long> {

        @Override
            public Long call() {
                try {
                    final ObjectName name = SanityReport.getName(instance);
                    return (Long) connection.invoke(name, "ping", new Object[]{Boolean.TRUE}, new String[]{boolean.class.getName()});
                } catch (final Exception e) {
                    LOG.warn(e.getMessage(), e);
                    return (long) SanityReport.PING_ERROR;
                }
            }
        }
}
