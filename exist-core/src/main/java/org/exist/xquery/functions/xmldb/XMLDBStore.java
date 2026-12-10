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

import java.io.IOException;
import java.io.InputStream;
import java.io.StringWriter;
import java.net.MalformedURLException;
import java.net.URI;
import java.net.URISyntaxException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Properties;

import org.apache.commons.io.output.UnsynchronizedByteArrayOutputStream;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import org.exist.security.ExternalAccess;
import org.exist.security.PermissionDeniedException;
import org.exist.source.UrlConnections;
import org.exist.storage.serializers.EXistOutputKeys;
import org.exist.util.FileUtils;
import org.exist.util.MimeTable;
import org.exist.util.MimeType;
import org.exist.util.StringInputSource;
import org.exist.util.io.TemporaryFileManager;
import org.exist.util.serializer.SAXSerializer;
import org.exist.xmldb.EXistResource;
import org.exist.xquery.Expression;
import org.exist.xquery.FunctionSignature;
import org.exist.xquery.XPathException;
import org.exist.xquery.XQueryContext;
import org.exist.xquery.value.AnyURIValue;
import org.exist.xquery.value.BinaryValue;
import org.exist.xquery.value.FunctionReturnSequenceType;
import org.exist.xquery.value.FunctionParameterSequenceType;
import org.exist.xquery.value.Item;
import org.exist.xquery.value.JavaObjectValue;
import org.exist.xquery.value.Sequence;
import org.exist.xquery.value.StringValue;
import org.exist.xquery.value.Type;
import org.xml.sax.ContentHandler;
import org.xml.sax.SAXException;
import org.xmldb.api.base.Collection;
import org.xmldb.api.base.Resource;
import org.xmldb.api.base.XMLDBException;
import org.xmldb.api.modules.BinaryResource;
import org.xmldb.api.modules.XMLResource;

import static org.exist.xquery.FunctionDSL.*;
import static org.exist.xquery.XPathException.execAndAddErrorIfMissing;
import static org.exist.xquery.functions.xmldb.XMLDBModule.functionSignature;
import static org.exist.xquery.functions.xmldb.XMLDBModule.functionSignatures;

/**
 * @author wolf
 */
public class XMLDBStore extends XMLDBAbstractCollectionManipulator {

    private static final Logger LOGGER = LogManager.getLogger(XMLDBStore.class);

    private static final FunctionParameterSequenceType FS_PARAM_COLLECTION_URI = param("collection-uri", Type.STRING, "The collection URI");
    private static final FunctionParameterSequenceType FS_PARAM_RESOURCE_NAME = optParam("resource-name", Type.STRING, "The resource name");
    private static final FunctionParameterSequenceType FS_PARAM_CONTENTS = param("contents", Type.ITEM, "The contents");
    private static final FunctionParameterSequenceType FS_PARAM_MIME_TYPE = param("mime-type", Type.STRING,"The mime type");

    private static final FunctionReturnSequenceType FS_RETURN_PATH = returnsOpt(Type.STRING, "the path to new resource if sucessfully stored, otherwise the emtpty sequence");

    private static final Properties SERIALIZATION_PROPERTIES = new Properties();
    static {
        SERIALIZATION_PROPERTIES.setProperty(EXistOutputKeys.EXPAND_XINCLUDES, "no");
    }

    private static final String SCHEME_FILE = "file";

