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

import java.io.IOException;
import java.sql.SQLException;
import java.sql.SQLTransientException;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;
import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.neo4j.bolt.connection.exception.BoltClientException;
import org.neo4j.bolt.connection.exception.BoltConnectionAcquisitionException;
import org.neo4j.bolt.connection.exception.BoltConnectionInitialisationTimeoutException;
import org.neo4j.bolt.connection.exception.BoltConnectionReadTimeoutException;
import org.neo4j.bolt.connection.exception.BoltFailureException;
import org.neo4j.bolt.connection.exception.BoltGqlErrorException;
import org.neo4j.bolt.connection.exception.BoltServiceUnavailableException;
import org.neo4j.bolt.connection.exception.BoltTransientException;
import org.neo4j.jdbc.internal.bolt.BoltAdapters;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;
import static org.neo4j.jdbc.Neo4jExceptionParameters.withCause;
import static org.neo4j.jdbc.Neo4jExceptionParameters.withMessageAndCause;

class Neo4jExceptionTests {

	@Test
	void diagnosticRecordShouldBeImmutable() {

		var ex1 = new BoltGqlErrorException("n/a", "1", "n/a", Map.of("a", BoltAdapters.getValueFactory().value("b")),
				null);

		var status1 = new Neo4jException(withMessageAndCause("n/a", ex1));
		var dr = status1.diagnosticRecord();
		assertThat(dr).containsEntry("a", "b");
		// noinspection DataFlowIssue
		assertThatExceptionOfType(UnsupportedOperationException.class).isThrownBy(() -> dr.put("c", "d"));
	}

	/**
	 * Creates the exception in the same way as the call sites in the driver do.
	 * @param parameters the parameters for the exception
	 * @return a new exception
	 */
	static SQLException newException(Neo4jExceptionParameters parameters) {
		return parameters.isTransient() ? new Neo4jTransientException(parameters) : new Neo4jException(parameters);
	}

	static BoltFailureException failure(String code) {
		return new BoltFailureException(code, "Something went wrong", "50N42", "general processing exception",
				Map.of("a", BoltAdapters.getValueFactory().value("b")), null);
	}

	@ParameterizedTest
	@ValueSource(strings = { "Neo.TransientError.Transaction.DeadlockDetected",
			"Neo.TransientError.Transaction.LockAcquisitionTimeout", "Neo.TransientError.General.DatabaseUnavailable",
			"Neo.TransientError.General.MemoryPoolOutOfMemoryError", "Neo.ClientError.Security.AuthorizationExpired" })
	void retryableServerFailuresShouldBeTransient(String code) {

		var cause = failure(code);
		var ex = newException(withMessageAndCause("n/a", cause));
		assertThat((Throwable) ex).isExactlyInstanceOf(Neo4jTransientException.class)
			.isInstanceOf(SQLTransientException.class);
		assertThat(ex.getSQLState()).isEqualTo("50N42");
		assertThat(ex.getCause()).isSameAs(cause);
		assertThat((Throwable) ex).isInstanceOfSatisfying(GqlStatusObject.class, gqlStatusObject -> {
			assertThat(gqlStatusObject.gqlStatus()).isEqualTo("50N42");
			assertThat(gqlStatusObject.diagnosticRecord()).containsEntry("a", "b");
		});
	}

	@ParameterizedTest
	@ValueSource(strings = { "Neo.TransientError.Transaction.Terminated",
			"Neo.TransientError.Transaction.LockClientStopped", "Neo.ClientError.Statement.SyntaxError",
			"Neo.ClientError.Security.Unauthorized", "Neo.ClientError.Security.TokenExpired",
			"Neo.ClientError.Cluster.NotALeader", "Neo.DatabaseError.General.UnknownError" })
	void otherServerFailuresShouldNotBeTransient(String code) {

		var ex = newException(withMessageAndCause("n/a", failure(code)));
		assertThat((Throwable) ex).isExactlyInstanceOf(Neo4jException.class)
			.isNotInstanceOf(SQLTransientException.class);
		assertThat(ex.getSQLState()).isEqualTo("50N42");
	}

	static Stream<Throwable> retryableClientSideFailures() {
		return Stream.of(new BoltServiceUnavailableException("Connection to the database terminated"),
				new BoltConnectionReadTimeoutException("Read timed out"),
				new BoltConnectionInitialisationTimeoutException("Connection initialisation timed out"),
				new BoltTransientException("Transient"), new BoltConnectionAcquisitionException("No connection"),
				new CompletionException(new BoltServiceUnavailableException("Connection refused")),
				new ExecutionException(
						new CompletionException(failure("Neo.TransientError.General.OutOfMemoryError"))));
	}

	@ParameterizedTest
	@MethodSource
	void retryableClientSideFailures(Throwable cause) {

		var ex = newException(withCause(cause));
		assertThat((Throwable) ex).isExactlyInstanceOf(Neo4jTransientException.class)
			.isInstanceOf(SQLTransientException.class);
		assertThat(ex.getCause()).isNotInstanceOfAny(CompletionException.class, ExecutionException.class);
	}

	static Stream<Throwable> nonRetryableClientSideFailures() {
		return Stream.of(new BoltClientException("Failed to parse server address"),
				new BoltGqlErrorException("n/a", "22N01", "n/a", Map.of(), null), new IOException("Oops"),
				new RuntimeException("Oops"),
				new CompletionException(new BoltClientException("Failed to parse server address")));
	}

	@ParameterizedTest
	@MethodSource
	void nonRetryableClientSideFailures(Throwable cause) {

		var ex = newException(withCause(cause));
		assertThat((Throwable) ex).isExactlyInstanceOf(Neo4jException.class)
			.isNotInstanceOf(SQLTransientException.class);
	}

	@Test
	void diagnosticRecordShouldBeCopied() {

		var diagnosticRecord = new HashMap<String, String>();
		diagnosticRecord.put("a", "b");
		var parameters = new Neo4jExceptionParameters("n/a", "50N42", null, diagnosticRecord, null, false);
		var exception = new Neo4jException(parameters);
		var transientException = new Neo4jTransientException(parameters);

		diagnosticRecord.put("c", "d");
		assertThat(exception.diagnosticRecord()).containsOnlyKeys("a");
		assertThat(transientException.diagnosticRecord()).containsOnlyKeys("a");
	}

	@Test
	void transientDiagnosticRecordShouldBeImmutable() {

		var ex = newException(withCause(failure("Neo.TransientError.Transaction.DeadlockDetected")));
		assertThat((Throwable) ex).isInstanceOfSatisfying(GqlStatusObject.class, gqlStatusObject -> {
			var dr = gqlStatusObject.diagnosticRecord();
			assertThatExceptionOfType(UnsupportedOperationException.class).isThrownBy(() -> dr.put("c", "d"));
		});
	}

}
