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
package org.exist.http.servlets;

import com.fasterxml.jackson.core.JsonGenerator;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.servlet.http.Part;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.EXistException;
import org.exist.repo.PackageService;
import org.exist.security.ExternalAccess;
import org.exist.security.PermissionDeniedException;
import org.exist.security.Subject;
import org.exist.storage.DBBroker;
import org.exist.storage.txn.Txn;
import org.expath.pkg.repo.PackageException;

import org.jspecify.annotations.Nullable;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Built-in REST API for package management.
 * <p>
 * This servlet provides package CRUD operations (list, get, install, remove,
 * update-check) as a built-in Java endpoint that does not depend on any XAR
 * package. This ensures package management remains available even during
 * package upgrades, solving the self-upgrade problem that affects XQuery-based
 * package management implementations.
 * </p>
 * <p>Endpoints:</p>
 * <ul>
 *   <li>GET /api/packages — list all installed packages</li>
 *   <li>GET /api/packages/{name} — get single package details</li>
 *   <li>GET /api/packages/{name}/icon — get package icon</li>
 *   <li>POST /api/packages/install — install from registry (JSON) or upload (multipart)</li>
 *   <li>POST /api/packages/update-check — check for available updates</li>
 *   <li>DELETE /api/packages/{name} — remove package</li>
 * </ul>
 */
public class PackageManagementServlet extends AbstractExistHttpServlet {

    private static final Logger LOG = LogManager.getLogger(PackageManagementServlet.class);

    private final PackageService packageService = new PackageService();

    @Override
    public Logger getLog() {
        return LOG;
    }

