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

import org.junit.jupiter.api.Test;
import org.neo4j.bolt.connection.BoltProtocolVersion;
import org.neo4j.jdbc.BoltConnectionObservations.NoopBoltExchangeObservation;
import org.neo4j.jdbc.BoltConnectionObservations.NoopHttpExchangeObservation;
import org.neo4j.jdbc.BoltConnectionObservations.NoopObservation;
import org.neo4j.jdbc.BoltConnectionObservations.TracerBoltObservationProvider;
import org.neo4j.jdbc.BoltConnectionObservations.TracerObservation;
import org.neo4j.jdbc.tracing.Neo4jSpan;
import org.neo4j.jdbc.tracing.Neo4jTraceContext;
import org.neo4j.jdbc.tracing.Neo4jTracer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.BDDMockito.then;
import static org.mockito.Mockito.mock;

class BoltConnectionObservationsTests {

	@Test
	void shouldNotTraceWithoutTracer() {

		var provider = new TracerBoltObservationProvider(() -> null);

		var boltObservation = provider.boltExchange(NoopObservation.INSTANCE, "localhost", 7687,
				new BoltProtocolVersion(6, 2), (key, value) -> {
				});
		assertThat(boltObservation).isSameAs(NoopBoltExchangeObservation.INSTANCE);

		var httpObservation = provider.httpExchange(NoopObservation.INSTANCE, URI.create("http://localhost:7474"),
				"POST", "/db/neo4j/query/v2", (key, value) -> {
				});
		assertThat(httpObservation).isSameAs(NoopHttpExchangeObservation.INSTANCE);
	}

	@Test
	void shouldTraceBoltExchange() {

		var tracer = mock(Neo4jTracer.class);
		var span = mock(Neo4jSpan.class);
		given(tracer.start(eq("neo4j.bolt.exchange"), anyMap())).willReturn(span);

		var provider = new TracerBoltObservationProvider(() -> tracer);
		var headers = new HashMap<String, String>();
		var observation = provider.boltExchange(NoopObservation.INSTANCE, "localhost", 7687,
				new BoltProtocolVersion(6, 2), headers::put);

		assertThat(observation).isNotSameAs(NoopBoltExchangeObservation.INSTANCE);
		then(tracer).should()
			.start(eq("neo4j.bolt.exchange"), eq(Map.of("db.system.name", "neo4j", "server.address", "localhost",
					"server.port", "7687", "network.protocol.name", "bolt", "network.protocol.version", "6.2")));
		then(span).should().propagate(any());
		then(span).should().deactivate();

		observation.onWrite("RUN");
		observation.onRecord();
		observation.onSummary("SUCCESS");
		var error = new RuntimeException("Boom");
		observation.error(error);
		observation.stop();

		then(span).should().annotate("write RUN");
		then(span).should().annotate("summary SUCCESS");
		then(span).should().error(error);
		then(span).should().end();
	}

	@Test
	void shouldTraceHttpExchange() {

		var tracer = mock(Neo4jTracer.class);
		var span = mock(Neo4jSpan.class);
		given(tracer.start(eq("neo4j.http.exchange"), anyMap())).willReturn(span);

		var provider = new TracerBoltObservationProvider(() -> tracer);
		var observation = provider.httpExchange(NoopObservation.INSTANCE,
				URI.create("https://localhost/db/neo4j/query/v2"), "POST", "/db/{database}/query/v2", (key, value) -> {
				});

		then(tracer).should()
			.start(eq("neo4j.http.exchange"),
					eq(Map.of("db.system.name", "neo4j", "http.request.method", "POST", "server.address", "localhost",
							"server.port", "443", "url.scheme", "https", "url.template", "/db/{database}/query/v2",
							"network.protocol.name", "http")));
		then(span).should().propagate(any());
		then(span).should().deactivate();

		observation.onHeaders(Map.of());
		observation.onResponse(new HttpExchangeObservationResponse());
		var error = new RuntimeException("Boom");
		observation.error(error);
		observation.stop();

		then(span).should().annotate("response 200");
		then(span).should().error(error);
		then(span).should().end();
	}

	@Test
	void shouldPreferTracerFromParentObservation() {

		var defaultTracer = mock(Neo4jTracer.class);
		var connectionTracer = mock(Neo4jTracer.class);
		var span = mock(Neo4jSpan.class);
		given(connectionTracer.start(eq("neo4j.bolt.exchange"), anyMap())).willReturn(span);

		var provider = new TracerBoltObservationProvider(() -> defaultTracer);
		provider.boltExchange(new TracerObservation(connectionTracer), "localhost", 7687, new BoltProtocolVersion(6, 2),
				(key, value) -> {
				});

		then(connectionTracer).should().start(eq("neo4j.bolt.exchange"), anyMap());
		then(defaultTracer).shouldHaveNoInteractions();
	}

	@Test
	void shouldUseTraceContextFromParentObservation() {

		var tracer = mock(Neo4jTracer.class);
		var traceContext = mock(Neo4jTraceContext.class);
		var span = mock(Neo4jSpan.class);
		given(tracer.captureContext()).willReturn(traceContext);
		given(tracer.start(eq("neo4j.bolt.exchange"), anyMap(), eq(traceContext))).willReturn(span);

		var provider = new TracerBoltObservationProvider(() -> tracer);
		provider.boltExchange(new TracerObservation(tracer), "localhost", 7687, new BoltProtocolVersion(6, 2),
				(key, value) -> {
				});

		then(tracer).should().start(eq("neo4j.bolt.exchange"), anyMap(), eq(traceContext));
		then(span).should().propagate(any());
		then(span).should().deactivate();
	}

	private static final class HttpExchangeObservationResponse
			implements org.neo4j.bolt.connection.observation.HttpExchangeObservation.Response {

		@Override
		public int statusCode() {
			return 200;
		}

		@Override
		public Map<String, List<String>> headers() {
			return Map.of();
		}

		@Override
		public String httpVersion() {
			return "2";
		}

	}

}