    private static final String FS_STORE_NAME = "store";
    static final FunctionSignature[] FS_STORE = functionSignatures(
            FS_STORE_NAME,
            "Stores a new resource into the database. The resource is stored  "
                    + "in the collection $collection-uri with the name $resource-name. "
                    + XMLDBModule.COLLECTION_URI
                    + " The contents $contents, is either a node, an xs:string, a Java file object or an xs:anyURI. "
                    + "A node will be serialized to SAX. It becomes the root node of the new "
                    + "document. If $contents is of type xs:anyURI, the resource is loaded "
                    + "from that URI. Loading from the server's file system requires the DBA role, "
                    + "loading from a remote URL requires it or membership of the group named by network-access-group in conf.xml. "
                    + "Returns the path to the new document if successfully stored, "
                    + "otherwise an XPathException is thrown.",
            FS_RETURN_PATH,
            arities(
                    arity(FS_PARAM_COLLECTION_URI, FS_PARAM_RESOURCE_NAME, FS_PARAM_CONTENTS),
                    arity(FS_PARAM_COLLECTION_URI, FS_PARAM_RESOURCE_NAME, FS_PARAM_CONTENTS, FS_PARAM_MIME_TYPE)
            )
    );

    private static final String FS_STORE_BINARY_NAME = "store-as-binary";
    static final FunctionSignature FS_STORE_BINARY = functionSignature(
            FS_STORE_BINARY_NAME,
            "Stores a new resource into the database. The resource is stored  "
                    + "in the collection $collection-uri with the name $resource-name. "
                    + XMLDBModule.COLLECTION_URI
                    + " The contents $contents, is either a node, an xs:string, a Java file object or an xs:anyURI. "
                    + "A node will be serialized to SAX. It becomes the root node of the new "
                    + "document. If $contents is of type xs:anyURI, the resource is loaded "
                    + "from that URI. Loading from the server's file system requires the DBA role, "
                    + "loading from a remote URL requires it or membership of the group named by network-access-group in conf.xml. "
                    + "Returns the path to the new document if successfully stored, "
                    + "otherwise an XPathException is thrown.",
            FS_RETURN_PATH,
            FS_PARAM_COLLECTION_URI, FS_PARAM_RESOURCE_NAME, FS_PARAM_CONTENTS
    );

    public XMLDBStore(XQueryContext context, FunctionSignature signature) {
        super(context, signature);
    }

