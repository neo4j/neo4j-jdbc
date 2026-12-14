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

import java.util.Map;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.TraceContext;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.neo4j.jdbc.tracing.Neo4jSpan;
import org.neo4j.jdbc.tracing.Neo4jTraceContext;
import org.neo4j.jdbc.tracing.Neo4jTracer;

final class Neo4jTracerImpl implements Neo4jTracer {

	private final Tracer tracer;

	private final Propagator propagator;

	Neo4jTracerImpl(Tracer tracer) {
		this(tracer, null);
	}

	Neo4jTracerImpl(Tracer tracer, Propagator propagator) {
		this.tracer = tracer;
		this.propagator = propagator;
	}

	@Override
	public Neo4jSpan start(String name, Map<String, String> tags) {
		return start(name, tags, null);
	}

	@Override
	public Neo4jSpan start(String name, Map<String, String> tags, Neo4jTraceContext parentContext) {
		var builder = this.tracer.spanBuilder().name(name).kind(Span.Kind.CLIENT);
		if (parentContext instanceof MicrometerTraceContext context) {
			builder.setParent(context.context());
		}
		else {
			var currentContext = this.tracer.currentTraceContext().context();
			if (currentContext != null) {
				builder.setParent(currentContext);
			}
		}
		if (tags != null) {
			tags.forEach(builder::tag);
		}
		var span = builder.start();
		return new Neo4jSpanImpl(span, this.tracer.withSpan(span), this.propagator);
	}

	@Override
	public Neo4jTraceContext captureContext() {
		var context = this.tracer.currentTraceContext().context();
		if (context == null || context.traceId() == null || context.spanId() == null) {
			return null;
		}
		return new MicrometerTraceContext(context);
	}

	private record MicrometerTraceContext(TraceContext context) implements Neo4jTraceContext {
	}

}
