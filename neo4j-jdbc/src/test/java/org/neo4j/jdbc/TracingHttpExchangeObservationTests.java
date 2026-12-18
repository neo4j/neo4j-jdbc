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

import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.neo4j.bolt.connection.observation.HttpExchangeObservation;
import org.neo4j.jdbc.tracing.Neo4jSpan;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.assertj.core.api.Assertions.entry;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

class TracingHttpExchangeObservationTests {

	private final Neo4jSpan span = mock(Neo4jSpan.class);

	private final TracingHttpExchangeObservation observation = new TracingHttpExchangeObservation(this.span);

	@Test
	void shouldRequireASpan() {

		assertThatExceptionOfType(NullPointerException.class)
			.isThrownBy(() -> new TracingHttpExchangeObservation(null));
	}

	@Test
	void onHeadersShouldBeANoop() {

		assertThat(this.observation.onHeaders(Map.of("Content-Type", List.of("application/json"))))
			.isSameAs(this.observation);
		verifyNoInteractions(this.span);
	}

	@Test
	void onResponseShouldNotTouchTheSpan() {

		assertThat(this.observation.onResponse(new TestResponse(200, "1.1"))).isSameAs(this.observation);
		verifyNoInteractions(this.span);
	}

	@Test
	void errorShouldBeDelegated() {

		var failure = new IllegalStateException("boom");
		assertThat(this.observation.error(failure)).isSameAs(this.observation);

		verify(this.span).error(failure);
	}

	@Test
	void stopShouldUseFallbacksWithoutResponseAndError() {

		this.observation.stop();

		assertThat(endTags()).containsOnly(entry("error.type", "none"), entry("network.protocol.version", "none"),
				entry("http.response.status.code", "none"));
	}

	@Test
	void stopShouldIncludeTheResponse() {

		this.observation.onResponse(new TestResponse(202, "2"));
		this.observation.stop();

		assertThat(endTags()).containsOnly(entry("error.type", "none"), entry("network.protocol.version", "2"),
				entry("http.response.status.code", "202"));
	}

	@Test
	void stopShouldIncludeTheErrorType() {

		this.observation.error(new IllegalStateException("boom"));
		this.observation.stop();

		assertThat(endTags()).containsOnly(entry("error.type", "IllegalStateException"),
				entry("network.protocol.version", "none"), entry("http.response.status.code", "none"));
	}

	@Test
	void stopShouldIncludeBothResponseAndErrorType() {

		this.observation.onResponse(new TestResponse(500, "1.1"));
		this.observation.error(new IllegalArgumentException("boom"));
		this.observation.stop();

		assertThat(endTags()).containsOnly(entry("error.type", "IllegalArgumentException"),
				entry("network.protocol.version", "1.1"), entry("http.response.status.code", "500"));
	}

	@Test
	void stopShouldUseTheLatestResponse() {

		this.observation.onResponse(new TestResponse(500, "1.1"));
		this.observation.onResponse(new TestResponse(200, "2"));
		this.observation.stop();

		assertThat(endTags()).contains(entry("network.protocol.version", "2"),
				entry("http.response.status.code", "200"));
	}

	@SuppressWarnings("unchecked")
	private Map<String, String> endTags() {
		var captor = ArgumentCaptor.forClass(Map.class);
		verify(this.span).end(captor.capture());
		return captor.getValue();
	}

	private record TestResponse(int statusCode, String httpVersion) implements HttpExchangeObservation.Response {

		@Override
		public Map<String, List<String>> headers() {
			return Map.of();
		}

	}

}
