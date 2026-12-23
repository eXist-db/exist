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
package org.exist.vector;

import org.apache.logging.log4j.LogManager;
import org.apache.logging.log4j.Logger;

import org.jspecify.annotations.NonNull;
import org.jspecify.annotations.Nullable;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Singleton service that provides {@link VectorEmbeddingProvider} instances by model ID.
 * Loads providers lazily and caches them.
 */
public final class VectorEmbeddingService {

  private static final Logger LOG = LogManager.getLogger(VectorEmbeddingService.class);

  private static volatile VectorEmbeddingService instance;

  private final Map<String, VectorEmbeddingProvider> cache = new ConcurrentHashMap<>();
  private final Set<String> failed = Collections.newSetFromMap(new ConcurrentHashMap<>());

  private VectorEmbeddingService() {
  }

  /**
   * Returns the singleton instance.
   *
   * @return the singleton instance
   */
  @NonNull
  public static VectorEmbeddingService getInstance() {
    VectorEmbeddingService s = instance;
    if (s == null) {
      synchronized (VectorEmbeddingService.class) {
        s = instance;
        if (s == null) {
          s = instance = new VectorEmbeddingService();
        }
      }
    }
    return s;
  }

  /**
   * Returns a provider for the given model ID. Delegates to
   * {@link #getProvider(String, String, int, String)} with null apiKey.
   *
   * @param modelId   model identifier
   * @param pathOrUrl local path, HuggingFace URL, or API base URL
   * @param dimension expected embedding dimension
   * @return provider, or null if the model could not be loaded
   */
  @Nullable
  public VectorEmbeddingProvider getProvider(@NonNull final String modelId,
      @Nullable final String pathOrUrl,
      final int dimension) {
    return getProvider(modelId, pathOrUrl, dimension, null);
  }

  /**
   * Returns a provider for the given model ID. For HTTP API URLs (OpenAI, Cohere),
   * creates an HttpVectorProvider. Otherwise resolves path or URL (downloads from
   * HuggingFace on first use) and creates an ONNX provider.
   *
   * @param modelId    model identifier (e.g. "all-MiniLM-L6-v2", "text-embedding-3-small")
   * @param pathOrUrl  local path, HuggingFace base URL, or API base URL; null or empty to use
   *                   conf.xml registry or default "onnx-models/{modelId}"
   * @param dimension  expected embedding dimension (for validation)
   * @param apiKey     optional API key for HTTP APIs; when non-null, used instead of env vars
   *                   (provider is not cached for security)
   * @return provider, or null if the model could not be loaded
   */
  @Nullable
  public VectorEmbeddingProvider getProvider(@NonNull final String modelId,
      @Nullable final String pathOrUrl,
      final int dimension,
      @Nullable final String apiKey) {
    final ModelRegistry.Resolved resolved = ModelRegistry.getInstance().resolve(modelId, pathOrUrl, dimension);
    final String path = resolved.path;
    final int dim = resolved.dimension;
    if (HttpVectorProvider.isHttpApiUrl(path)) {
      final boolean useCache = apiKey == null || apiKey.isEmpty();
      if (useCache) {
        final String cacheKey = httpCacheKey(modelId, path);
        final VectorEmbeddingProvider cached = cache.get(cacheKey);
        if (cached != null) return cached;
      }
      final VectorEmbeddingProvider p = HttpVectorProvider.create(modelId, path, apiKey, dim);
      if (p != null) {
        if (useCache) {
          final String cacheKey = httpCacheKey(modelId, path);
          cache.put(cacheKey, p);
          LOG.info("Loaded HTTP embedding provider: {} from {}", modelId, path);
        }
        return p;
      }
      return null;
    }
    final Path modelPath = ModelPathResolver.resolve(modelId, path);
    if (modelPath == null) {
      final String unresolvedKey = "unresolved:" + modelId + ":" + path;
      if (failed.add(unresolvedKey)) {
        LOG.warn("Model '{}' could not be resolved (path='{}'). Ensure the directory exists under exist.home and contains model.onnx and tokenizer.json, or configure <vector-models> in conf.xml, or use an absolute path or URL.",
            modelId, path);
      } else {
        LOG.debug("Model '{}' still not available at '{}'", modelId, path);
      }
      return null;
    }
    return getProviderByPath(modelId, modelPath, dim);
  }

  /**
   * Returns a provider for the given model ID and resolved path.
   *
   * @param modelId   model identifier
   * @param modelPath path to the model directory containing model.onnx and tokenizer.json
   * @param dimension expected embedding dimension
   * @return provider, or null if the model could not be loaded
   */
  @Nullable
  public VectorEmbeddingProvider getProviderByPath(@NonNull final String modelId,
      @NonNull final Path modelPath,
      final int dimension) {
    final String cacheKey = modelId + ":" + modelPath.toAbsolutePath();
    final VectorEmbeddingProvider cached = cache.get(cacheKey);
    if (cached != null) return cached;
    if (failed.contains(cacheKey)) return null;
    // computeIfAbsent guarantees at most one concurrent construction per cacheKey, so two
    // threads racing to load the same not-yet-cached model can't both create a provider
    // (which would duplicate the expensive ONNX load and leak the discarded instance).
    return cache.computeIfAbsent(cacheKey, key -> {
      try {
        final VectorEmbeddingProvider p = OnnxVectorProvider.create(modelPath, dimension);
        if (p != null) {
          LOG.info("Loaded ONNX embedding model: {} from {}", modelId, modelPath);
          return p;
        }
      } catch (final Exception e) {
        if (failed.add(key)) {
          LOG.warn("Failed to load ONNX model {} from {}: {}", modelId, modelPath, e.getMessage());
        }
        return null;
      }
      failed.add(key);
      return null;
    });
  }

  @NonNull
  private static String httpCacheKey(@NonNull final String modelId, @NonNull final String path) {
    return "http:" + modelId + ":" + path;
  }

  /**
   * Removes a provider from the cache (e.g. when config changes).
   *
   * @param modelId   model identifier
   * @param modelPath path used when the provider was created
   */
  public void evict(@NonNull final String modelId, @NonNull final Path modelPath) {
    final String cacheKey = modelId + ":" + modelPath.toAbsolutePath();
    final VectorEmbeddingProvider removed = cache.remove(cacheKey);
    if (removed != null) {
      removed.close();
    }
    failed.remove(cacheKey);
  }

  /**
   * Returns the number of providers currently cached by this service.
   *
   * @return cache size
   */
  public int getLoadedProviderCount() {
    return cache.size();
  }
}
