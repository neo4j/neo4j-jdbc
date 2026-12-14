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

import java.util.HashMap;
import java.util.Map;

import io.micrometer.tracing.test.simple.SimpleTracer;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatNoException;

class Neo4jTracerImplTests {

	@Test
	void startShouldWork() {

		var tracer = new Neo4jTracerImpl(new SimpleTracer());
		var span = tracer.start("test", Map.of("a", "b"));
		assertThat(span).isNotNull();
		assertThatNoException().isThrownBy(() -> span.annotate("whatever"));
		assertThatNoException().isThrownBy(span::end);
	}

	@Test
	void shouldPropagateCurrentTraceContext() {

		var micrometerTracer = new SimpleTracer();
		var parent = micrometerTracer.nextSpan().name("parent").start();
		var parentScope = micrometerTracer.withSpan(parent);
		try {
			var tracer = new Neo4jTracerImpl(micrometerTracer);
			var span = tracer.start("test", Map.of());

			var headers = new HashMap<String, String>();
			span.propagate(headers::put);

			var context = micrometerTracer.currentSpan().context();
			var traceId = "0".repeat(32 - context.traceId().length()) + context.traceId();
			var spanId = "0".repeat(16 - context.spanId().length()) + context.spanId();
			assertThat(headers.get("traceparent")).startsWith("00-%s-%s-".formatted(traceId, spanId));

			span.deactivate();
			assertThat(micrometerTracer.currentSpan().context()).isSameAs(parent.context());
			assertThatNoException().isThrownBy(span::end);
		}
		finally {
			parentScope.close();
			parent.end();
		}
	}

	@Test
	void shouldStartChildSpanFromCapturedContext() {

		var micrometerTracer = new SimpleTracer();
		var parent = micrometerTracer.nextSpan().name("parent").start();
		var parentScope = micrometerTracer.withSpan(parent);
		var tracer = new Neo4jTracerImpl(micrometerTracer);
		var capturedContext = tracer.captureContext();
		parentScope.close();

		var child = tracer.start("child", Map.of(), capturedContext);
		var childSpan = micrometerTracer.lastSpan();
		assertThat(childSpan.getTraceId()).isEqualTo(parent.getTraceId());
		assertThat(childSpan.getParentId()).isEqualTo(parent.getSpanId());

		child.end();
		parent.end();
	}

}
