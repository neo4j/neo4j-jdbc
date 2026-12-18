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
package org.neo4j.jdbc.tracing.micrometer;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import io.micrometer.tracing.test.simple.SimpleSpan;
import io.micrometer.tracing.test.simple.SimpleTracer;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.neo4j.jdbc.tracing.Neo4jSpan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.assertThatNoException;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;

class Neo4jTracerImplTests {

	/**
	 * {@link SimpleTracer} keeps the current span in a {@literal static} thread local, so
	 * leftovers of other tests must be cleared. The scope opened here is deliberately not
	 * closed, as closing it would revert to whatever was current before.
	 */
	@BeforeEach
	@SuppressWarnings("resource")
	void clearCurrentSpan() {
		new SimpleTracer().withSpan(null);
	}

	@Test
	void startShouldWork() {

		var tracer = new Neo4jTracerImpl(new SimpleTracer(), null);
		var span = tracer.start("test", Map.of("a", "b"));
		assertThat(span).isNotNull();
		assertThatNoException().isThrownBy(() -> span.annotate("whatever"));
		assertThatNoException().isThrownBy(span::end);
	}

	@Test
	void startShouldApplyNameAndTagsAndOpenAScope() {

		var simpleTracer = new SimpleTracer();
		var tracer = new Neo4jTracerImpl(simpleTracer, null);

		var span = tracer.start("test", Map.of("a", "b"));
		try {
			var started = startedSpan(simpleTracer);
			assertThat(started.getName()).isEqualTo("test");
			assertThat(started.getTags()).containsOnly(entry("a", "b"));
			assertThat(started.getKind()).isNull();
			assertThat(simpleTracer.currentSpan()).isSameAs(started);
		}
		finally {
			span.end();
		}
		assertThat(simpleTracer.currentSpan()).isNull();
	}

	@Test
	void startShouldDealWithNullTags() {

		var simpleTracer = new SimpleTracer();
		var tracer = new Neo4jTracerImpl(simpleTracer, null);

		var span = tracer.start("test", null);
		try {
			assertThat(startedSpan(simpleTracer).getTags()).isEmpty();
		}
		finally {
			span.end();
		}
	}

	@Test
	void startClientWithoutScopeShouldNotOpenAScope() {

		var simpleTracer = new SimpleTracer();
		var tracer = new Neo4jTracerImpl(simpleTracer, null);

		var span = tracer.startClientWithoutScope("bolt exchange", Map.of("a", "b"), (k, v) -> {
		});

		var started = startedSpan(simpleTracer);
		assertThat(started.getName()).isEqualTo("bolt exchange");
		assertThat(started.getKind()).isEqualTo(Span.Kind.CLIENT);
		assertThat(started.getTags()).containsOnly(entry("a", "b"));
		assertThat(simpleTracer.currentSpan()).isNull();

		// Ending it must not blow up without a scope
		assertThatNoException().isThrownBy(span::end);
	}

	@Test
	void startClientWithoutScopeShouldDealWithNullTags() {

		var simpleTracer = new SimpleTracer();
		var tracer = new Neo4jTracerImpl(simpleTracer, null);

		assertThatNoException().isThrownBy(() -> tracer.startClientWithoutScope("bolt exchange", null, (k, v) -> {
		}));
		assertThat(startedSpan(simpleTracer).getTags()).isEmpty();
	}

	@Test
	void startClientWithoutScopeShouldNotPropagateWithoutPropagator() {

		var tracer = new Neo4jTracerImpl(new SimpleTracer(), null);

		Map<String, String> propagated = new LinkedHashMap<>();
		tracer.startClientWithoutScope("bolt exchange", Map.of(), propagated::put);

		assertThat(propagated).isEmpty();
	}

