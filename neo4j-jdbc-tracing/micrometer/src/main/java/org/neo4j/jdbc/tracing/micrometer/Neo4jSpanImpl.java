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
import java.util.Objects;

import io.micrometer.tracing.Span;
import io.micrometer.tracing.Tracer;
import org.neo4j.jdbc.tracing.Neo4jSpan;

final class Neo4jSpanImpl implements Neo4jSpan {

	private final Span span;

	private final Tracer.SpanInScope scope;

	private final String spanId;

	Neo4jSpanImpl(Span span, Tracer.SpanInScope scope, String spanId) {
		this.span = span;
		this.scope = scope;
		this.spanId = Objects.requireNonNull(spanId);
	}

	@Override
	public void error(Throwable throwable) {
		this.span.error(throwable);
	}

	@Override
	public void end(Map<String, String> tags) {
		if (tags != null) {
			tags.forEach(this.span::tag);
		}
		if (this.scope != null) {
			this.scope.close();
		}
		this.span.end();
	}

	@Override
	public void end() {
		end(null);
	}

	@Override
	public String spanId() {
		return this.spanId;
	}

	@Override
	public void annotate(String name) {
		this.span.event(name);
	}

	Span span() {
		return this.span;
	}

}