    @Override
    public Sequence evalWithCollection(Collection collection, Sequence[] args, Sequence contextSequence) throws XPathException {

        final Expression expression = this;
        String docName = args[1].isEmpty() ? null : args[1].getStringValue();
        if (docName != null && docName.isEmpty()) {
            docName = null;
        } else if (docName != null) {
            final String localDocName = docName;
            docName = execAndAddErrorIfMissing(this, () -> new AnyURIValue(expression, localDocName).toXmldbURI().toString());
        }

        final Item item = args[2].itemAt(0);

        // determine the mime type
        final boolean storeAsBinary = isCalledAs(FS_STORE_BINARY_NAME);
        MimeType mimeType = null;
        if (getSignature().getArgumentCount() == 4) {
            final String strMimeType = args[3].getStringValue();
            mimeType = MimeTable.getInstance().getContentType(strMimeType);
        }

        if (mimeType == null && docName != null) {
            mimeType = MimeTable.getInstance().getContentTypeFor(docName);
        }

        if (mimeType == null) {
            mimeType = (storeAsBinary || !Type.subTypeOf(item.getType(), Type.NODE)) ? MimeType.BINARY_TYPE : MimeType.XML_TYPE;
        } else if (storeAsBinary) {
            mimeType = new MimeType(mimeType.getName(), MimeType.BINARY);
        }

        String resourceId = null;
        try {
            if (Type.subTypeOf(item.getType(), Type.JAVA_OBJECT)) {
                final Object obj = ((JavaObjectValue) item).getObject();
                switch (obj) {
                    case java.io.File file -> resourceId = loadFromFileSystem(collection, file.toPath(), docName, mimeType);
                    case Path path -> resourceId = loadFromFileSystem(collection, path, docName, mimeType);
                    case null, default -> {
                        LOGGER.error("Passed java object should be either a java.nio.file.Path or java.io.File");
                        throw new XPathException(this, "Passed java object should be either a java.nio.file.Path or java.io.File");
                    }
                }

            } else if (Type.subTypeOf(item.getType(), Type.ANY_URI)) {
                try {
                    final URI uri = new URI(item.getStringValue());
                    resourceId = loadFromURI(collection, uri, docName, mimeType);
                } catch (final URISyntaxException e) {
                    LOGGER.error("Invalid URI: {}", item.getStringValue());
                    throw new XPathException(this, "Invalid URI: " + item.getStringValue(), e);
                }

            } else {
                try (Resource resource = getResource(mimeType, collection, docName)) {
                    if (Type.subTypeOf(item.getType(), Type.STRING)) {
                        resource.setContent(item.getStringValue());
                    } else if (item.getType() == Type.BASE64_BINARY) {
                        final BinaryValue binaryValue = (BinaryValue) item;
                        if (mimeType.isXMLType()) {
                            // The content is binary but the target mime type is an XML type: parse the
                            // binary's bytes as an XML document. Setting the BinaryValue directly would
                            // leave the (XML) resource with no character/byte stream, and the store would
                            // later fail with an NPE when it tried to parse a null string as XML. Buffer
                            // the bytes into a re-readable StringInputSource: the xmldb:store route parses
                            // the source twice (validate, then store) and does not reset it between passes,
                            // so a single-shot stream would be drained on the second pass. Buffering costs
                            // nothing asymptotically here — storing XML parses the whole document into a
                            // DOM anyway — and StringInputSource yields a fresh (unsynchronized) stream on
                            // each read, letting the parser detect the encoding from the bytes.
                            final byte[] xmlBytes;
                            try (final UnsynchronizedByteArrayOutputStream baos = new UnsynchronizedByteArrayOutputStream()) {
                                binaryValue.streamBinaryTo(baos);
                                xmlBytes = baos.toByteArray();
                            } catch (final IOException e) {
                                throw new XPathException(this, "Unable to read binary content to store as XML: " + e.getMessage(), e);
                            }
                            resource.setContent(new StringInputSource(xmlBytes));
                        } else {
                            // Pass the BinaryValue through rather than .toJavaObject(), which reads the
                            // whole value into a heap byte[] (a multi-GB upload would OOM). The local
                            // resource keeps the BinaryValue and the store streams it via the
                            // (disk-backed by default) binary cache instead of materializing it.
                            //
                            // The resource is only lent the value: closing the resource (on exit from
                            // this try-with-resources) closes the value it was given, but the query
                            // that produced the value may still need to read it afterwards. Take a
                            // shared reference on the resource's behalf so its close() releases only
                            // that reference.
                            binaryValue.incrementSharedReferences();
                            resource.setContent(binaryValue);
                        }
                    } else if (Type.subTypeOf(item.getType(), Type.NODE)) {
                        if (mimeType.isXMLType()) {
                            final ContentHandler handler = ((XMLResource) resource).setContentAsSAX();
                            handler.startDocument();
                            item.toSAX(context.getBroker(), handler, SERIALIZATION_PROPERTIES);
                            handler.endDocument();
                        } else {
                            try (final StringWriter writer = new StringWriter()) {
                                final SAXSerializer serializer = new SAXSerializer();
                                serializer.setOutput(writer, null);
                                item.toSAX(context.getBroker(), serializer, SERIALIZATION_PROPERTIES);
                                resource.setContent(writer.toString());
                            } catch (final IOException e) {
                                LOGGER.error(e.getMessage(), e);
                            }
                        }
                    } else {
                        LOGGER.error("Data should be either a node or a string");
                        throw new XPathException(this, "Data should be either a node or a string");
                    }
                    ((EXistResource) resource).setMimeType(mimeType.getName());
                    collection.storeResource(resource);
                    resourceId = resource.getId();
                }
            }

        } catch (final XMLDBException e) {
            LOGGER.error(e.getMessage(), e);
            throw new XPathException(this,
                    "XMLDB reported an exception while storing document: " + e.getMessage(), e);

        } catch (final SAXException e) {
            LOGGER.error(e.getMessage());
            throw new XPathException(this, "SAX reported an exception while storing document", e);
        }

        if (resourceId == null) {
            return Sequence.EMPTY_SEQUENCE;

        } else {
            try {
                //TODO : use dedicated function in XmldbURI
                return new StringValue(collection.getName() + "/" + resourceId);
            } catch (final XMLDBException e) {
                LOGGER.error(e.getMessage());
                throw new XPathException(this, "XMLDB reported an exception while retrieving the stored document", e);
            }
        }
    }