	@Test
	void startClientWithoutScopeShouldPropagateOnlySupportedHeaders() {

		var propagator = new RecordingPropagator(List.of(new String[] { "  TraceParent ", "00-ff-ee-01" },
				new String[] { "tracestate", "rojo=00f067aa0ba902b7" }, new String[] { "baggage", "key=value" },
				new String[] { null, "whatever" }, new String[] { "", "whatever" }));
		var tracer = new Neo4jTracerImpl(new SimpleTracer(), propagator);

		Map<String, String> propagated = new LinkedHashMap<>();
		tracer.startClientWithoutScope("bolt exchange", Map.of(), propagated::put);

		assertThat(propagated).containsExactly(entry("traceparent", "00-ff-ee-01"),
				entry("tracestate", "rojo=00f067aa0ba902b7"));
		assertThat(propagator.contexts).hasSize(1);
	}

	@Test
	void currentSpanShouldBeNullWithoutScope() {

		var tracer = new Neo4jTracerImpl(new SimpleTracer(), null);

		assertThat(tracer.currentSpan()).isNull();
	}

	@Test
	void currentSpanShouldBeWrapped() {

		var simpleTracer = new SimpleTracer();
		var tracer = new Neo4jTracerImpl(simpleTracer, null);

		var span = tracer.start("test", Map.of());
		try {
			var current = tracer.currentSpan();
			assertThat(current).isNotNull().isInstanceOf(Neo4jSpanImpl.class);
			assertThat(((Neo4jSpanImpl) current).span()).isSameAs(startedSpan(simpleTracer));
			// The wrapper of a current span owns no scope
			assertThat(current).isNotSameAs(span);
		}
		finally {
			span.end();
		}
	}

	@Test
	void withSpanShouldMakeASpanCurrent() {

		var simpleTracer = new SimpleTracer();
		var tracer = new Neo4jTracerImpl(simpleTracer, null);

		var span = tracer.startClientWithoutScope("bolt exchange", Map.of(), (k, v) -> {
		});
		assertThat(simpleTracer.currentSpan()).isNull();

		try (var scope = tracer.withSpan(span)) {
			assertThat(scope).isNotNull();
			assertThat(simpleTracer.currentSpan()).isSameAs(startedSpan(simpleTracer));
		}
		assertThat(simpleTracer.currentSpan()).isNull();
	}

	@Test
	void withSpanShouldDealWithForeignAndNullSpans() {

		var simpleTracer = new SimpleTracer();
		var tracer = new Neo4jTracerImpl(simpleTracer, null);

		for (var span : new Neo4jSpan[] { null, mock(Neo4jSpan.class) }) {
			try (var scope = tracer.withSpan(span)) {
				assertThat(scope).isNotNull();
				assertThat(simpleTracer.currentSpan()).isNull();
			}
		}
	}

	@Test
	void withSpanShouldRequireAScopeFromTheDelegate() {

		var delegate = mock(Tracer.class);
		var tracer = new Neo4jTracerImpl(delegate, null);

		assertThatExceptionOfType(NullPointerException.class).isThrownBy(() -> tracer.withSpan(null));
	}

	@Test
	void closingAScopeShouldBeDelegated() {

		var delegate = mock(Tracer.class);
		var delegateScope = mock(Tracer.SpanInScope.class);
		given(delegate.withSpan(null)).willReturn(delegateScope);
		var tracer = new Neo4jTracerImpl(delegate, null);

		try (var scope = tracer.withSpan(null)) {
			assertThat(scope).isNotNull();
		}
		verify(delegateScope).close();
	}

	private static SimpleSpan startedSpan(SimpleTracer tracer) {
		// SimpleTracer#onlySpan refuses to hand out spans that have not been finished yet
		assertThat(tracer.getSpans()).hasSize(1);
		return tracer.getSpans().getLast();
	}

	private static final class RecordingPropagator implements Propagator {

		private final List<String[]> entries;

		private final List<TraceContext> contexts = new ArrayList<>();

		RecordingPropagator(List<String[]> entries) {
			this.entries = entries;
		}

		@Override
		public List<String> fields() {
			return List.of("traceparent", "tracestate");
		}

		@Override
		public <C> void inject(TraceContext context, C carrier, Setter<C> setter) {
			this.contexts.add(context);
			this.entries.forEach(entry -> setter.set(carrier, entry[0], entry[1]));
		}

		@Override
		public <C> Span.Builder extract(C carrier, Getter<C> getter) {
			throw new UnsupportedOperationException();
		}

	}

}
