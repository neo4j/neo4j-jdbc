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

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.regex.Pattern;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.neo4j.jdbc.tracing.Neo4jSpan;

final class Neo4jSpanImpl implements Neo4jSpan {

	private static final Pattern HEX = Pattern.compile("[0-9a-fA-F]+");

	private static final String TRACE_PARENT = "traceparent";

	private final Span span;

	private final Tracer.SpanInScope scope;

	private final Propagator propagator;

	private final AtomicBoolean scopeClosed = new AtomicBoolean();

	Neo4jSpanImpl(Span span, Tracer.SpanInScope scope, Propagator propagator) {
		this.span = span;
		this.scope = scope;
		this.propagator = propagator;
	}

	@Override
	public void end() {
		deactivate();
		this.span.end();
	}

	@Override
	public void deactivate() {
		if (this.scopeClosed.compareAndSet(false, true)) {
			this.scope.close();
		}
	}

	@Override
	public void annotate(String name) {
		this.span.event(name);
	}

	@Override
	public void error(Throwable error) {
		this.span.error(error);
	}

	@Override
	public void propagate(BiConsumer<String, String> setter) {
		var context = this.span.context();
		if (this.propagator != null) {
			this.propagator.inject(context, setter, (carrier, key, value) -> carrier.accept(key, value));
			return;
		}
		var traceParent = createTraceParent(context);
		if (traceParent != null) {
			setter.accept(TRACE_PARENT, traceParent);
		}
	}

	static String createTraceParent(TraceContext context) {
		var traceId = normalize(context.traceId(), 32);
		var spanId = normalize(context.spanId(), 16);
		if (traceId == null || spanId == null) {
			return null;
		}
		var sampled = Boolean.FALSE.equals(context.sampled()) ? "00" : "01";
		return "00-%s-%s-%s".formatted(traceId, spanId, sampled);
	}

	private static String normalize(String id, int expectedLength) {
		if (id == null || id.isEmpty() || id.length() > expectedLength || !HEX.matcher(id).matches()) {
			return null;
		}
		return "0".repeat(expectedLength - id.length()) + id.toLowerCase();
	}

}
