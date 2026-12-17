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
import java.util.function.Supplier;

import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.neo4j.bolt.connection.BoltProtocolVersion;
import org.neo4j.bolt.connection.observation.ImmutableObservation;
import org.neo4j.jdbc.tracing.Neo4jSpan;
import org.neo4j.jdbc.tracing.Neo4jTracer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;

class DispatchingObservationProviderTests {

	private static final BoltProtocolVersion BOLT_VERSION = new BoltProtocolVersion(6, 2);

	private static final URI HTTP_URI = URI.create("https://localhost:7473/db/neo4j/query/v2");

	private final DispatchingObservationProvider dispatcher = DispatchingObservationProvider.INSTANCE;

	@Test
	void shouldRouteBoltExchangeToOwningProvider() {
		var tracerA = newTracer();
		var tracerB = newTracer();
		var providerA = TracingObservationProvider.of(tracerA);
		var providerB = TracingObservationProvider.of(tracerB);
		var spanA = newSpan("a");
		var spanB = newSpan("b");
		providerA.afterSpanStart(spanA);
		providerB.afterSpanStart(spanB);

		var observationA = observe(providerA, tracerA, spanA);
		var observationB = observe(providerB, tracerB, spanB);

		assertThat(this.dispatcher.boltExchange(observationA, "localhost", 7687, BOLT_VERSION, (k, v) -> {
		})).isInstanceOf(TracingBoltExchangeObservation.class);
		verify(tracerA).startClientWithoutScope(eq("bolt exchange"), anyMap(), any());
		verify(tracerB, never()).startClientWithoutScope(anyString(), anyMap(), any());

		assertThat(this.dispatcher.boltExchange(observationB, "localhost", 7687, BOLT_VERSION, (k, v) -> {
		})).isInstanceOf(TracingBoltExchangeObservation.class);
		verify(tracerB).startClientWithoutScope(eq("bolt exchange"), anyMap(), any());
	}

	@Test
	void shouldRouteHttpExchangeToOwningProvider() {
		var tracer = newTracer();
		var provider = TracingObservationProvider.of(tracer);
		var span = newSpan("a");
		provider.afterSpanStart(span);

		var observation = observe(provider, tracer, span);

		assertThat(this.dispatcher.httpExchange(observation, HTTP_URI, "POST", null, (k, v) -> {
		})).isInstanceOf(TracingHttpExchangeObservation.class);
		verify(tracer).startClientWithoutScope(eq("POST"), anyMap(), any());
	}

	@Test
	void shouldNotTraceUnmanagedOrEndedSpans() {
		var tracer = newTracer();
		var provider = TracingObservationProvider.of(tracer);
		var span = newSpan("a");

		var observation = observe(provider, tracer, span);
		assertThat(this.dispatcher.boltExchange(observation, "localhost", 7687, BOLT_VERSION, (k, v) -> {
		})).isSameAs(BoltConnectionObservations.NoopBoltExchangeObservation.INSTANCE);

		provider.afterSpanStart(span);
		provider.beforeSpanEnd(span);
		assertThat(this.dispatcher.boltExchange(observation, "localhost", 7687, BOLT_VERSION, (k, v) -> {
		})).isSameAs(BoltConnectionObservations.NoopBoltExchangeObservation.INSTANCE);
		assertThat(this.dispatcher.httpExchange(observation, HTTP_URI, "POST", null, (k, v) -> {
		})).isSameAs(BoltConnectionObservations.NoopHttpExchangeObservation.INSTANCE);

		verify(tracer, never()).startClientWithoutScope(anyString(), anyMap(), any());
	}

	@Test
	void shouldNotTraceForeignOrMissingParents() {
		for (var parent : new ImmutableObservation[] { null, BoltConnectionObservations.NoopObservation.INSTANCE }) {
			assertThat(this.dispatcher.boltExchange(parent, "localhost", 7687, BOLT_VERSION, (k, v) -> {
			})).isSameAs(BoltConnectionObservations.NoopBoltExchangeObservation.INSTANCE);
			assertThat(this.dispatcher.httpExchange(parent, HTTP_URI, "POST", null, (k, v) -> {
			})).isSameAs(BoltConnectionObservations.NoopHttpExchangeObservation.INSTANCE);
		}
	}

	@Test
	void shouldHaveNoScopeOfItsOwn() {
		assertThatExceptionOfType(UnsupportedOperationException.class).isThrownBy(this.dispatcher::scopedObservation);
	}

	@Test
	void shouldNotSupplyInScope() {
		var observation = Mockito.mock(ImmutableObservation.class);
		var stringSupplier = (Supplier<String>) () -> "";
		assertThatExceptionOfType(UnsupportedOperationException.class)
			.isThrownBy(() -> this.dispatcher.supplyInScope(observation, stringSupplier));
	}

	private static Neo4jTracer newTracer() {
		var tracer = mock(Neo4jTracer.class);
		given(tracer.startClientWithoutScope(anyString(), anyMap(), any())).willReturn(mock(Neo4jSpan.class));
		return tracer;
	}

	private static Neo4jSpan newSpan(String id) {
		var span = mock(Neo4jSpan.class);
		given(span.spanId()).willReturn(id);
		return span;
	}

	private static ImmutableObservation observe(TracingObservationProvider provider, Neo4jTracer tracer,
			Neo4jSpan span) {
		given(tracer.currentSpan()).willReturn(span);
		var observation = provider.scopedObservation();
		assertThat(observation).isInstanceOf(TracingObservation.class);
		assertThat(((TracingObservation) observation).owner()).isSameAs(provider);
		return observation;
	}

}
