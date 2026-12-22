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

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;

import org.neo4j.bolt.connection.observation.HttpExchangeObservation;
import org.neo4j.jdbc.tracing.Neo4jSpan;

final class TracingHttpExchangeObservation implements HttpExchangeObservation {

	private final Neo4jSpan span;

	private volatile Response response;

	private volatile String errorType;

	TracingHttpExchangeObservation(Neo4jSpan span) {
		this.span = Objects.requireNonNull(span);
	}

	@Override
	public HttpExchangeObservation onHeaders(Map<String, List<String>> headers) {
		return this;
	}

	@Override
	public HttpExchangeObservation onResponse(Response response) {
		this.response = response;
		return this;
	}

	@Override
	public HttpExchangeObservation error(Throwable error) {
		this.errorType = error.getClass().getSimpleName();
		this.span.error(error);
		return this;
	}

	@Override
	public void stop() {
		Map<String, String> tags = new HashMap<>();
		var errorTypeWitness = this.errorType;
		tags.put("error.type", (errorTypeWitness != null) ? errorTypeWitness : "none");
		var currentResponse = this.response;
		tags.put("network.protocol.version", (currentResponse != null) ? currentResponse.httpVersion() : "none");
		tags.put("http.response.status.code",
				(currentResponse != null) ? String.valueOf(currentResponse.statusCode()) : "none");
		this.span.end(tags);
	}

}
