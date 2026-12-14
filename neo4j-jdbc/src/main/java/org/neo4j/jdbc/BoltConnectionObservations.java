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
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Supplier;

import org.neo4j.bolt.connection.BoltProtocolVersion;
import org.neo4j.bolt.connection.observation.BoltExchangeObservation;
import org.neo4j.bolt.connection.observation.HttpExchangeObservation;
import org.neo4j.bolt.connection.observation.ImmutableObservation;
import org.neo4j.bolt.connection.observation.ObservationProvider;
import org.neo4j.jdbc.tracing.Neo4jSpan;
import org.neo4j.jdbc.tracing.Neo4jTraceContext;
import org.neo4j.jdbc.tracing.Neo4jTracer;

/**
 * Utility class to hide away the implementation details of the bolt-connection
 * observation API. It provides no-op observations for the case that tracing is disabled
 * as well as an observation provider that delegates to the driver's
 * {@link org.neo4j.jdbc.tracing.Neo4jTracer}.
 *
 * @author Michael J. Simons
 */
final class BoltConnectionObservations {

	private BoltConnectionObservations() {
	}

	enum NoopBoltExchangeObservation implements BoltExchangeObservation {

		INSTANCE;

		@Override
		public BoltExchangeObservation onWrite(String messageName) {
			return this;
		}

		@Override
		public BoltExchangeObservation onRecord() {
			return this;
		}

		@Override
		public BoltExchangeObservation onSummary(String messageName) {
			return this;
		}

		@Override
		public BoltExchangeObservation error(Throwable error) {
			return this;
		}

		@Override
		public void stop() {
		}

	}

	enum NoopHttpExchangeObservation implements HttpExchangeObservation {

		INSTANCE;

		@Override
		public HttpExchangeObservation onHeaders(Map<String, List<String>> headers) {
			return this;
		}

		@Override
		public HttpExchangeObservation onResponse(Response response) {
			return this;
		}

		@Override
		public HttpExchangeObservation error(Throwable error) {
			return this;
		}

		@Override
		public void stop() {

		}

	}

	enum NoopObservation implements ImmutableObservation {

		INSTANCE

	}

	enum NoopBoltObservationProvider implements ObservationProvider {

		INSTANCE;

		@Override
		public BoltExchangeObservation boltExchange(ImmutableObservation observationParent, String host, int port,
				BoltProtocolVersion boltVersion, BiConsumer<String, String> setter) {
			return NoopBoltExchangeObservation.INSTANCE;
		}

		@Override
		public HttpExchangeObservation httpExchange(ImmutableObservation observationParent, URI uri, String method,
				String uriTemplate, BiConsumer<String, String> setter) {
			return NoopHttpExchangeObservation.INSTANCE;
		}

		@Override
		public ImmutableObservation scopedObservation() {
			return NoopObservation.INSTANCE;
		}

		@Override
		public <T> T supplyInScope(ImmutableObservation observation, Supplier<T> supplier) {
			return supplier.get();
		}

	}

	/**
	 * An {@link ImmutableObservation} carrying the tracer that was configured on a
	 * connection. This allows the observation provider to use connection specific
	 * tracers, for example when a data source configures tracing per connection.
	 */
	static final class TracerObservation implements ImmutableObservation {

		private final Neo4jTracer tracer;

		private final Neo4jTraceContext traceContext;

		TracerObservation(Neo4jTracer tracer) {
			this.tracer = tracer;
			this.traceContext = tracer.captureContext();
		}

		Neo4jTracer tracer() {
			return this.tracer;
		}

		Neo4jTraceContext traceContext() {
			return this.traceContext;
		}

	}

	/**
	 * An {@link ObservationProvider} that turns Bolt and HTTP exchanges into spans of the
	 * driver's {@link Neo4jTracer} and injects the current trace context into the
	 * exchange. The tracer is resolved lazily so that a tracer configured after a
	 * connection provider has been created is still being used.
	 */
	static final class TracerBoltObservationProvider implements ObservationProvider {

		private static final String DB_SYSTEM_NAME = "neo4j";

		private final Supplier<Neo4jTracer> tracerSupplier;

		TracerBoltObservationProvider(Supplier<Neo4jTracer> tracerSupplier) {
			this.tracerSupplier = tracerSupplier;
		}

		private Neo4jTracer resolveTracer(ImmutableObservation observationParent) {
			if (observationParent instanceof TracerObservation tracerObservation
					&& tracerObservation.tracer() != null) {
				return tracerObservation.tracer();
			}
			return this.tracerSupplier.get();
		}

