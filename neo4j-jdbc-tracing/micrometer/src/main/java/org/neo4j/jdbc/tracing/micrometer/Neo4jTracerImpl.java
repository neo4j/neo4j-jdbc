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

import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.BiConsumer;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.neo4j.jdbc.tracing.Neo4jSpan;
import org.neo4j.jdbc.tracing.Neo4jTracer;

final class Neo4jTracerImpl implements Neo4jTracer {

	private static final Set<String> ALLOWED_PARENT_HEADERS = Set.of("traceparent", "tracestate");

	private final Tracer tracer;

	private final Propagator propagator;

	Neo4jTracerImpl(Tracer tracer, Propagator propagator) {
		this.tracer = tracer;
		this.propagator = propagator;
	}

	@Override
	public Neo4jSpan start(String name, Map<String, String> tags) {
		var builder = this.tracer.spanBuilder().name(name);
		if (tags != null) {
			tags.forEach(builder::tag);
		}
		var span = builder.start();
		return new Neo4jSpanImpl(span, this.tracer.withSpan(span));
	}

	@Override
	public Neo4jSpan startClientWithoutScope(String name, Map<String, String> tags, BiConsumer<String, String> setter) {
		var builder = this.tracer.spanBuilder().name(name).kind(Span.Kind.CLIENT);
		if (tags != null) {
			tags.forEach(builder::tag);
		}
		var span = builder.start();
		if (this.propagator != null) {
			this.propagator.inject(span.context(), null, (carrier, key, value) -> {
				var normalizedKey = Objects.requireNonNullElse(key, "").trim().toLowerCase(Locale.ROOT);
				if (ALLOWED_PARENT_HEADERS.contains(normalizedKey)) {
					setter.accept(normalizedKey, value);
				}
			});
		}
		return new Neo4jSpanImpl(span, null);
	}

	@Override
	public Neo4jSpan currentSpan() {
		var span = this.tracer.currentSpan();
		return (span != null) ? new Neo4jSpanImpl(span, null) : null;
	}

	@Override
	public SpanInScope withSpan(Neo4jSpan span) {
		Span scopeSpan = null;
		if (span instanceof Neo4jSpanImpl neo4jSpan) {
			scopeSpan = neo4jSpan.span();
		}
		return new SpanInScopeImpl(this.tracer.withSpan(scopeSpan));
	}

	private record SpanInScopeImpl(Tracer.SpanInScope spanInScope) implements SpanInScope {
		private SpanInScopeImpl(Tracer.SpanInScope spanInScope) {
			this.spanInScope = Objects.requireNonNull(spanInScope);
		}

		@Override
		public void close() {
			this.spanInScope.close();
		}
	}

}
