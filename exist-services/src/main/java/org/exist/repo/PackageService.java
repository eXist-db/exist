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
package org.exist.repo;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.core.JsonToken;
import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;
import org.exist.security.ExternalAccess;
import org.exist.security.PermissionDeniedException;
import org.exist.storage.BrokerPool;
import org.exist.storage.DBBroker;
import org.exist.storage.txn.Txn;
import org.exist.util.io.TemporaryFileManager;
import org.expath.pkg.repo.*;
import org.expath.pkg.repo.Package;
import org.expath.pkg.repo.tui.BatchUserInteraction;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import org.jspecify.annotations.Nullable;
import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import java.io.IOException;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Business logic for package management operations.
 * Used by {@link org.exist.http.servlets.PackageManagementServlet} to provide
 * a built-in REST API for package CRUD that does not depend on any XAR package.
 */
public class PackageService {
    private static final Logger LOG = LogManager.getLogger(PackageService.class);

    private static final String PKG_NAMESPACE = "http://expath.org/ns/pkg";
    private static final String REPO_NAMESPACE = "http://exist-db.org/xquery/repo";

    /** At most this many registry lookups run at once during an update check. */
    private static final int UPDATE_CHECK_THREADS = 4;
    /** The whole update check gives up on lookups still running after this long. */
    private static final Duration UPDATE_CHECK_TIMEOUT = Duration.ofSeconds(60);

    private static final JsonFactory JSON_FACTORY = new JsonFactory();

    /**
     * List all installed packages with metadata.
     *
     * @param pool the broker pool to retrieve the package repository from
     * @return a list of maps containing package metadata
     * @throws PackageException if the package repository cannot be read
     */
    public List<Map<String, Object>> listPackages(final BrokerPool pool) throws PackageException {
        final Optional<ExistRepository> maybeRepo = pool.getExpathRepo();
        if (maybeRepo.isEmpty()) {
            return Collections.emptyList();
        }
        final ExistRepository repo = maybeRepo.get();
        final List<Map<String, Object>> result = new ArrayList<>();
        for (final Packages packages : repo.listPackages()) {
            final Package pkg = packages.latest();
            result.add(buildPackageInfo(pkg));
        }
        return result;
    }

    /**
     * Get metadata for a single package by name (URI) or abbreviation.
     */
    @Nullable
    public Map<String, Object> getPackage(final BrokerPool pool, final String nameOrAbbrev) throws PackageException {
        final Package pkg = resolvePackage(pool, nameOrAbbrev);
        if (pkg == null) {
            return null;
        }
        return buildPackageInfo(pkg);
    }

    /**
     * Get a package icon file.
     * Returns a two-element array: [byte[], contentType] or null if no icon found.
     */
    @Nullable
    public Object[] getPackageIcon(final BrokerPool pool, final String nameOrAbbrev) throws PackageException, IOException {
        final Package pkg = resolvePackage(pool, nameOrAbbrev);
        if (pkg == null) {
            return null;
        }
        final Path pkgDir = getPackageDir(pkg);
        // Try common icon filenames
        for (final String iconName : new String[]{"icon.png", "icon.svg", "icon.jpg", "icon.gif"}) {
            final Path iconFile = pkgDir.resolve(iconName);
            if (Files.isReadable(iconFile)) {
                final String contentType;
                if (iconName.endsWith(".svg")) {
                    contentType = "image/svg+xml";
                } else if (iconName.endsWith(".png")) {
                    contentType = "image/png";
                } else if (iconName.endsWith(".jpg")) {
                    contentType = "image/jpeg";
                } else {
                    contentType = "image/gif";
                }
                return new Object[]{Files.readAllBytes(iconFile), contentType};
            }
        }
        return null;
    }