    private Resource getResource(MimeType mimeType, Collection collection, String docName) throws XMLDBException {
        if (mimeType.isXMLType()) {
            return collection.createResource(docName, XMLResource.class);
        } else {
            return collection.createResource(docName, BinaryResource.class);
        }
    }

    private String loadFromURI(final Collection collection, final URI uri, final String docName, final MimeType mimeType)
            throws XPathException {
        // the content is read on behalf of the calling user: decide before anything is opened
        try {
            ExternalAccess.check(context.getBroker(), uri, ExternalAccess.Mode.READ);
        } catch (final PermissionDeniedException e) {
            throw new XPathException(this, e.getMessage());
        }

        String resourceId;
        if (SCHEME_FILE.equalsIgnoreCase(uri.getScheme())) {
            final String path = uri.getPath();
            if (path == null) {
                throw new XPathException(this, "Cannot read from URI: " + uri.toASCIIString());
            }
            final Path file = Path.of(path);
            if (!Files.isReadable(file)) {
                throw new XPathException(this, "Cannot read path: " + path);
            }
            resourceId = loadFromFile(collection, file, docName, mimeType);

        } else {
            final TemporaryFileManager temporaryFileManager = TemporaryFileManager.getInstance();
            Path temp = null;
            try {
                temp = temporaryFileManager.getTemporaryFile();
                try (final InputStream is = UrlConnections.openStream(context.getBroker(), uri.toURL())) {
                    Files.copy(is, temp, StandardCopyOption.REPLACE_EXISTING);
                    resourceId = loadFromFile(collection, temp, docName, mimeType);
                } finally {
                    if(temp != null) {
                        temporaryFileManager.returnTemporaryFile(temp);
                    }
                }
            } catch (final MalformedURLException | IllegalArgumentException e) {
                // IllegalArgumentException: the URI is not absolute
                throw new XPathException(this, "Malformed URL: " + uri.toString(), e);

            } catch (final PermissionDeniedException e) {
                throw new XPathException(this, e.getMessage());

            } catch (final IOException e) {
                throw new XPathException(this, "IOException while reading from URL: " + uri.toString(), e);
            }
        }
        return resourceId;
    }

    /**
     * Store a file which the query named itself, as a Java object.
     */
    private String loadFromFileSystem(final Collection collection, final Path file, final String docName, final MimeType mimeType)
            throws XPathException {
        try {
            ExternalAccess.check(context.getBroker(), file, ExternalAccess.Mode.READ);
        } catch (final PermissionDeniedException e) {
            throw new XPathException(this, e.getMessage());
        }
        return loadFromFile(collection, file, docName, mimeType);
    }

    private String loadFromFile(final Collection collection, final Path file, String docName, final MimeType mimeType)
            throws XPathException {
        if (!Files.isDirectory(file)) {
            if (docName == null) {
                docName = FileUtils.fileName(file);
            }

            try (final Resource resource = getResource(mimeType, collection, docName)){
                ((EXistResource) resource).setMimeType(mimeType.getName());
                resource.setContent(file);
                collection.storeResource(resource);
                return resource.getId();
            } catch (final XMLDBException e) {
                throw new XPathException(this, "Could not store file " + file.toAbsolutePath()
                        + ": " + e.getMessage(), e);
            }

        } else {
            throw new XPathException(this, file.toAbsolutePath() + " does not point to a file");
        }
    }
}