    @Override
    protected void doGet(final HttpServletRequest request, final HttpServletResponse response)
            throws ServletException, IOException {
        final Subject user = authenticate(request, response);
        if (user == null) {
            return;
        }

        final String pathInfo;
        try {
            pathInfo = decodePath(request.getPathInfo());
        } catch (final InvalidPathException e) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, "BAD_REQUEST", e.getMessage());
            return;
        }

        try {
            if (pathInfo == null || pathInfo.isEmpty() || pathInfo.equals("/")) {
                // GET /api/packages — list all
                handleListPackages(response);
            } else if (pathInfo.endsWith("/icon")) {
                // GET /api/packages/{name}/icon
                final String name = pathInfo.substring(1, Math.max(1, pathInfo.length() - "/icon".length()));
                if (name.isEmpty()) {
                    writeError(response, HttpServletResponse.SC_BAD_REQUEST,
                            "BAD_REQUEST", "Package name is required");
                } else {
                    handleGetIcon(response, name);
                }
            } else {
                // GET /api/packages/{name}
                final String name = pathInfo.substring(1);
                handleGetPackage(response, name);
            }
        } catch (final PackageException e) {
            writeError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    "PACKAGE_ERROR", e.getMessage());
        }
    }

    @Override
    protected void doPost(final HttpServletRequest request, final HttpServletResponse response)
            throws ServletException, IOException {
        final Subject user = authenticate(request, response);
        if (user == null) {
            return;
        }
        if (!user.hasDbaRole()) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN,
                    "FORBIDDEN", "DBA role required for package installation");
            return;
        }

        final String pathInfo;
        try {
            pathInfo = decodePath(request.getPathInfo());
        } catch (final InvalidPathException e) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, "BAD_REQUEST", e.getMessage());
            return;
        }

        try {
            if ("/install".equals(pathInfo)) {
                handleInstall(request, response, user);
            } else if ("/update-check".equals(pathInfo)) {
                handleUpdateCheck(request, response, user);
            } else {
                writeError(response, HttpServletResponse.SC_BAD_REQUEST,
                        "BAD_REQUEST", "Unknown POST endpoint: " + pathInfo);
            }
        } catch (final PackageException e) {
            writeError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    "PACKAGE_ERROR", e.getMessage());
        } catch (final EXistException e) {
            writeError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    "DATABASE_ERROR", e.getMessage());
        }
    }

    @Override
    protected void doDelete(final HttpServletRequest request, final HttpServletResponse response)
            throws ServletException, IOException {
        final Subject user = authenticate(request, response);
        if (user == null) {
            return;
        }
        if (!user.hasDbaRole()) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN,
                    "FORBIDDEN", "DBA role required for package removal");
            return;
        }

        final String pathInfo;
        try {
            pathInfo = decodePath(request.getPathInfo());
        } catch (final InvalidPathException e) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST, "BAD_REQUEST", e.getMessage());
            return;
        }
        if (pathInfo == null || pathInfo.length() <= 1) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST,
                    "BAD_REQUEST", "Package name required");
            return;
        }

        removePackage(request, response, user, pathInfo.substring(1));
    }

    /** DELETE /api/packages/{name}: refuses with 409 while other packages depend on it, unless forced. */
    private void removePackage(final HttpServletRequest request, final HttpServletResponse response,
            final Subject user, final String nameOrAbbrev) throws IOException {
        try {
            // Check for dependents first
            final List<String> dependents = packageService.findDependents(getPool(), nameOrAbbrev);
            final boolean force = "true".equals(request.getParameter("force"));
            if (!dependents.isEmpty() && !force) {
                writeDependentsConflict(response, nameOrAbbrev, dependents);
                return;
            }

            try (final DBBroker broker = getPool().get(Optional.of(user));
                 final Txn transaction = getPool().getTransactionManager().beginTransaction()) {
                final Map<String, Object> result = packageService.removePackage(broker, transaction, nameOrAbbrev);
                transaction.commit();
                writeJsonMap(response, HttpServletResponse.SC_OK, result);
            } catch (final EXistException e) {
                writeError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                        "DATABASE_ERROR", e.getMessage());
            }
        } catch (final PackageException e) {
            writePackageError(response, e);
        }
    }

    /**
     * Writes a 409 Conflict response listing the packages that still depend on the one being
     * removed (when removal was requested without {@code force=true}).
     */
    private void writeDependentsConflict(final HttpServletResponse response, final String nameOrAbbrev,
            final List<String> dependents) throws IOException {
        response.setStatus(HttpServletResponse.SC_CONFLICT);
        response.setContentType("application/json");
        try (final OutputStream os = response.getOutputStream();
             final JsonGenerator gen = createJsonGenerator(os)) {
            gen.writeStartObject();
            gen.writeStringField("status", "error");
            gen.writeStringField("code", "HAS_DEPENDENTS");
            gen.writeStringField("message", "Cannot remove: other packages depend on " + nameOrAbbrev);
            gen.writeArrayFieldStart("dependents");
            for (final String dep : dependents) {
                gen.writeString(dep);
            }
            gen.writeEndArray();
            gen.writeEndObject();
        }
    }

    /** Maps a {@link PackageException} raised during removal to a 404 (not found) or 500 response. */
    private void writePackageError(final HttpServletResponse response, final PackageException e) throws IOException {
        if (e.getMessage() != null && e.getMessage().contains("not found")) {
            writeError(response, HttpServletResponse.SC_NOT_FOUND,
                    "PACKAGE_NOT_FOUND", e.getMessage());
        } else {
            writeError(response, HttpServletResponse.SC_INTERNAL_SERVER_ERROR,
                    "PACKAGE_ERROR", e.getMessage());
        }
    }

    @Override
    protected void doOptions(final HttpServletRequest request, final HttpServletResponse response)
            throws ServletException, IOException {
        response.setHeader("Access-Control-Allow-Origin", "*");
        response.setHeader("Access-Control-Allow-Methods", "GET, POST, DELETE, OPTIONS");
        response.setHeader("Access-Control-Allow-Headers", "Content-Type, Authorization");
        response.setStatus(HttpServletResponse.SC_OK);
    }

    // --- Handler methods ---

    private void handleListPackages(final HttpServletResponse response)
            throws IOException, PackageException {
        final List<Map<String, Object>> packages = packageService.listPackages(getPool());
        response.setContentType("application/json");
        response.setStatus(HttpServletResponse.SC_OK);
        try (final OutputStream os = response.getOutputStream();
             final JsonGenerator gen = createJsonGenerator(os)) {
            gen.writeStartArray();
            for (final Map<String, Object> pkg : packages) {
                writeMapAsJson(gen, pkg);
            }
            gen.writeEndArray();
        }
    }

    private void handleGetPackage(final HttpServletResponse response, final String nameOrAbbrev)
            throws IOException, PackageException {
        final Map<String, Object> pkg = packageService.getPackage(getPool(), nameOrAbbrev);
        if (pkg == null) {
            writeError(response, HttpServletResponse.SC_NOT_FOUND,
                    "PACKAGE_NOT_FOUND", "Package not found: " + nameOrAbbrev);
            return;
        }
        writeJsonMap(response, HttpServletResponse.SC_OK, pkg);
    }

    private void handleGetIcon(final HttpServletResponse response, final String nameOrAbbrev)
            throws IOException, PackageException {
        final Object[] icon = packageService.getPackageIcon(getPool(), nameOrAbbrev);
        if (icon == null) {
            writeError(response, HttpServletResponse.SC_NOT_FOUND,
                    "ICON_NOT_FOUND", "No icon found for package: " + nameOrAbbrev);
            return;
        }
        response.setContentType((String) icon[1]);
        response.setStatus(HttpServletResponse.SC_OK);
        try (final OutputStream os = response.getOutputStream()) {
            os.write((byte[]) icon[0]);
        }
    }

    private void handleInstall(final HttpServletRequest request, final HttpServletResponse response,
                                final Subject user)
            throws IOException, PackageException, EXistException {
        final String contentType = request.getContentType();

        if (contentType != null && contentType.startsWith("multipart/")) {
            // Upload a XAR file
            handleInstallUpload(request, response, user);
        } else {
            // Install from registry (JSON body)
            handleInstallFromRegistry(request, response, user);
        }
    }

    private void handleInstallFromRegistry(final HttpServletRequest request,
                                            final HttpServletResponse response,
                                            final Subject user)
            throws IOException, PackageException, EXistException {
        // Parse JSON body manually (avoid adding a JSON parsing dependency)
        final String body;
        try (final InputStream is = request.getInputStream()) {
            body = new String(is.readAllBytes(), StandardCharsets.UTF_8);
        }
        final String name = PackageService.extractJsonStringValue(body, "name");
        final String url = PackageService.extractJsonStringValue(body, "url");
        final String version = PackageService.extractJsonStringValue(body, "version");

        if (name == null || name.isEmpty() || url == null || url.isEmpty()) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST,
                    "BAD_REQUEST", "Missing required fields: name, url");
            return;
        }

        try (final DBBroker broker = getPool().get(Optional.of(user));
             final Txn transaction = getPool().getTransactionManager().beginTransaction()) {
            final Map<String, Object> result = packageService.installFromRegistry(
                    broker, transaction, name, url, version);
            transaction.commit();
            writeJsonMap(response, HttpServletResponse.SC_OK, result);
        }
    }

    private void handleInstallUpload(final HttpServletRequest request,
                                      final HttpServletResponse response,
                                      final Subject user)
            throws IOException, PackageException, EXistException {
        final Part xarPart;
        try {
            xarPart = request.getPart("xar");
        } catch (final IllegalStateException e) {
            // the container rejects an upload over its configured max-file-size / max-request-size
            writeError(response, HttpServletResponse.SC_REQUEST_ENTITY_TOO_LARGE,
                    "PAYLOAD_TOO_LARGE", "Upload exceeds the configured size limit: " + e.getMessage());
            return;
        } catch (final ServletException e) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST,
                    "BAD_REQUEST", "Failed to process multipart upload: " + e.getMessage());
            return;
        }
        if (xarPart == null) {
            writeError(response, HttpServletResponse.SC_BAD_REQUEST,
                    "BAD_REQUEST", "Missing 'xar' file part in multipart upload");
            return;
        }
        try (final InputStream is = xarPart.getInputStream();
             final DBBroker broker = getPool().get(Optional.of(user));
             final Txn transaction = getPool().getTransactionManager().beginTransaction()) {
            final Map<String, Object> result = packageService.installFromUpload(
                    broker, transaction, is);
            transaction.commit();
            writeJsonMap(response, HttpServletResponse.SC_OK, result);
        }
    }

    private void handleUpdateCheck(final HttpServletRequest request,
                                    final HttpServletResponse response,
                                    final Subject user)
            throws IOException, PackageException {
        // Parse optional JSON body for registry URL
        String registryUrl = "https://exist-db.org/exist/apps/public-repo";
        final String contentType = request.getContentType();
        if (contentType != null && contentType.contains("json")) {
            final String body;
            try (final InputStream is = request.getInputStream()) {
                body = new String(is.readAllBytes(), StandardCharsets.UTF_8);
            }
            final String url = PackageService.extractJsonStringValue(body, "registry");
            if (url != null && !url.isEmpty()) {
                registryUrl = url;
            }
        }

        try {
            ExternalAccess.check(user, ExternalAccess.NetworkAccessGroup.from(getPool().getConfiguration()), registryUrl, ExternalAccess.Mode.READ);
        } catch (final PermissionDeniedException e) {
            writeError(response, HttpServletResponse.SC_FORBIDDEN, "FORBIDDEN", e.getMessage());
            return;
        }

        final List<Map<String, Object>> updates = packageService.checkUpdates(getPool(), registryUrl);
        response.setContentType("application/json");
        response.setStatus(HttpServletResponse.SC_OK);
        try (final OutputStream os = response.getOutputStream();
             final JsonGenerator gen = createJsonGenerator(os)) {
            gen.writeStartObject();
            gen.writeStringField("registry", registryUrl);
            gen.writeArrayFieldStart("updates");
            for (final Map<String, Object> update : updates) {
                writeMapAsJson(gen, update);
            }
            gen.writeEndArray();
            gen.writeEndObject();
        }
    }

    // --- JSON helpers ---

    private JsonGenerator createJsonGenerator(final OutputStream os) throws IOException {
        final com.fasterxml.jackson.core.JsonFactory factory = new com.fasterxml.jackson.core.JsonFactory();
        final JsonGenerator gen = factory.createGenerator(os);
        gen.useDefaultPrettyPrinter();
        return gen;
    }

    private void writeError(final HttpServletResponse response, final int statusCode,
                             final String code, final String message) throws IOException {
        response.setContentType("application/json");
        response.setStatus(statusCode);
        try (final OutputStream os = response.getOutputStream();
             final JsonGenerator gen = createJsonGenerator(os)) {
            gen.writeStartObject();
            gen.writeStringField("status", "error");
            gen.writeStringField("code", code);
            gen.writeStringField("message", message);
            gen.writeEndObject();
        }
    }

    private void writeJsonMap(final HttpServletResponse response, final int statusCode,
                               final Map<String, Object> data) throws IOException {
        response.setContentType("application/json");
        response.setStatus(statusCode);
        try (final OutputStream os = response.getOutputStream();
             final JsonGenerator gen = createJsonGenerator(os)) {
            writeMapAsJson(gen, data);
        }
    }

    @SuppressWarnings("unchecked")
    private void writeMapAsJson(final JsonGenerator gen, final Map<String, Object> map) throws IOException {
        gen.writeStartObject();
        for (final Map.Entry<String, Object> entry : map.entrySet()) {
            final String key = entry.getKey();
            final Object value = entry.getValue();
            switch (value) {
                case null -> gen.writeNullField(key);
                case String s -> gen.writeStringField(key, s);
                case Boolean b -> gen.writeBooleanField(key, b);
                case Number n -> gen.writeNumberField(key, n.longValue());
                case List<?> list -> {
                    gen.writeArrayFieldStart(key);
                    for (final Object item : list) {
                        switch (item) {
                            case Map<?, ?> itemMap -> writeMapAsJson(gen, (Map<String, Object>) itemMap);
                            case String s -> gen.writeString(s);
                            default -> gen.writeString(String.valueOf(item));
                        }
                    }
                    gen.writeEndArray();
                }
                case Map<?, ?> nested -> {
                    gen.writeFieldName(key);
                    writeMapAsJson(gen, (Map<String, Object>) nested);
                }
                default -> gen.writeStringField(key, String.valueOf(value));
            }
        }
        gen.writeEndObject();
    }

    /**
     * Decodes the path info. It arrives still percent-encoded, because the controller forwards the
     * request with a path taken from the raw request URI, and package names are usually URIs, so
     * {@code /api/packages/http%3A%2F%2Fexist-db.org%2Fapps%2Fdashboard} has to be decoded. Only
     * percent escapes are decoded: in a path, unlike a form body, {@code +} is a literal plus.
     *
     * @throws InvalidPathException if the path contains a malformed percent escape
     */
    private static @Nullable String decodePath(@Nullable final String pathInfo) throws InvalidPathException {
        if (pathInfo == null) {
            return null;
        }
        try {
            return URLDecoder.decode(pathInfo.replace("+", "%2B"), StandardCharsets.UTF_8);
        } catch (final IllegalArgumentException e) {
            throw new InvalidPathException("Malformed percent escape in path: " + pathInfo);
        }
    }

    /** A request path that cannot be decoded, answered with 400. */
    private static final class InvalidPathException extends Exception {
        private static final long serialVersionUID = 1L;

        InvalidPathException(final String message) {
            super(message);
        }
    }
}