    /**
     * Install a package from a remote registry.
     */
    public Map<String, Object> installFromRegistry(final DBBroker broker, final Txn transaction,
                                                    final String name, final String registryUrl,
                                                    @Nullable final String version) throws PackageException, IOException {
        try {
            ExternalAccess.check(broker, registryUrl, ExternalAccess.Mode.READ);
        } catch (final PermissionDeniedException e) {
            throw new PackageException(e.getMessage(), e);
        }

        // Build version constraint
        PackageLoader.Version pkgVersion = null;
        if (version != null && !version.isEmpty()) {
            pkgVersion = new PackageLoader.Version(version, true);
        }

        // the loader deletes the package and any dependencies it downloads once the installation is done
        final Optional<String> target;
        try (final RepoPackageLoader loader = new RepoPackageLoader(registryUrl)) {
            final XarSource xar = loader.load(name, pkgVersion);
            if (xar == null) {
                throw new PackageException("Package not found in registry: " + name);
            }
            target = new Deployment().installAndDeploy(broker, transaction, xar, loader);
        }

        final Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "ok");
        result.put("name", name);
        target.ifPresent(t -> result.put("target", t));
        return result;
    }

    /**
     * Install a package from an uploaded XAR file.
     */
    public Map<String, Object> installFromUpload(final DBBroker broker, final Txn transaction,
                                                  final InputStream xarStream) throws PackageException, IOException {
        // Save to a temporary file, deleted once the installation has read it
        final TemporaryFileManager tempManager = TemporaryFileManager.getInstance();
        final Path tempFile = tempManager.getTemporaryFile();
        final Optional<String> target;
        final String name;
        try {
            Files.copy(xarStream, tempFile, StandardCopyOption.REPLACE_EXISTING);

            final XarFileSource xarSource = new XarFileSource(tempFile);
            final Deployment deployment = new Deployment();
            target = deployment.installAndDeploy(broker, transaction, xarSource, null);

            // Read package name from the XAR descriptor
            final Optional<org.exist.dom.memtree.DocumentImpl> descriptor = deployment.getDescriptor(broker, xarSource);
            name = descriptor.map(d -> d.getDocumentElement().getAttribute("name")).orElse("unknown");
        } finally {
            tempManager.returnTemporaryFile(tempFile);
        }

        final Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "ok");
        result.put("name", name);
        target.ifPresent(t -> result.put("target", t));
        return result;
    }

    /**
     * Remove (undeploy + delete) a package.
     */
    public Map<String, Object> removePackage(final DBBroker broker, final Txn transaction,
                                              final String nameOrAbbrev) throws PackageException {
        final BrokerPool pool = broker.getBrokerPool();
        final Package pkg = resolvePackage(pool, nameOrAbbrev);
        if (pkg == null) {
            throw new PackageException("Package not found: " + nameOrAbbrev);
        }
        final String pkgName = pkg.getName();

        final Optional<ExistRepository> maybeRepo = pool.getExpathRepo();
        if (maybeRepo.isEmpty()) {
            throw new PackageException("EXPath repository not available");
        }

        // Undeploy (remove database resources)
        final Deployment deployment = new Deployment();
        deployment.undeploy(broker, transaction, pkgName, maybeRepo);

        // Remove from repository
        maybeRepo.get().removePackage(pkgName, false, new BatchUserInteraction());
        maybeRepo.get().reportAction(ExistRepository.Action.UNINSTALL, pkgName);

        // Clear XQuery cache
        pool.getXQueryPool().clear();

        final Map<String, Object> result = new LinkedHashMap<>();
        result.put("status", "ok");
        result.put("name", pkgName);
        return result;
    }

    /**
     * Find packages that depend on the given package.
     */
    public List<String> findDependents(final BrokerPool pool, final String packageName) throws PackageException {
        final Optional<ExistRepository> maybeRepo = pool.getExpathRepo();
        if (maybeRepo.isEmpty()) {
            return Collections.emptyList();
        }
        final ExistRepository repo = maybeRepo.get();
        final List<String> dependents = new ArrayList<>();

        for (final Packages packages : repo.listPackages()) {
            final Package pkg = packages.latest();
            if (pkg.getName().equals(packageName)) {
                continue;
            }
            // Read expath-pkg.xml to check dependencies
            final Path pkgDir = getPackageDir(pkg);
            final Path expathFile = pkgDir.resolve("expath-pkg.xml");
            if (Files.isReadable(expathFile)) {
                try {
                    final Document doc = parseXml(expathFile);
                    final NodeList deps = doc.getElementsByTagNameNS(PKG_NAMESPACE, "dependency");
                    for (int i = 0; i < deps.getLength(); i++) {
                        final Element dep = (Element) deps.item(i);
                        if (packageName.equals(dep.getAttribute("package"))) {
                            dependents.add(pkg.getName());
                            break;
                        }
                    }
                } catch (final Exception e) {
                    LOG.warn("Failed to parse expath-pkg.xml for package {}", pkg.getName(), e);
                }
            }
        }
        return dependents;
    }

    /**
     * Check a remote registry for available updates.
     */
    public List<Map<String, Object>> checkUpdates(final BrokerPool pool, final String registryUrl) throws PackageException {
        final Optional<ExistRepository> maybeRepo = pool.getExpathRepo();
        if (maybeRepo.isEmpty()) {
            return Collections.emptyList();
        }
        final ExistRepository repo = maybeRepo.get();
        final String findUrl = registryUrl + "/find";
        final String processorVersion = org.exist.ExistSystemProperties.getInstance()
                .getExistSystemProperty(org.exist.ExistSystemProperties.PROP_PRODUCT_VERSION, "7.0.0");

        final List<Package> candidates = new ArrayList<>();
        for (final Packages packages : repo.listPackages()) {
            final Package pkg = packages.latest();
            if (pkg.getAbbrev() != null && pkg.getVersion() != null) {
                candidates.add(pkg);
            }
        }
        if (candidates.isEmpty()) {
            return Collections.emptyList();
        }

        // Each lookup is independent and may wait up to its connect and read timeouts on a slow
        // registry, so run a few at a time, and bound the whole check rather than each lookup alone.
        final ExecutorService executor = Executors.newFixedThreadPool(Math.min(UPDATE_CHECK_THREADS, candidates.size()));
        try {
            final List<Future<Optional<Map<String, Object>>>> lookups = new ArrayList<>(candidates.size());
            for (final Package pkg : candidates) {
                lookups.add(executor.submit(() -> checkUpdate(pkg, findUrl, processorVersion)));
            }
            final long deadline = System.nanoTime() + UPDATE_CHECK_TIMEOUT.toNanos();
            final List<Map<String, Object>> updates = new ArrayList<>();
            for (int i = 0; i < lookups.size(); i++) {
                final Future<Optional<Map<String, Object>>> lookup = lookups.get(i);
                try {
                    lookup.get(Math.max(0, deadline - System.nanoTime()), TimeUnit.NANOSECONDS).ifPresent(updates::add);
                } catch (final TimeoutException e) {
                    lookup.cancel(true);
                    LOG.debug("Update check for package {} did not finish in time", candidates.get(i).getAbbrev());
                } catch (final ExecutionException e) {
                    LOG.debug("Update check for package {} failed: {}", candidates.get(i).getAbbrev(), e.getMessage());
                } catch (final InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            return updates;
        } finally {
            executor.shutdownNow();
        }
    }

    /**
     * Asks the registry for the latest version of one package.
     *
     * @return the update record if the registry offers a different version, otherwise empty
     */
    private static Optional<Map<String, Object>> checkUpdate(final Package pkg, final String findUrl,
                                                             final String processorVersion) {
        final String abbrev = pkg.getAbbrev();
        final String installed = pkg.getVersion();
        try {
            final String queryUrl = findUrl
                    + "?abbrev=" + URLEncoder.encode(abbrev, StandardCharsets.UTF_8)
                    + "&processor=http://exist-db.org"
                    + "&info=true"
                    + "&processorVersion=" + URLEncoder.encode(processorVersion, StandardCharsets.UTF_8);

            final HttpURLConnection conn = (HttpURLConnection) URI.create(queryUrl).toURL().openConnection();
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(10_000);
            conn.setRequestProperty("Accept", "application/json");
            conn.connect();

            if (conn.getResponseCode() == 200) {
                // Parse the simple JSON response to extract version
                // The response format is: {"version": "x.y.z", ...}
                final String body;
                try (final InputStream is = conn.getInputStream()) {
                    body = new String(is.readAllBytes(), StandardCharsets.UTF_8);
                }
                final String available = extractJsonStringValue(body, "version");
                if (available != null && !available.equals(installed)) {
                    final Map<String, Object> update = new LinkedHashMap<>();
                    update.put("name", pkg.getName());
                    update.put("abbrev", abbrev);
                    update.put("installed", installed);
                    update.put("available", available);
                    return Optional.of(update);
                }
            }
        } catch (final IOException e) {
            LOG.debug("Failed to check updates for package {}: {}", abbrev, e.getMessage());
        }
        return Optional.empty();
    }

    // --- Private helpers ---

    @Nullable
    private Package resolvePackage(final BrokerPool pool, final String nameOrAbbrev) throws PackageException {
        final Optional<ExistRepository> maybeRepo = pool.getExpathRepo();
        if (maybeRepo.isEmpty()) {
            return null;
        }
        final ExistRepository repo = maybeRepo.get();

        // Try as package name (URI) first
        final Packages byName = repo.getParentRepo().getPackages(nameOrAbbrev);
        if (byName != null) {
            return byName.latest();
        }

        // Try as abbreviation
        for (final Packages packages : repo.listPackages()) {
            final Package pkg = packages.latest();
            if (nameOrAbbrev.equals(pkg.getAbbrev())) {
                return pkg;
            }
        }
        return null;
    }

    private Path getPackageDir(final Package pkg) {
        final FileSystemStorage.FileSystemResolver resolver =
                (FileSystemStorage.FileSystemResolver) pkg.getResolver();
        return resolver.resolveResourceAsFile("");
    }

    private Map<String, Object> buildPackageInfo(final Package pkg) {
        final Map<String, Object> info = new LinkedHashMap<>();
        info.put("name", pkg.getName());
        info.put("abbrev", pkg.getAbbrev());
        info.put("version", pkg.getVersion());

        // Read additional metadata from descriptors on the filesystem
        final Path pkgDir = getPackageDir(pkg);
        readExpathMetadata(pkgDir, info);
        readRepoMetadata(pkgDir, info);
        return info;
    }

    private void readExpathMetadata(final Path pkgDir, final Map<String, Object> info) {
        final Path expathFile = pkgDir.resolve("expath-pkg.xml");
        if (!Files.isReadable(expathFile)) {
            return;
        }
        try {
            final Document doc = parseXml(expathFile);
            final Element root = doc.getDocumentElement();
            // Title
            final NodeList titles = root.getElementsByTagNameNS(PKG_NAMESPACE, "title");
            if (titles.getLength() > 0) {
                info.put("title", titles.item(0).getTextContent());
            }
            // Dependencies
            final NodeList deps = root.getElementsByTagNameNS(PKG_NAMESPACE, "dependency");
            final List<Map<String, String>> depList = new ArrayList<>();
            for (int i = 0; i < deps.getLength(); i++) {
                depList.add(readDependency((Element) deps.item(i)));
            }
            info.put("dependencies", depList);
        } catch (final Exception e) {
            LOG.debug("Failed to read expath-pkg.xml from {}", pkgDir, e);
        }
    }

    /** Extracts the recognized attributes of a single expath {@code <dependency>} element into a map. */
    private static Map<String, String> readDependency(final Element dep) {
        final Map<String, String> depInfo = new LinkedHashMap<>();
        putAttributeIfPresent(dep, "package", "package", depInfo);
        putAttributeIfPresent(dep, "processor", "processor", depInfo);
        putAttributeIfPresent(dep, "semver-min", "semverMin", depInfo);
        putAttributeIfPresent(dep, "semver-max", "semverMax", depInfo);
        putAttributeIfPresent(dep, "semver", "semver", depInfo);
        putAttributeIfPresent(dep, "version", "version", depInfo);
        return depInfo;
    }

    /** Copies {@code attr} from {@code dep} into {@code target} under {@code key} when the attribute is non-empty. */
    private static void putAttributeIfPresent(final Element dep, final String attr, final String key,
            final Map<String, String> target) {
        final String value = dep.getAttribute(attr);
        if (!value.isEmpty()) {
            target.put(key, value);
        }
    }

    private void readRepoMetadata(final Path pkgDir, final Map<String, Object> info) {
        final Path repoFile = pkgDir.resolve("repo.xml");
        if (!Files.isReadable(repoFile)) {
            return;
        }
        try {
            final Document doc = parseXml(repoFile);
            final Element root = doc.getDocumentElement();
            setTextElement(root, REPO_NAMESPACE, "description", "description", info);
            setTextElement(root, REPO_NAMESPACE, "website", "website", info);
            setTextElement(root, REPO_NAMESPACE, "license", "license", info);
            setTextElement(root, REPO_NAMESPACE, "type", "type", info);
            setTextElement(root, REPO_NAMESPACE, "target", "target", info);
            setTextElement(root, REPO_NAMESPACE, "deployed", "deployed", info);
            // Authors
            final NodeList authors = root.getElementsByTagNameNS(REPO_NAMESPACE, "author");
            if (authors.getLength() > 0) {
                final List<String> authorList = new ArrayList<>();
                for (int i = 0; i < authors.getLength(); i++) {
                    authorList.add(authors.item(i).getTextContent().trim());
                }
                info.put("authors", authorList);
            }
        } catch (final Exception e) {
            LOG.debug("Failed to read repo.xml from {}", pkgDir, e);
        }
    }

    private void setTextElement(final Element root, final String ns, final String localName,
                                final String key, final Map<String, Object> info) {
        final NodeList nodes = root.getElementsByTagNameNS(ns, localName);
        if (nodes.getLength() > 0) {
            final String value = nodes.item(0).getTextContent().trim();
            if (!value.isEmpty()) {
                info.put(key, value);
            }
        }
    }

    private Document parseXml(final Path file) throws Exception {
        final DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        factory.setNamespaceAware(true);
        final DocumentBuilder builder = factory.newDocumentBuilder();
        return builder.parse(file.toFile());
    }

    /**
     * Simple extraction of a string value from a JSON object.
     * Avoids pulling in a JSON parsing library for this single use case.
     */
    @Nullable
    public static String extractJsonStringValue(final String json, final String key) {
        try (final JsonParser parser = JSON_FACTORY.createParser(json)) {
            if (parser.nextToken() != JsonToken.START_OBJECT) {
                return null;
            }
            // only the top-level members: a nested object's "name" is not the package's
            while (parser.nextToken() == JsonToken.FIELD_NAME) {
                final String fieldName = parser.currentName();
                final JsonToken value = parser.nextToken();
                if (fieldName.equals(key) && value == JsonToken.VALUE_STRING) {
                    return parser.getText();
                }
                parser.skipChildren();
            }
            return null;
        } catch (final IOException e) {
            return null;
        }
    }
}
