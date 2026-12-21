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
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.mockito.MockitoAnnotations;
import org.neo4j.bolt.connection.BoltConnection;
import org.neo4j.jdbc.authn.spi.Authentication;
import org.neo4j.jdbc.tracing.Neo4jSpan;
import org.neo4j.jdbc.tracing.Neo4jTracer;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatException;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

class TracingTests {

	final Neo4jTracer tracer = newTracer();

	@SuppressWarnings("resource")
	@BeforeEach
	void beforeEach() {
		MockitoAnnotations.openMocks(this);
	}

	@ParameterizedTest
	@ValueSource(strings = { "jdbc:neo4j://localhost:8888", "jdbc:neo4j:http://localhost:8888" })
	void shouldSetServerDefaultTags(String url) {
		var databaseUrl = URI.create(url);
		var connection = new ConnectionImpl(databaseUrl, Authentication::none, auth -> mock(BoltConnection.class),
				List::of, false, false, false, false, db -> new NoopBookmarkManagerImpl(), Map.of(), 0, "neo4j", null,
				List.of());

		var tracing = new Tracing(this.tracer, connection, null);

		var defaultTags = tracing.defaultTags();
		assertThat(defaultTags.get("server.address")).isEqualTo("localhost");
		assertThat(defaultTags.get("server.port")).isEqualTo("8888");
	}

	@Test
	void namespaceShouldFollowTheCurrentDatabase() {
		var connection = mock(ConnectionImpl.class);
		given(connection.getDatabaseURL()).willReturn(URI.create("jdbc:neo4j://localhost:8888"));
		given(connection.getDatabaseName()).willReturn("neo4j", "anotherDatabase");

		var tracing = new Tracing(this.tracer, connection, null);

		assertThat(tracing.defaultTags()).containsEntry("db.namespace", "neo4j");
		assertThat(tracing.defaultTags()).containsEntry("db.namespace", "anotherDatabase");
	}

	@Test
	void newTracerShouldReplacePreviousTracingIncludingExistingStatements() throws Exception {
		var tracerA = newTracer();
		var tracerB = newTracer();
		var connection = newConnection(URI.create("jdbc:neo4j://localhost:8888"));

		connection.setTracer(tracerA);
		var statementCreatedWithA = connection.createStatement();
		connection.setTracer(tracerB);
		var statementCreatedWithB = connection.createStatement();

		for (var statement : List.of(statementCreatedWithA, statementCreatedWithB)) {
			// The mocked Bolt connection makes execution fail, but only after the
			// execution span has been started
			assertThatException().isThrownBy(() -> statement.executeQuery("MATCH (n) RETURN n"));
		}

		verify(tracerA, never()).start(anyString(), anyMap());
		verify(tracerB, times(2)).start(anyString(), anyMap());
	}

	@Test
	void settingTheSameTracerAgainShouldNotDuplicateTracing() throws Exception {
		var connection = newConnection(URI.create("jdbc:neo4j://localhost:8888"));

		connection.setTracer(this.tracer);
		connection.setTracer(this.tracer);
		var statement = connection.createStatement();
		assertThatException().isThrownBy(() -> statement.executeQuery("MATCH (n) RETURN n"));

		verify(this.tracer).start(anyString(), anyMap());
	}

	@Test
	void settingNoTracerShouldTurnTracingOff() throws Exception {
		var connection = newConnection(URI.create("jdbc:neo4j://localhost:8888"));

		connection.setTracer(this.tracer);
		var statementCreatedWhileTracing = connection.createStatement();
		connection.setTracer(null);
		var statementCreatedAfterwards = connection.createStatement();

		for (var statement : List.of(statementCreatedWhileTracing, statementCreatedAfterwards)) {
			assertThatException().isThrownBy(() -> statement.executeQuery("MATCH (n) RETURN n"));
		}

		verify(this.tracer, never()).start(anyString(), anyMap());
	}

	@Test
	void tracingCanBeTurnedOnAgain() throws Exception {
		var connection = newConnection(URI.create("jdbc:neo4j://localhost:8888"));

		connection.setTracer(this.tracer);
		var statement = connection.createStatement();
		connection.setTracer(null);
		connection.setTracer(this.tracer);
		assertThatException().isThrownBy(() -> statement.executeQuery("MATCH (n) RETURN n"));

		verify(this.tracer).start(anyString(), anyMap());
	}

	private static ConnectionImpl newConnection(URI databaseUrl) {
		return new ConnectionImpl(databaseUrl, Authentication::none, auth -> mock(BoltConnection.class), List::of,
				false, false, false, false, db -> new NoopBookmarkManagerImpl(), Map.of(), 0, "neo4j", null, List.of());
	}

	private static Neo4jTracer newTracer() {
		var tracer = mock(Neo4jTracer.class);
		given(tracer.start(anyString(), anyMap())).willAnswer(invocation -> mock(Neo4jSpan.class));
		return tracer;
	}

}
