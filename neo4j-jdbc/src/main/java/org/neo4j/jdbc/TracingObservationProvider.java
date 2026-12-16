/*
 * Copyright (c) 2023-2026 "Neo4j,"
 * Neo4j Sweden AB [https://neo4j.com]
 *
 * This file is part of Neo4j.
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *     https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.neo4j.jdbc;

import java.net.URI;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

import org.neo4j.bolt.connection.BoltProtocolVersion;
import org.neo4j.bolt.connection.observation.BoltExchangeObservation;
import org.neo4j.bolt.connection.observation.HttpExchangeObservation;
import org.neo4j.bolt.connection.observation.ImmutableObservation;
import org.neo4j.bolt.connection.observation.ObservationProvider;
import org.neo4j.jdbc.tracing.Neo4jSpan;
import org.neo4j.jdbc.tracing.Neo4jTracer;

final class TracingObservationProvider implements ObservationProvider, Tracing.SpanLifecycleListener {

	private final Neo4jTracer tracer;

	private final Map<String, String> defaultBoltTags;

	private final Map<String, String> defaultHttpTags;

	private final Set<String> managedSpanIds = new HashSet<>();

	private final Map<Neo4jSpan, String> spanToId = new HashMap<>();

	static TracingObservationProvider of(Neo4jTracer tracer) {
		return new TracingObservationProvider(tracer);
	}

	private TracingObservationProvider(Neo4jTracer tracer) {
		this.tracer = Objects.requireNonNull(tracer);

		var commonTag = Map.entry("db.system.name", "neo4j");
		this.defaultBoltTags = Map.ofEntries(commonTag, Map.entry("network.protocol.name", "bolt"));
		this.defaultHttpTags = Map.ofEntries(commonTag, Map.entry("network.protocol.name", "http"));
	}

	@Override
	@SuppressWarnings("try")
	public BoltExchangeObservation boltExchange(ImmutableObservation observationParent, String host, int port,
			BoltProtocolVersion boltVersion, BiConsumer<String, String> setter) {
		if (observationParent != null) {
			if (observationParent instanceof TracingObservation tracingObservation) {
				var span = tracingObservation.span();
				var spanId = span.spanId();
				if (isManagedSpan(spanId)) {
					try (var scope = this.tracer.withSpan(span)) {
						return new TracingBoltExchangeObservation(this.tracer.startClientWithoutScope("bolt exchange",
								createBoltTags(host, port, boltVersion), setter));
					}
				}
			}
		}
		return BoltConnectionObservations.NoopBoltExchangeObservation.INSTANCE;
	}

	private Map<String, String> createBoltTags(String host, int port, BoltProtocolVersion boltVersion) {
		Map<String, String> tags = new HashMap<>(this.defaultBoltTags);
		tags.put("network.protocol.version", boltVersion.toString());
		tags.put("server.address", host);
		if (port > 0) {
			tags.put("server.port", String.valueOf(port));
		}
		return tags;
	}

	@Override
	@SuppressWarnings("try")
	public HttpExchangeObservation httpExchange(ImmutableObservation observationParent, URI uri, String method,
			String uriTemplate, BiConsumer<String, String> setter) {
		if (observationParent != null) {
			if (observationParent instanceof TracingObservation tracingObservation) {
				var span = tracingObservation.span();
				var spanId = span.spanId();
				if (isManagedSpan(spanId)) {
					try (var scope = this.tracer.withSpan(span)) {
						return new TracingHttpExchangeObservation(
								this.tracer.startClientWithoutScope(method, createHttpTags(uri, method), setter));
					}
				}
			}
		}
		return BoltConnectionObservations.NoopHttpExchangeObservation.INSTANCE;
	}

	private Map<String, String> createHttpTags(URI uri, String method) {
		Map<String, String> tags = new HashMap<>(this.defaultHttpTags);
		tags.put("http.request.method", method);
		tags.put("server.address", uri.getHost());
		String portValue;
		var port = uri.getPort();
		if (port != -1) {
			portValue = String.valueOf(port);
		}
		else {
			portValue = switch (uri.getScheme()) {
				case "http" -> "80";
				case "https" -> "443";
				default -> "none";
			};
		}
		tags.put("server.port", portValue);
		tags.put("url.full", uri.toString());
		return tags;
	}

	@Override
	public ImmutableObservation scopedObservation() {
		var span = this.tracer.currentSpan();
		return (span != null) ? new TracingObservation(span, this) : null;
	}

	@Override
	public <T> T supplyInScope(ImmutableObservation observation, Supplier<T> supplier) {
		// Used in RoutedBoltConnectionSource only
		throw new UnsupportedOperationException("supplyInScope is unsupported");
	}

	@Override
	public void afterSpanStart(Neo4jSpan span) {
		var spanId = span.spanId();
		if (spanId != null) {
			synchronized (this) {
				this.managedSpanIds.add(spanId);
				this.spanToId.put(span, spanId);
			}
		}
	}

	@Override
	public synchronized void beforeSpanEnd(Neo4jSpan span) {
		var spanId = this.spanToId.remove(span);
		if (spanId != null) {
			this.managedSpanIds.remove(spanId);
		}
	}

	private synchronized boolean isManagedSpan(String spanId) {
		return !(spanId == null || spanId.isBlank()) && this.managedSpanIds.contains(spanId);
	}

}