		private static Neo4jSpan startSpan(Neo4jTracer tracer, ImmutableObservation observationParent, String name,
				Map<String, String> tags) {
			if (observationParent instanceof TracerObservation tracerObservation
					&& tracerObservation.traceContext() != null) {
				return tracer.start(name, tags, tracerObservation.traceContext());
			}
			return tracer.start(name, tags);
		}

		@Override
		public BoltExchangeObservation boltExchange(ImmutableObservation observationParent, String host, int port,
				BoltProtocolVersion boltVersion, BiConsumer<String, String> setter) {
			var tracer = resolveTracer(observationParent);
			if (tracer == null) {
				return NoopBoltExchangeObservation.INSTANCE;
			}

			var tags = new HashMap<String, String>();
			tags.put("db.system.name", DB_SYSTEM_NAME);
			tags.put("server.address", host);
			tags.put("server.port", Integer.toString(port));
			tags.put("network.protocol.name", "bolt");
			tags.put("network.protocol.version", boltVersion.toString());

			var span = startSpan(tracer, observationParent, "neo4j.bolt.exchange", tags);
			span.propagate(setter);
			span.deactivate();
			return new TracerBoltExchangeObservation(span);
		}

		@Override
		public HttpExchangeObservation httpExchange(ImmutableObservation observationParent, URI uri, String method,
				String uriTemplate, BiConsumer<String, String> setter) {
			var tracer = resolveTracer(observationParent);
			if (tracer == null) {
				return NoopHttpExchangeObservation.INSTANCE;
			}

			var tags = new HashMap<String, String>();
			tags.put("db.system.name", DB_SYSTEM_NAME);
			tags.put("http.request.method", method);
			if (uri.getHost() != null) {
				tags.put("server.address", uri.getHost());
			}
			var port = uri.getPort();
			if (port == -1) {
				port = "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
			}
			tags.put("server.port", Integer.toString(port));
			if (uri.getScheme() != null) {
				tags.put("url.scheme", uri.getScheme());
			}
			if (uriTemplate != null) {
				tags.put("url.template", uriTemplate);
			}
			tags.put("network.protocol.name", "http");

			var span = startSpan(tracer, observationParent, "neo4j.http.exchange", tags);
			span.propagate(setter);
			span.deactivate();
			return new TracerHttpExchangeObservation(span);
		}

		@Override
		public ImmutableObservation scopedObservation() {
			// The driver captures the trace context of the calling thread before an
			// exchange is started and passes it as the parent observation.
			return null;
		}

		@Override
		public <T> T supplyInScope(ImmutableObservation observation, Supplier<T> supplier) {
			// Spans are parented explicitly through the context captured by the driver.
			// There is no additional scope to manage here.
			return supplier.get();
		}

	}

	private static final class TracerBoltExchangeObservation implements BoltExchangeObservation {

		private final Neo4jSpan span;

		private final AtomicBoolean stopped = new AtomicBoolean();

		TracerBoltExchangeObservation(Neo4jSpan span) {
			this.span = span;
		}

		@Override
		public BoltExchangeObservation onWrite(String messageName) {
			this.span.annotate("write %s".formatted(messageName));
			return this;
		}

		@Override
		public BoltExchangeObservation onRecord() {
			return this;
		}

		@Override
		public BoltExchangeObservation onSummary(String messageName) {
			this.span.annotate("summary %s".formatted(messageName));
			return this;
		}

		@Override
		public BoltExchangeObservation error(Throwable error) {
			this.span.error(error);
			return this;
		}

		@Override
		public void stop() {
			if (this.stopped.compareAndSet(false, true)) {
				this.span.end();
			}
		}

	}

	private static final class TracerHttpExchangeObservation implements HttpExchangeObservation {

		private final Neo4jSpan span;

		private final AtomicBoolean stopped = new AtomicBoolean();

		TracerHttpExchangeObservation(Neo4jSpan span) {
			this.span = span;
		}

		@Override
		public HttpExchangeObservation onHeaders(Map<String, List<String>> headers) {
			return this;
		}

		@Override
		public HttpExchangeObservation onResponse(Response response) {
			this.span.annotate("response %d".formatted(response.statusCode()));
			return this;
		}

		@Override
		public HttpExchangeObservation error(Throwable error) {
			this.span.error(error);
			return this;
		}

		@Override
		public void stop() {
			if (this.stopped.compareAndSet(false, true)) {
				this.span.end();
			}
		}

	}

}
